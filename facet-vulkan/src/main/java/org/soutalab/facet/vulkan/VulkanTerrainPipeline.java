package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.vulkan.DynamicLightService;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.Locale;

import static org.lwjgl.vulkan.VK10.*;

/**
 * The Vulkan graphics pipeline for exactly one TerrainRenderPass.
 * <p>
 * One instance is created per terrain render pass and kept by the backend in a map; nothing is cached statically,
 * because pass configuration (blending, culling) is baked into the pipeline object and differs between passes.
 * <p>
 * <b>Shader contract.</b> The terrain shaders declare five vertex inputs (locations 0..4, the {@code a_PosId} /
 * {@code a_Color} / {@code a_TexCoord} / {@code a_LightCoord} / {@code a_RdhFactor} attributes of the compact 24
 * byte terrain vertex), a push constant block of two {@code mat4} ({@code u_ProjectionMatrix} at offset 0 then
 * {@code u_ModelViewMatrix} at offset 64, 128 bytes, vertex stage only) and descriptor set 0 with binding 0 =
 * uniform buffer (80 bytes, vertex + fragment), <b>binding 1 = lightmap ({@code u_LightTex}, sampled by the vertex
 * stage)</b> and <b>binding 2 = block atlas ({@code u_BlockTex}, sampled by the fragment stage)</b>. This class
 * bakes exactly that contract; see {@link #LIGHTMAP_BINDING} for why the lightmap is not at binding 2.
 * <p>
 * The same {@code SpirvShaders.SOLID_*} pair is used for every pass. That is not a shortcut: the shaders select
 * alpha test, fog mode and fog shape at runtime from the uniform block, so one pipeline covers solid, cutout and
 * translucent terrain, and only blending and culling differ per pass.
 * <p>
 * <b>Y direction and winding.</b> The backend renders with a negative-height viewport so the OpenGL projection and
 * the OpenGL Y direction can be reused, and that viewport transform mirrors the framebuffer Y axis, which inverts
 * the sign of the triangle area Vulkan computes for the front-face test. The chunk mesher emits OpenGL
 * counter-clockwise front faces, so this pipeline declares {@link #FRONT_FACE} = {@code VK_FRONT_FACE_CLOCKWISE}.
 * Setting the OpenGL value here would mark every visible terrain face as back facing and cull it.
 * <p>
 * <b>API surface used from the sibling classes in this package.</b> Every call this class makes on them is listed
 * here so a signature change is easy to reconcile:
 * <ul>
 *   <li>{@code VulkanContext.device()} - the {@code VkDevice} for every object created here.</li>
 *   <li>{@code VulkanContext.physicalDevice()} - queried for {@code minUniformBufferOffsetAlignment},
 *       {@code maxPushConstantsSize}, {@code maxUniformBufferRange} and vertex format support before anything is
 *       created.</li>
 *   <li>{@code VulkanGlTexture.view()} and {@code VulkanGlTexture.sampler()} - the two {@code long} handles written
 *       into the descriptor set by {@link #bindTextures}.</li>
 *   <li>{@code VulkanBuffer.buffer()} and {@code VulkanBuffer.size()} - the uniform buffer handle and its size, used
 *       by the {@code VulkanBuffer} overload of {@link #bindTextures}. The backend's own uniform buffer is a
 *       {@code VulkanUniformBuffer}, which is a different type, so {@link #bindTextures(VulkanGlTexture,
 *       VulkanGlTexture, long, long)} takes its two handles directly.</li>
 *   <li>{@code GllessFrameTarget.COLOR_RENDER_LAYOUT} / {@code DEPTH_RENDER_LAYOUT} - the layouts the frame target's
 *       acquire and release barriers use; the render pass reuses those constants so the two can never drift.</li>
 *   <li>{@code SpirvShaders.load(String)} with {@code SpirvShaders.SOLID_VERTEX} / {@code SpirvShaders.SOLID_FRAGMENT}
 *       - the SPIR-V for the two stages. {@code SpirvShaders} documents that the caller owns the returned buffer and
 *       must free it once the module exists, so {@code createPipeline} frees both in a {@code finally}.</li>
 * </ul>
 * {@code VulkanContext.queue()}, {@code queueFamilyIndex()}, {@code beginCommands()}, {@code endCommands(...)} and
 * {@code uploadToBuffer(...)} are deliberately unused: this class allocates no device memory and submits no work.
 * <p>
 * <b>Render pass ownership.</b> The pipeline creates its own {@code VkRenderPass} because pipeline creation needs
 * one. It is exposed through {@link #renderPass()} so the backend can record {@code vkCmdBeginRenderPass} with it,
 * and the backend builds its framebuffer from that same handle. The layout transition into the attachment layouts is
 * done by {@code GllessFrameTarget.recordAcquireBarriers} before the render pass and back to
 * {@code VK_IMAGE_LAYOUT_GENERAL} by {@code recordReleaseBarriers} after it; this render pass therefore declares no
 * layout transitions of its own and needs no subpass dependencies, because those two barriers already publish and
 * claim the attachment accesses with {@code VK_PIPELINE_STAGE_ALL_COMMANDS_BIT} on both sides.
 * <p>
 * All methods must be called from the render thread. The class is not thread safe.
 */
public final class VulkanTerrainPipeline {

    /**
     * Facet's own description of one terrain pass for pipeline construction (S2-b: this replaces
     * the retired Celeritas {@code TerrainRenderPass} at this seam - the pipeline factory needs a
     * name, a vertex stride, the lightmap / discard flags and the direct-quad refusal, nothing else).
     */
    public record PassSpec(String name, int vertexStride, boolean hasNoLightmap,
                           boolean supportsFragmentDiscard, boolean directQuads) {
    }
    /**
     * The classic frame colour attachment format. The frame's format is no longer always this constant:
     * since Stage 1's BGRA ignition it follows the surface (see
     * {@link VulkanContext#facet$frameColorFormat()}), and the default pass builders take it from the
     * context. This constant remains as the classic default - the format of an RGBA surface's frame, and
     * the value the decision returns before any surface has spoken.
     */
    public static final int COLOR_FORMAT = VK_FORMAT_R8G8B8A8_UNORM;

    /**
     * The terrain depth attachment format, matching the depth image of the interop frame target.
     */
    // The depth attachment's format is no longer a constant: it comes from VulkanDepthFormat, which asks the device
    // what it can use as a depth-stencil attachment that can also be sampled (see that class for why a fixed
    // format is wrong on one of the two GPUs this project verifies on).

    /**
     * The layout the color attachment is expected to be in when the render pass begins, and the layout it is left
     * in when the render pass ends.
     * <p>
     * This is {@code GllessFrameTarget.COLOR_RENDER_LAYOUT} by reference rather than by value: the frame target
     * transitions the shared color image from {@code VK_IMAGE_LAYOUT_GENERAL} (the layout OpenGL declares through
     * {@code GL_LAYOUT_GENERAL_EXT}) into this layout in {@code recordAcquireBarriers} and back in
     * {@code recordReleaseBarriers}. Reusing the constant makes a mismatch impossible; a literal here would be a
     * silent validation error the first time the frame target changes.
     */
    public static final int COLOR_ATTACHMENT_LAYOUT = GllessFrameTarget.COLOR_RENDER_LAYOUT;

    /**
     * The layout the depth attachment is expected to be in when the render pass begins, and the layout it is left
     * in when the render pass ends. See {@link #COLOR_ATTACHMENT_LAYOUT} for why this references the frame target.
     */
    public static final int DEPTH_ATTACHMENT_LAYOUT = GllessFrameTarget.DEPTH_RENDER_LAYOUT;

    /**
     * Vulkan's framebuffer has its Y axis pointing down while OpenGL's points up, and the terrain matrices are
     * OpenGL's unchanged, so a counter-clockwise OpenGL face is clockwise in Vulkan framebuffer space. Declaring
     * counter-clockwise here culled exactly the visible faces and left the terrain's undersides on screen.
     */
    public static final int FRONT_FACE = VK_FRONT_FACE_CLOCKWISE;

    /**
     * The descriptor range used for the dynamic uniform buffer at binding 0, and therefore the size of one uniform
     * block the shader may read.
     * <p>
     * A dynamic uniform buffer binding cannot use {@code VK_WHOLE_SIZE}: the effective range is
     * {@code dynamicOffset .. dynamicOffset + range} and validation rejects anything that reaches past the end of
     * the buffer. Since {@link #bindTextures} does not receive a block size, the block size is fixed here: every
     * uniform block in the buffer passed to {@code bindTextures} must be at least this large (the terrain uniform
     * block itself is 80 bytes, and the backend's stride is 256 bytes aligned up to the device limit). 256 bytes is
     * a multiple of the {@code minUniformBufferOffsetAlignment} values desktop drivers report (1, 16, 64, 128,
     * 256), so a 256 byte stride always produces legal dynamic offsets.
     */
    public static final int UNIFORM_BLOCK_SIZE = 256;

    /**
     * The bytes of push constant data this pipeline layout declares: two column-major {@code mat4}.
     */
    public static final int PUSH_CONSTANT_BYTES = 128;

    private static final int MATRIX_FLOATS = 16;

    /**
     * The compact terrain vertex format (CompactChunkVertex) transcribed to Vulkan input formats in
     * attribute location order. The offsets mirror the GL vertex format element offsets exactly.
     * <p>
     * The packed attributes ({@code a_PosId}, {@code a_TexCoord}, {@code a_LightCoord}) are integer formats and
     * deliberately <em>not</em> normalized: the shader decodes the bit fields itself with integer math, so a
     * normalized float conversion in the input assembler would destroy the packing. {@code a_Color} and
     * {@code a_RdhFactor} are normalized because the GL vertex format marks them normalized too.
     */
    private static final int[] COMPACT_ATTRIBUTE_FORMATS = {
            VK_FORMAT_R16G16B16A16_UINT, // 0: a_PosId     4 x unsigned short, raw
            VK_FORMAT_R8G8B8A8_UNORM,    // 1: a_Color     4 x unsigned byte, normalized
            VK_FORMAT_R16G16_UINT,       // 2: a_TexCoord  2 x unsigned short, raw
            VK_FORMAT_R32_UINT,          // 3: a_LightCoord 1 x unsigned int, raw
            VK_FORMAT_R8G8B8A8_SNORM,    // 4: a_RdhFactor 4 x signed byte, normalized
    };

    /**
     * Demonica's extended chunk vertex format ({@code ExtendedChunkVertexType} over the vanilla-like base),
     * transcribed for the attributes this backend's shaders read. The base attributes keep their vanilla-like
     * formats and offsets; the format's own additions ({@code mc_midTexCoord}, {@code at_tangent},
     * {@code iris_Normal}, {@code mc_Entity} at bytes 28..43) are the shader pack's, are not declared by this
     * backend's vertex module, and so need no attribute descriptions. There is deliberately no fifth entry:
     * the extended format has no {@code a_RdhFactor} (its encoder defines the value as zero for every vertex),
     * and byte 28 in this format is {@code mc_midTexCoord}, so the vanilla layout's fifth attribute would read
     * another attribute's data. The extended vertex module feeds {@code v_RdhFactor} the constant zero instead.
     */
    private static final int[] EXTENDED_ATTRIBUTE_FORMATS = {
            VK_FORMAT_R32G32B32_SFLOAT,  // 0: a_PosId     3 x float
            VK_FORMAT_R8G8B8A8_UNORM,    // 1: a_Color     4 x unsigned byte, normalized
            VK_FORMAT_R32G32_SFLOAT,     // 2: a_TexCoord  2 x float
            VK_FORMAT_R32_UINT,          // 3: a_LightCoord 1 x unsigned int, raw
    };

    /** VanillaLikeChunkVertex: positions and texture coordinates are floats, so no unpacking is needed. */
    private static final int[] VANILLA_ATTRIBUTE_FORMATS = {
            VK_FORMAT_R32G32B32_SFLOAT,  // 0: a_PosId     3 x float
            VK_FORMAT_R8G8B8A8_UNORM,    // 1: a_Color     4 x unsigned byte, normalized
            VK_FORMAT_R32G32_SFLOAT,     // 2: a_TexCoord  2 x float
            VK_FORMAT_R32_UINT,          // 3: a_LightCoord 1 x unsigned int, raw
            VK_FORMAT_R8G8B8A8_SNORM,    // 4: a_RdhFactor 4 x signed byte, normalized
    };

    private static final int[] COMPACT_ATTRIBUTE_OFFSETS = { 0, 8, 12, 16, 20 };

    /**
     * Where the vanilla-like layout's {@code a_Color} is read from, normally byte 12.
     * <p>
     * Overridable so one run can answer whether the offset is honoured at all: reading the position bytes instead must
     * change the frame, and if it does not, the attribute description is being ignored rather than reading data that
     * happens to be wrong.
     */
    private static final int COLOUR_ATTR_OFFSET =
            Integer.getInteger("facet.vulkan.colourAttrOffset", 12).intValue();

    /** The depth-test A/B switch: a frame that stays black without depth says the loss is not in depth. */
    private static final boolean NO_TERRAIN_DEPTH = DebugProps.bool("facet.vulkan.noTerrainDepth");

