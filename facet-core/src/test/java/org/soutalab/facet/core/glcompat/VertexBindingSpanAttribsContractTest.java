package org.soutalab.facet.core.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.AttribDesc;

/**
 * The span's attribute table is the layout the producer actually arranged: one entry per
 * enabled attribute, in ascending location order, each naming the Vulkan format of the
 * attribute's real GL type. The sink turns the entries into vertex-input attribute
 * descriptions at cumulative offsets, so a null entry, a repeated or out-of-order
 * location, a negative location, or VK_FORMAT_UNDEFINED (0) is a table the sink cannot
 * describe - the span refuses it at construction instead. A null or empty table keeps
 * its documented meaning: the producer supplied no layout and the sink falls back to
 * the program's registered attributes.
 */
class VertexBindingSpanAttribsContractTest {

    // VK_FORMAT_R32G32B32_SFLOAT, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R32G32_SFLOAT.
    private static final int FLOAT3 = 106;
    private static final int UBYTE4 = 44;
    private static final int FLOAT2 = 103;

    private static VertexBindingSpan span(AttribDesc... attribs) {
        return new VertexBindingSpan(9L, 0L, 24, 3, attribs);
    }

    @Test
    void ascendingLayoutAndNoLayoutShapesConstruct() {
        VertexBindingSpan layout = span(
                new AttribDesc(0, FLOAT3), new AttribDesc(1, UBYTE4), new AttribDesc(2, FLOAT2));
        assertEquals(3, layout.attribs().length);
        assertEquals(1, layout.attribs()[1].location());
        assertNull(new VertexBindingSpan(9L, 0L, 24, 3).attribs());
        assertEquals(0, span().attribs().length);
    }

    @Test
    void nullEntryIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> span(new AttribDesc(0, FLOAT3), null));
    }

    @Test
    void duplicateLocationIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> span(new AttribDesc(0, FLOAT3), new AttribDesc(0, FLOAT2)));
    }

    @Test
    void outOfOrderLocationsAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> span(new AttribDesc(2, FLOAT2), new AttribDesc(0, FLOAT3)));
    }

    @Test
    void negativeLocationIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> span(new AttribDesc(-1, FLOAT3)));
    }

    @Test
    void undefinedFormatIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> span(new AttribDesc(0, 0)));
    }
}
