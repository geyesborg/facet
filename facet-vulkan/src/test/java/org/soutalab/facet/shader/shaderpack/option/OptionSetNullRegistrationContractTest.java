package org.soutalab.facet.shader.shaderpack.option;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Registering into the frozen option table must refuse a null table,
 * location, option or merged entry by name. Each used to die unnamed
 * deep in the merge (or, for a merged entry holding a null option,
 * on its first name lookup), so the failure named neither the call
 * nor the argument that was wrong. A merged entry holding a null
 * option is now refused by its own constructor ("option") before
 * registration ever sees it, so that is the name asserted below.
 */
class OptionSetNullRegistrationContractTest {

    private static OptionLocation location() {
        return new OptionLocation(AbsolutePackPath.fromAbsolutePath("/null-registration-test"), 0);
    }

    private static BooleanOption bool() {
        return new BooleanOption(OptionType.DEFINE, "FEATURE", null, true);
    }

    private static StringOption string() {
        return StringOption.create(OptionType.DEFINE, "MODE", "[LOW HIGH]", "LOW");
    }

    @Test
    void addAllRefusesNullOtherSetByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> OptionSet.builder().addAll(null));
        assertEquals("other", e.getMessage());
    }

    @Test
    void booleanRegistrationRefusesNullsByName() {
        OptionSet.Builder builder = OptionSet.builder();
        assertEquals("location", assertThrows(NullPointerException.class,
                () -> builder.addBooleanOption(null, bool())).getMessage());
        assertEquals("option", assertThrows(NullPointerException.class,
                () -> builder.addBooleanOption(location(), (BooleanOption) null)).getMessage());
        assertEquals("proposed", assertThrows(NullPointerException.class,
                () -> builder.addBooleanOption((MergedBooleanOption) null)).getMessage());
        assertEquals("option", assertThrows(NullPointerException.class,
                () -> builder.addBooleanOption(new MergedBooleanOption(location(), null))).getMessage());
    }

    @Test
    void stringRegistrationRefusesNullsByName() {
        OptionSet.Builder builder = OptionSet.builder();
        assertEquals("location", assertThrows(NullPointerException.class,
                () -> builder.addStringOption(null, string())).getMessage());
        assertEquals("option", assertThrows(NullPointerException.class,
                () -> builder.addStringOption(location(), (StringOption) null)).getMessage());
        assertEquals("proposed", assertThrows(NullPointerException.class,
                () -> builder.addStringOption((MergedStringOption) null)).getMessage());
        assertEquals("option", assertThrows(NullPointerException.class,
                () -> builder.addStringOption(new MergedStringOption(location(), null))).getMessage());
    }

    @Test
    void genuineRegistrationStillBuilds() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location(), bool());
        builder.addStringOption(location(), string());

        OptionSet.Builder merged = OptionSet.builder();
        merged.addAll(builder.build());

        OptionSet set = merged.build();
        assertTrue(set.getBooleanOptions().containsKey("FEATURE"));
        assertTrue(set.getStringOptions().containsKey("MODE"));
    }
}