    /**
     * {@return the vanilla-like layout's attribute offsets, built when a layout is asked for}.
     * <p>
     * A method rather than a static array, because Java assigns static finals in declaration order: an array
     * initialised above {@link #COLOUR_ATTR_OFFSET} captures that field's default 0 and declares {@code a_Color} at
     * byte 0, so the shader reads the first position float's low byte as the colour. That is not hypothetical - it
     * shipped on 2026-11-01 ("twelve startup properties are resolved once") and the leg's
     * {@code FACET_TERRAIN_LAYOUT colorOffset=0} against rc26's {@code 12} was the black floor covering 20.02% of
     * the presented frame. Building the array at call time reads the field after class initialisation has finished.
     */
    private static int[] vanillaAttributeOffsets() {
        return new int[] { 0, COLOUR_ATTR_OFFSET, 16, 24, 28 };
    }

    /**
     * {@return the extended layout's attribute offsets: the vanilla-like base's first four, built at call time
     * for the same class-initialisation reason as {@link #vanillaAttributeOffsets()}, so the colour-offset
     * probe reads the same in both layouts}.
     */
    private static int[] extendedAttributeOffsets() {
        return new int[] { 0, COLOUR_ATTR_OFFSET, 16, 24 };
    }

    /**
     * The vertex layout a pipeline has to declare, readable from outside so a second pipeline (the shadow pass) can use
     * the same input without copying the pass switch.
     */
    public static final class VertexLayout {
        final int stride;
        final int[] formats;
        final int[] offsets;
        final String vertexModule;

        /**
         * The two vertex layouts this build can draw. The game picks one through the "compact vertex format" option,
         * and the choice changes both the attribute layout and the position decoding in the vertex shader, so a
         * configuration using a format this backend does not know must be refused rather than drawn wrong.
         */
        VertexLayout(int stride, int[] formats, int[] offsets, String vertexModule) {
            this.stride = stride;
            this.formats = formats;
            this.offsets = offsets;
            this.vertexModule = vertexModule;
        }

        static VertexLayout forPass(PassSpec pass) {
            return forVertexStride(pass.vertexStride(), pass.name());
        }

        /**
         * {@return the layout a vertex stride selects}.
         * <p>
         * Separated from {@link #forPass} so the stride-to-layout mapping - including the colour offset the shader
         * depends on - can be checked without constructing a game pass. The refusal stays here: a format this backend
         * does not implement must not be drawn wrong.
         */
        /** Tier-A's single attribute: the whole 16-byte vertex as one uvec4 (terrain_a.vert). */
        private static final int[] TIER_A_ATTRIBUTE_FORMATS = {
                VK_FORMAT_R32G32B32A32_UINT, // 0: a_VertexData 4 x unsigned int, raw
        };
        private static final int[] TIER_A_ATTRIBUTE_OFFSETS = {0};

        static VertexLayout forVertexStride(int stride, String passName) {
            if (stride == 16) {
                return new VertexLayout(16, TIER_A_ATTRIBUTE_FORMATS, TIER_A_ATTRIBUTE_OFFSETS,
                        SpirvShaders.TERRAIN_A_VERTEX);
            }
            if (stride == 24) {
                return new VertexLayout(24, COMPACT_ATTRIBUTE_FORMATS, COMPACT_ATTRIBUTE_OFFSETS,
                        SpirvShaders.SOLID_VERTEX);
            }
            if (stride == 32) {
                return new VertexLayout(32, VANILLA_ATTRIBUTE_FORMATS, vanillaAttributeOffsets(),
                        SpirvShaders.SOLID_VERTEX_VANILLA);
            }
            if (stride == 44) {
                // Demonica's extended format as ComplementaryReimagined r5.9.3 produces it: the vanilla-like
                // base without a_RdhFactor, then mc_midTexCoord, at_tangent, iris_Normal and mc_Entity
                // (VERTEX44-DESIGN-2026-11-17.md). Only the base is declared; see EXTENDED_ATTRIBUTE_FORMATS.
                return new VertexLayout(44, EXTENDED_ATTRIBUTE_FORMATS, extendedAttributeOffsets(),
                        SpirvShaders.SOLID_VERTEX_EXTENDED);
            }
            throw new IllegalArgumentException("Terrain pass '" + passName + "' uses a " + stride
                    + " byte vertex format that the Vulkan backend does not implement; OpenGL stays active");
        }
    }

    private static final int UNIFORM_BINDING = 0;

    /**
     * The block atlas sampler binding.
     * <p>
     * Note the numbering: the shader sources declare {@code u_LightTex} at binding 1 (vertex stage) and
     * {@code u_BlockTex} at binding 2 (fragment stage), so the atlas is binding 2 and the lightmap is binding 1.
     * The descriptor writes follow the shaders, because a descriptor that does not match the shader's declaration
     * silently samples the wrong texture. The public API still takes the atlas first and the lightmap second.
     */
    private static final int BLOCK_ATLAS_BINDING = 2;

    /** The lightmap sampler binding; see {@link #BLOCK_ATLAS_BINDING} for why it is 1 and not 2. */
    private static final int LIGHTMAP_BINDING = 1;

    /**
     * The dynamic light block binding (item 326): a plain uniform buffer holding the frame's
     * shading-time light sources for the vertex stage - an info vec4 (x = how many sources are live)
     * followed by {@link DynamicLightService#MAX_LIGHTS} vec4s of camera-relative position and level.
     * It is not a dynamic-offset binding: each descriptor slot has its own buffer, written once per
     * frame by the terrain renderer, so {@code bindDescriptors} keeps its single dynamic offset.
     */
    static final int DYNAMIC_LIGHTS_BINDING = 3;

    /**
     * The terrain shadow map binding (item 537): the depth the routed shadow pass drew, sampled by the fragment stage
     * of a pass that has it. Each slot has two sets - the ordinary one, whose binding 4 names the light map as a
     * stand-in (the shader never reads it there: {@code u_ShadowEnabled} is 0), and the shadow one, a copy of the
     * ordinary set with binding 4 naming the shadow depth. Two sets rather than one rewritten set, because the shadow
     * pass and the main pass of a frame share a slot, and the shadow pass attaches the very image the main pass
     * samples: one set could not name it for one and not the other.
     */
    static final int SHADOW_MAP_BINDING = 4;

    /**
     * The per-region offset array binding (agera-kpi-3): a storage buffer holding one vec4 per
     * region draw of the frame (xyz = region origin minus camera), read by the vertex stage
     * through {@code gl_InstanceIndex} - a draw's firstInstance carries its region's index. This
     * replaces the per-region dynamic-offset uniform delivery for the offset alone: the uniform
     * block is written and bound once per pass with its pass-constant contents, and the offset
     * travels with the draw command itself, so the descriptor bind no longer repeats per region.
     * Like the dynamic light block it is not a dynamic-offset binding: each frame slot has its
     * own buffer, so {@code bindDescriptors} keeps its single dynamic offset.
     */
    static final int REGION_OFFSETS_BINDING = 5;

    /** Tier-A binding 6: the resident SectionDesc table (std430), read by terrain_a.vert. */
    static final int SECTION_DESCS_BINDING = 6;

    /** Tier-A binding 7: one factor-stream base (in uints) per SectionDesc record. */
    static final int SECTION_FACTOR_BASES_BINDING = 7;

    /** Tier-A binding 8: the per-quad RdhFactor arena the bases index into. */
    static final int RDH_FACTORS_BINDING = 8;

    /**
     * The descriptor type of every binding of the terrain set layout, indexed by binding number: the
     * single source {@link #createDescriptorSetLayout} declares from and {@link #createDescriptorPool}
     * sizes the pool from, so the two cannot drift apart. They did once: the Tier-A wave-2 cutover
     * (9c793a53) added the storage bindings 6/7/8 to the layout while the pool still sized storage
     * buffers for binding 5 alone (8 of the 32 the allocation needs), so vkAllocateDescriptorSets
     * failed on every terrain pipeline creation (VK_ERROR_FRAGMENTED_POOL, -1000069000, on ANV),
     * {@code TerrainRenderer.pipelineFor} remembered the failure, and every terrain pass of the run
     * was skipped — no terrain on either route, and the Tier-A executor's periodic census (the
     * residency gate counters' only output) never ran, because the pass head that calls
     * {@code prepareFrame} sits downstream of the pipeline (Phase 1 gate leg r6, 2026-11-25: the
     * FACET_TERRAIN_PIPELINE_FAILED lines named this while the presented frames showed sky only).
     */
    private static final int[] SET_BINDING_TYPES = {
            VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC, // 0: region uniforms
            VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, // 1: light map
            VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, // 2: block atlas
            VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,         // 3: dynamic light block
            VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, // 4: shadow map
            VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,         // 5: region offsets
            VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,         // 6: SectionDesc table
            VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,         // 7: factor bases
            VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,         // 8: RdhFactor arena
    };

    /** The descriptor type the terrain set layout declares for {@code binding}. */
    static int bindingType(int binding) {
        return SET_BINDING_TYPES[binding];
    }

    /** How many descriptors of {@code descriptorType} one set of the terrain layout consumes. */
    static int descriptorsPerSet(int descriptorType) {
        int count = 0;
        for (int type : SET_BINDING_TYPES) {
            if (type == descriptorType) {
                count++;
            }
        }
        return count;
    }

    /** How many descriptors of {@code descriptorType} the pool must hold for {@code setCount} sets. */
    static int poolDescriptorCount(int descriptorType, int setCount) {
        return descriptorsPerSet(descriptorType) * setCount;
    }

    /** The byte size of the dynamic light block: the info vec4 plus one vec4 per source. */
    static final int DYNAMIC_LIGHT_BLOCK_SIZE = 16 + DynamicLightService.MAX_LIGHTS * 16;

    /**
     * The {@code maxLod} this pass's block-atlas sampler is created with: the game's own {@code GL_TEXTURE_MAX_LOD}
     * for the atlas, not the texture mirror's global clamp.
     * <p>
     * Both sides, read from the sources. {@code TextureUtil.allocateTextureImpl} sets {@code GL_TEXTURE_MAX_LEVEL}
     * and {@code GL_TEXTURE_MAX_LOD} to the texture's {@code mipmapLevels} ({@code TextureUtil.java:215} and
     * {@code :217}), and the block atlas is allocated with the game's mipmap setting
     * ({@code TextureMap.java:225}: four levels at the default setting, so {@code maxLod = 4}). The mirror's
     * sampler is created with one global clamp of 1 ({@code VulkanGlTexture.java:290} {@code SAMPLER_MAX_LOD}), so
     * at the grazing angles of the near-horizon band the terrain sampled a level-1 blur where OpenGL's own sampler
     * reads up to level 4 - measured as that band being striped here and a flat, detail-free fill in the upstream
     * Celeritas reference, while the sky, the terrain centre and the rest of the frame matched.
     * <p>
     * The mirror's global clamp is not wrong for the textures it was measured on: a mirror whose levels 2..4 were
     * never written must not be read there, which is what {@code mirrorLevelSummary}'s {@code samplerReach} reports.
     * This sampler is only for the block atlas, whose levels 0..4 the patch census shows written
     * ({@code patchLevels[levels=[0:329 1:329 2:329 3:329 4:329]]}), so the levels it reaches hold the game's own
     * data. If that census ever shows a level missing, this value must come down with it.
     * <p>
     * The lab switch {@code -Dfacet.vulkan.terrainAtlasMaxLod=1} keeps the mirror's sampler, so the band can be
     * measured one flag apart on one jar.
     */
    private static final int ATLAS_MAX_LOD =
            Integer.getInteger("facet.vulkan.terrainAtlasMaxLod", 4).intValue();

    private final VulkanContext context;
    private final String passName;
    private final boolean blended;
    private final boolean blockFaceCulling;
    private final int frontFace;
    private final boolean hasNoLightmap;
    private final long minUniformBufferOffsetAlignment;

    private long renderPass;
    private long descriptorSetLayout;
    private long layout;
    private long descriptorPool;
    /**
     * One descriptor set per frame slot.
     * <p>
     * It used to be a single set rewritten by every pass, and measured on a real world (2026-10-19, RD18, 723 listed
     * sections) that produced ten {@code VUID-vkUpdateDescriptorSets-None-03047} errors: a set updated while a
     * *pending* command buffer still uses it. The frame scheduler already guarantees the invariant this needs - a
     * slot's fence is waited before the slot is reused - so tying the set to the slot makes the rewrite legal: the
     * submissions that name slot N's set have completed before slot N records again.
     */
    /** The descriptor slot count; {@code TerrainRenderer} sizes its per-slot dynamic light buffers by it. */
    static final int DESCRIPTOR_SLOTS = 4;
    private final long[] descriptorSets = new long[DESCRIPTOR_SLOTS];
    /** The shadow variant of each slot's set; see {@link #SHADOW_MAP_BINDING}. */
    private final long[] shadowDescriptorSets = new long[DESCRIPTOR_SLOTS];
    /** Bumped on every ordinary-set write, so the shadow copy knows when it is stale. */
    private final long[] descriptorWriteSerial = new long[DESCRIPTOR_SLOTS];
    private final long[] shadowCopiedSerial = new long[DESCRIPTOR_SLOTS];
    private final long[] shadowWrittenView = new long[DESCRIPTOR_SLOTS];
    /** Whether the pass being recorded binds the shadow variant ({@link #useShadowMap}). */
    private boolean shadowSetActive;
    /** Nearest, clamp-to-edge, no compare: the shader compares depths itself. Created with the pool. */
    private long shadowSampler;
    private long pipeline;
    /**
     * The atlas sampler this pass binds when {@link #ATLAS_MAX_LOD} differs from the mirror's own clamp; zero when
     * the mirror's sampler is used instead. Created on the first {@code bindTextures} and owned by this pipeline.
     */
    private long atlasSampler;
    /** The maxLod the cached {@link #atlasSampler} was created with, so a reload that changes it rebuilds. */
    private int atlasSamplerMaxLod;
    /**
     * The anisotropy the cached {@link #atlasSampler} was created with (BH-32): the atlas
     * mirror's resolved answer for its recorded request, beside the maxLod in the cache key,
     * so a request change rebuilds the sampler instead of leaving the old filtering in place.
     */
    private float atlasSamplerAnisotropy = SamplerAnisotropy.DISABLED;

