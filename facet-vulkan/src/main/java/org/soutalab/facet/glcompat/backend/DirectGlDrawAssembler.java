package org.soutalab.facet.glcompat.backend;

import static org.soutalab.facet.glcompat.backend.DirectGlRefusalCensus.Reason.*;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.joml.Matrix4f;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.core.glcompat.ComputeProgramHandle;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlitRegion;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.ClearSpec;
import org.soutalab.facet.core.glcompat.DrawCommand;
import org.soutalab.facet.core.glcompat.IndexSpan;
import org.soutalab.facet.core.glcompat.PrimitiveTopology;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.glcompat.GLSMMatrices;
import org.soutalab.facet.vulkan.FramebufferBindings;
import static org.soutalab.facet.glcompat.backend.DirectGlRuntime.*;

/**
 * The draw domain of the direct-GL converter: vertex array records and generic attributes,
 * stream repacking, and the draw assembly that submits realized draws to the sink.
 * Extracted from DirectGlRuntime (split stage 5); it reads the other domains through the
 * shell.
 */
final class DirectGlDrawAssembler {

    private final DirectGlRuntime shell;

    private int nextVertexArray = 1;
    final Map<Integer, DirectGlRecords.VertexArray> vertexArrays = new HashMap<>();
    int boundVertexArray;
    final float[][] genericAttribs = new float[16][4];
    // The most recent streamed upload's sink buffer, retired by the next streamed upload
    // (see freshStreamBuffer); 0 before the first, and forgotten when the sink is
    // replaced (see forgetStreamBuffers).
    private long streamVertexSinkId;
    private long streamIndexSinkId;
    int droppedDraws;
    // The armed GlProbeDrawUvLog line for the draw being assembled, built beside the
    // span and consumed by submit() so the line only prints for a draw that submits.
    private String pendingDrawUvLine;
    // The attribute the most recent repack() failed on, for the drop census context;
    // -1 when that failure was not an attribute bounds failure.
    private int lastRepackAttribIndex = -1;
    private int lastRepackAttribBuffer = -1;
    // The extent that attribute's bounds check failed on (glprobe residual diagnosis,
    // seat B): the three overflow shapes - a raw-address offset, an oversized stride, a
    // tiny shadow - are only separable with these numbers in the drop context.
    private long lastRepackOffset = -1L;
    private int lastRepackStride = -1;
    private int lastRepackShadowCapacity = -1;
    private int lastRepackRangeStart = -1;
    private int lastRepackRangeCount = -1;

    /** Every assembler drop counts in the total and in the reason census together. */
    private void noteDrop(DirectGlDropCensus.Reason reason) {
        noteDrop(reason, -1, -1);
    }

    /**
     * A drop with the attribute that failed it: the census ring keeps the context - the
     * bound vertex array, the store's current program, the first failing attribute - so
     * a leg can attribute the drop to the scene state behind it, not just count it.
     * {@code attribIndex} / {@code attribBuffer} are -1 when the drop is not an
     * attribute failure.
     */
    private void noteDrop(DirectGlDropCensus.Reason reason, int attribIndex, int attribBuffer) {
        this.droppedDraws++;
        DirectGlDropCensus.note(reason, this.boundVertexArray,
                this.shell.programStore.currentProgram, attribIndex, attribBuffer);
    }

    /** A drop carrying the repack extent the bounds check failed on beside the attribute. */
    private void noteDrop(DirectGlDropCensus.Reason reason, int attribIndex, int attribBuffer,
                          long repackOffset, int repackStride, int repackShadowCapacity,
                          int repackRangeStart, int repackRangeCount) {
        this.droppedDraws++;
        DirectGlDropCensus.note(reason, this.boundVertexArray,
                this.shell.programStore.currentProgram, attribIndex, attribBuffer,
                repackOffset, repackStride, repackShadowCapacity,
                repackRangeStart, repackRangeCount);
    }

    /**
     * Counts a draw the executor's own entry refused outright - an entry this backend
     * does not serve at all (instanced arrays draws, indirect-count draws). The refusal
     * lands in the same total and reason census as every assembler drop, with this
     * assembler's context, instead of escaping to the mod caller as an
     * {@code UnsupportedOperationException}: a refused draw is a missing batch, and the
     * census is where missing batches are read (R-165).
     */
    void noteRefusedDraw(DirectGlDropCensus.Reason reason) {
        noteDrop(reason);
    }

    DirectGlDrawAssembler(DirectGlRuntime shell) {
        this.shell = shell;
    }

    // -- vertex arrays --------------------------------------------------------------------------------

    public int genVertexArrays() {
        int id = this.nextVertexArray++;
        this.vertexArrays.put(id, new DirectGlRecords.VertexArray());
        return id;
    }

    public void deleteVertexArrays(int array) {
        this.vertexArrays.remove(array);
        if (this.boundVertexArray == array) {
            this.boundVertexArray = 0;
        }
    }

    public boolean isVertexArray(int array) {
        return this.vertexArrays.containsKey(array);
    }

    public void bindVertexArray(int array) {
        this.boundVertexArray = array;
        if (array != 0 && !this.vertexArrays.containsKey(array)) {
            this.vertexArrays.put(array, new DirectGlRecords.VertexArray());
        }
        // The element binding is VAO state, and the array record is its single
        // ledger: the incoming array's own recorded binding becomes the live one.
        // The store's target map mirrors the CURRENT array's binding (bindBuffer
        // maintains it, target-based buffer operations read it), so the array's
        // binding is exported into it here - never imported the other way. The old
        // import overwrote the incoming array's element buffer with whatever a
        // previous array had left bound at the target, while the array's
        // attributes (written straight into the record) stayed its own: an indexed
        // draw then assembled its IndexSpan from the wrong element buffer and
        // rasterised degenerate triangles without a single refusal (glprobe S1 -
        // the display list's uint32 EBO read as uint16 under the probe's VAO).
        DirectGlRecords.VertexArray vao = currentVertexArray();
        if (vao.elementBuffer == 0) {
            this.shell.resourceStore.boundBuffers.remove(GL_ELEMENT_ARRAY_BUFFER);
        } else {
            this.shell.resourceStore.boundBuffers.put(GL_ELEMENT_ARRAY_BUFFER, vao.elementBuffer);
        }
    }

    DirectGlRecords.VertexArray currentVertexArray() {
        return this.vertexArrays.computeIfAbsent(this.boundVertexArray,
                key -> new DirectGlRecords.VertexArray());
    }

