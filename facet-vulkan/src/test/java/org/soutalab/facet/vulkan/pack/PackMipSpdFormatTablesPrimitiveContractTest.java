package org.soutalab.facet.vulkan.pack;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK13;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 71 under #1822, second round: {@code recordPass} needs the
 * pipeline handle and the linear-filter answer on every SPD pass of every
 * dirty mipmapped target, and the two primitive tables it read probed three
 * times for them (pipeline get, then linear containsKey + get). One
 * primitive-keyed holder table answers both from a single probe. The answers
 * must stay exact: an unrecorded format is distinguishable from every
 * recorded one, including a recorded {@code VK_NULL_HANDLE} pipeline and a
 * probed {@code false} linear filter, and the two answers recorded for one
 * format never disturb each other.
 */
class PackMipSpdFormatTablesPrimitiveContractTest {

    @SuppressWarnings("unchecked")
    private static Int2ObjectOpenHashMap<PackMipSpd.FormatState> formats(PackMipSpd spd)
            throws Exception {
        Field field = PackMipSpd.class.getDeclaredField("formats");
        field.setAccessible(true);
        Object raw = field.get(spd);
        assertTrue(raw instanceof Int2ObjectOpenHashMap,
                "formats must be a primitive-keyed table, was " + raw.getClass());
        return (Int2ObjectOpenHashMap<PackMipSpd.FormatState>) raw;
    }

    @Test
    void absentFormatHasNoHolderAndRecordedNullHandleIsKept() throws Exception {
        // The constructor only stores the context; no device is touched here.
        PackMipSpd spd = new PackMipSpd(null);
        Int2ObjectOpenHashMap<PackMipSpd.FormatState> formats = formats(spd);
        int format = VK13.VK_FORMAT_R16G16B16A16_SFLOAT;
        assertNull(formats.get(format), "unrecorded format has no holder");
        PackMipSpd.FormatState state = new PackMipSpd.FormatState();
        assertEquals(-1L, state.pipeline, "a fresh holder answers the absent sentinel");
        assertEquals(-1, state.linear, "a fresh holder is unprobed, not probed false");
        state.pipeline = 0L;
        formats.put(format, state);
        assertNotNull(formats.get(format), "a recorded VK_NULL_HANDLE still has a holder");
        assertEquals(0L, formats.get(format).pipeline,
                "a recorded VK_NULL_HANDLE answers 0, not the absent sentinel");
        state.pipeline = 0x1234_5678L;
        assertEquals(0x1234_5678L, formats.get(format).pipeline, "recorded handle answers whole");
        assertNull(formats.get(VK13.VK_FORMAT_R8G8B8A8_UNORM),
                "a neighbouring unrecorded format stays absent");
    }

    @Test
    void probedFalseIsNotUnprobedAndAnswersDoNotDisturbEachOther() throws Exception {
        PackMipSpd spd = new PackMipSpd(null);
        Int2ObjectOpenHashMap<PackMipSpd.FormatState> formats = formats(spd);
        int format = VK13.VK_FORMAT_R32G32B32A32_SFLOAT;
        PackMipSpd.FormatState state = new PackMipSpd.FormatState();
        state.pipeline = 0x7F00_0000_0000L;
        formats.put(format, state);
        assertEquals(-1, formats.get(format).linear, "unprobed format is not probed false");
        state.linear = 0;
        assertEquals(0, formats.get(format).linear, "a probed false is recorded, not absent");
        assertEquals(0x7F00_0000_0000L, formats.get(format).pipeline,
                "recording the linear answer keeps the pipeline handle whole");
        state.linear = 1;
        assertEquals(1, formats.get(format).linear, "probed true answers true");
        assertNull(formats.get(VK13.VK_FORMAT_R8_UNORM),
                "a neighbouring unprobed format stays absent");
    }
}