    /**
     * BH-32's own line: the maxLod the terrain pass's block-atlas sampler is actually created with, the configured
     * value it was derived from, and the mirror's level count it was clamped to. Printed on each change (bounded), so a
     * leg shows the sampler following the atlas that is mirrored rather than a constant - and so a reload that changes
     * the level count shows up as a rebuild instead of being inferred.
     */
    private static int atlasSamplerReports;

    private static void facet$reportAtlasSamplerMaxLod(int effective, int mirrorLevels, String source,
            VulkanGlTexture atlas) {
        if (atlasSamplerReports >= 6) {
            return;
        }
        atlasSamplerReports++;
        System.out.println("[Facet] FACET_ATLAS_SAMPLER maxLod=" + effective
                + " configured=" + ATLAS_MAX_LOD + " mirrorLevels=" + mirrorLevels + " source=" + source
                + " glName=" + atlas.glTextureName() + " gameMaxLevel=" + facet$gameMaxLevel(atlas));
    }


    private long uniformsSize;
    private int uniformsRange;

    /** The vertex layout of the pass this pipeline draws. */



    private final VertexLayout vertexLayout;

    /** The last push-constant block sent to the vertex stage: projection then model view, 32 floats. */
    private final float[] lastPushBlock = new float[2 * MATRIX_FLOATS];

    /** {@return the last push block the vertex stage was given}, so another pipeline can reuse the same matrices. */
    public float[] lastPushBlock() {
        return this.lastPushBlock;
    }

    /** The descriptor set and dynamic offset the last bind used, for a second scope drawing the same region. */
    private long lastDescriptorSet;
    private int lastDynamicOffset;

    /** {@return the descriptor set the terrain pass last bound}, with {@link #lastDynamicOffset()}. */
    public long lastDescriptorSet() {
        return this.lastDescriptorSet;
    }

    /** {@return the dynamic offset the terrain pass last bound with}. */
    public int lastDynamicOffset() {
        return this.lastDynamicOffset;
    }

    /** {@return the pipeline layout}, borrowed by the shadow pass so its pipeline reads the same descriptors. */
    public long pipelineLayout() {
        return this.layout;
    }

    /** {@return the vertex input this pipeline declares, for a pipeline that has to match it}. */
    public VertexLayout vertexInputLayout() {
        return this.vertexLayout;
    }

    /** {@return the stride of the terrain vertex}. */
    public int vertexStride() {
        return this.vertexLayout.stride;
    }

    /** {@return the vertex attribute formats, in location order}. */
    public int[] vertexFormats() {
        return this.vertexLayout.formats.clone();
    }

    /** {@return the vertex attribute offsets, in location order}. */
    public int[] vertexOffsets() {
        return this.vertexLayout.offsets.clone();
    }

    /** {@return the classpath name of the vertex SPIR-V module this pass uses}. */
    public String vertexModuleName() {
        return this.vertexLayout.vertexModule;
    }

    /** {@return the size of the push-constant block the terrain vertex stage reads}. */
    public static int pushConstantBytes() {
        return PUSH_CONSTANT_BYTES;
    }

    /** What the device reported for the limits this pipeline depends on. Used for diagnostics. */
    private String limitsSummary = "unqueried";

    /** The vertex input state this pipeline was created with, for diagnostics. */
    private String vertexInputSummary = "unqueried";

    /** Non-null when a limit was not reported and a check had to be skipped. */
    private String limitsWarning;
    /** True once {@link #bindTextures} has written a complete descriptor set; until then binding it is invalid. */
    private final boolean[] descriptorsWritten = new boolean[DESCRIPTOR_SLOTS];
    /** What each slot's set was last written with, so a bind that changes nothing writes nothing. */
    private final long[] writtenUniformBuffer = new long[DESCRIPTOR_SLOTS];
    private final long[] writtenUniformRange = new long[DESCRIPTOR_SLOTS];
    private final long[] writtenAtlasView = new long[DESCRIPTOR_SLOTS];
    private final long[] writtenLightmapView = new long[DESCRIPTOR_SLOTS];
    private final long[] writtenDynamicLightBuffer = new long[DESCRIPTOR_SLOTS];
    private final long[] writtenRegionOffsetsBuffer = new long[DESCRIPTOR_SLOTS];
    private final long[] writtenTierABuffers = new long[DESCRIPTOR_SLOTS * 3];
    private boolean deleted;

    /**
     * The atlas binding as the last {@link #bindTextures} wrote it into the descriptor set.
     * <p>
     * The descriptor stores handles, not objects: once {@code vkUpdateDescriptorSets} returns, the set names whatever
     * {@code atlas.view()} was at that instant and nothing re-reads it. If the mirror's image is recreated afterwards -
     * a resize rebuilds image, memory and view - the set keeps the retired view until it is written again. These four
     * fields are the only record of what was written, and {@link #auditAtlasDraw} compares them against the live
     * texture, which is what turns "the terrain samples a stale image" from a hypothesis into a number.
     */
    private VulkanGlTexture boundAtlas;
    private long boundAtlasView;
    private long boundAtlasKey;
    private int boundAtlasIdentity;

    /**
     * Whether the bounded atlas-binding audit prints; on by default and one property away from off
     * ({@code -Dfacet.vulkan.atlasAudit=false}).
     * <p>
     * The budget below is what keeps it cheap: at most {@link #ATLAS_AUDIT_LINES} lines for a whole run, a handful of
     * long comparisons per terrain pass, and nothing at all once the budget is spent. It is kept (rather than removed
     * after the question was answered) because the question - "does the descriptor name the image the mirror is
     * currently using" - is a property of every future change to texture ownership, and a run that answers it in ten
     * lines is cheaper than the next investigation.
     */
    private static final boolean ATLAS_AUDIT = !"false".equalsIgnoreCase(
            System.getProperty("facet.vulkan.atlasAudit", "true"));
    /** Lines the audit may print in one process, so no run can flood the log. */
    private static final int ATLAS_AUDIT_LINES = 16;
    /** Draws whose binding is verified against the descriptor, and writes whose binding is printed. */
    private static final int ATLAS_AUDIT_DRAWS = 4;
    private static final int ATLAS_AUDIT_WRITES = 3;
    private static final int ATLAS_AUDIT_CHANGES = 3;
    private static int atlasAuditLines;
    private static int atlasAuditWrites;
    private static int atlasAuditDrawChecks;
    private static int atlasAuditChanges;
    private static int atlasAuditStaleAtDraw;
    private static int atlasAuditDeadAtDraw;
    private static int atlasAuditSummaries;
    private static long atlasAuditPrevView;
    private static int atlasAuditPrevIdentity;
    private static boolean atlasAuditHasPrev;

    private VulkanTerrainPipeline(VulkanContext context, PassSpec pass, boolean blockFaceCulling, int frontFace) {
        this.context = context;
        this.passName = pass.name();
        this.vertexLayout = VertexLayout.forPass(pass);
        this.blended = needsBlending(pass);
        this.blockFaceCulling = blockFaceCulling;
        this.frontFace = frontFace;
        this.hasNoLightmap = pass.hasNoLightmap();
        this.fragmentDiscard = pass.supportsFragmentDiscard();
        this.minUniformBufferOffsetAlignment = queryLimits(context);
    }

    /** Whether this pass may alpha-discard: the fragment shader's specialisation constant, the uniform's own rule. */
    private final boolean fragmentDiscard;

    /**
     * Creates the pipeline for one terrain render pass with the front face orientation the backend's negative
     * height viewport requires (see {@link #FRONT_FACE}).
     *
     * @param context          the live Vulkan device wrapper
     * @param pass             the render pass this pipeline is built for; its name selects the blending rule and its
     *                         {@code hasNoLightmap()} flag is remembered for {@link #bindTextures}
     * @param blockFaceCulling {@code true} to cull back faces, {@code false} to draw both faces
     * @return a fully created pipeline; delete it with {@link #delete()}
     * @throws IllegalArgumentException if the pass cannot be rendered by a triangle list pipeline
     * @throws IllegalStateException    if the device lacks a limit this pipeline depends on, or if Vulkan object
     *                                  creation fails
     */
    public static VulkanTerrainPipeline create(VulkanContext context, PassSpec pass,
                                               boolean blockFaceCulling) {
        return create(context, pass, blockFaceCulling, FRONT_FACE);
    }

    /**
     * Creates the pipeline for one terrain render pass with an explicit front face orientation.
     * <p>
     * Only use this overload when the Y flip convention changes: the default {@link #FRONT_FACE} assumes the backend
     * renders through a negative height viewport, and a backend that flips Y in the projection matrix instead needs
     * {@code VK_FRONT_FACE_COUNTER_CLOCKWISE} for the same visual result.
     *
     * @param context          the live Vulkan device wrapper
     * @param pass             the render pass this pipeline is built for
     * @param blockFaceCulling {@code true} to cull back faces (the vanilla behaviour for terrain), {@code false} to
     *                         draw both faces
     * @param frontFace        {@code VK_FRONT_FACE_CLOCKWISE} or {@code VK_FRONT_FACE_COUNTER_CLOCKWISE}
     * @return a fully created pipeline; delete it with {@link #delete()}
     * @throws IllegalArgumentException if the pass cannot be rendered by a triangle list pipeline, or if
     *                                  {@code frontFace} is neither Vulkan value
     * @throws IllegalStateException    if the device lacks a limit this pipeline depends on, or if Vulkan object
     *                                  creation fails
     */
    public static VulkanTerrainPipeline create(VulkanContext context, PassSpec pass,
                                               boolean blockFaceCulling, int frontFace) {
        if (context == null) {
            throw new NullPointerException("context");
        }
        if (pass == null) {
            throw new NullPointerException("pass");
        }
        if (frontFace != VK_FRONT_FACE_CLOCKWISE && frontFace != VK_FRONT_FACE_COUNTER_CLOCKWISE) {
            throw new IllegalArgumentException("frontFace must be VK_FRONT_FACE_CLOCKWISE or"
                    + " VK_FRONT_FACE_COUNTER_CLOCKWISE, but was " + frontFace);
        }
        // A quad list pass would need GL_QUADS, which Vulkan core does not have. Rejecting it here is much easier
        // to diagnose than the garbage geometry a triangle list draw of quad indices would produce.
        if (pass.directQuads()) {
            throw new IllegalArgumentException("Terrain pass '" + pass.name() + "' uses direct quads, which a"
                    + " triangle list Vulkan pipeline cannot draw; use a triangulated pass");
        }
        VulkanTerrainPipeline result = new VulkanTerrainPipeline(context, pass, blockFaceCulling, frontFace);
        try {
            result.createResources();
            return result;
        } catch (RuntimeException | LinkageError error) {
            // Release whatever was already created so a failed create() cannot leak device objects.
            result.delete();
            throw error;
        }
    }

    /**
     * Whether a pass needs alpha blending.
     * <p>
     * TerrainRenderPass carries no blend flag, and the GL pipeline state callback it does carry is opaque
     * ({@code PipelineState.setup()} touches the GL texture manager, not blending). Inspecting the vanilla pass
     * configuration leaves exactly one signal: the pass name. The vanilla terrain layers are "solid", "cutout",
     * "cutout_mipped" and "translucent", and only the translucent layer blends - the cutout layers use an alpha
     * test (a fragment discard in the shader) while writing depth, and solid does neither. A custom pass is
     * therefore blended if its name contains "translucent" (case insensitive), and the backend can reuse this
     * predicate to decide whether it has to sort the pass.
     *
     * @param pass the render pass to classify
     * @return {@code true} if the pipeline for this pass must enable alpha blending
     */
    public static boolean needsBlending(PassSpec pass) {
        return pass.name().toLowerCase(Locale.ROOT).contains("translucent");
    }

    /**
     * The {@code VkRenderPass} this pipeline was created against.
     * <p>
     * Record {@code vkCmdBeginRenderPass} with this handle, or with a render pass whose attachments have the same
     * formats, sample counts, load/store operations and layouts ({@link #COLOR_ATTACHMENT_LAYOUT} and
     * {@link #DEPTH_ATTACHMENT_LAYOUT}). Subpass 0 is the only subpass.
     *
     * @return the native render pass handle, valid until {@link #delete()}
     */
    public long renderPass() {
        return renderPass;
    }