    private DirectGlRecords.Attrib attrib(int index) {
        DirectGlRecords.VertexArray vao = currentVertexArray();
        // Every attribute mutator funnels through here before writing fields, so the
        // bump invalidates the resolved-layout cache ahead of the mutation it precedes.
        vao.attribsVersion++;
        return vao.attribs.computeIfAbsent(index, key -> new DirectGlRecords.Attrib());
    }

    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride,
                                    long pointer) {
        DirectGlRecords.Attrib attrib = attrib(index);
        attrib.size = size;
        attrib.type = type;
        attrib.normalized = normalized;
        attrib.stride = stride;
        attrib.offset = pointer;
        attrib.integer = false;
        Integer buffer = this.shell.resourceStore.boundBuffers.get(GL_ARRAY_BUFFER);
        attrib.buffer = buffer == null ? 0 : buffer;
    }

    public void vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {
        vertexAttribPointer(index, size, type, false, stride, pointer);
        attrib(index).integer = true;
    }

    public void enableVertexAttribArray(int index) {
        attrib(index).enabled = true;
    }

    public void disableVertexAttribArray(int index) {
        attrib(index).enabled = false;
    }

    public void vertexAttribDivisor(int index, int divisor) {
        attrib(index).divisor = divisor;
    }

    public void vertexAttribFormat(int attribindex, int size, int type, boolean normalized,
                                   int relativeoffset) {
        DirectGlRecords.Attrib attrib = attrib(attribindex);
        attrib.size = size;
        attrib.type = type;
        attrib.normalized = normalized;
        attrib.offset = relativeoffset;
        attrib.integer = false;
    }

    public void vertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) {
        vertexAttribFormat(attribindex, size, type, false, relativeoffset);
        attrib(attribindex).integer = true;
    }

    public void vertexAttribBinding(int attribindex, int bindingindex) {
        attrib(attribindex).bindingIndex = bindingindex;
    }

    public void bindVertexBuffer(int bindingindex, int buffer, long offset, int stride) {
        DirectGlRecords.VertexArray vao = currentVertexArray();
        vao.attribsVersion++;
        DirectGlRecords.Binding binding = vao.bindings
                .computeIfAbsent(bindingindex, key -> new DirectGlRecords.Binding());
        binding.buffer = buffer;
        binding.offset = offset;
        binding.stride = stride;
    }

    public void getVertexAttribi(int index, int pname, IntBuffer params) {
        DirectGlRecords.Attrib attrib = currentVertexArray().attribs.get(index);
        int value = 0;
        if (attrib != null) {
            value = switch (pname) {
                case GL_VERTEX_ATTRIB_ARRAY_ENABLED -> attrib.enabled ? 1 : 0;
                case GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING -> attrib.buffer;
                case GL_VERTEX_ATTRIB_ARRAY_SIZE -> attrib.size;
                case GL_VERTEX_ATTRIB_ARRAY_STRIDE -> attrib.stride;
                case GL_VERTEX_ATTRIB_ARRAY_TYPE -> attrib.type;
                case GL_VERTEX_ATTRIB_ARRAY_NORMALIZED -> attrib.normalized ? 1 : 0;
                case GL_VERTEX_ATTRIB_ARRAY_DIVISOR -> attrib.divisor;
                default -> 0;
            };
        }
        if (params.hasRemaining()) {
            params.put(params.position(), value);
        }
    }

    public void vertexAttrib2f(int index, float v0, float v1) {
        this.genericAttribs[index][0] = v0;
        this.genericAttribs[index][1] = v1;
    }

    public void vertexAttrib3f(int index, float v0, float v1, float v2) {
        this.genericAttribs[index][0] = v0;
        this.genericAttribs[index][1] = v1;
        this.genericAttribs[index][2] = v2;
    }

    public void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        this.genericAttribs[index][0] = v0;
        this.genericAttribs[index][1] = v1;
        this.genericAttribs[index][2] = v2;
        this.genericAttribs[index][3] = v3;
    }

    public void primitiveRestartIndex(int index) {
    }

    // -- draw assembly -----------------------------------------------------------------------------------

    private static ByteBuffer bufferOf(ShortBuffer buffer) {
        return DirectGlResourceStore.bufferOf(buffer);
    }

    private static ByteBuffer bufferOf(IntBuffer buffer) {
        return DirectGlResourceStore.bufferOf(buffer);
    }

    private static int typeSize(int glType) {
        return switch (glType) {
            case 0x1400, 0x1401 -> 1; // BYTE, UNSIGNED_BYTE
            case 0x1402, 0x1403 -> 2; // SHORT, UNSIGNED_SHORT
            case 0x1404, 0x1405, 0x1406 -> 4; // INT, UNSIGNED_INT, FLOAT
            case 0x140A -> 8; // DOUBLE
            default -> 4;
        };
    }

    /**
     * The one GL-type to Vulkan-format table for vertex attributes (glprobe seat 1): the
     * pipeline's vertex input is described by the data's real formats, never by the shader's
     * declared GLSL types - a declared {@code vec4} fed by a packed {@code ubyte4} colour or
     * a {@code float2} texcoord otherwise reads across attribute boundaries. Sizes are
     * component counts, clamped to the four a vertex attribute can carry; a type the table
     * does not know falls back to a full float4, the declared-type mapping's old default.
     * Integer-pointer attributes and non-normalized integral data take the integer formats;
     * normalized integral data takes the UNORM/SNORM formats.
     */
    private static int vkFormatForAttrib(int size, int type, boolean normalized, boolean integer) {
        return vkFormatForComponents(Math.max(1, Math.min(4, size)), type, normalized, integer);
    }

    /**
     * The same table keyed by an explicit component count: the repack arrangement
     * widens an attribute's format to fill its padded slot (see {@link #slotBytes}),
     * so the format's byte size - the sink's one offset derivation - equals the slot
     * the writer packed. Extra components are filled by the format itself and never
     * read past the shader's declared input.
     */
    private static int vkFormatForComponents(int n, int type, boolean normalized, boolean integer) {
        return switch (type) {
            case 0x1406 -> pick(n, VK10.VK_FORMAT_R32_SFLOAT, VK10.VK_FORMAT_R32G32_SFLOAT,
                    VK10.VK_FORMAT_R32G32B32_SFLOAT, VK10.VK_FORMAT_R32G32B32A32_SFLOAT); // FLOAT
            case 0x140A -> pick(n, VK10.VK_FORMAT_R64_SFLOAT, VK10.VK_FORMAT_R64G64_SFLOAT,
                    VK10.VK_FORMAT_R64G64B64_SFLOAT, VK10.VK_FORMAT_R64G64B64A64_SFLOAT); // DOUBLE
            case 0x1401 -> integer || !normalized // UNSIGNED_BYTE
                    ? pick(n, VK10.VK_FORMAT_R8_UINT, VK10.VK_FORMAT_R8G8_UINT,
                            VK10.VK_FORMAT_R8G8B8_UINT, VK10.VK_FORMAT_R8G8B8A8_UINT)
                    : pick(n, VK10.VK_FORMAT_R8_UNORM, VK10.VK_FORMAT_R8G8_UNORM,
                            VK10.VK_FORMAT_R8G8B8_UNORM, VK10.VK_FORMAT_R8G8B8A8_UNORM);
            case 0x1400 -> integer || !normalized // BYTE
                    ? pick(n, VK10.VK_FORMAT_R8_SINT, VK10.VK_FORMAT_R8G8_SINT,
                            VK10.VK_FORMAT_R8G8B8_SINT, VK10.VK_FORMAT_R8G8B8A8_SINT)
                    : pick(n, VK10.VK_FORMAT_R8_SNORM, VK10.VK_FORMAT_R8G8_SNORM,
                            VK10.VK_FORMAT_R8G8B8_SNORM, VK10.VK_FORMAT_R8G8B8A8_SNORM);
            case 0x1403 -> integer || !normalized // UNSIGNED_SHORT
                    ? pick(n, VK10.VK_FORMAT_R16_UINT, VK10.VK_FORMAT_R16G16_UINT,
                            VK10.VK_FORMAT_R16G16B16_UINT, VK10.VK_FORMAT_R16G16B16A16_UINT)
                    : pick(n, VK10.VK_FORMAT_R16_UNORM, VK10.VK_FORMAT_R16G16_UNORM,
                            VK10.VK_FORMAT_R16G16B16_UNORM, VK10.VK_FORMAT_R16G16B16A16_UNORM);
            case 0x1402 -> integer || !normalized // SHORT
                    ? pick(n, VK10.VK_FORMAT_R16_SINT, VK10.VK_FORMAT_R16G16_SINT,
                            VK10.VK_FORMAT_R16G16B16_SINT, VK10.VK_FORMAT_R16G16B16A16_SINT)
                    : pick(n, VK10.VK_FORMAT_R16_SNORM, VK10.VK_FORMAT_R16G16_SNORM,
                            VK10.VK_FORMAT_R16G16B16_SNORM, VK10.VK_FORMAT_R16G16B16A16_SNORM);
            case 0x1405 -> pick(n, VK10.VK_FORMAT_R32_UINT, VK10.VK_FORMAT_R32G32_UINT,
                    VK10.VK_FORMAT_R32G32B32_UINT, VK10.VK_FORMAT_R32G32B32A32_UINT); // UNSIGNED_INT
            case 0x1404 -> pick(n, VK10.VK_FORMAT_R32_SINT, VK10.VK_FORMAT_R32G32_SINT,
                    VK10.VK_FORMAT_R32G32B32_SINT, VK10.VK_FORMAT_R32G32B32A32_SINT); // INT
            default -> VK10.VK_FORMAT_R32G32B32A32_SFLOAT;
        };
    }

    private static int pick(int components, int one, int two, int three, int four) {
        return components == 1 ? one : components == 2 ? two : components == 3 ? three : four;
    }

    /**
     * The vertex layout the draw's data actually has, in the sink's vocabulary: one entry per
     * resolved attribute, in the same ascending-location order the canonical and repack
     * arrangements pack the attributes in, so cumulative real byte sizes are the offsets.
     */
    private static DirectGlVulkanSink.AttribDesc[] layoutOf(java.util.List<ResolvedAttrib> attribs) {
        DirectGlVulkanSink.AttribDesc[] layout = new DirectGlVulkanSink.AttribDesc[attribs.size()];
        for (int i = 0; i < attribs.size(); i++) {
            ResolvedAttrib attrib = attribs.get(i);
            layout[i] = new DirectGlVulkanSink.AttribDesc(attrib.index(),
                    vkFormatForAttrib(attrib.size(), attrib.type(), attrib.normalized(), attrib.integer()));
        }
        return layout;
    }

    /**
     * The byte alignment every repack slot and the packed stride are rounded to. A
     * Vulkan vertex attribute's address (binding offset + stride × vertex + attribute
     * offset) must be a multiple of its format's scalar size; with every slot and the
     * stride a multiple of four, that holds for every scalar up to a float - the whole
     * fixed-function family (a 3-byte normal packed tight makes the stride 27, and
     * every float attribute after the first vertex reads at an odd multiple of 27:
     * VUID-10390, device-loss grade on RADV).
     */
    private static final int REPACK_ALIGNMENT = 4;

    /**
     * One attribute's slot in the repack arrangement: its real byte size padded to
     * {@link #REPACK_ALIGNMENT}. The writer packs slots, and the pipeline side derives
     * its offsets from the formats {@link #paddedLayoutOf} hands over - the same slot
     * sizes from one constant, so the two derivations cannot drift apart.
     */
    private static int slotBytes(ResolvedAttrib attrib) {
        int bytes = attrib.byteSize();
        return (bytes + REPACK_ALIGNMENT - 1) / REPACK_ALIGNMENT * REPACK_ALIGNMENT;
    }

    /**
     * The repack arrangement's layout: each attribute's format widened to fill its
     * padded slot, so the format's byte size (the sink's offset derivation) is the
     * slot the writer packed. The canonical arrangement keeps the tight
     * {@link #layoutOf} - it describes the guest's own bytes, which are not padded.
     */
    private static DirectGlVulkanSink.AttribDesc[] paddedLayoutOf(java.util.List<ResolvedAttrib> attribs) {
        DirectGlVulkanSink.AttribDesc[] layout = new DirectGlVulkanSink.AttribDesc[attribs.size()];
        for (int i = 0; i < attribs.size(); i++) {
            ResolvedAttrib attrib = attribs.get(i);
            layout[i] = new DirectGlVulkanSink.AttribDesc(attrib.index(),
                    vkFormatForComponents(slotBytes(attrib) / typeSize(attrib.type()),
                            attrib.type(), attrib.normalized(), attrib.integer()));
        }
        return layout;
    }

    private static PrimitiveTopology topologyOf(int mode) {
        return switch (mode) {
            case GL_POINTS -> PrimitiveTopology.POINTS;
            case GL_LINES -> PrimitiveTopology.LINES;
            case GL_LINE_STRIP, GL_LINE_LOOP -> PrimitiveTopology.LINE_STRIP;
            case GL_TRIANGLE_STRIP -> PrimitiveTopology.TRIANGLE_STRIP;
            case GL_TRIANGLE_FAN -> PrimitiveTopology.TRIANGLE_FAN;
            default -> PrimitiveTopology.TRIANGLES;
        };
    }

    /** One enabled per-vertex attribute, resolved against its binding. */
    private record ResolvedAttrib(int index, int buffer, int size, int type, boolean normalized,
                                  boolean integer, int stride, long offset) {
        int byteSize() {
            return size * typeSize(type);
        }

        int effectiveStride() {
            return stride == 0 ? byteSize() : stride;
        }
    }

    // The resolved-attribute cache: a draw's resolution depends only on the bound
    // array's attributes and bindings, which change solely through attrib(int) and
    // bindVertexBuffer (both bump the array's attribsVersion). Mods typically set a
    // VAO up once and draw it many times, so the rebuild - list, sort, records - is
    // paid once per state change instead of once per draw. Callers never mutate the
    // returned list.
    private DirectGlRecords.VertexArray cachedAttribsVao;
    private long cachedAttribsVersion = -1L;
    private java.util.List<ResolvedAttrib> cachedAttribs;
    private DirectGlVulkanSink.AttribDesc[] cachedLayout;

    private java.util.List<ResolvedAttrib> resolvedAttribs() {
        DirectGlRecords.VertexArray vao = currentVertexArray();
        if (vao == this.cachedAttribsVao && vao.attribsVersion == this.cachedAttribsVersion
                && this.cachedAttribs != null) {
            return this.cachedAttribs;
        }
        java.util.List<ResolvedAttrib> out = new java.util.ArrayList<>();
        java.util.List<Integer> indices = new java.util.ArrayList<>(vao.attribs.keySet());
        java.util.Collections.sort(indices);
        for (int index : indices) {
            DirectGlRecords.Attrib attrib = vao.attribs.get(index);
            if (!attrib.enabled || attrib.divisor > 0) {
                continue; // instanced attributes are a recorded limitation (class doc)
            }
            int buffer = attrib.buffer;
            long offset = attrib.offset;
            int stride = attrib.stride;
            if (attrib.bindingIndex >= 0) {
                DirectGlRecords.Binding binding = vao.bindings.get(attrib.bindingIndex);
                if (binding != null) {
                    buffer = binding.buffer;
                    offset += binding.offset;
                    if (binding.stride != 0) {
                        stride = binding.stride;
                    }
                }
            }
            out.add(new ResolvedAttrib(index, buffer, attrib.size, attrib.type, attrib.normalized,
                    attrib.integer, stride, offset));
        }
        this.cachedAttribsVao = vao;
        this.cachedAttribsVersion = vao.attribsVersion;
        this.cachedAttribs = out;
        this.cachedLayout = null;
        return out;
    }

    /** {@link #layoutOf} through the resolved-attribute cache: the layout is a pure function of the resolved list. */
    private DirectGlVulkanSink.AttribDesc[] layoutFor(java.util.List<ResolvedAttrib> attribs) {
        if (attribs == this.cachedAttribs && this.cachedLayout != null) {
            return this.cachedLayout;
        }
        DirectGlVulkanSink.AttribDesc[] layout = layoutOf(attribs);
        if (attribs == this.cachedAttribs) {
            this.cachedLayout = layout;
        }
        return layout;
    }

    public void drawArrays(int mode, int first, int count) {
        assembleDraw(mode, first, count, false, 0, 0L, null, 1, 0, 0);
    }

    public void drawArraysInstanced(int mode, int first, int count, int primcount) {
        assembleDraw(mode, first, count, false, 0, 0L, null, primcount, 0, 0);
    }

    public void drawElements(int mode, int count, int type, long indices) {
        assembleDraw(mode, 0, count, true, type, indices, null, 1, 0, 0);
    }

    public void drawElements(int mode, int count, int type, ByteBuffer indices) {
        assembleDraw(mode, 0, count, true, type, 0L, indices, 1, 0, 0);
    }

    public void drawElements(int mode, ByteBuffer indices) {
        int type = GL_UNSIGNED_INT;
        int count = indices == null ? 0 : indices.remaining() / 4;
        assembleDraw(mode, 0, count, true, type, 0L, indices, 1, 0, 0);
    }

    public void drawElements(int mode, ShortBuffer indices) {
        ByteBuffer bytes = bufferOf(indices);
        int count = indices == null ? 0 : indices.remaining();
        assembleDraw(mode, 0, count, true, GL_UNSIGNED_SHORT, 0L, bytes, 1, 0, 0);
    }

    public void drawElements(int mode, IntBuffer indices) {
        ByteBuffer bytes = bufferOf(indices);
        int count = indices == null ? 0 : indices.remaining();
        assembleDraw(mode, 0, count, true, GL_UNSIGNED_INT, 0L, bytes, 1, 0, 0);
    }

    public void drawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        assembleDraw(mode, 0, count, true, type, indices, null, primcount, 0, 0);
    }

    public void drawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        assembleDraw(mode, 0, count, true, type, indices, null, 1, baseVertex, 0);
    }

    public void drawRangeElements(int mode, int start, int end, int count, int type, long indices) {
        assembleDraw(mode, 0, count, true, type, indices, null, 1, 0, 0);
    }

    public void drawRangeElementsBaseVertex(int mode, int start, int end, int count, int type,
                                            long indices, int baseVertex) {
        assembleDraw(mode, 0, count, true, type, indices, null, 1, baseVertex, 0);
    }

    public void multiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        if (firsts == null || counts == null) {
            return;
        }
        IntBuffer f = firsts.duplicate();
        IntBuffer c = counts.duplicate();
        while (f.hasRemaining() && c.hasRemaining()) {
            drawArrays(mode, f.get(), c.get());
        }
    }

    public void multiDrawArrays(int mode, int[] firsts, int[] counts) {
        int n = Math.min(firsts.length, counts.length);
        for (int i = 0; i < n; i++) {
            drawArrays(mode, firsts[i], counts[i]);
        }
    }

    public void multiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices,
                                            int drawcount, long pBaseVertex) {
        // The arrays live at native addresses (LWJGL callers); read them through FFM.
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment counts = MemorySegment.ofAddress(pCount)
                    .reinterpret((long) drawcount * 4, arena, null);
            MemorySegment indices = MemorySegment.ofAddress(pIndices)
                    .reinterpret((long) drawcount * 8, arena, null);
            MemorySegment bases = MemorySegment.ofAddress(pBaseVertex)
                    .reinterpret((long) drawcount * 4, arena, null);
            for (int i = 0; i < drawcount; i++) {
                int count = counts.get(java.lang.foreign.ValueLayout.JAVA_INT, (long) i * 4);
                long indexPtr = indices.get(java.lang.foreign.ValueLayout.JAVA_LONG, (long) i * 8);
                int base = bases.get(java.lang.foreign.ValueLayout.JAVA_INT, (long) i * 4);
                assembleDraw(mode, 0, count, true, type, indexPtr, null, 1, base, 0);
            }
        } catch (RuntimeException failure) {
            noteDrop(DirectGlDropCensus.Reason.MULTIDRAW_UNREADABLE);
        }
    }

    public void multiDrawArraysIndirect(int mode, long indirect, int drawcount, int stride) {
        Integer bufferId = this.shell.resourceStore.boundBuffers.get(0x8F3F); // GL_DRAW_INDIRECT_BUFFER
        DirectGlRecords.Buffer buffer = bufferId == null ? null : this.shell.resourceStore.buffers.get(bufferId);
        if (buffer == null || buffer.shadow == null) {
            noteDrop(DirectGlDropCensus.Reason.INDIRECT_BUFFER_UNREADY);
            return;
        }
        int step = stride == 0 ? 16 : stride;
        for (int i = 0; i < drawcount; i++) {
            long at = indirect + (long) i * step;
            if (at + 16 > buffer.shadow.capacity()) {
                break;
            }
            int count = buffer.shadow.getInt((int) at);
            int instances = buffer.shadow.getInt((int) at + 4);
            int first = buffer.shadow.getInt((int) at + 8);
            int firstInstance = buffer.shadow.getInt((int) at + 12);
            assembleDraw(mode, first, count, false, 0, 0L, null, instances, 0, firstInstance);
        }
    }

    public void multiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        Integer bufferId = this.shell.resourceStore.boundBuffers.get(0x8F3F);
        DirectGlRecords.Buffer buffer = bufferId == null ? null : this.shell.resourceStore.buffers.get(bufferId);
        if (buffer == null || buffer.shadow == null) {
            noteDrop(DirectGlDropCensus.Reason.INDIRECT_BUFFER_UNREADY);
            return;
        }
        int step = stride == 0 ? 20 : stride;
        for (int i = 0; i < drawcount; i++) {
            long at = indirect + (long) i * step;
            if (at + 20 > buffer.shadow.capacity()) {
                break;
            }
            int count = buffer.shadow.getInt((int) at);
            int instances = buffer.shadow.getInt((int) at + 4);
            int firstIndex = buffer.shadow.getInt((int) at + 8);
            int baseVertex = buffer.shadow.getInt((int) at + 12);
            int firstInstance = buffer.shadow.getInt((int) at + 16);
            assembleDraw(mode, 0, count, true, type,
                    (long) firstIndex * typeSize(type), null, instances, baseVertex, firstInstance);
        }
    }

    public void dispatchCompute(int numGroupsX, int numGroupsY, int numGroupsZ) {
        DirectGlRecords.Program program = this.shell.programStore.programs.get(this.shell.programStore.currentProgram);
        if (program == null || !program.linked || program.sinkHandle == 0L || this.shell.sink() == null) {
            return;
        }
        this.shell.programStore.flushUniforms(program);
        this.shell.sink().dispatchCompute(new ComputeProgramHandle(program.sinkHandle),
                numGroupsX, numGroupsY, numGroupsZ);
    }

    public void dispatchComputeIndirect(long offset) {
        Integer bufferId = this.shell.resourceStore.boundBuffers.get(0x8F3F);
        DirectGlRecords.Buffer buffer = bufferId == null ? null : this.shell.resourceStore.buffers.get(bufferId);
        if (buffer == null || buffer.shadow == null || offset + 12 > buffer.shadow.capacity()) {
            return;
        }
        dispatchCompute(buffer.shadow.getInt((int) offset), buffer.shadow.getInt((int) offset + 4),
                buffer.shadow.getInt((int) offset + 8));
    }

    /**
     * The one draw path every draw variant funnels into: resolve the program, the canonical
     * vertex span (direct or re-packed), the index span, the render target, and submit.
     */
    private void assembleDraw(int mode, int first, int count, boolean indexed, int indexType,
                              long indexOffset, ByteBuffer clientIndices, int instanceCount,
                              int baseVertex, int firstInstance) {
        this.pendingDrawUvLine = null;
        DirectGlRecords.Program program = this.shell.programStore.programs.get(this.shell.programStore.currentProgram);
        // The head gate, one check per drop reason: this is the seat a draw reaches when
        // program resolution upstream named a program that cannot draw (a foreign or zero
        // current program after a game-side glUseProgram, an FFP program the sink never
        // compiled), and until the census these drops were a bare total no readout showed.
        if (program == null) {
            noteDrop(DirectGlDropCensus.Reason.NO_PROGRAM);
            return;
        }
        if (!program.linked) {
            noteDrop(DirectGlDropCensus.Reason.PROGRAM_NOT_LINKED);
            return;
        }
        if (program.failed) {
            noteDrop(DirectGlDropCensus.Reason.PROGRAM_FAILED);
            return;
        }
        if (program.sinkHandle == 0L) {
            noteDrop(DirectGlDropCensus.Reason.PROGRAM_NO_SINK_HANDLE);
            return;
        }
        if (this.shell.sink() == null) {
            noteDrop(DirectGlDropCensus.Reason.NO_SINK);
            return;
        }
        if (count <= 0) {
            noteDrop(DirectGlDropCensus.Reason.NONPOSITIVE_COUNT);
            return;
        }
        java.util.List<ResolvedAttrib> attribs = resolvedAttribs();
        if (attribs.isEmpty()) {
            noteDrop(DirectGlDropCensus.Reason.NO_ATTRIBS);
            return;
        }
        if (GlProbeDiscriminatorLog.firstPlayback(this.boundVertexArray)) {
            // The glprobe seat-A discriminator's playback observation, read before the
            // readiness gate below syncs anything: this array's attribute -> buffer
            // map with each buffer's record / shadow state as the gate is about to
            // find it. Paired with the compile line, it splits "the compile-time data
            // never reached the store" from "the playback array names another id".
            StringBuilder playback = new StringBuilder("vao=").append(this.boundVertexArray);
            for (ResolvedAttrib attrib : attribs) {
                DirectGlRecords.Buffer rec = this.shell.resourceStore.buffers.get(attrib.buffer());
                playback.append(" attrib=").append(attrib.index())
                        .append(" buf=").append(attrib.buffer())
                        .append(" record=").append(rec != null ? "present" : "absent")
                        .append(" shadowCap=")
                        .append(rec == null || rec.shadow == null ? -1 : rec.shadow.capacity());
            }
            GlProbeDiscriminatorLog.playbackLine(playback.toString());
        }
        for (ResolvedAttrib attrib : attribs) {
            // Readiness goes through the store's lazy sync: a buffer whose data arrived
            // while no sink was connected holds a shadow but no sink buffer, and the gate
            // is where that sync is owed (glprobe (b) seat A). A failure is noted with
            // the failing attribute as its census context, read after the sync attempt
            // so the ring records the post-sync state.
            if (attrib.buffer() == 0 || !this.shell.resourceStore.ensureBufferInSink(attrib.buffer())) {
                noteDrop(DirectGlDropCensus.Reason.ATTRIB_BUFFER_UNREADY, attrib.index(), attrib.buffer());
                return;
            }
        }
        this.shell.programStore.flushUniforms(program);
        this.shell.stateTracker.pushExtendedState();

        int canonicalStride = 0;
        for (ResolvedAttrib attrib : attribs) {
            canonicalStride += attrib.byteSize();
        }
        // The layout both arrangements below produce, handed to the sink with the span so
        // the pipeline's vertex input describes the data, not the shader's declarations.
        DirectGlVulkanSink.AttribDesc[] layout = layoutFor(attribs);

        // The vertex range the draw touches.
        int rangeStart;
        int rangeCount;
        int[] indexValues = null;
        int indexCount = 0;
        if (indexed) {
            indexCount = readIndices(indexType, indexOffset, clientIndices, count);
            if (indexCount < 0) {
                noteDrop(DirectGlDropCensus.Reason.INDICES_UNREADABLE);
                return;
            }
            indexValues = this.indexScratch;
            int min = this.indexScratchMin, max = this.indexScratchMax;
            rangeStart = min == Integer.MAX_VALUE ? 0 : min;
            rangeCount = max == Integer.MIN_VALUE ? 0 : max - min + 1;
        } else {
            rangeStart = first;
            rangeCount = count;
        }
        if (rangeCount <= 0) {
            noteDrop(DirectGlDropCensus.Reason.EMPTY_RANGE);
            return;
        }

        boolean canonical = isCanonical(attribs, canonicalStride);
        VertexBindingSpan span;
        int drawFirstVertex;
        int drawVertexOffset;
        if (canonical) {
            ResolvedAttrib firstAttrib = attribs.get(0);
            DirectGlRecords.Buffer buffer = this.shell.resourceStore.buffers.get(firstAttrib.buffer());
            long base = firstAttrib.offset();
            int capacity = (int) ((buffer.shadow.capacity() - base) / canonicalStride);
            span = new VertexBindingSpan(buffer.sinkId, base, canonicalStride, Math.max(0, capacity),
                    layout);
            drawFirstVertex = indexed ? 0 : first;
            drawVertexOffset = baseVertex;
        } else {
            span = repack(attribs, rangeStart, rangeCount);
            if (span == null) {
                noteDrop(DirectGlDropCensus.Reason.REPACK_FAILED,
                        this.lastRepackAttribIndex, this.lastRepackAttribBuffer,
                        this.lastRepackOffset, this.lastRepackStride,
                        this.lastRepackShadowCapacity, this.lastRepackRangeStart,
                        this.lastRepackRangeCount);
                return;
            }
            drawFirstVertex = 0;
            drawVertexOffset = baseVertex - rangeStart;
        }
        if (GlProbeDrawUvLog.enabled()) {
            this.pendingDrawUvLine = describeDrawUv(attribs, rangeStart, rangeCount);
        }

        IndexSpan indexSpan = null;
        DrawCommand command;
        if (indexed) {
            if (mode == GL_QUADS) {
                indexSpan = quadIndices(indexValues, indexCount, canonical ? 0 : rangeStart);
                if (indexSpan == null) {
                    noteDrop(DirectGlDropCensus.Reason.QUAD_INDICES_FAILED);
                    return;
                }
                command = DrawCommand.drawIndexedInstanced(indexSpan.indexCount(), 0, 0,
                        instanceCount, firstInstance);
                submit(program, PrimitiveTopology.TRIANGLES, span, indexSpan, command);
                return;
            }
            if (!canonical || clientIndices != null) {
                // On the repack path the indices are rebased (range start folded in); on the
                // canonical path client indices upload as they are. Either way they ride the
                // streaming index buffer.
                indexSpan = streamIndices(indexValues, indexCount, canonical ? 0 : rangeStart, indexType);
            } else {
                // No record pre-check here: ensureBufferInSink itself materialises the
                // record for a mirror-only buffer (glprobe seat A), so a null record is
                // not yet a verdict - the ensure call is the verdict.
                if (!this.shell.resourceStore.ensureBufferInSink(currentVertexArray().elementBuffer)) {
                    noteDrop(DirectGlDropCensus.Reason.ELEMENT_BUFFER_UNREADY);
                    return;
                }
                DirectGlRecords.Buffer element = this.shell.resourceStore.buffers.get(currentVertexArray().elementBuffer);
                indexSpan = new IndexSpan(element.sinkId, indexOffset, count,
                        indexType == GL_UNSIGNED_INT ? IndexSpan.IndexType.UINT32
                                : IndexSpan.IndexType.UINT16);
            }
            if (indexSpan == null) {
                noteDrop(DirectGlDropCensus.Reason.INDEX_SPAN_FAILED);
                return;
            }
            command = DrawCommand.drawIndexedInstanced(count, 0, drawVertexOffset,
                    instanceCount, firstInstance);
        } else if (mode == GL_QUADS) {
            int[] sequential = new int[count];
            for (int i = 0; i < count; i++) {
                sequential[i] = rangeStart + i;
            }
            indexSpan = quadIndices(sequential, sequential.length, canonical ? 0 : rangeStart);
            if (indexSpan == null) {
                noteDrop(DirectGlDropCensus.Reason.QUAD_INDICES_FAILED);
                return;
            }
            command = DrawCommand.drawIndexedInstanced(indexSpan.indexCount(), 0, 0,
                    instanceCount, firstInstance);
            submit(program, PrimitiveTopology.TRIANGLES, span, indexSpan, command);
            return;
        } else {
            command = DrawCommand.drawInstanced(count, drawFirstVertex, instanceCount, firstInstance);
        }
        submit(program, topologyOf(mode), span, indexSpan, command);
    }

    private void submit(DirectGlRecords.Program program, PrimitiveTopology topology,
                        VertexBindingSpan span, IndexSpan indexSpan, DrawCommand command) {
        int fboId = this.shell.framebufferController.boundFramebufferId(GL_DRAW_FRAMEBUFFER);
        int renderTargetId = 0;
        if (fboId != 0) {
            DirectGlRecords.Framebuffer fbo = this.shell.framebufferController.framebuffers.get(fboId);
            if (fbo != null) {
                for (int unit : program.samplerUnits) {
                    Integer texture = this.shell.resourceStore.boundTextures.get(DirectGlStateTracker.textureKey(unit, GL_TEXTURE_2D));
                    if (texture != null && texture != 0 && fbo.textureAttachments.containsValue(texture)) {
                        noteDrop(DirectGlDropCensus.Reason.FRAMEBUFFER_FEEDBACK);
                        DirectGlRefusalCensus.note(FEEDBACK, "draw samples its framebuffer attachment");
                        return;
                    }
                }
            }
            if (this.shell.framebufferController.boundDrawIsGameMainTarget(fboId)) {
                // The bound framebuffer is the game's main render target: submit against the
                // sink's main target (id 0) instead of realizing it as a side target. Game-created
                // framebuffers have no record at this seat (their names come from the capture
                // window and their attachments are never forwarded here), so realization refused
                // every world-phase draw under the main binding; and realizing the main target as
                // a side target would land the draw in a copy of the game's colour texture, not in
                // the presented frame. The classification is the backend's own, reused as-is.
                DirectGlRefusalCensus.noteMainTargetRemap();
            } else {
                long sinkFbo = this.shell.framebufferController.ensureSinkFramebuffer(fboId);
                if (sinkFbo == 0L) {
                    noteDrop(DirectGlDropCensus.Reason.FRAMEBUFFER_UNREALIZED);
                    DirectGlRefusalCensus.note(TARGET_INCOMPATIBLE, "draw framebuffer could not be realized");
                    return;
                }
                renderTargetId = (int) sinkFbo;
            }
        }
        if (program.samplerUnits.length > 0) {
            long[] samplerTextures = new long[program.samplerUnits.length];
            for (int i = 0; i < samplerTextures.length; i++) {
                if (!"sampler2D".equals(program.compiled.samplers().get(i).type())) continue;
                Integer name = this.shell.resourceStore.boundTextures.get(DirectGlStateTracker.textureKey(program.samplerUnits[i], GL_TEXTURE_2D));
                if (name != null) {
                    long texture = this.shell.framebufferController.sinkTextureId(name);
                    samplerTextures[i] = texture == 0 ? name : texture;
                }
            }
            this.shell.sink().shaderOps().setProgramSamplerTextures(program.sinkHandle, samplerTextures);
        }
        if (program.compiled != null && !program.compiled.blocks().isEmpty()) {
            // The block seat beside the sampler push: the guest buffers feeding the
            // program's named blocks are resolved against the bindings as they stand
            // for this draw, so a rebind since the last draw is what the sink sees.
            this.shell.sink().shaderOps().setProgramBlockBuffers(program.sinkHandle,
                    DirectGlBlockBuffers.resolve(program, this.shell.resourceStore));
        }
        DirectGlDrawState state = new DirectGlDrawState(this.shell.stateTracker.stateKey(), program.sinkHandle, topology,
                renderTargetId);
        this.shell.sink().submitDraw(state, span, indexSpan, command);
        if (this.pendingDrawUvLine != null) {
            GlProbeDrawUvLog.drawLine(this.pendingDrawUvLine);
            this.pendingDrawUvLine = null;
        }
    }

    /**
     * The GlProbeDrawUvLog field string for the draw being assembled: the unit-0
     * texture bind (the GL name, -1 when unbound) and the location-2 attribute's
     * UV range read from the source shadow the span is built from, so the line
     * states what the draw will actually sample with. A span with no location 2
     * reports {@code uv=absent} - the constant-path form, where the fixed-function
     * shader's {@code u_CurrentTexCoord} is the only UV source.
     */
    private String describeDrawUv(java.util.List<ResolvedAttrib> attribs, int rangeStart, int rangeCount) {
        StringBuilder sb = new StringBuilder();
        sb.append("vao=").append(this.boundVertexArray);
        sb.append(" prog=").append(this.shell.programStore.currentProgram);
        Integer bind0 = this.shell.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(0, GL_TEXTURE_2D));
        sb.append(" bind0=").append(bind0 == null ? -1 : bind0.intValue());
        ResolvedAttrib uv = null;
        for (ResolvedAttrib attrib : attribs) {
            if (attrib.index() == 2) {
                uv = attrib;
                break;
            }
        }
        if (uv == null) {
            sb.append(" uv=absent");
            return sb.toString();
        }
        sb.append(" uvBuf=").append(uv.buffer())
                .append(" uvOff=").append(uv.offset())
                .append(" uvStride=").append(uv.effectiveStride());
        if (uv.type() != GL_FLOAT || uv.size() < 2) {
            sb.append(" uv=nonfloat");
            return sb.toString();
        }
        DirectGlRecords.Buffer record = this.shell.resourceStore.buffers.get(uv.buffer());
        if (record == null || record.shadow == null) {
            sb.append(" uv=noshadow");
            return sb.toString();
        }
        ByteBuffer shadow = record.shadow.duplicate();
        // duplicate() resets the byte order to BIG_ENDIAN on current JDKs (the same
        // quirk readIndices below and DirectGlResourceStore.mapBuffer guard against);
        // the float reads below must run in the shadow's own order or every UV reads
        // byte-swapped - a submitted 1.0 reports as 4.6006E-41, the glprobe checker
        // fingerprint this readout exists to discriminate (2026-11-30 acceptance leg:
        // all 73 checker lines showed u/v ranges collapsed to [0.0, 4.6006E-41]).
        shadow.order(record.shadow.order());
        float uMin = Float.POSITIVE_INFINITY, uMax = Float.NEGATIVE_INFINITY;
        float vMin = Float.POSITIVE_INFINITY, vMax = Float.NEGATIVE_INFINITY;
        for (int v = 0; v < rangeCount; v++) {
            long src = uv.offset() + (long) (rangeStart + v) * uv.effectiveStride();
            if (src < 0 || src + 8 > shadow.capacity()) {
                sb.append(" uv=outofrange");
                return sb.toString();
            }
            float u = shadow.getFloat((int) src);
            float w = shadow.getFloat((int) src + 4);
            uMin = Math.min(uMin, u);
            uMax = Math.max(uMax, u);
            vMin = Math.min(vMin, w);
            vMax = Math.max(vMax, w);
        }
        sb.append(" u=[").append(uMin).append(',').append(uMax).append(']')
                .append(" v=[").append(vMin).append(',').append(vMax).append(']')
                .append(" verts=").append(rangeCount);
        return sb.toString();
    }

    private boolean isCanonical(java.util.List<ResolvedAttrib> attribs, int canonicalStride) {
        int buffer = attribs.get(0).buffer();
        long cumulative = 0L;
        long base = attribs.get(0).offset();
        for (ResolvedAttrib attrib : attribs) {
            if (attrib.buffer() != buffer) {
                return false;
            }
            if (attrib.offset() - base != cumulative) {
                return false;
            }
            if (attribs.size() > 1 && attrib.effectiveStride() != canonicalStride) {
                return false;
            }
            // The arrangement must also be one Vulkan may read: every attribute's
            // address (base + stride * vertex + offset) has to be a multiple of its
            // scalar size, for every vertex. A tight arrangement can pack exactly and
            // still fail this - the fixed-function layout whose bytes sum to 27 has
            // aligned offsets but a stride no float attribute survives - and such a
            // draw takes the repack, whose padded slots are legal by construction.
            int scalar = typeSize(attrib.type());
            if ((base + cumulative) % scalar != 0 || canonicalStride % scalar != 0) {
                return false;
            }
            cumulative += attrib.byteSize();
        }
        return true;
    }

    /**
     * Re-packs the touched vertex range into the streaming buffer in canonical order:
     * attributes in ascending location order, each in its padded {@link #slotBytes}
     * slot (pad bytes zero), at the packed stride - the arrangement
     * {@link #paddedLayoutOf} describes to the sink, legal for Vulkan to read where
     * the tight byte sum (a 27-byte fixed-function vertex) is not.
     */
    private VertexBindingSpan repack(java.util.List<ResolvedAttrib> attribs,
                                     int rangeStart, int rangeCount) {
        this.lastRepackAttribIndex = -1;
        this.lastRepackAttribBuffer = -1;
        this.lastRepackOffset = -1L;
        this.lastRepackStride = -1;
        this.lastRepackShadowCapacity = -1;
        this.lastRepackRangeStart = -1;
        this.lastRepackRangeCount = -1;
        int packedStride = 0;
        for (ResolvedAttrib attrib : attribs) {
            packedStride += slotBytes(attrib);
        }
        long needed = (long) packedStride * rangeCount;
        ByteBuffer stream = streamVertexShadow(needed);
        if (stream == null) {
            return null;
        }
        for (int v = 0; v < rangeCount; v++) {
            int srcVertex = rangeStart + v;
            int dstBase = v * packedStride;
            int cursor = dstBase;
            for (ResolvedAttrib attrib : attribs) {
                DirectGlRecords.Buffer buffer = this.shell.resourceStore.buffers.get(attrib.buffer());
                ByteBuffer shadow = buffer.shadow.duplicate();
                long src = attrib.offset() + (long) srcVertex * attrib.effectiveStride();
                if (src + attrib.byteSize() > shadow.capacity()) {
                    this.lastRepackAttribIndex = attrib.index();
                    this.lastRepackAttribBuffer = attrib.buffer();
                    this.lastRepackOffset = attrib.offset();
                    this.lastRepackStride = attrib.effectiveStride();
                    this.lastRepackShadowCapacity = shadow.capacity();
                    this.lastRepackRangeStart = rangeStart;
                    this.lastRepackRangeCount = rangeCount;
                    return null;
                }
                for (int i = 0; i < attrib.byteSize(); i++) {
                    stream.put(cursor + i, shadow.get((int) src + i));
                }
                for (int i = attrib.byteSize(); i < slotBytes(attrib); i++) {
                    stream.put(cursor + i, (byte) 0);
                }
                cursor += slotBytes(attrib);
            }
        }
        stream.position(0);
        long fresh = freshStreamBuffer(this.streamVertexSinkId, needed);
        this.streamVertexSinkId = fresh;
        this.shell.sink().bufferOps().writeBuffer(fresh, 0L, MemorySegment.ofBuffer(stream));
        return new VertexBindingSpan(fresh, 0L, packedStride, rangeCount, paddedLayoutOf(attribs));
    }

    private ByteBuffer streamVertexShadow(long needed) {
        return ByteBuffer.allocateDirect((int) needed).order(ByteOrder.nativeOrder());
    }

    /**
     * Allocates the sink buffer one streamed upload lands in, retiring the previous upload's
     * buffer. Streamed bytes are written into a persistently mapped sink buffer and a draw
     * reads them at frame execution time, so two streamed draws in one frame must never
     * share a buffer: the second upload would rewrite the first draw's data in place before
     * it executes (glprobe seat 3). Retiring the previous buffer here is safe mid-frame -
     * the sink defers the freed range past the frame's timeline completion.
     */
    /**
     * Forgets the streamed uploads' sink buffers when the runtime's sink is replaced:
     * the ids are handles issued by the sink they were created against, so retiring
     * one against the incoming sink could destroy one of its own buffers under the
     * same number. Production connects one sink for the process lifetime, so this
     * only ever fires across test sink swaps.
     */
    void forgetStreamBuffers() {
        this.streamVertexSinkId = 0L;
        this.streamIndexSinkId = 0L;
    }

    private long freshStreamBuffer(long previous, long needed) {
        long fresh = this.shell.sink().bufferOps().createStreamBuffer(Math.max(needed, 1L << 16), 0);
        if (previous != 0L) {
            this.shell.sink().bufferOps().destroyBuffer(previous);
        }
        return fresh;
    }

    /** Writes rebased indices into a fresh streaming index buffer and returns their span. */
    private IndexSpan streamIndices(int[] values, int length, int subtract, int glType) {
        boolean wide = glType == GL_UNSIGNED_INT;
        long bytes = (long) length * (wide ? 4 : 2);
        ByteBuffer shadow = ByteBuffer.allocateDirect((int) bytes).order(ByteOrder.nativeOrder());
        for (int i = 0; i < length; i++) {
            int value = values[i];
            if (wide) {
                shadow.putInt(value - subtract);
            } else {
                shadow.putShort((short) (value - subtract));
            }
        }
        shadow.flip();
        long fresh = freshStreamBuffer(this.streamIndexSinkId, bytes);
        this.streamIndexSinkId = fresh;
        this.shell.sink().bufferOps().writeBuffer(fresh, 0L, MemorySegment.ofBuffer(shadow));
        return new IndexSpan(fresh, 0L, length,
                wide ? IndexSpan.IndexType.UINT32 : IndexSpan.IndexType.UINT16);
    }

    /** Expands quad indices (four per quad) into triangle indices (six per quad). */
    private IndexSpan quadIndices(int[] quadVertices, int length, int subtract) {
        int quads = length / 4;
        if (quads == 0) {
            return null;
        }
        int[] triangles = new int[quads * 6];
        for (int q = 0; q < quads; q++) {
            int a = quadVertices[q * 4], b = quadVertices[q * 4 + 1];
            int c = quadVertices[q * 4 + 2], d = quadVertices[q * 4 + 3];
            triangles[q * 6] = a;
            triangles[q * 6 + 1] = b;
            triangles[q * 6 + 2] = c;
            triangles[q * 6 + 3] = a;
            triangles[q * 6 + 4] = c;
            triangles[q * 6 + 5] = d;
        }
        return streamIndices(triangles, triangles.length, subtract, GL_UNSIGNED_INT);
    }

    // The decoded-index scratch: one indexed draw's values, reused across draws (the
    // assembler already keeps per-draw mutable state and assembly is single-threaded).
    // readIndices fills the first count slots and fuses the min/max scan into the load
    // loop; the results are in indexScratchMin/indexScratchMax after a successful call.
    private int[] indexScratch = new int[0];
    private int indexScratchMin;
    private int indexScratchMax;

    /** @return the number of indices decoded into {@link #indexScratch}, or -1 when unreadable. */
    private int readIndices(int type, long offset, ByteBuffer clientIndices, int count) {
        if (this.indexScratch.length < count) {
            this.indexScratch = new int[count];
        }
        int[] out = this.indexScratch;
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        if (clientIndices != null) {
            ByteBuffer view = clientIndices.duplicate();
            // duplicate() resets the byte order to BIG_ENDIAN on current JDKs (the same
            // quirk DirectGlResourceStore.mapBuffer guards against); the typed reads
            // below must run in the source buffer's order or every multi-byte index
            // lands byte-swapped - a native-order {0,1,3,1,2,3} reads back as
            // {0,0x1000000,0x3000000,...} and the span explodes (glprobe seat B).
            view.order(clientIndices.order());
            for (int i = 0; i < count; i++) {
                if (type == GL_UNSIGNED_INT) {
                    if (view.remaining() < 4) {
                        return -1;
                    }
                    out[i] = view.getInt();
                } else if (type == GL_UNSIGNED_SHORT) {
                    if (view.remaining() < 2) {
                        return -1;
                    }
                    out[i] = view.getShort() & 0xFFFF;
                } else {
                    if (!view.hasRemaining()) {
                        return -1;
                    }
                    out[i] = view.get() & 0xFF;
                }
                if (out[i] < min) {
                    min = out[i];
                }
                if (out[i] > max) {
                    max = out[i];
                }
            }
            this.indexScratchMin = min;
            this.indexScratchMax = max;
            return count;
        }
        // recordWithShadow, not a raw map read: a mirror-only element buffer has no
        // shadow yet at this point (glprobe seat A), and this reader runs before the
        // draw gate on every indexed draw, so the materialisation is owed here too.
        DirectGlRecords.Buffer element = this.shell.resourceStore.recordWithShadow(currentVertexArray().elementBuffer);
        if (element == null || element.shadow == null) {
            return -1;
        }
        ByteBuffer shadow = element.shadow.duplicate();
        // Same duplicate() order reset as the client path above: the shadow's bytes
        // are native-order index data, so restore the shadow's order before the
        // typed reads or the span is computed from byte-swapped values.
        shadow.order(element.shadow.order());
        for (int i = 0; i < count; i++) {
            long at = offset + (long) i * typeSize(type);
            if (at + typeSize(type) > shadow.capacity()) {
                return -1;
            }
            if (type == GL_UNSIGNED_INT) {
                out[i] = shadow.getInt((int) at);
            } else if (type == GL_UNSIGNED_SHORT) {
                out[i] = shadow.getShort((int) at) & 0xFFFF;
            } else {
                out[i] = shadow.get((int) at) & 0xFF;
            }
            if (out[i] < min) {
                min = out[i];
            }
            if (out[i] > max) {
                max = out[i];
            }
        }
        this.indexScratchMin = min;
        this.indexScratchMax = max;
        return count;
    }
}
