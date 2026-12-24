package org.soutalab.facet.shader.shaderpack.option.values;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.BooleanOption;
import org.soutalab.facet.shader.shaderpack.option.OptionLocation;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.OptionType;
import org.soutalab.facet.shader.shaderpack.option.StringOption;

/**
 * {@code addAll} strips values equal to the default, so the override table
 * sizes are the changed count. The getters used to hand those tables out
 * live: a holder could insert a default, an unknown name or a null, and the
 * null then NPEd the unboxing in {@code getBooleanValue} and the copy in
 * {@code toImmutable}, while any inserted entry inflated
 * {@code getOptionsChanged}. The getters now hand out unmodifiable
 * snapshots that later {@code addAll} calls do not move.
 */
class MutableOptionValuesSnapshotContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/option-values-test"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        builder.addStringOption(location,
                StringOption.create(OptionType.DEFINE, "QUALITY", "[LOW HIGH]", "LOW"));
        return builder.build();
    }

    @Test
    void handedOutTablesAreUnmodifiableSnapshots() {
        MutableOptionValues values = new MutableOptionValues(options(),
                Map.of("BLOOM", "true", "QUALITY", "HIGH"));

        Map<String, Boolean> booleans = values.getBooleanValues();
        Map<String, String> strings = values.getStringValues();
        assertEquals(Map.of("BLOOM", true), booleans);
        assertEquals(Map.of("QUALITY", "HIGH"), strings);

        assertThrows(UnsupportedOperationException.class, () -> booleans.put("BLOOM", null));
        assertThrows(UnsupportedOperationException.class, () -> booleans.put("UNKNOWN", true));
        assertThrows(UnsupportedOperationException.class, () -> strings.put("QUALITY", "LOW"));
        assertThrows(UnsupportedOperationException.class, booleans::clear);
        assertThrows(UnsupportedOperationException.class, strings::clear);

        // The failed writes left the installed values and the changed count alone.
        assertEquals(OptionalBoolean.TRUE, values.getBooleanValue("BLOOM"));
        assertEquals(2, values.getOptionsChanged());
        assertEquals(2, values.toImmutable().getOptionsChanged());
    }

    @Test
    void laterAddAllDoesNotMoveAHandedOutTable() {
        MutableOptionValues values = new MutableOptionValues(options(), Map.of("BLOOM", "true"));
        Map<String, Boolean> handedOut = values.getBooleanValues();

        // Back to the default: addAll strips the entry from the live table.
        values.addAll(Map.of("BLOOM", "false", "QUALITY", "HIGH"));

        assertEquals(Map.of("BLOOM", true), handedOut, "snapshot keeps the state it was handed out in");
        assertEquals(Map.of(), values.getBooleanValues());
        assertEquals(Map.of("QUALITY", "HIGH"), values.getStringValues());
        assertEquals(1, values.getOptionsChanged());
    }

    @Test
    void defaultsStayStrippedFromTheSnapshot() {
        MutableOptionValues values = new MutableOptionValues(options(),
                Map.of("BLOOM", "false", "QUALITY", "LOW"));
        assertEquals(Map.of(), values.getBooleanValues());
        assertEquals(Map.of(), values.getStringValues());
        assertEquals(0, values.getOptionsChanged());
    }
}
