package org.soutalab.facet.shader.shaderpack.option.values;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.BooleanOption;
import org.soutalab.facet.shader.shaderpack.option.OptionLocation;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.OptionType;
import org.soutalab.facet.shader.shaderpack.option.StringOption;

/**
 * The pending-over-applied view froze a null applied side or a null
 * pending map unchecked, and every read then died unnamed. Both are
 * refused by name at construction; null entries inside the pending
 * map stay legal, as the reads already ignore them.
 */
class PendingOptionValuesFrozenEntryContractTest {

    private static MutableOptionValues applied() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/pending-values-test"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        builder.addStringOption(location,
                StringOption.create(OptionType.DEFINE, "QUALITY", "[LOW HIGH]", "LOW"));
        return new MutableOptionValues(builder.build(), Map.of());
    }

    @Test
    void nullAppliedIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new PendingOptionValues(null, Map.of()));
        assertTrue(e.getMessage().contains("applied values"), e.getMessage());
    }

    @Test
    void nullPendingIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new PendingOptionValues(applied(), null));
        assertTrue(e.getMessage().contains("pending overrides"), e.getMessage());
    }

    @Test
    void validViewStillReadsPendingOverApplied() {
        Map<String, String> pending = new HashMap<>();
        pending.put("BLOOM", "true");
        pending.put("QUALITY", null);
        PendingOptionValues view = new PendingOptionValues(applied(), pending);

        assertEquals(OptionalBoolean.TRUE, view.getBooleanValue("BLOOM"));
        assertEquals(Optional.empty(), view.getStringValue("QUALITY"));
    }
}
