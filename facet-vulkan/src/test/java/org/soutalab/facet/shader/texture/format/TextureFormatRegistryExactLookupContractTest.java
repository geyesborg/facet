package org.soutalab.facet.shader.texture.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 247 under #1822: {@code Registry.create} ran the locale
 * lower-case on every name before the factory get, though
 * {@code register} already stores every key lower-case and both
 * callers pass the exact {@code "lab-pbr"} spelling. Create now tries
 * the exact spelling first and folds only on a miss. A stored key is
 * a fixed point of the fold, so an exact hit is the same factory the
 * folded lookup would find; mixed-case, overwritten, Kelvin-sign and
 * unknown names resolve exactly as before, and the factory still
 * receives the caller's original spelling.
 */
class TextureFormatRegistryExactLookupContractTest {

    private static final TextureFormat.Registry REGISTRY =
            TextureFormat.Registry.INSTANCE;

    @Test
    void exactSpellingCreatesLabPbr() {
        TextureFormat format = REGISTRY.create("lab-pbr", "1.3");
        assertNotNull(format);
        assertEquals("lab-pbr", format.name());
        assertEquals("1.3", format.version());
    }

    @Test
    void mixedCaseStillFoldsAndKeepsCallerSpelling() {
        for (String spelling : new String[] {"LAB-PBR", "Lab-Pbr", "lAb-pBr"}) {
            TextureFormat format = REGISTRY.create(spelling, null);
            assertNotNull(format, spelling);
            assertEquals(spelling, format.name());
            assertNull(format.version());
        }
    }

    @Test
    void unknownNamesStayUnknownInAnyCase() {
        assertNull(REGISTRY.create("seat247-unknown", null));
        assertNull(REGISTRY.create("SEAT247-UNKNOWN", null));
        assertNull(REGISTRY.create("", null));
    }

    @Test
    void mixedCaseRegistrationIsFoundByEverySpelling() {
        REGISTRY.register("Seat247-Mixed", TextureFormat.LabPBR::new);
        for (String spelling : new String[] {
                "seat247-mixed", "Seat247-Mixed", "SEAT247-MIXED"}) {
            TextureFormat format = REGISTRY.create(spelling, "2");
            assertNotNull(format, spelling);
            assertEquals(spelling, format.name());
            assertEquals("2", format.version());
        }
    }

    @Test
    void laterRegistrationWinsForEverySpelling() {
        REGISTRY.register("Seat247-Dupe",
                (name, version) -> new TextureFormat.LabPBR(name, "one"));
        REGISTRY.register("seat247-dupe",
                (name, version) -> new TextureFormat.LabPBR(name, "two"));
        for (String spelling : new String[] {
                "seat247-dupe", "Seat247-Dupe", "SEAT247-DUPE"}) {
            TextureFormat format = REGISTRY.create(spelling, null);
            assertNotNull(format, spelling);
            assertEquals("two", format.version(), spelling);
        }
    }

    @Test
    void unicodeFoldsResolveAsBefore() {
        // Kelvin sign U+212A folds to k, so registering it stores the
        // plain-k key: the exact k spelling, the Kelvin spelling and
        // an upper-case Kelvin spelling all find the same factory.
        REGISTRY.register("seat247-\u212A", TextureFormat.LabPBR::new);
        assertNotNull(REGISTRY.create("seat247-k", null));
        assertNotNull(REGISTRY.create("seat247-\u212A", null));
        assertNotNull(REGISTRY.create("SEAT247-\u212A", null));
        // Capital sigma U+03A3 folds to U+03C3, not to final sigma
        // U+03C2: the final-sigma spelling stays unknown.
        REGISTRY.register("seat247-\u03A3", TextureFormat.LabPBR::new);
        assertNotNull(REGISTRY.create("seat247-\u03C3", null));
        assertNotNull(REGISTRY.create("seat247-\u03A3", null));
        assertNull(REGISTRY.create("seat247-\u03C2", null));
    }

    @Test
    void nullNameStillThrows() {
        assertThrows(NullPointerException.class,
                () -> REGISTRY.create(null, null));
    }
}