    /**
     * The {@code VkPipelineLayout}, e.g. for the backend's own {@code vkCmdPushConstants} or descriptor binds.
     *
     * @return the native pipeline layout handle, valid until {@link #delete()}
     */
    public long layout() {
        return layout;
    }

    /**
     * Exposed for the mesh-shader sibling pipelines (item 652 stage 1, item 677 stage 2/3):
     * their layouts carry this same set layout (stage 1 as its own set 0, stage 2/3 as set 1),
     * which is what makes the pass' descriptor bind survive the pipeline switch - the layouts
     * are compatible for that set because they name the same layout object, not merely an
     * equal one. (Text identical to the alpha-mesh-impl2 branch's accessor, so the two lines
     * merge without a conflict decision.)
     *
     * @return the native descriptor set layout handle, valid until {@link #delete()}
     */
    public long descriptorSetLayout() {
        return descriptorSetLayout;
    }

    /** The front face this pipeline's rasterisation state was created with (mesh sibling mirror, item 652). */
    int facet$meshFrontFace() {
        return this.frontFace;
    }

    /** Whether this pipeline culls back faces (mesh sibling mirror, item 652). */
    boolean facet$meshBlockFaceCulling() {
        return this.blockFaceCulling;
    }

    /** Whether this pipeline blends (mesh sibling mirror, item 652). */
    boolean facet$meshBlended() {
        return this.blended;
    }

    /** The fragment-discard specialization value this pipeline's fragment stage carries (mesh sibling mirror, item 652). */
    boolean facet$meshFragmentDiscard() {
        return this.fragmentDiscard;
    }

    /** Whether this pipeline tests depth - the {@code noTerrainDepth} lab switch, read as the creation code reads it (item 652). */
    boolean facet$meshDepthTestEnabled() {
        return !NO_TERRAIN_DEPTH;
    }

    /** {@return the vertex input state this pipeline was created with} */
    public String vertexInputSummary() {
        return this.vertexInputSummary;
    }

    /** {@return the device limits this pipeline read, for diagnostics} */
    public String limitsSummary() {
        return this.limitsSummary;
    }

    /** {@return a warning about skipped limit checks, or null when every check ran} */
    public String limitsWarning() {
        return this.limitsWarning;
    }

    /**
     * The minimum alignment the dynamic uniform buffer offset passed to {@link #bindDescriptors} must satisfy.
     * Exposed so the backend can size and align its uniform blocks correctly without querying the device again.
     *
     * @return {@code VkPhysicalDeviceLimits::minUniformBufferOffsetAlignment}
     */
    public long minUniformBufferAlignment() {
        return minUniformBufferOffsetAlignment;
    }

    /**
     * Binds this pipeline to the graphics bind point of a command buffer.
     *
     * @param commandBuffer the command buffer being recorded inside the render pass
     */
    public void bindPipeline(VkCommandBuffer commandBuffer) {
        requireAlive();
        if (commandBuffer == null) {
            throw new NullPointerException("commandBuffer");
        }
        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
    }

    /**
     * Fills the descriptor set of this pipeline with the two terrain textures, the uniform buffer and
     * the dynamic light block.
     * <p>
     * This is not a per-draw call: it writes set 0 and therefore only has to run when a texture or the uniform
     * buffer object changes (resource reload, first use, arena growth). The images are expected to be in
     * {@code VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL}, which is the resting layout {@link VulkanGlTexture}
     * maintains. The uniform buffer must stay alive until {@link #delete()}, because the native handle is stored in
     * the descriptor set.
     * <p>
     * The uniform buffer is bound as {@code VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC}: the descriptor stores the
     * buffer and a {@link #UNIFORM_BLOCK_SIZE} byte range, and every draw supplies its block offset through
     * {@link #bindDescriptors}.
     *
     * @param atlas    the block atlas image; required
     * @param lightmap the lightmap image; may be {@code null} only for a pass whose {@code hasNoLightmap()} is true,
     *                 in which case the atlas takes its place so the descriptor set stays valid
     * @param uniforms the uniform buffer holding region offset and fog parameters, one block per section
     * @param dynamicLights the dynamic light buffer of this frame slot (item 326); its contents are
     *                      rewritten per frame, its handle is stable per slot
     * @throws NullPointerException     if {@code atlas} or {@code uniforms} is {@code null}
     * @throws IllegalArgumentException if the uniform buffer has no storage
     * @throws IllegalStateException    if this pass samples the lightmap but no lightmap was supplied
     */
    public void bindTextures(VulkanGlTexture atlas, VulkanGlTexture lightmap, VulkanBuffer uniforms,
                             VulkanUniformBuffer dynamicLights, VulkanHostBuffer regionOffsets, int slot) {
        if (uniforms == null) {
            throw new NullPointerException("uniforms");
        }
        if (dynamicLights == null) {
            throw new NullPointerException("dynamicLights");
        }
        if (regionOffsets == null) {
            throw new NullPointerException("regionOffsets");
        }
        bindTextures(atlas, lightmap, uniforms.buffer(), uniforms.size(), dynamicLights.buffer(),
                regionOffsets.buffer(), regionOffsets.size(), slot);
    }

    /**
     * Fills the descriptor set from the two textures and the native handle and size of the uniform buffer.
     * <p>
     * This overload exists because the backend's uniform buffer ({@code VulkanUniformBuffer}) is not a
     * {@link VulkanBuffer}: both expose the native handle and the size, so the handles can be passed directly
     * without forcing either class to change.
     *
     * @param atlas             the block atlas image; required
     * @param lightmap          the lightmap image; may be {@code null} only for a pass whose
     *                          {@code hasNoLightmap()} is true
     * @param uniformBuffer     the native {@code VkBuffer} holding the terrain uniforms, one block per section
     * @param uniformBufferSize the size of that buffer in bytes
     * @param dynamicLightBuffer the native {@code VkBuffer} holding this frame slot's dynamic light
     *                          block ({@link #DYNAMIC_LIGHT_BLOCK_SIZE} bytes)
     * @param regionOffsetsBuffer the native {@code VkBuffer} holding this frame slot's per-region
     *                          offset array ({@link #REGION_OFFSETS_BINDING})
     * @param regionOffsetsBufferSize the size of that buffer in bytes
     * @throws NullPointerException     if {@code atlas} is {@code null}
     * @throws IllegalArgumentException if the uniform buffer handle is 0 or the buffer has no storage
     * @throws IllegalStateException    if this pass samples the lightmap but no lightmap was supplied
     */
    public void bindTextures(VulkanGlTexture atlas, VulkanGlTexture lightmap, long uniformBuffer,
                             long uniformBufferSize, long dynamicLightBuffer, long regionOffsetsBuffer,
                             long regionOffsetsBufferSize, int slot) {
        requireAlive();
        if (atlas == null) {
            throw new NullPointerException("atlas");
        }
        if (uniformBuffer == 0L) {
            throw new IllegalArgumentException("The uniform buffer has no VkBuffer; it was deleted or never written");
        }
        if (dynamicLightBuffer == 0L) {
            throw new IllegalArgumentException("The dynamic light buffer has no VkBuffer;"
                    + " it was deleted or never written");
        }
        if (regionOffsetsBuffer == 0L) {
            throw new IllegalArgumentException("The region offsets buffer has no VkBuffer;"
                    + " it was deleted or never written");
        }
        if (regionOffsetsBufferSize <= 0L) {
            throw new IllegalArgumentException("The region offsets buffer has no storage");
        }
        if (uniformBufferSize <= 0L) {
            throw new IllegalArgumentException("The uniform buffer has no storage");
        }
        if (atlas.image() == 0L || atlas.view() == 0L || atlas.sampler() == 0L) {
            // The block atlas is recreated on every resource reload; a pass that kept the old wrapper would bind a
            // released view. Validation reports that, and without the layer RADV was measured faulting (GPUVM) and
            // losing the device - the black screen after a reload. Refusing the pass is a missing frame of terrain,
            // not a dead device.
            VulkanDescriptorWrites.facet$noteDeadTexture("terrain-atlas");
            throw new IllegalStateException("Terrain pass '" + passName + "' would bind a released atlas image"
                    + " (image=" + atlas.image() + " view=" + atlas.view() + " sampler=" + atlas.sampler() + ")");
        }
        if (lightmap == null) {
            if (!hasNoLightmap) {
                throw new IllegalStateException("Terrain pass '" + passName + "' samples the lightmap,"
                        + " so bindTextures must receive a non-null lightmap");
            }
            // The shader variant for a pass without a lightmap never samples the lightmap binding, but the
            // descriptor must still hold a valid image view and sampler, otherwise the set is invalid.
            lightmap = atlas;
        }

        if (lightmap.image() == 0L || lightmap.view() == 0L || lightmap.sampler() == 0L) {
            VulkanDescriptorWrites.facet$noteDeadTexture("terrain-lightmap");
            throw new IllegalStateException("Terrain pass '" + passName + "' would bind a released lightmap image"
                    + " (image=" + lightmap.image() + " view=" + lightmap.view() + " sampler=" + lightmap.sampler() + ")");
        }

        this.uniformsSize = uniformBufferSize;
        this.uniformsRange = (int) Math.min(uniformBufferSize, (long) UNIFORM_BLOCK_SIZE);

        // Write only what changed. This ran on every bind - once per region per pass - and rewrote all six bindings of a set that a
        // frame still in flight may name, which is VUID-vkUpdateDescriptorSets-None-03047 on Intel (ten messages in a world leg,
        // none on AMD). In the steady state nothing here changes: the uniform buffer belongs to the frame slot, and the atlas,
        // lightmap and shadow map keep their views for the session.
        int writeSlot = slot & (DESCRIPTOR_SLOTS - 1);
        long atlasView = atlas.view();
        long lightmapView = lightmap.view();
        boolean unchanged = this.descriptorsWritten[writeSlot]
                && this.writtenUniformBuffer[writeSlot] == uniformBuffer
                && this.writtenUniformRange[writeSlot] == this.uniformsRange
                && this.writtenAtlasView[writeSlot] == atlasView
                && this.writtenLightmapView[writeSlot] == lightmapView
                && this.writtenDynamicLightBuffer[writeSlot] == dynamicLightBuffer
                && this.writtenRegionOffsetsBuffer[writeSlot] == regionOffsetsBuffer;
        if (unchanged) {
            auditAtlasWrite(atlas);
            return;
        }
        this.writtenUniformBuffer[writeSlot] = uniformBuffer;
        this.writtenUniformRange[writeSlot] = this.uniformsRange;
        this.writtenAtlasView[writeSlot] = atlasView;
        this.writtenLightmapView[writeSlot] = lightmapView;
        this.writtenDynamicLightBuffer[writeSlot] = dynamicLightBuffer;
        this.writtenRegionOffsetsBuffer[writeSlot] = regionOffsetsBuffer;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack);
            bufferInfo.get(0).buffer(uniformBuffer).offset(0L).range(uniformsRange);
            VkDescriptorBufferInfo.Buffer dynamicLightInfo = VkDescriptorBufferInfo.calloc(1, stack);
            dynamicLightInfo.get(0).buffer(dynamicLightBuffer).offset(0L).range(DYNAMIC_LIGHT_BLOCK_SIZE);
            VkDescriptorBufferInfo.Buffer regionOffsetsInfo = VkDescriptorBufferInfo.calloc(1, stack);
            regionOffsetsInfo.get(0).buffer(regionOffsetsBuffer).offset(0L).range(regionOffsetsBufferSize);

            VkDescriptorImageInfo.Buffer atlasInfo = VkDescriptorImageInfo.calloc(1, stack);
            atlasInfo.get(0).sampler(atlasSamplerFor(atlas)).imageView(atlasView)
                    .imageLayout(atlas.samplingLayout());
            VkDescriptorImageInfo.Buffer lightmapInfo = VkDescriptorImageInfo.calloc(1, stack);
            lightmapInfo.get(0).sampler(lightmap.sampler()).imageView(lightmapView)
                    .imageLayout(lightmap.samplingLayout());

