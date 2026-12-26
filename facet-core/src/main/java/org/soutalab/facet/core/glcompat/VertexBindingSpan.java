package org.soutalab.facet.core.glcompat;

/**
 * A span of vertex data inside a HAL buffer: the buffer's handle, the byte offset the span starts
 * at, the vertex stride, and how many vertices the span holds. Spans are how the converter hands
 * the sink vertex data without copying it - the sink binds the buffer at the offset.
 *
 * <p>The span also carries the vertex layout the producer actually arranged in the buffer
 * ({@link #attribs()}): one entry per enabled attribute, in ascending location order, each with
 * the Vulkan format of the attribute's real GL type, so the sink builds its pipeline vertex
 * input from the data's layout rather than from the shader's declared attribute types. The two
 * disagree whenever a declared {@code vec4} is fed by a packed {@code ubyte4} colour or a
 * {@code float2} texcoord (the fixed-function formats do exactly that), and a program attribute
 * declared {@code vec4} but fed by {@code float3} data must still read as a {@code float3}
 * attribute whose fourth component the format itself fills with 1. A null layout means the
 * producer supplied none, and the sink falls back to the program's registered attributes.
 * The array is treated as immutable by both sides.
 */
public record VertexBindingSpan(long bufferHandle, long offsetBytes, int strideBytes, int vertexCount,
                                DirectGlVulkanSink.AttribDesc[] attribs) {

    public VertexBindingSpan(long bufferHandle, long offsetBytes, int strideBytes, int vertexCount) {
        this(bufferHandle, offsetBytes, strideBytes, vertexCount, null);
    }

    public VertexBindingSpan {
        if (bufferHandle == 0L) {
            throw new IllegalArgumentException("bufferHandle must name a buffer");
        }
        if (offsetBytes < 0L) {
            throw new IllegalArgumentException("offsetBytes must not be negative");
        }
        if (strideBytes <= 0) {
            throw new IllegalArgumentException("strideBytes must be positive");
        }
        if (vertexCount < 0) {
            throw new IllegalArgumentException("vertexCount must not be negative");
        }
        long byteLength = (long) strideBytes * vertexCount;
        if (offsetBytes > Long.MAX_VALUE - byteLength) {
            throw new IllegalArgumentException(
                    "vertex span end overflows: offsetBytes " + offsetBytes
                            + " + byteLength " + byteLength);
        }
        if (attribs != null) {
            int previousLocation = -1;
            for (DirectGlVulkanSink.AttribDesc attrib : attribs) {
                if (attrib == null) {
                    throw new IllegalArgumentException("attribs must not contain a null entry");
                }
                if (attrib.location() < 0) {
                    throw new IllegalArgumentException(
                            "attrib location must not be negative: " + attrib.location());
                }
                if (attrib.location() <= previousLocation) {
                    throw new IllegalArgumentException(
                            "attribs must be in strictly ascending location order, one entry per"
                                    + " location: " + attrib.location() + " after " + previousLocation);
                }
                if (attrib.vkFormat() <= 0) {
                    throw new IllegalArgumentException(
                            "attrib vkFormat must name a Vulkan format, not VK_FORMAT_UNDEFINED: "
                                    + attrib.vkFormat() + " at location " + attrib.location());
                }
                previousLocation = attrib.location();
            }
        }
    }

    /** The byte length of the span. */
    public long byteLength() {
        return (long) strideBytes * vertexCount;
    }
}
