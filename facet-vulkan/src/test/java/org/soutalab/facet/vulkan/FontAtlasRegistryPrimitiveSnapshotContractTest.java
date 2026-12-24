package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for the font atlas registry's primitive snapshot (#1822 seat 94).
 * <p>
 * {@code FontBatch} asks {@link FontAtlasRegistry#remapFor} for every textured glyph segment it appends, and
 * the table behind that ask was a {@code ConcurrentHashMap<Integer, FontAtlasRemap>}: the page texture's GL
 * name boxed on every glyph once names left the {@code Integer} cache. The registrations now live in an
 * immutable primitive snapshot published through a volatile field, rebuilt by the serialised writers on the
 * cold register/rebuild path, so the per-glyph ask is a lock-free probe that boxes nothing. These tests pin
 * the exact meaning the boxed map gave every ask: the generation gate, the recycled-name drop, stored-but-
 * inert registrations for a non-current atlas, replacement, the registration guards, and a deterministic
 * churn mirrored against a boxed-map model of the old semantics.
 */
class FontAtlasRegistryPrimitiveSnapshotContractTest {

    @BeforeEach
    void resetRegistry() {
        FontAtlasRegistry.invalidate();
    }

    @AfterEach
    void clearRegistry() {
        FontAtlasRegistry.invalidate();
    }

    private static FontAtlasRemap remap(int atlas) {
        return new FontAtlasRemap(atlas, 0.5f, 0.25f, 0.5f, 0.0f);
    }

    @Test
    void manyPagesStayAnswerableAndNeighboursDoNotStrand() {
        FontAtlasRegistry.setCurrentAtlas(9001);
        FontAtlasRemap[] registered = new FontAtlasRemap[300];
        for (int i = 0; i < registered.length; i++) {
            registered[i] = remap(9001);
            // Page names far past the Integer cache, clustered so probes share runs.
            FontAtlasRegistry.register(100_000 + i * 7, registered[i]);
        }
        for (int i = 0; i < registered.length; i++) {
            assertSame(registered[i], FontAtlasRegistry.remapFor(100_000 + i * 7));
        }
        assertNull(FontAtlasRegistry.remapFor(100_001));
        assertNull(FontAtlasRegistry.remapFor(9001));
        assertNull(FontAtlasRegistry.remapFor(0));
        assertNull(FontAtlasRegistry.remapFor(-5));
        assertNull(FontAtlasRegistry.remapFor(Integer.MAX_VALUE));
    }

    @Test
    void reRegisteringAPageReplacesOnlyThatPage() {
        FontAtlasRegistry.setCurrentAtlas(5);
        FontAtlasRemap first = remap(5);
        FontAtlasRemap other = remap(5);
        FontAtlasRegistry.register(100, first);
        FontAtlasRegistry.register(101, other);
        FontAtlasRemap replacement = remap(5);
        FontAtlasRegistry.register(100, replacement);
        assertSame(replacement, FontAtlasRegistry.remapFor(100));
        assertSame(other, FontAtlasRegistry.remapFor(101));
    }

    @Test
    void aRegistrationForANonCurrentAtlasIsStoredInertThenLive() {
        // Registered before its atlas is current: inert now, honoured once the gate names that atlas,
        // exactly as the boxed map stored it.
        FontAtlasRegistry.setCurrentAtlas(5);
        FontAtlasRemap future = remap(7);
        FontAtlasRegistry.register(100, future);
        assertNull(FontAtlasRegistry.remapFor(100));
        FontAtlasRegistry.setCurrentAtlas(7);
        assertSame(future, FontAtlasRegistry.remapFor(100));
        // Moving the gate elsewhere drops it, so a recycled name cannot resurrect it.
        FontAtlasRegistry.setCurrentAtlas(5);
        FontAtlasRegistry.setCurrentAtlas(7);
        assertNull(FontAtlasRegistry.remapFor(100));
    }

    @Test
    void theRegistrationGuardsStoreNothing() {
        FontAtlasRegistry.setCurrentAtlas(5);
        FontAtlasRegistry.register(0, remap(5));
        FontAtlasRegistry.register(-3, remap(5));
        FontAtlasRegistry.register(100, null);
        FontAtlasRegistry.register(101, remap(0));
        FontAtlasRegistry.register(102, remap(-1));
        assertNull(FontAtlasRegistry.remapFor(100));
        assertNull(FontAtlasRegistry.remapFor(101));
        assertNull(FontAtlasRegistry.remapFor(102));
        // A refused registration does not disturb a live one for the same page.
        FontAtlasRemap live = remap(5);
        FontAtlasRegistry.register(100, live);
        FontAtlasRegistry.register(100, null);
        assertSame(live, FontAtlasRegistry.remapFor(100));
    }

    @Test
    void invalidateDropsTheGateAndEveryRegistration() {
        FontAtlasRegistry.setCurrentAtlas(5);
        FontAtlasRegistry.register(100, remap(5));
        FontAtlasRegistry.invalidate();
        assertNull(FontAtlasRegistry.remapFor(100));
        // The dropped registration stays dropped when the same name becomes current again.
        FontAtlasRegistry.setCurrentAtlas(5);
        assertNull(FontAtlasRegistry.remapFor(100));
        FontAtlasRemap rebuilt = remap(5);
        FontAtlasRegistry.register(100, rebuilt);
        assertSame(rebuilt, FontAtlasRegistry.remapFor(100));
    }

    @Test
    void churnMirrorsTheBoxedMapSemanticsExactly() {
        // Model of the old ConcurrentHashMap registry, single-threaded: a volatile gate plus a boxed
        // table, setCurrentAtlas dropping registrations that do not name the installed atlas.
        Map<Integer, FontAtlasRemap> model = new HashMap<>();
        int modelAtlas = 0;
        Random random = new Random(0x1822_94L);
        int[] atlases = {0, 5, 7, 9001};
        for (int step = 0; step < 4000; step++) {
            int op = random.nextInt(10);
            if (op < 5) {
                int page = 90 + random.nextInt(40);
                FontAtlasRemap remap = remap(atlases[1 + random.nextInt(atlases.length - 1)]);
                FontAtlasRegistry.register(page, remap);
                model.put(page, remap);
            } else if (op < 8) {
                int atlas = atlases[random.nextInt(atlases.length)];
                FontAtlasRegistry.setCurrentAtlas(atlas);
                modelAtlas = atlas;
                model.values().removeIf(remap -> remap.atlasTexture != atlas);
            } else if (op == 8) {
                FontAtlasRegistry.invalidate();
                modelAtlas = 0;
                model.clear();
            }
            for (int probe = 85; probe < 135; probe++) {
                FontAtlasRemap expected = null;
                if (modelAtlas != 0 && probe != modelAtlas) {
                    FontAtlasRemap found = model.get(probe);
                    expected = found != null && found.atlasTexture == modelAtlas ? found : null;
                }
                assertSame(expected, FontAtlasRegistry.remapFor(probe),
                        "step " + step + " probe " + probe);
            }
        }
    }

    @Test
    void theAskSideHoldsNoBoxedMap() {
        boolean volatileSnapshot = false;
        for (Field field : FontAtlasRegistry.class.getDeclaredFields()) {
            assertTrue(!Map.class.isAssignableFrom(field.getType()),
                    "boxed map field remains: " + field.getName());
            if (Modifier.isVolatile(field.getModifiers()) && Modifier.isStatic(field.getModifiers())) {
                volatileSnapshot = true;
            }
        }
        assertTrue(volatileSnapshot, "the published generation must ride a volatile field");
        assertEquals(0, FontAtlasRegistry.class.getDeclaredFields().length - 2,
                "only the empty generation and the published snapshot are held");
    }
}