            // The binding of each write comes from the constant, so the array order carries no meaning: the atlas
            // goes to BLOCK_ATLAS_BINDING (2) and the lightmap to LIGHTMAP_BINDING (1), matching the shader source.
            long set = this.descriptorSets[writeSlot];
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(6, stack);
            writes.get(0).sType$Default().dstSet(set).dstBinding(UNIFORM_BINDING).dstArrayElement(0)
                    .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC)
                    .pBufferInfo(bufferInfo);
            writes.get(1).sType$Default().dstSet(set).dstBinding(BLOCK_ATLAS_BINDING).dstArrayElement(0)
                    .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .pImageInfo(atlasInfo);
            writes.get(2).sType$Default().dstSet(set).dstBinding(LIGHTMAP_BINDING).dstArrayElement(0)
                    .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .pImageInfo(lightmapInfo);
            writes.get(3).sType$Default().dstSet(set).dstBinding(DYNAMIC_LIGHTS_BINDING).dstArrayElement(0)
                    .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .pBufferInfo(dynamicLightInfo);
            // The shadow map's stand-in: the light map, already valid and in its sampling layout. Never read while
            // u_ShadowEnabled is 0, which is every pass that binds this set (see SHADOW_MAP_BINDING).
            writes.get(4).sType$Default().dstSet(set).dstBinding(SHADOW_MAP_BINDING).dstArrayElement(0)
                    .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .pImageInfo(lightmapInfo);
            writes.get(5).sType$Default().dstSet(set).dstBinding(REGION_OFFSETS_BINDING).dstArrayElement(0)
                    .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .pBufferInfo(regionOffsetsInfo);
            VulkanDescriptorWrites.note(writes, "VulkanTerrainPipeline");
            vkUpdateDescriptorSets(context.device(), writes, null);
        }
        descriptorsWritten[slot & (DESCRIPTOR_SLOTS - 1)] = true;
        descriptorWriteSerial[slot & (DESCRIPTOR_SLOTS - 1)]++;
        auditAtlasWrite(atlas);
    }

    /**
     * Writes the Tier-A resident buffers (bindings 6/7/8: SectionDesc table, factor
     * bases, factor arena) into this slot's descriptor set. Called by the backend's
     * Tier-A pass head after {@code bindTextures} and before {@code bindDescriptors};
     * rewritten only when a buffer handle changes, under the same rule as
     * {@link #bindTextures}. A zero handle leaves the binding unwritten (the Tier-A
     * vertex stage is then never bound, because the executor arms no draws).
     */
    public void bindTierABuffers(long descBuffer, long factorBaseBuffer, long factorBuffer, int slot) {
        requireAlive();
        if (descBuffer == 0L || factorBaseBuffer == 0L || factorBuffer == 0L) {
            return;
        }
        int writeSlot = slot & (DESCRIPTOR_SLOTS - 1);
        int base = writeSlot * 3;
        if (this.writtenTierABuffers[base] == descBuffer
                && this.writtenTierABuffers[base + 1] == factorBaseBuffer
                && this.writtenTierABuffers[base + 2] == factorBuffer) {
            return;
        }
        this.writtenTierABuffers[base] = descBuffer;
        this.writtenTierABuffers[base + 1] = factorBaseBuffer;
        this.writtenTierABuffers[base + 2] = factorBuffer;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long[] buffers = {descBuffer, factorBaseBuffer, factorBuffer};
            int[] bindings = {SECTION_DESCS_BINDING, SECTION_FACTOR_BASES_BINDING, RDH_FACTORS_BINDING};
            VkDescriptorBufferInfo.Buffer infos = VkDescriptorBufferInfo.calloc(3, stack);
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(3, stack);
            for (int i = 0; i < 3; i++) {
                infos.get(i).buffer(buffers[i]).offset(0L).range(org.lwjgl.vulkan.VK10.VK_WHOLE_SIZE);
                writes.get(i).sType$Default().dstSet(this.descriptorSets[writeSlot])
                        .dstBinding(bindings[i]).dstArrayElement(0).descriptorCount(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .pBufferInfo(infos.slice(i, 1));
            }
            VulkanDescriptorWrites.note(writes, "VulkanTerrainPipeline.tierA");
            vkUpdateDescriptorSets(context.device(), writes, null);
        }
        // The shadow variant copies from the ordinary set; force its next copy.
        this.shadowCopiedSerial[writeSlot] = -1L;
    }

    /**
     * Selects the set the next {@link #bindDescriptors} calls bind for this pass: the shadow variant with
     * {@code shadowMap} at binding 4, or (null) the ordinary set. Call after {@link #bindTextures} and before the
     * pass' draws. The shadow variant is a copy of the ordinary set plus binding 4, rewritten only when the ordinary
     * set or the shadow view changed - the same write-only-what-changed rule {@link #bindTextures} keeps, so a set a
     * frame in flight names is not rewritten in the steady state.
     *
     * @param shadowMap the shadow depth, already in {@code samplingLayout()}; null selects the ordinary set
     * @return whether the shadow variant is selected
     */
    public boolean useShadowMap(VulkanGlTexture shadowMap, int slot) {
        requireAlive();
        int useSlot = slot & (DESCRIPTOR_SLOTS - 1);
        if (shadowMap == null || shadowMap.view() == 0L || !descriptorsWritten[useSlot] || this.shadowSampler == 0L) {
            this.shadowSetActive = false;
            return false;
        }
        long view = shadowMap.view();
        if (this.shadowCopiedSerial[useSlot] != this.descriptorWriteSerial[useSlot]
                || this.shadowWrittenView[useSlot] != view) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                long from = this.descriptorSets[useSlot];
                long to = this.shadowDescriptorSets[useSlot];
                org.lwjgl.vulkan.VkCopyDescriptorSet.Buffer copies =
                        org.lwjgl.vulkan.VkCopyDescriptorSet.calloc(8, stack);
                int[] copied = {UNIFORM_BINDING, BLOCK_ATLAS_BINDING, LIGHTMAP_BINDING, DYNAMIC_LIGHTS_BINDING,
                        REGION_OFFSETS_BINDING, SECTION_DESCS_BINDING, SECTION_FACTOR_BASES_BINDING,
                        RDH_FACTORS_BINDING};
                for (int i = 0; i < copied.length; i++) {
                    copies.get(i).sType$Default().srcSet(from).srcBinding(copied[i]).srcArrayElement(0)
                            .dstSet(to).dstBinding(copied[i]).dstArrayElement(0).descriptorCount(1);
                }
                VkDescriptorImageInfo.Buffer shadowInfo = VkDescriptorImageInfo.calloc(1, stack);
                shadowInfo.get(0).sampler(this.shadowSampler).imageView(view)
                        .imageLayout(shadowMap.samplingLayout());
                VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(1, stack);
                writes.get(0).sType$Default().dstSet(to).dstBinding(SHADOW_MAP_BINDING).dstArrayElement(0)
                        .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .pImageInfo(shadowInfo);
                VulkanDescriptorWrites.note(writes, "VulkanTerrainPipeline.shadow");
                vkUpdateDescriptorSets(context.device(), writes, copies);
            }
            this.shadowCopiedSerial[useSlot] = this.descriptorWriteSerial[useSlot];
            this.shadowWrittenView[useSlot] = view;
        }
        this.shadowSetActive = true;
        return true;
    }

    /**
     * Records the atlas binding the descriptor set was just written with, and reports the identity transitions.
     * <p>
     * A transition is the interesting event: the terrain binds one image for the whole session in the healthy case, so
     * a second distinct (object, view) pair means the mirror was recreated and every earlier descriptor named a
     * retired view. The line carries the size and {@code hasFullContent()} as well, because a live descriptor bound to
     * a placeholder-sized or never-filled image draws black just as convincingly as a stale one.
     */
    private void auditAtlasWrite(VulkanGlTexture atlas) {
        this.boundAtlas = atlas;
        this.boundAtlasView = atlas.view();
        this.boundAtlasKey = atlas.key();
        this.boundAtlasIdentity = System.identityHashCode(atlas);
        if (!ATLAS_AUDIT) {
            return;
        }
        atlasAuditWrites++;
        boolean changed = atlasAuditHasPrev
                && (this.boundAtlasView != atlasAuditPrevView || this.boundAtlasIdentity != atlasAuditPrevIdentity);
        if (changed) {
            atlasAuditChanges++;
        }
        if (atlasAuditLines < ATLAS_AUDIT_LINES && (!atlasAuditHasPrev || atlasAuditWrites <= ATLAS_AUDIT_WRITES
                || (changed && atlasAuditChanges <= ATLAS_AUDIT_CHANGES))) {
            atlasAuditLines++;
            System.out.println("[Facet] FACET_ATLAS_DESCRIPTOR phase=write pass=" + passName + " write#"
                    + atlasAuditWrites + (atlasAuditHasPrev ? changed ? " CHANGED" : " unchanged" : " first")
                    + (atlasAuditHasPrev ? " prevView=0x" + Long.toHexString(atlasAuditPrevView) + " prevObj="
                            + Integer.toHexString(atlasAuditPrevIdentity) : "")
                    + " " + describeBinding(atlas));
        }
        atlasAuditPrevView = this.boundAtlasView;
        atlasAuditPrevIdentity = this.boundAtlasIdentity;
        atlasAuditHasPrev = true;
        // The summary lands a few hundred writes in - a few seconds of terrain at this pass count - so it is in the log
        // even for a run that is killed rather than shut down.
        if (atlasAuditWrites == 300) {
            auditSummary("write#300");
        }
    }

    /**
     * Verifies, at the first few draws, that the descriptor still names the image the texture is currently using.
     * <p>
     * This is the check the audit exists for: {@link #bindDescriptors} is the last point before the draw command is
     * recorded, so a mismatch here means the recorded draw samples a view the mirror has already replaced - the
     * "stale descriptor" failure - and a live view of 0 means the mirror was deleted while the descriptor still
     * referenced it.
     */
    private void auditAtlasDraw(long uniformBufferOffset) {
        if (!ATLAS_AUDIT || this.boundAtlas == null || atlasAuditDrawChecks >= ATLAS_AUDIT_DRAWS) {
            return;
        }
        atlasAuditDrawChecks++;
        long liveView = this.boundAtlas.view();
        long liveKey = this.boundAtlas.key();
        boolean stale = liveView != this.boundAtlasView || liveKey != this.boundAtlasKey;
        boolean dead = liveView == 0L;
        if (stale) {
            atlasAuditStaleAtDraw++;
        }
        if (dead) {
            atlasAuditDeadAtDraw++;
        }
        if (atlasAuditLines < ATLAS_AUDIT_LINES) {
            atlasAuditLines++;
            System.out.println("[Facet] FACET_ATLAS_DESCRIPTOR phase=draw pass=" + passName + " draw#"
                    + atlasAuditDrawChecks + " uniformOffset=" + uniformBufferOffset
                    + " writtenView=0x" + Long.toHexString(this.boundAtlasView)
                    + " writtenKey=0x" + Long.toHexString(this.boundAtlasKey)
                    + " liveView=0x" + Long.toHexString(liveView) + " liveKey=0x" + Long.toHexString(liveKey)
                    + " liveGen=" + generationOf(this.boundAtlas) + " liveSize=" + this.boundAtlas.width() + "x"
                    + this.boundAtlas.height() + " liveFull=" + this.boundAtlas.hasFullContent()
                    + " registryOfSameSize=" + VulkanImmediateTextureRecordsPipeline.registryImageOfSize(
                            this.boundAtlas.width(), this.boundAtlas.height())
                    + " verdict=" + (dead ? "DEAD_IMAGE" : stale ? "STALE_BINDING" : "fresh"));
        }
    }

    /** Prints the audit counters once, so a run's log ends with the totals rather than only the sampled lines. */
    private void auditSummary(String where) {
        if (!ATLAS_AUDIT || atlasAuditSummaries >= 2 || atlasAuditLines >= ATLAS_AUDIT_LINES) {
            return;
        }
        atlasAuditSummaries++;
        atlasAuditLines++;
        System.out.println("[Facet] FACET_ATLAS_DESCRIPTOR phase=summary at=" + where + " writes="
                + atlasAuditWrites + " bindingChanges=" + atlasAuditChanges + " drawChecks=" + atlasAuditDrawChecks
                + " staleAtDraw=" + atlasAuditStaleAtDraw + " deadAtDraw=" + atlasAuditDeadAtDraw
                + " descriptorFaultInjections=" + VulkanDescriptorFault.injections()
                + " retired=" + VulkanRetireQueue.describe());
    }

    /**
     * The identity a descriptor's image view and sampler form, as one line.
     * <p>
     * {@code VulkanGlTexture} exposes its view, sampler, size and content flag but not its image handle, and this class
     * may not add one; the view is what the descriptor actually stores, so the view plus the generation - read back out
     * of {@link VulkanGlTexture#key()} - is the complete identity of the binding.
     */
    private static String describeBinding(VulkanGlTexture texture) {
        return "obj=" + Integer.toHexString(System.identityHashCode(texture))
                + " view=0x" + Long.toHexString(texture.view())
                + " gen=" + generationOf(texture)
                + " key=0x" + Long.toHexString(texture.key())
                + " size=" + texture.width() + "x" + texture.height()
                + " full=" + texture.hasFullContent()
                + " sampler=0x" + Long.toHexString(texture.sampler());
    }

    /** {@return the generation folded into {@link VulkanGlTexture#key()}}, recovered by inverting the fold. */
    private static long generationOf(VulkanGlTexture texture) {
        return texture.key() ^ (texture.view() * 31L);
    }

    /** The pipeline handle this object created; for the audit that compares what is bound with what was written. */
    public long pipelineHandle() {
        return this.pipeline;
    }

    /** The descriptor set this object writes and binds for a frame slot; see {@link #pipelineHandle()}. */
    public long descriptorSetHandle(int slot) {
        return this.shadowSetActive ? this.shadowDescriptorSets[slot & (DESCRIPTOR_SLOTS - 1)]
                : this.descriptorSets[slot & (DESCRIPTOR_SLOTS - 1)];
    }

    /**
     * Binds the descriptor set of this pipeline with the dynamic uniform buffer offset of the current draw.
     *
     * @param commandBuffer      the command buffer being recorded inside the render pass
     * @param uniformBufferOffset byte offset of this draw's uniform block inside the buffer given to
     *                           {@link #bindTextures}; must be a multiple of {@link #minUniformBufferAlignment()}
     *                           and must leave {@link #UNIFORM_BLOCK_SIZE} bytes inside the buffer
     * @throws IllegalStateException if {@link #bindTextures} has not been called yet, or if the offset violates the
     *                               alignment or range rules (fail here instead of letting the validation layers or
     *                               the GPU produce undefined fog and region offsets)
     */
    public void bindDescriptors(VkCommandBuffer commandBuffer, long uniformBufferOffset) {
        bindDescriptors(commandBuffer, uniformBufferOffset, 0);
    }

    public void bindDescriptors(VkCommandBuffer commandBuffer, long uniformBufferOffset, int slot) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            bindDescriptors(commandBuffer, uniformBufferOffset, slot, stack.mallocLong(1), stack.mallocInt(1));
        }
    }

    /**
     * Zero-push overload for the per-region terrain draw loop: reuses the caller's 1-element scratch buffers
     * allocated once outside the region loop instead of pushing/popping a {@link MemoryStack} frame per region.
     */
    public void bindDescriptors(VkCommandBuffer commandBuffer, long uniformBufferOffset, int slot,
                                LongBuffer descriptorSetScratch, IntBuffer dynamicOffsetScratch) {
        requireAlive();
        if (commandBuffer == null) {
            throw new NullPointerException("commandBuffer");
        }
        int useSlot = slot & (DESCRIPTOR_SLOTS - 1);
        if (!descriptorsWritten[useSlot]) {
            throw new IllegalStateException("bindDescriptors was called before bindTextures for terrain pass '"
                    + passName + "'; the descriptor set holds no valid descriptors yet");
        }
        if (uniformBufferOffset < 0L) {
            throw new IllegalArgumentException("Negative uniform buffer offset " + uniformBufferOffset);
        }
        if (uniformBufferOffset > 0xFFFFFFFFL) {
            throw new IllegalArgumentException("Uniform buffer offset " + uniformBufferOffset
                    + " does not fit in the 32 bit dynamic offset");
        }
        long align = minUniformBufferOffsetAlignment;
        if (align > 0L && (((align & (align - 1L)) == 0L)
                ? (uniformBufferOffset & (align - 1L)) != 0L
                : uniformBufferOffset % align != 0L)) {
            throw new IllegalStateException("Uniform buffer offset " + uniformBufferOffset + " for terrain pass '"
                    + passName + "' is not a multiple of minUniformBufferOffsetAlignment "
                    + align);
        }
        if (uniformBufferOffset + uniformsRange > uniformsSize) {
            throw new IllegalStateException("Uniform buffer offset " + uniformBufferOffset + " with range "
                    + uniformsRange + " reaches past the " + uniformsSize + " byte buffer of terrain pass '"
                    + passName + "'; the uniform blocks of this buffer must be " + UNIFORM_BLOCK_SIZE + " bytes");
        }
        auditAtlasDraw(uniformBufferOffset);
        long set = this.shadowSetActive ? this.shadowDescriptorSets[useSlot] : this.descriptorSets[useSlot];
        int dynamicOffset = (int) uniformBufferOffset;
        this.lastDescriptorSet = set;
        this.lastDynamicOffset = dynamicOffset;
        descriptorSetScratch.put(0, set);
        dynamicOffsetScratch.put(0, dynamicOffset);
        vkCmdBindDescriptorSets(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, layout, 0,
                descriptorSetScratch, dynamicOffsetScratch);
    }

    /**
     * Uploads the 128 byte push constant block of the terrain shaders: the projection matrix followed by the
     * model view matrix, both column-major, which is the memory layout {@code mat4} has in GLSL.
     *
     * @param commandBuffer the command buffer being recorded inside the render pass
     * @param projection    the projection matrix, written first
     * @param modelView     the model view matrix, written second
     */
    public void pushMatrices(VkCommandBuffer commandBuffer, Matrix4fc projection, Matrix4fc modelView) {
        requireAlive();
        if (commandBuffer == null) {
            throw new NullPointerException("commandBuffer");
        }
        if (projection == null) {
            throw new NullPointerException("projection");
        }
        if (modelView == null) {
            throw new NullPointerException("modelView");
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Float indices are used on purpose: JOML's ByteBuffer overloads take byte indices, and mixing the two
            // is a silent off-by-4 error. 32 floats are 128 bytes.
            FloatBuffer block = stack.mallocFloat(2 * MATRIX_FLOATS);
            projection.get(0, block);
            modelView.get(MATRIX_FLOATS, block);
            vkCmdPushConstants(commandBuffer, layout, VK_SHADER_STAGE_VERTEX_BIT, 0, block);
            // Kept so a second pipeline can draw the same scene with the same matrices - the shadow pass does, and
            // rebuilding the block there would mean a second copy of the camera state.
            block.get(0, this.lastPushBlock);
        }
    }

    /**
     * {@return the highest level the game gave the atlas}: its GL_TEXTURE_MAX_LEVEL when recorded, otherwise the
     * highest level it allocated (TextureUtil.allocateTextureImpl issues one glTexImage2D per level 0..mipmapLevels);
     * -1 when neither is known.
     */
    private static int facet$gameMaxLevel(VulkanGlTexture atlas) {
        int name = atlas.glTextureName();
        if (name <= 0) {
            return -1;
        }
        if (VulkanTextureRegistry.captureStore().textureParameterRecorded(name, 0x813D)) {
            return VulkanTextureRegistry.captureStore().textureParameter(name, 0x813D);
        }
        int highest = -1;
        for (int level = 0; level < 16; level++) {
            if (VulkanTextureRegistry.captureStore().textureLevelParameter(name, level, 0x1000) <= 0) {
                break;
            }
            highest = level;
        }
        return highest;
    }

    /**
     * The sampler this pass binds the block atlas with.
     * <p>
     * {@link #ATLAS_MAX_LOD} at or below 1 means the mirror's own sampler is what the measurement wants, so it is
     * returned unchanged and nothing is created. Above 1 this pipeline creates one sampler, once, with the mirror's
     * parameters for the block atlas - {@code GL_NEAREST} magnification and minification with a linear mipmap mode,
     * clamp-to-edge addressing, no bias - and the game's own {@code maxLod}. Only the clamp differs
     * from the mirror's sampler, which is the variable this exists to move. The anisotropy is the
     * mirror's own resolved answer too (BH-32): it is part of the cache key beside the clamp, so
     * this sampler filters exactly as the mirror's sampler would for the same atlas.
     */
    private long atlasSamplerFor(VulkanGlTexture atlas) {
        // BH-32: the value is the game's own mipmap setting, so it must follow the atlas that is actually mirrored
        // rather than a constant. The mirror allocates as many levels as the GL texture has, and a texture reload can
        // change that (the game's mipmap setting, a resource-pack switch), so the effective ceiling is the smaller of
        // the configured value and the levels this mirror really holds - and the cached sampler is keyed by that
        // value, so a reload that lowers the level count rebuilds it instead of reading levels that are not there.
        int effectiveMaxLod = ATLAS_MAX_LOD;
        int mirrorLevels = atlas.mipLevels();
        if (mirrorLevels > 0 && mirrorLevels - 1 < effectiveMaxLod) {
            effectiveMaxLod = mirrorLevels - 1;
        }
        // The game's own GL_TEXTURE_MAX_LEVEL for the atlas: TextureUtil.allocateTextureImpl sets it to the mipmap
        // setting, and the mirror allocates a full chain whatever that is. With mipmaps off (E2E's options:
        // mipmapLevels 0) only level 0 is ever written, and a sampler reaching level 4 read zeros for everything
        // a few blocks away - the pack's black band below the horizon, every probed pixel a lit block 12-21 blocks out.
        int gameMaxLevel = facet$gameMaxLevel(atlas);
        if (gameMaxLevel >= 0 && gameMaxLevel < effectiveMaxLod) {
            effectiveMaxLod = gameMaxLevel;
        }
        // The mirror's own sampler clamps at level 1, so it serves only that value; 0 needs its own sampler too.
        if (effectiveMaxLod == 1 || (effectiveMaxLod < 1 && gameMaxLevel < 0)) {
            // BH-32: the value is reported even on this path, so a leg can quote the effective maxLod the terrain pass
            // draws with instead of inferring it from the mirror's level count. Bounded to the first few transitions.
            facet$reportAtlasSamplerMaxLod(effectiveMaxLod, mirrorLevels, "mirror-sampler", atlas);
            return atlas.sampler();
        }
        float effectiveAnisotropy = atlas.effectiveAnisotropy();
        if (this.atlasSampler == 0L || this.atlasSamplerMaxLod != effectiveMaxLod
                || Float.compare(this.atlasSamplerAnisotropy, effectiveAnisotropy) != 0) {
            if (this.atlasSampler != 0L) {
                org.lwjgl.vulkan.VK10.vkDestroySampler(this.context.device(), this.atlasSampler, null);
                this.atlasSampler = 0L;
            }
            this.atlasSamplerMaxLod = effectiveMaxLod;
            this.atlasSamplerAnisotropy = effectiveAnisotropy;
            facet$reportAtlasSamplerMaxLod(effectiveMaxLod, mirrorLevels, "rebuilt", atlas);
        }
        if (this.atlasSampler == 0L) {
            SamplerAnisotropy.Resolved anisotropy = SamplerAnisotropy.ofEffective(effectiveAnisotropy);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkSamplerCreateInfo create = VkSamplerCreateInfo.calloc(stack).sType$Default()
                        .magFilter(VK_FILTER_NEAREST)
                        .minFilter(VK_FILTER_NEAREST)
                        .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                        .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .mipLodBias(0.0f)
                        .anisotropyEnable(anisotropy.enabled())
                        .maxAnisotropy(anisotropy.maxAnisotropy())
                        .compareEnable(false)
                        .compareOp(VK_COMPARE_OP_NEVER)
                        .minLod(0.0f)
                        .maxLod((float) this.atlasSamplerMaxLod)
                        .borderColor(VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK)
                        .unnormalizedCoordinates(false);
                LongBuffer handle = stack.mallocLong(1);
                check(vkCreateSampler(this.context.device(), create, null, handle),
                        "vkCreateSampler(terrain block atlas, maxLod " + ATLAS_MAX_LOD + ")");
                this.atlasSampler = handle.get(0);
            }
        }
        return this.atlasSampler;
    }

    /**
     * Destroys every device object this pipeline owns: the pipeline, the descriptor pool (which frees the
     * descriptor set allocated from it), the descriptor set layout, the pipeline layout and the render pass.
     * <p>
     * The shader modules are not listed because they no longer exist at this point: the driver copies the SPIR-V
     * into the pipeline, so both modules are destroyed (and their native buffers freed) as soon as
     * {@code vkCreateGraphicsPipelines} returns.
     * <p>
     * Idempotent: calling it twice, or after a partially failed {@link #create}, is safe. The caller must ensure
     * the device is idle with respect to this pipeline before deleting it.
     */
    public void delete() {
        if (deleted) {
            return;
        }
        deleted = true;
        VkDevice device = context.device();
        if (pipeline != 0L) {
            this.context.facet$notePipelineDestroy("terrainpipeline");
            vkDestroyPipeline(device, pipeline, null);
            pipeline = 0L;
        }
        if (descriptorPool != 0L) {
            // Destroying the pool also frees the descriptor set allocated from it.
            this.context.facet$noteDescriptorDestroy("terrain.delete");
vkDestroyDescriptorPool(device, descriptorPool, null);
            descriptorPool = 0L;
            java.util.Arrays.fill(this.descriptorSets, 0L);
            java.util.Arrays.fill(this.shadowDescriptorSets, 0L);
        }
        if (this.shadowSampler != 0L) {
            vkDestroySampler(device, this.shadowSampler, null);
            this.shadowSampler = 0L;
        }
        if (descriptorSetLayout != 0L) {
            vkDestroyDescriptorSetLayout(device, descriptorSetLayout, null);
            descriptorSetLayout = 0L;
        }
        if (layout != 0L) {
            vkDestroyPipelineLayout(device, layout, null);
            layout = 0L;
        }
        if (renderPass != 0L) {
            vkDestroyRenderPass(device, renderPass, null);
            renderPass = 0L;
        }
        if (this.atlasSampler != 0L) {
            // This pipeline's own atlas sampler; the mirror's sampler belongs to the texture and is not touched.
            vkDestroySampler(device, this.atlasSampler, null);
            this.atlasSampler = 0L;
        }
        uniformsSize = 0L;
        uniformsRange = 0;
        java.util.Arrays.fill(descriptorsWritten, false);
        auditSummary("delete(" + passName + ")");
        this.boundAtlas = null;
    }

    private void createResources() {
        VkDevice device = context.device();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceProperties properties = VkPhysicalDeviceProperties.calloc(stack);
            vkGetPhysicalDeviceProperties(context.physicalDevice(), properties);
            // The Vulkan minimum for maxUniformBufferRange is 16384 and for maxPushConstantsSize 128, so a value
            // at or below zero can only mean the query did not answer. Report it and continue instead of refusing
            // to draw terrain on a device that is in fact capable of it.
            //
            // These limits are uint32 in Vulkan, so they must be read as unsigned: a value that prints as -1 in Java
            // is 4294967295, i.e. no limit at all, not a broken query. Reading them as signed is what made an
            // earlier revision reject a capable device. The real requirement is then checked against the unsigned
            // value, and a device that genuinely cannot serve the block is rejected with a clear message.
            long maxPushConstants = Integer.toUnsignedLong(properties.limits().maxPushConstantsSize());
            long maxUniformRange = Integer.toUnsignedLong(properties.limits().maxUniformBufferRange());
            // LWJGL types this one as a Java long even though Vulkan declares it uint32, so the unsigned value is
            // taken explicitly from the low 32 bits.
            long minUniformAlignment = properties.limits().minUniformBufferOffsetAlignment() & 0xFFFFFFFFL;
            limitsSummary = "maxPushConstantsSize=" + maxPushConstants
                    + " maxUniformBufferRange=" + maxUniformRange
                    + " minUniformBufferOffsetAlignment=" + minUniformAlignment;
            if (maxPushConstants < PUSH_CONSTANT_BYTES) {
                throw new IllegalStateException("The device allows only " + maxPushConstants
                        + " bytes of push constants but the terrain shaders need " + PUSH_CONSTANT_BYTES);
            }
            if (maxUniformRange < UNIFORM_BLOCK_SIZE) {
                throw new IllegalStateException("The device allows only " + maxUniformRange
                        + " bytes per uniform range but the terrain uniform block is " + UNIFORM_BLOCK_SIZE);
            }
            if (minUniformAlignment <= 0L || (minUniformAlignment & (minUniformAlignment - 1L)) != 0L) {
                // The backend aligns its dynamic offsets with this value; anything but a power of two would make
                // every offset wrong, so it is reported rather than silently assumed.
                limitsWarning = "minUniformBufferOffsetAlignment=" + minUniformAlignment
                        + " is not a power of two (" + limitsSummary + ")";
            }
            requireVertexFormatSupport(stack);

            createRenderPass(stack, device);
            createDescriptorSetLayout(stack, device);
            createPipelineLayout(stack, device);
            createPipeline(stack, device);
            createDescriptorPool(stack, device);
        }
    }

    /**
     * Verifies that the input assembler can read the compact vertex format before a pipeline is created from it; a
     * clear message here is worth more than an unexplained pipeline creation failure.
     */
    private void requireVertexFormatSupport(MemoryStack stack) {
        VkFormatProperties features = VkFormatProperties.calloc(stack);
        for (int i = 0; i < this.vertexLayout.formats.length; i++) {
            int format = this.vertexLayout.formats[i];
            vkGetPhysicalDeviceFormatProperties(context.physicalDevice(), format, features);
            if ((features.bufferFeatures() & VK_FORMAT_FEATURE_VERTEX_BUFFER_BIT) == 0) {
                throw new IllegalStateException("Vertex attribute " + i + " of the terrain format uses Vulkan"
                        + " format " + format + ", which this device cannot use as a vertex buffer format");
            }
        }
    }

    private void createRenderPass(MemoryStack stack, VkDevice device) {
        renderPass = buildFrameRenderPass(stack, device, false, this.context.facet$frameColorFormat());
    }

    /**
     * Builds a render pass compatible with the frame target's attachments without any terrain pipeline - the
     * standalone handle UI draws use when no terrain pass has run yet (the GL-less menu screen is the case: every
     * batch is immediate and no pass ever opens).
     */
    static long createFrameRenderPass(VulkanContext context) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), false, context.facet$frameColorFormat());
        }
    }

    /**
     * The frame-shaped pass (load/store, one colour) in a non-default colour format - the pass immediate and
     * mod-program pipelines for a non-{@code RGBA8_UNORM} chain pair are built against (QUEUE 404). It is
     * compatible with that class' one-colour chain pass: compatibility compares attachment formats, samples and
     * subpass references, not load/store operations, which is the same relation the frame pass has to the
     * ordinary chain pass.
     */
    static long createFrameRenderPass(VulkanContext context, int colorFormat) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), false, 1, colorFormat);
        }
    }

    /** Multi-target load/store-depth render pass for shader-pack terrain passes (MRT gbuffers / shadow). */
    static long createFrameRenderPass(VulkanContext context, int colorAttachments, int colorFormat) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), false, colorAttachments, colorFormat);
        }
    }

    /**
     * Builds the render pass a mod's own framebuffer draws through: the frame pass' attachments and subpass, with the
     * depth attachment cleared and discarded instead of loaded and stored.
     * <p>
     * <b>Why this is legal to use with the frame pass' pipelines.</b> Vulkan's render-pass compatibility rule compares
     * the attachment formats, samples and the subpass' attachment references - not the load and store operations
     * (VUID-vkCmdBeginRenderPass-renderPass-06045 and the "Render Pass Compatibility" section). So a pipeline built
     * against the frame pass may be bound inside this one, which is what lets the same immediate and mod-program
     * pipelines draw here.
     * <p>
     * <b>Why it is worth a second render pass.</b> A mod's bloom chain binds framebuffers that have no depth
     * attachment at all, so its passes never read or write depth. Under the frame pass every one of them loaded and
     * stored the pair's full depth image: measured on the KPI scene (legs {@code r15ab-on-amd} / {@code r15ab-off-amd},
     * same jar, {@code modPrograms} the only difference), drawing the chain costs 585 us a frame of which only 224 us
     * is the window recording - the rest is the passes themselves, and the depth traffic is the part the mod never
     * asked for. {@code CLEAR} is a fast clear (no read) and {@code DONT_CARE} writes nothing back, so the depth
     * traffic drops to the clear alone.
     * <p>
     * The picture is unchanged because the chain's draws have {@code depthWrite=false}: with the frame pass' LOAD the
     * depth held whatever the previous pass left (nothing wrote it), and with CLEAR it holds 1.0 - the same value a
     * fresh framebuffer has, and the value a {@code LESS} test at the quad's z passes against either way.
     */
    static long createChainPairRenderPass(VulkanContext context) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), true, context.facet$frameColorFormat());
        }
    }

    /**
     * The chain-pair pass for a multi-target framebuffer: {@code colorAttachments} colour attachments in the
     * frame pass' format and layout, then the depth in its discard form.
     * <p>
     * Unlike the one-colour chain pass this one is <em>not</em> compatible with the frame pass' pipelines:
     * render-pass compatibility compares the subpass' attachment count and references, so a pipeline drawn here
     * must have been built against this pass. That is the mod programs' case - a program that writes several
     * fragment outputs only ever draws into the framebuffer that attaches that many targets - and the mod-program
     * pipeline cache keys on the render pass for exactly this reason.
     */
    static long createChainPairRenderPass(VulkanContext context, int colorAttachments) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), true, colorAttachments,
                    context.facet$frameColorFormat());
        }
    }

    /**
     * The chain-pair pass for a pair allocated in a non-default colour format (QUEUE 404): the discard-depth
     * form above, with every colour attachment in {@code colorFormat}. A pass built for one format cannot attach
     * an image of another, so the (attachment count, format class) pair is the variant key the backend caches by.
     */
    static long createChainPairRenderPass(VulkanContext context, int colorAttachments, int colorFormat) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), true, colorAttachments, colorFormat);
        }
    }

    /**
     * The one-colour frame-shaped pass in the frame's own format (Stage 1 BGRA ignition): the format is a
     * parameter rather than the {@link #COLOR_FORMAT} constant because the frame's format follows the
     * surface - on a BGRA surface every default pass must declare B8G8R8A8, or the framebuffers built over
     * the frame's views name a format the pass does not. {@link #COLOR_FORMAT} remains the classic
     * default the context's decision returns on an RGBA surface.
     */
    private static long buildFrameRenderPass(MemoryStack stack, VkDevice device, boolean discardDepth,
            int colorFormat) {
        return buildFrameRenderPass(stack, device, discardDepth, 1, colorFormat);
    }

    private static long buildFrameRenderPass(MemoryStack stack, VkDevice device, boolean discardDepth,
            int colorAttachments, int colorFormat) {
        int colors = Math.max(1, colorAttachments);
        VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(colors + 1, stack);
        for (int index = 0; index < colors; index++) {
            VkAttachmentDescription color = attachments.get(index);
            color.format(colorFormat)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    // LOAD, not CLEAR: the frame target is shared with OpenGL, which has already cleared it and may
                    // already have drawn into it, so clearing here would erase that work.
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(COLOR_ATTACHMENT_LAYOUT)
                    .finalLayout(COLOR_ATTACHMENT_LAYOUT);
        }
        VkAttachmentDescription depth = attachments.get(colors);
        // The attachment must be the format the frame target's depth image was created with, and that is now chosen
        // from the device's capabilities rather than fixed. A render pass declared with one depth format over an image
        // created with another is invalid, which is why the two sites share one decision.
        depth.format(VulkanDepthFormat.chosen())
                .samples(VK_SAMPLE_COUNT_1_BIT)
                .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                // D32_SFLOAT has no stencil aspect, so the stencil operations are irrelevant.
                .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                .initialLayout(DEPTH_ATTACHMENT_LAYOUT)
                .finalLayout(DEPTH_ATTACHMENT_LAYOUT);
        if (discardDepth) {
            // The mod's own framebuffer has no depth attachment, so nothing reads what a previous pass left and
            // nothing reads what this one writes. CLEAR is a fast clear and DONT_CARE writes nothing back; the
            // attachment format, samples and reference are unchanged, which is what keeps the frame pass' pipelines
            // compatible with this pass.
            depth.loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR).storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE);
        }

        VkAttachmentReference.Buffer colorReferences = VkAttachmentReference.calloc(colors, stack);
        for (int index = 0; index < colors; index++) {
            colorReferences.get(index).attachment(index).layout(COLOR_ATTACHMENT_LAYOUT);
        }
        VkAttachmentReference depthReference = VkAttachmentReference.calloc(stack)
                .attachment(colors).layout(DEPTH_ATTACHMENT_LAYOUT);
        VkSubpassDescription.Buffer subpasses = VkSubpassDescription.calloc(1, stack);
        subpasses.get(0).pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                .colorAttachmentCount(colors)
                .pColorAttachments(colorReferences)
                .pDepthStencilAttachment(depthReference);

        // No subpass dependencies are declared, for two reasons. First, this render pass performs no layout
        // transition of its own: initialLayout and finalLayout are the same attachment layouts, and
        // GllessFrameTarget.recordAcquireBarriers / recordReleaseBarriers do the transitions outside the pass.
        // Second, those two barriers already carry every dependency this pass needs: both use
        // VK_PIPELINE_STAGE_ALL_COMMANDS_BIT on both sides with the attachment read and write access masks, so the
        // GL blit written into the shared images is available and visible to the attachment loads, and the terrain
        // writes are available for the release barrier that hands the images back to OpenGL. That barrier-driven
        // pattern is the one the interop probe was validated with on both target GPUs. The implicit external
        // dependencies Vulkan adds carry no access masks, so declaring narrower explicit dependencies on top would
        // only add ways to get the stage masks wrong.
        VkRenderPassCreateInfo create = VkRenderPassCreateInfo.calloc(stack).sType$Default()
                .pAttachments(attachments)
                .pSubpasses(subpasses);
        LongBuffer handle = stack.mallocLong(1);
        check(vkCreateRenderPass(device, create, null, handle), "vkCreateRenderPass");
        return handle.get(0);
    }

    /** Creates the fallback matrix buffer, once the context is known to be alive. */

    private void createDescriptorSetLayout(MemoryStack stack, VkDevice device) {
        // The stage flags are deliberately permissive: a descriptor that is statically used by a stage which is not
        // listed in its stageFlags makes the set invalid, while listing a stage that does not use it is harmless.
        // The shader sources are authored in parallel with this class, so permissiveness is the safe choice.
        int stages = VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT;
        // Nine bindings, declared from SET_BINDING_TYPES (indexed by binding number): the region
        // uniforms, the light map, the atlas, the dynamic light block, the shadow map, the per-region
        // offset array and the Tier-A SectionDesc table, factor bases and factor arena. The Tier-A
        // bindings are declared on every terrain layout so the Tier-A pipeline variant needs no
        // second layout; the legacy shaders never statically use them, so an unwritten 6/7/8 is
        // legal on the legacy route.
        VkDescriptorSetLayoutBinding.Buffer bindings =
                VkDescriptorSetLayoutBinding.calloc(SET_BINDING_TYPES.length, stack);
        for (int binding = 0; binding < SET_BINDING_TYPES.length; binding++) {
            bindings.get(binding).binding(binding)
                    .descriptorType(SET_BINDING_TYPES[binding])
                    .descriptorCount(1)
                    .stageFlags(stages);
        }
        VkDescriptorSetLayoutCreateInfo create = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default()
                .pBindings(bindings);
        LongBuffer handle = stack.mallocLong(1);
        check(vkCreateDescriptorSetLayout(device, create, null, handle), "vkCreateDescriptorSetLayout");
        descriptorSetLayout = handle.get(0);
    }

    private void createPipelineLayout(MemoryStack stack, VkDevice device) {
        VkPushConstantRange.Buffer range = VkPushConstantRange.calloc(1, stack);
        range.get(0).stageFlags(VK_SHADER_STAGE_VERTEX_BIT).offset(0).size(PUSH_CONSTANT_BYTES);
        VkPipelineLayoutCreateInfo create = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                .pSetLayouts(stack.longs(descriptorSetLayout))
                .pPushConstantRanges(range);
        LongBuffer handle = stack.mallocLong(1);
        check(vkCreatePipelineLayout(device, create, null, handle), "vkCreatePipelineLayout");
        layout = handle.get(0);
    }

    private void createPipeline(MemoryStack stack, VkDevice device) {
        long vertexModule = 0L;
        long fragmentModule = 0L;
        ByteBuffer vertexCode = null;
        ByteBuffer fragmentCode = null;
        try {
            // SpirvShaders.load hands over a native buffer that the caller owns, so both modules are loaded into
            // locals and released in the finally below, once the driver has copied the code into the modules.
            vertexCode = SpirvShaders.load(this.vertexLayout.vertexModule);
            fragmentCode = SpirvShaders.load(SpirvShaders.SOLID_FRAGMENT);
            vertexModule = createShaderModule(stack, device, vertexCode, "vertex");
            fragmentModule = createShaderModule(stack, device, fragmentCode, "fragment");
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(vertexModule)
                    .pName(stack.UTF8("main"));
            org.lwjgl.vulkan.VkSpecializationMapEntry.Buffer specEntries =
                    org.lwjgl.vulkan.VkSpecializationMapEntry.calloc(1, stack);
            specEntries.get(0).constantID(0).offset(0).size(4);
            org.lwjgl.vulkan.VkSpecializationInfo specialization = org.lwjgl.vulkan.VkSpecializationInfo.calloc(stack)
                    .pMapEntries(specEntries)
                    .pData(stack.malloc(4).putInt(0, this.fragmentDiscard ? 1 : 0));
            stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(fragmentModule)
                    .pName(stack.UTF8("main")).pSpecializationInfo(specialization);

            VkVertexInputBindingDescription.Buffer binding = VkVertexInputBindingDescription.calloc(1, stack);
            binding.get(0).binding(0).stride(this.vertexLayout.stride).inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
            VkVertexInputAttributeDescription.Buffer attributes =
                    VkVertexInputAttributeDescription.calloc(this.vertexLayout.formats.length, stack);
            for (int i = 0; i < this.vertexLayout.formats.length; i++) {
                attributes.get(i).location(i).binding(0)
                        .format(this.vertexLayout.formats[i])
                        .offset(this.vertexLayout.offsets[i]);
            }
            // The chosen layout and shader module have to be visible: the pass's declared stride selects both, and a
            // mismatch between the buffer the mesher filled and the offsets the shader reads shows up as terrain whose
            // colour is unrelated to what the mesh builder packed.
            // The colour element is attribute 1 only on the multi-attribute layouts. The Tier-A
            // layout carries a single attribute (the whole 16-byte vertex as one uvec4, colour
            // packed inside it), so indexing [1] here threw ArrayIndexOutOfBoundsException on
            // every Tier-A pipeline creation: pipelineFor remembered the failure, every terrain
            // pass was skipped as "no pipeline", the Tier-A pass head inside recordRenderPass
            // was never reached and no FACET_TERRAIN_A announce ever printed (Phase 1 gate
            // legs r2/r3, 2026-11-25: no terrain, lastSections=0, announce lines absent).
            int colorOffset = this.vertexLayout.offsets.length > 1 ? this.vertexLayout.offsets[1] : -1;
            int colorFormat = this.vertexLayout.formats.length > 1 ? this.vertexLayout.formats[1] : 0;
            System.out.println("[Facet] FACET_TERRAIN_LAYOUT stride=" + this.vertexLayout.stride + " module=" + this.vertexLayout.vertexModule
                    + " colorOffset=" + colorOffset + " colorFormat=0x"
                    + Integer.toHexString(colorFormat));
            StringBuilder input = new StringBuilder("vertex input stride=" + this.vertexLayout.stride
                    + " module=" + this.vertexLayout.vertexModule);
            for (int i = 0; i < this.vertexLayout.formats.length; i++) {
                input.append(" loc").append(i).append("=fmt").append(this.vertexLayout.formats[i])
                        .append("@").append(this.vertexLayout.offsets[i]);
            }
            vertexInputSummary = input.toString();
            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .pVertexBindingDescriptions(binding)
                    .pVertexAttributeDescriptions(attributes);
            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);
            // Viewport and scissor are dynamic, so the counts are declared but no static values are needed.
            VkPipelineViewportStateCreateInfo viewport = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType$Default().viewportCount(1).scissorCount(1);
            VkPipelineRasterizationStateCreateInfo rasterization = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    // The mesh winding is OpenGL counter-clockwise; see FRONT_FACE for why the negative height
                    // viewport turns that into VK_FRONT_FACE_CLOCKWISE for Vulkan's framebuffer space test.
                    .frontFace(frontFace)
                    .cullMode(blockFaceCulling ? VK_CULL_MODE_BACK_BIT : VK_CULL_MODE_NONE)
                    .depthBiasEnable(false)
                    .lineWidth(1.0f);
            VkPipelineMultisampleStateCreateInfo multisample = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT)
                    .sampleShadingEnable(false)
                    .alphaToCoverageEnable(false)
                    .alphaToOneEnable(false);
            // Isolation switch for one A/B: with the terrain's depth test off, a picture that appears says the
            // loss is in depth (the values, the compare, or the buffer's contents) and a picture that stays black
            // says it is not. Every statically readable candidate had already been excluded by measurement, so the
            // next step has to separate the remaining explanations rather than read more source.
            boolean depth = !NO_TERRAIN_DEPTH;
            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .depthTestEnable(depth)
                    // Depth writes stay enabled for every pass, including translucent, matching the pass contract
                    // used by this backend; the vanilla GL renderer disables them for its translucent layer.
                    .depthWriteEnable(depth && !this.blended) // Minecraft draws its translucent layer with depth writes off
                    // LESS, the vanilla terrain compare (GlStateManager's default 513
                    // persists through the block layers; the game never overrides it).
                    // LESS_OR_EQUAL inverted the winner of exactly coplanar pairs
                    // (ZFIGHT-STATIC-HUNT-2026-11-30 section 1; TerrainDepthFuncContractTest).
                    .depthCompareOp(VK_COMPARE_OP_LESS)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false)
                    .minDepthBounds(0.0f)
                    .maxDepthBounds(1.0f);
            VkPipelineColorBlendAttachmentState.Buffer blendAttachment =
                    VkPipelineColorBlendAttachmentState.calloc(1, stack);
            blendAttachment.get(0)
                    .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                            | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT);
            if (blended) {
                // Standard alpha blending with the separate alpha function Minecraft uses for translucency:
                // src alpha, one minus src alpha for colour, and one, one minus src alpha for alpha.
                blendAttachment.get(0)
                        .blendEnable(true)
                        .srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA)
                        .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                        .colorBlendOp(VK_BLEND_OP_ADD)
                        .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                        .dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                        .alphaBlendOp(VK_BLEND_OP_ADD);
            } else {
                // Explicitly replace, so a disabled blend attachment does not depend on the zero-initialized
                // (ZERO, ZERO) factors that calloc leaves behind.
                blendAttachment.get(0)
                        .blendEnable(false)
                        .srcColorBlendFactor(VK_BLEND_FACTOR_ONE)
                        .dstColorBlendFactor(VK_BLEND_FACTOR_ZERO)
                        .colorBlendOp(VK_BLEND_OP_ADD)
                        .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                        .dstAlphaBlendFactor(VK_BLEND_FACTOR_ZERO)
                        .alphaBlendOp(VK_BLEND_OP_ADD);
            }
            VkPipelineColorBlendStateCreateInfo blend = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .logicOpEnable(false)
                    .pAttachments(blendAttachment);
            VkPipelineDynamicStateCreateInfo dynamic = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkGraphicsPipelineCreateInfo.Buffer create = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            create.get(0).sType$Default()
                    .pStages(stages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewport)
                    .pRasterizationState(rasterization)
                    .pMultisampleState(multisample)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(blend)
                    .pDynamicState(dynamic)
                    .layout(layout)
                    .renderPass(renderPass)
                    .subpass(0)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);
            LongBuffer handle = stack.mallocLong(1);
            check(VulkanContext.createGraphicsPipelines(device, create, handle, "terrain"),
                    "vkCreateGraphicsPipelines(" + passName + ")");
            pipeline = handle.get(0);
        } finally {
            // A shader module is only needed while the pipeline is being created; the pipeline captures the code.
            if (fragmentModule != 0L) {
                vkDestroyShaderModule(device, fragmentModule, null);
            }
            if (vertexModule != 0L) {
                vkDestroyShaderModule(device, vertexModule, null);
            }
            // SpirvShaders.load transfers ownership of its native buffer to the caller, so both modules are
            // released here: after the module exists the driver has its own copy, and on the failure path the code
            // would otherwise leak.
            if (fragmentCode != null) {
                MemoryUtil.memFree(fragmentCode);
            }
            if (vertexCode != null) {
                MemoryUtil.memFree(vertexCode);
            }
        }
    }

    private void createDescriptorPool(MemoryStack stack, VkDevice device) {
        // The pool has to name every descriptor type the set layout uses, or the allocation makes sets of the wrong type
        // (WARNING-CoreValidation-AllocateDescriptorSets-WrongType).
        // Two sets per slot (ordinary and shadow, see SHADOW_MAP_BINDING). Each type's count is the
        // layout's per-set consumption (SET_BINDING_TYPES, via descriptorsPerSet) times the set count,
        // so a binding added to the layout grows the pool with it; sizing storage buffers by hand here
        // is what left the pool at binding 5's single buffer after bindings 6/7/8 joined the layout.
        int setCount = 2 * DESCRIPTOR_SLOTS;
        VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(4, stack);
        sizes.get(0).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC)
                .descriptorCount(poolDescriptorCount(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC, setCount));
        sizes.get(1).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                .descriptorCount(poolDescriptorCount(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, setCount));
        sizes.get(2).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                .descriptorCount(poolDescriptorCount(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, setCount));
        sizes.get(3).type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                .descriptorCount(poolDescriptorCount(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, setCount));
        VkDescriptorPoolCreateInfo create = VkDescriptorPoolCreateInfo.calloc(stack).sType$Default()
                .maxSets(setCount)
                .pPoolSizes(sizes);
        LongBuffer handle = stack.mallocLong(1);
        check(vkCreateDescriptorPool(device, create, null, handle), "vkCreateDescriptorPool");

        descriptorPool = handle.get(0);
        long[] layouts = new long[setCount];
        java.util.Arrays.fill(layouts, descriptorSetLayout);
        LongBuffer sets = stack.mallocLong(setCount);
        VkDescriptorSetAllocateInfo allocate = VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                .descriptorPool(descriptorPool)
                .pSetLayouts(stack.longs(layouts));
        check(vkAllocateDescriptorSets(device, allocate, sets), "vkAllocateDescriptorSets");
        for (int slot = 0; slot < DESCRIPTOR_SLOTS; slot++) {
            this.descriptorSets[slot] = sets.get(slot);
            this.shadowDescriptorSets[slot] = sets.get(DESCRIPTOR_SLOTS + slot);
        }
        org.lwjgl.vulkan.VkSamplerCreateInfo samplerInfo = org.lwjgl.vulkan.VkSamplerCreateInfo.calloc(stack)
                .sType$Default()
                .magFilter(VK_FILTER_NEAREST).minFilter(VK_FILTER_NEAREST)
                .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                .compareEnable(false).minLod(0.0f).maxLod(0.0f);
        LongBuffer samplerHandle = stack.mallocLong(1);
        check(vkCreateSampler(device, samplerInfo, null, samplerHandle), "vkCreateSampler(terrain shadow)");
        this.shadowSampler = samplerHandle.get(0);
    }

    private static long createShaderModule(MemoryStack stack, VkDevice device, ByteBuffer code, String stage) {
        if (code == null || !code.isDirect() || code.remaining() < 4) {
            throw new IllegalStateException("SpirvShaders.load returned no direct SPIR-V byte code for the "
                    + stage + " stage of the terrain shader");
        }
        VkShaderModuleCreateInfo create = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code);
        LongBuffer handle = stack.mallocLong(1);
        check(vkCreateShaderModule(device, create, null, handle), "vkCreateShaderModule(" + stage + ")");
        return handle.get(0);
    }

    private static long queryLimits(VulkanContext context) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceProperties properties = VkPhysicalDeviceProperties.calloc(stack);
            vkGetPhysicalDeviceProperties(context.physicalDevice(), properties);
            return properties.limits().minUniformBufferOffsetAlignment();
        }
    }

    private void requireAlive() {
        if (deleted) {
            throw new IllegalStateException("Terrain pipeline '" + passName + "' was deleted");
        }
    }

    private static void check(int result, String operation) {
        if (result != VK_SUCCESS) {
            throw new IllegalStateException(operation + " returned " + result);
        }
    }
}
