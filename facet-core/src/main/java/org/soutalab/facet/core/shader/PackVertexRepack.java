/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.core.shader;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;

/**
 * Rebuilds one captured Lane 2 draw's vertices in the vertex layout a pack program's
 * pipeline declares - the drawing contract the Lane2Windows wiring resolves per program
 * (Sol ruling, SOL-LANE2WINDOWS-RULING-2026-11-29, prerequisite item).
 *
 * <p>The pack side's vertex input is reflection-derived ({@code PackPipelineFactory}):
 * attributes tightly packed in location order, every scalar four bytes. The captured
 * side is a GL vertex layout ({@link GlVertexLayout}) plus the draw's constant attribute
 * values (GL's current colour / texcoord / lightmap coordinate, which travel outside the
 * vertex buffer for the layouts that lack the element - the entity light map is the
 * measured case: it is set per draw through the texture-unit constant, not per vertex).
 * This class is the pure meeting point: given the captured bytes, the layout id, the GL
 * draw mode and the program's reflected attributes (in packing order), it produces the
 * expanded triangle-list vertex stream the pack pipeline consumes.
 *
 * <p>Attribute identity is by name, across the three vocabularies a converted program can
 * carry: the converter's injected names ({@code iris_Vertex}, {@code iris_Color},
 * {@code iris_MultiTexCoord0/1}, {@code iris_Normal}), the GL builtins they replace
 * ({@code gl_Vertex} and friends) and the Iris aliases packs declare ({@code vaPosition},
 * {@code mc_midTexCoord}, {@code mc_Entity}, {@code at_tangent}). An attribute whose name
 * names nothing here is written as zeros and reported through
 * {@link Result#unknownAttributes()} - a named gap in the census, never a silent guess.
 *
 * <p>Names do not survive the production compile: shaderc's performance optimisation
 * strips every {@code OpName}, so a reflected attribute list arrives with empty names
 * (T0-3). Identity therefore falls back to the converter's fixed location contract -
 * the locations the transformers themselves inject: 0 position, 1 colour, 2 primary UV,
 * 3 lightmap UV, 4 normal, 5 {@code mc_midTexCoord}, 6 {@code mc_Entity}, 10 the
 * {@code iris_Entity} info vector, 13 tangent. The {@code Location} decoration is not
 * stripped, so the fallback
 * resolves exactly the seats the converter pinned; a location outside the contract
 * stays {@code UNKNOWN} and is counted, never guessed. Name resolution runs first, so
 * a caller that still carries names (tests, tooling) sees no behaviour change.
 *
 * <p>Value conventions, each the reading the fixed path already works in:
 * colour bytes are normalised ({@code /255}); normals are signed bytes ({@code /127},
 * clamped); the light map shorts are read as unsigned and carried raw (0..240) -
 * Minecraft's own light coordinate space, the one the terrain path emits and the
 * lightmap texture matrix (scale 1/256, bias 1/32) maps into the lightmap texture.
 * An earlier form normalised them ({@code /65535}) on the theory that the yardstick
 * packs expect a 0..1 coordinate; combined with an identity lightmap matrix that
 * left every Lane 2 draw sampling the lightmap's dark corner (diagnosis T1-1 (1d)).
 * A field a
 * layout does not carry falls back to the draw's constant value, then to the GL default
 * (white colour, zero texcoord, full-bright light map is <em>not</em> a GL default: the
 * constant is what the game set, and only a draw that set nothing gets {@code (0, 0)} -
 * the same black the fixed path would produce).
 *
 * <p>Topology expansion mirrors {@code TopologyIndexEmitter}'s proven sequences (quads
 * as {@code (0,1,2)(0,2,3)}, the strip's alternating winding, the fan about vertex 0),
 * materialised as a duplicated vertex stream so the pack side needs no index buffer.
 * Modes with no triangle equivalent (points, lines) are refused by name through
 * {@link #topologyVertexCount(int, int)} answering {@code -1}.
 */
public final class PackVertexRepack {

    /** The scalar class of one reflected attribute. */
    public enum Scalar {
        FLOAT, UINT, SINT
    }

    /**
     * One reflected attribute of the target program, in pipeline packing order.
     * {@code location} is the attribute's Vulkan location, or -1 when the caller
     * does not know it (name-only callers); it is the identity fallback for the
     * name-stripped modules the production compile produces.
     */
    public record Attribute(String name, int components, Scalar scalar, int location) {

        /** A name-only attribute (no known location). */
        public Attribute(String name, int components, Scalar scalar) {
            this(name, components, scalar, -1);
        }
    }

    /**
     * The draw's constant attribute values (GL current state at the capture seat), each
     * either a full set of components or null when the game never set one this frame.
     */
    public record DrawConstants(float[] color, float[] texCoord, float[] lightmap) {

        public static final DrawConstants NONE = new DrawConstants(null, null, null);
    }

    /**
     * The repacked stream: tightly packed vertices (four bytes per scalar component),
     * the expanded vertex count, the per-vertex stride, a bit mask over the input
     * attribute list marking which attributes a real source filled (versus a default),
     * how many attributes no name here could fill, and how many source vertices the
     * topology expansion dropped as an incomplete final primitive (the GL tail rule:
     * a quad stream's trailing one to three vertices form no quad and are not drawn -
     * counted here, never a reason to refuse the complete primitives).
     */
    public record Result(byte[] vertices, int vertexCount, int strideBytes,
                         long filledMask, int unknownAttributes, int droppedTailVertices) {
    }

    /** GL draw modes, as the recorder's submit seat receives them. */
    public static final int GL_POINTS = 0;
    public static final int GL_LINES = 1;
    public static final int GL_LINE_LOOP = 2;
    public static final int GL_LINE_STRIP = 3;
    public static final int GL_TRIANGLES = 4;
    public static final int GL_TRIANGLE_STRIP = 5;
    public static final int GL_TRIANGLE_FAN = 6;
    public static final int GL_QUADS = 7;
    public static final int GL_QUAD_STRIP = 8;
    public static final int GL_POLYGON = 9;

    private enum Semantic {
        POSITION, COLOR, TEXCOORD, LIGHTMAP, NORMAL, MID_TEXCOORD, ENTITY_ID, ENTITY_INFO,
        TANGENT, UNKNOWN
    }

    private static Semantic semanticOf(String name) {
        if (name == null) {
            return Semantic.UNKNOWN;
        }
        return switch (name) {
            case "iris_Vertex", "gl_Vertex", "vaPosition" -> Semantic.POSITION;
            case "iris_Color", "gl_Color", "vaColor" -> Semantic.COLOR;
            case "iris_MultiTexCoord0", "gl_MultiTexCoord0", "vaUV0", "vaUV" -> Semantic.TEXCOORD;
            case "iris_MultiTexCoord1", "gl_MultiTexCoord1", "vaUV1" -> Semantic.LIGHTMAP;
            case "iris_Normal", "gl_Normal", "vaNormal" -> Semantic.NORMAL;
            case "mc_midTexCoord" -> Semantic.MID_TEXCOORD;
            case "mc_Entity" -> Semantic.ENTITY_ID;
            case "iris_Entity", "iris_InstEntity" -> Semantic.ENTITY_INFO;
            case "at_tangent", "iris_Tangent" -> Semantic.TANGENT;
            default -> Semantic.UNKNOWN;
        };
    }

    /**
     * The converter's fixed location contract: the identity of a name-stripped
     * attribute, resolved from its surviving {@code Location} decoration. The
     * seats are held by construction - the transformers inject 0-4 and 10 with
     * explicit locations, and the pack lowering pins the attributes packs
     * declare themselves (5 mc_midTexCoord, 6 mc_Entity, 13 at_tangent) by name
     * before any free assignment. Locations outside the contract stay UNKNOWN.
     */
    private static Semantic semanticOfLocation(int location) {
        return switch (location) {
            case 0 -> Semantic.POSITION;
            case 1 -> Semantic.COLOR;
            case 2 -> Semantic.TEXCOORD;
            case 3 -> Semantic.LIGHTMAP;
            case 4 -> Semantic.NORMAL;
            case 5 -> Semantic.MID_TEXCOORD;
            case 6 -> Semantic.ENTITY_ID;
            case 10 -> Semantic.ENTITY_INFO;
            case 13 -> Semantic.TANGENT;
            default -> Semantic.UNKNOWN;
        };
    }

    /** Name first; the location contract only for a name that names nothing. */
    private static Semantic semanticOf(Attribute attribute) {
        Semantic byName = semanticOf(attribute.name());
        return byName != Semantic.UNKNOWN ? byName : semanticOfLocation(attribute.location());
    }

    /**
     * {@return how many triangle-list vertices the expansion of {@code vertexCount}
     * source vertices under {@code drawMode} produces, or {@code -1} when the mode has
     * no triangle equivalent the pack pipelines can draw}.
     */
    public static int topologyVertexCount(int drawMode, int vertexCount) {
        if (vertexCount <= 0) {
            return 0;
        }
        return switch (drawMode) {
            case GL_TRIANGLES -> vertexCount - (vertexCount % 3);
            // GL draws the complete quads and drops the incomplete final one,
            // exactly as GL_TRIANGLES drops its tail; fewer than four vertices
            // form no quad at all and stay refused.
            case GL_QUADS -> vertexCount >= 4 ? (vertexCount / 4) * 6 : -1;
            case GL_TRIANGLE_STRIP, GL_TRIANGLE_FAN, GL_POLYGON ->
                    vertexCount >= 3 ? (vertexCount - 2) * 3 : -1;
            case GL_QUAD_STRIP -> vertexCount >= 4 ? ((vertexCount - 2) / 2) * 6 : -1;
            default -> -1;
        };
    }

    /**
     * How many source vertices the topology expansion leaves undrawn: the tail of
     * an incomplete final primitive, the vertices GL itself would not draw. Strip,
     * fan and polygon modes consume every vertex; the floored modes drop their
     * remainder.
     */
    private static int droppedTailVertices(int drawMode, int vertexCount) {
        return switch (drawMode) {
            case GL_TRIANGLES -> vertexCount % 3;
            case GL_QUADS -> vertexCount % 4;
            case GL_QUAD_STRIP -> vertexCount >= 4 ? (vertexCount - 2) % 2 : 0;
            default -> 0;
        };
    }

    /** Writes the source-vertex index of expanded vertex {@code out} (the emitter's sequences). */
    private static int expandedIndex(int drawMode, int vertexCount, int out) {
        return switch (drawMode) {
            case GL_TRIANGLES, GL_QUADS -> {
                // Quads expand per quad as (0,1,2)(0,2,3); triangles are the identity.
                if (drawMode == GL_TRIANGLES) {
                    yield out;
                }
                int quad = out / 6;
                int within = out % 6;
                int pick = switch (within) {
                    case 0 -> 0;
                    case 1 -> 1;
                    case 2 -> 2;
                    case 3 -> 0;
                    case 4 -> 2;
                    default -> 3;
                };
                yield quad * 4 + pick;
            }
            case GL_TRIANGLE_FAN, GL_POLYGON -> {
                int tri = out / 3;
                int within = out % 3;
                yield within == 0 ? 0 : tri + within;
            }
            case GL_TRIANGLE_STRIP -> {
                int tri = out / 3;
                int within = out % 3;
                if ((tri & 1) == 0) {
                    yield tri + within;
                }
                // Odd triangles swap the first two vertices (the emitter's winding rule).
                yield tri + (within == 0 ? 1 : within == 1 ? 0 : 2);
            }
            case GL_QUAD_STRIP -> {
                int quad = out / 6;
                int within = out % 6;
                int a = quad * 2;
                int pick = switch (within) {
                    case 0 -> a;
                    case 1 -> a + 1;
                    case 2 -> a + 3;
                    case 3 -> a;
                    case 4 -> a + 3;
                    default -> a + 2;
                };
                yield pick;
            }
            default -> -1;
        };
    }

    /**
     * Repacks one captured draw. Returns null when the layout id is unknown or the draw
     * mode has no triangle expansion; the caller counts both as named skips.
     *
     * @param source      the captured vertex bytes (at least {@code stride * vertexCount})
     * @param formatId    the GL layout id of the captured vertices
     * @param vertexCount how many source vertices the draw carried
     * @param drawMode    the GL draw mode the draw was submitted with
     * @param attributes  the target program's reflected attributes, in packing order
     * @param entityId    the draw's entity/block id for {@code mc_Entity} (-1 when none)
     * @param constants   the draw's constant attribute values (never null; use
     *                    {@link DrawConstants#NONE})
     */
    private static final ValueLayout.OfFloat LE_FLOAT =
            ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfInt LE_INT =
            ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle VH_FLOAT_LE =
            MethodHandles.byteArrayViewVarHandle(float[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle VH_SHORT_LE =
            MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.LITTLE_ENDIAN);
    private static final ThreadLocal<RepackScratch> SCRATCH =
            ThreadLocal.withInitial(RepackScratch::new);

    private static float getFloatLE(byte[] src, int offset) {
        return (float) VH_FLOAT_LE.get(src, offset);
    }

    private static short getShortLE(byte[] src, int offset) {
        return (short) VH_SHORT_LE.get(src, offset);
    }

    public static Result repackExpanded(byte[] source, int formatId, int vertexCount,
                                        int drawMode, List<Attribute> attributes,
                                        int entityId, DrawConstants constants) {
        GlVertexLayout.Layout layout = GlVertexLayout.layout(formatId);
        int expanded = topologyVertexCount(drawMode, vertexCount);
        if (layout == null || expanded < 0 || source == null
                || source.length < (long) layout.strideBytes() * vertexCount) {
            return null;
        }
        int stride = expandedStrideBytes(attributes);
        if (stride == 0) {
            return null;
        }
        byte[] outBytes = new byte[stride * Math.max(expanded, 0)];
        long[] outcome = new long[2];
        fillExpanded(source, MemorySegment.ofArray(outBytes), 0L, layout, expanded,
                attributes, entityId, constants, drawMode, vertexCount, outcome);
        return new Result(outBytes, expanded, stride, outcome[0], (int) outcome[1],
                droppedTailVertices(drawMode, vertexCount));
    }

    /** The packed byte stride of one expanded vertex under {@code attributes} (0 when empty). */
    public static int expandedStrideBytes(List<Attribute> attributes) {
        int stride = 0;
        for (int i = 0, n = attributes.size(); i < n; i++) {
            stride += Math.max(1, Math.min(attributes.get(i).components(), 4)) * 4;
        }
        return stride;
    }

    /**
     * The byte size of one draw's expanded vertices, or -1 when the draw mode
     * has no triangle expansion or the attribute list packs to nothing: the
     * size a caller must reserve before {@link #repackExpandedInto} can write
     * without an intermediate array (pack conversion audit P0-4: the window
     * staging's mapped segment is the repack's only destination).
     */
    public static long expandedByteSize(int drawMode, int vertexCount,
                                        List<Attribute> attributes) {
        int expanded = topologyVertexCount(drawMode, vertexCount);
        int stride = expandedStrideBytes(attributes);
        if (expanded < 0 || stride == 0) {
            return -1L;
        }
        return (long) stride * expanded;
    }

    /**
     * As {@link #repackExpanded}, writing the expanded vertices straight into
     * {@code target} at {@code targetOffset} instead of a fresh array: the
     * same validation, the same bytes. Returns the expanded vertex count, or
     * -1 on any refusal {@code repackExpanded} would answer with null, and
     * when the target cannot hold the expanded bytes.
     */
    public static int repackExpandedInto(byte[] source, int formatId, int vertexCount,
                                         int drawMode, List<Attribute> attributes,
                                         int entityId, DrawConstants constants,
                                         MemorySegment target, long targetOffset) {
        GlVertexLayout.Layout layout = GlVertexLayout.layout(formatId);
        int expanded = topologyVertexCount(drawMode, vertexCount);
        if (layout == null || expanded < 0 || source == null || target == null
                || source.length < (long) layout.strideBytes() * vertexCount) {
            return -1;
        }
        int stride = expandedStrideBytes(attributes);
        long byteSize = (long) stride * Math.max(expanded, 0);
        if (stride == 0 || targetOffset < 0
                || byteSize > target.byteSize() - targetOffset) {
            return -1;
        }
        fillExpanded(source, target, targetOffset, layout, expanded, attributes,
                entityId, constants, drawMode, vertexCount, null);
        return expanded;
    }

    /**
     * The shared fill of both repack forms: reads the captured vertices from
     * {@code src} and writes the expanded triangle list directly into
     * {@code target} starting at {@code targetOffset}. When {@code outcome} is
     * non-null it receives the filled-attribute mask and the unknown-attribute
     * count the array form reports in its result.
     */
    private static void fillExpanded(byte[] src, MemorySegment target, long targetOffset,
                                     GlVertexLayout.Layout layout, int expanded,
                                     List<Attribute> attributes, int entityId,
                                     DrawConstants constants, int drawMode,
                                     int vertexCount, long[] outcome) {
        int attrCount = attributes.size();
        RepackScratch scratch = SCRATCH.get();
        scratch.ensureAttributes(attrCount);
        Semantic[] semantics = scratch.semantics;
        int[] compCounts = scratch.components;
        Scalar[] scalars = scratch.scalars;

        // Resolve GL vertex layout fields once outside the vertex loop.
        int srcStride = layout.strideBytes();
        GlVertexLayout.FieldSpec colorSpec = layout.field(GlVertexLayout.Field.COLOR);
        GlVertexLayout.FieldSpec texSpec = layout.field(GlVertexLayout.Field.TEXCOORD);
        GlVertexLayout.FieldSpec lightmapSpec = layout.field(GlVertexLayout.Field.LIGHTMAP);
        GlVertexLayout.FieldSpec normalSpec = layout.field(GlVertexLayout.Field.NORMAL);
        int colorOff = colorSpec != null ? colorSpec.offsetBytes() : -1;
        int texOff = texSpec != null ? texSpec.offsetBytes() : -1;
        int lightmapOff = lightmapSpec != null ? lightmapSpec.offsetBytes() : -1;
        int normalOff = normalSpec != null ? normalSpec.offsetBytes() : -1;
        boolean normalFloat = normalSpec != null
                && normalSpec.storage() == GlVertexLayout.Storage.FLOAT32;

        float[] constColor = constants.color();
        float[] constTex = constants.texCoord();
        float[] constLightmap = constants.lightmap();

        long filledMask = 0L;
        int unknown = 0;
        boolean hasMid = false;
        boolean hasTangent = false;
        for (int i = 0; i < attrCount; i++) {
            Attribute attribute = attributes.get(i);
            Semantic sem = semanticOf(attribute);
            semantics[i] = sem;
            compCounts[i] = Math.max(1, Math.min(attribute.components(), 4));
            scalars[i] = attribute.scalar();
            if (sem == Semantic.UNKNOWN) {
                unknown++;
            } else if (sourceAvailable(sem, colorOff >= 0, texOff >= 0, lightmapOff >= 0,
                    normalOff >= 0, constColor, constTex, constLightmap)) {
                filledMask |= (1L << i);
            }
            if (sem == Semantic.MID_TEXCOORD) {
                hasMid = true;
            } else if (sem == Semantic.TANGENT) {
                hasTangent = true;
            }
        }

        // Per-call caches for the two semantics whose value repeats across expanded
        // vertices (earlyS7 rank 7): a quad's MID_TEXCOORD centroid is one value for
        // all six expanded vertices of the quad, and a TANGENT's triangle frame (raw
        // T/B and geometric normal) is one value for the whole triangle - only the
        // orthogonalisation against each vertex's own smooth normal stays per vertex.
        if (hasMid && drawMode == GL_QUADS && vertexCount >= 4) {
            scratch.prepareMidCache(vertexCount / 4);
        }
        boolean useTangentCache = hasTangent && vertexCount > 0 && vertexCount < (1 << 21);
        if (useTangentCache) {
            scratch.resetTangentCache();
        }

        float[] attrOut = scratch.attrScratch;
        long outPos = targetOffset;
        for (int v = 0; v < expanded; v++) {
            int sourceVertex = expandedIndex(drawMode, vertexCount, v);
            int sourceBase = sourceVertex * srcStride;
            for (int i = 0; i < attrCount; i++) {
                Semantic sem = semantics[i];
                int components = compCounts[i];
                Scalar scalar = scalars[i];
                // ENTITY_ID as an integer scalar must carry the id bit-exact, not rounded
                // through a float (ids above 2^24 would lose bits); write it directly.
                if (sem == Semantic.ENTITY_ID && scalar != Scalar.FLOAT) {
                    for (int c = 0; c < components; c++) {
                        target.set(LE_INT, outPos, c == 0 ? entityId : 0);
                        outPos += 4L;
                    }
                    continue;
                }
                readSemantic(sem, src, srcStride, colorOff, texOff, lightmapOff,
                        normalOff, normalFloat, sourceBase, sourceVertex, v,
                        drawMode, vertexCount, entityId, constColor, constTex,
                        constLightmap, useTangentCache, attrOut, scratch);
                if (scalar == Scalar.FLOAT) {
                    for (int c = 0; c < components; c++) {
                        target.set(LE_FLOAT, outPos, attrOut[c]);
                        outPos += 4L;
                    }
                } else {
                    for (int c = 0; c < components; c++) {
                        target.set(LE_INT, outPos, Math.round(attrOut[c]));
                        outPos += 4L;
                    }
                }
            }
        }
        if (outcome != null) {
            outcome[0] = filledMask;
            outcome[1] = unknown;
        }
    }

    private static boolean sourceAvailable(Semantic semantic,
                                           boolean hasColor, boolean hasTex,
                                           boolean hasLightmap, boolean hasNormal,
                                           float[] constColor, float[] constTex,
                                           float[] constLightmap) {
        return switch (semantic) {
            case POSITION -> true;
            case COLOR -> hasColor || constColor != null;
            case TEXCOORD -> hasTex || constTex != null;
            case LIGHTMAP -> hasLightmap || constLightmap != null;
            case NORMAL -> hasNormal;
            case MID_TEXCOORD -> hasTex || constTex != null;
            case TANGENT -> hasTex;
            case ENTITY_ID, ENTITY_INFO -> true;
            case UNKNOWN -> false;
        };
    }

    /** Reads one semantic field of one source vertex into {@code out} (4 components). */
    private static void readSemantic(Semantic semantic, byte[] src, int srcStride,
                                     int colorOff, int texOff, int lightmapOff,
                                     int normalOff, boolean normalFloat,
                                     int sourceBase, int sourceVertex, int expandedVertex,
                                     int drawMode, int vertexCount, int entityId,
                                     float[] constColor, float[] constTex,
                                     float[] constLightmap, boolean useTangentCache,
                                     float[] out, RepackScratch scratch) {
        out[0] = 0.0f;
        out[1] = 0.0f;
        out[2] = 0.0f;
        out[3] = 0.0f;
        switch (semantic) {
            case POSITION -> {
                out[0] = getFloatLE(src, sourceBase);
                out[1] = getFloatLE(src, sourceBase + 4);
                out[2] = getFloatLE(src, sourceBase + 8);
                out[3] = 1.0f;
            }
            case COLOR -> {
                if (colorOff >= 0) {
                    int base = sourceBase + colorOff;
                    out[0] = (src[base] & 0xFF) / 255.0f;
                    out[1] = (src[base + 1] & 0xFF) / 255.0f;
                    out[2] = (src[base + 2] & 0xFF) / 255.0f;
                    out[3] = (src[base + 3] & 0xFF) / 255.0f;
                } else if (constColor != null) {
                    System.arraycopy(constColor, 0, out, 0, Math.min(4, constColor.length));
                    if (constColor.length < 4) {
                        // GL fills the components a constant does not carry with
                        // (0, 0, 1): the unwritten components keep the zero
                        // initialisation above, and alpha is 1 - a colour constant
                        // of three components must not fall to the fully
                        // transparent alpha 0 the zero fill alone would leave.
                        out[3] = 1.0f;
                    }
                } else {
                    out[0] = 1.0f;
                    out[1] = 1.0f;
                    out[2] = 1.0f;
                    out[3] = 1.0f;
                }
            }
            case TEXCOORD -> readTexCoord(src, texOff, sourceBase, constTex, out);
            case LIGHTMAP -> {
                if (lightmapOff >= 0) {
                    // Raw Minecraft light values (0..240), the space the terrain
                    // path emits and the constants below already travel in; the
                    // lightmap texture matrix performs the only normalisation.
                    int base = sourceBase + lightmapOff;
                    out[0] = getShortLE(src, base) & 0xFFFF;
                    out[1] = getShortLE(src, base + 2) & 0xFFFF;
                } else if (constLightmap != null) {
                    out[0] = constLightmap[0];
                    out[1] = constLightmap.length > 1 ? constLightmap[1] : 0.0f;
                }
                // The lightmap texture matrix is applied to this attribute as
                // matrix * vec4(lm, 0, 1) everywhere it is consumed (the GL
                // default w, and the form the transformer's own substitutions
                // write); a zero w would drop the matrix's bias column and
                // with it the texel-centre offset the matrix exists for.
                out[3] = 1.0f;
            }
            case NORMAL -> {
                if (normalOff >= 0) {
                    int base = sourceBase + normalOff;
                    if (normalFloat) {
                        out[0] = getFloatLE(src, base);
                        out[1] = getFloatLE(src, base + 4);
                        out[2] = getFloatLE(src, base + 8);
                    } else {
                        for (int c = 0; c < 3; c++) {
                            float value = src[base + c] / 127.0f;
                            out[c] = Math.max(-1.0f, Math.min(1.0f, value));
                        }
                    }
                }
            }
            case MID_TEXCOORD -> {
                // The quad's own centroid where the draw is a quad stream (the value the
                // attribute names); the vertex's own coordinate everywhere else. The
                // centroid is computed once per quad and cached in the call's scratch:
                // all six expanded vertices of a quad read the same two floats. The
                // gate is vertexCount >= 4 (audit435's form): expansion only emits
                // vertices of complete quads, so the centroid is well-defined for
                // every emitted vertex even when the stream's tail vertices form
                // no quad and are dropped.
                if (drawMode == GL_QUADS && vertexCount >= 4) {
                    int quad = sourceVertex / 4;
                    if (!scratch.midFilled[quad]) {
                        int quadBase = quad * 4;
                        float acc0 = 0.0f;
                        float acc1 = 0.0f;
                        float[] uvScratch = scratch.uvScratch;
                        for (int k = 0; k < 4; k++) {
                            uvScratch[0] = 0.0f;
                            uvScratch[1] = 0.0f;
                            readTexCoord(src, texOff, (quadBase + k) * srcStride,
                                    constTex, uvScratch);
                            acc0 += uvScratch[0];
                            acc1 += uvScratch[1];
                        }
                        scratch.midCentroids[quad * 2] = acc0 / 4.0f;
                        scratch.midCentroids[quad * 2 + 1] = acc1 / 4.0f;
                        scratch.midFilled[quad] = true;
                    }
                    out[0] = scratch.midCentroids[quad * 2];
                    out[1] = scratch.midCentroids[quad * 2 + 1];
                } else {
                    readTexCoord(src, texOff, sourceBase, constTex, out);
                }
            }
            case ENTITY_ID -> {
                // The float view of the id; integer scalars are written bit-exact by
                // the caller, so ids above 2^24 keep their bits there.
                out[0] = entityId;
            }
            case ENTITY_INFO -> {
                // The converter's iris_Entity vector: the vertex stage decodes
                // round(component * 65535) with 65535 itself meaning "no id", so the
                // entity id travels normalised and the two ids the repack does not
                // carry (block entity, rendered item) are written as the none seat.
                out[0] = entityId < 0 ? 1.0f : entityId / 65535.0f;
                out[1] = 1.0f;
                out[2] = 1.0f;
                out[3] = 1.0f;
            }
            case TANGENT -> {
                // A per-triangle tangent from positions and UVs where both exist;
                // a named normal-orthogonal fallback otherwise (see computeTangent).
                computeTangent(src, srcStride, texOff, normalOff, normalFloat,
                        expandedVertex, sourceVertex, drawMode, vertexCount,
                        useTangentCache, scratch, out);
            }
            case UNKNOWN -> {
            }
        }
    }

    private static void readTexCoord(byte[] src, int texOff, int sourceBase,
                                     float[] constTex, float[] out) {
        if (texOff >= 0) {
            int base = sourceBase + texOff;
            out[0] = getFloatLE(src, base);
            out[1] = getFloatLE(src, base + 4);
        } else if (constTex != null) {
            out[0] = constTex[0];
            out[1] = constTex.length > 1 ? constTex[1] : 0.0f;
        }
        // A texture coordinate's w is 1 (the GL default and the value the fixed path
        // works in); leaving the zero-initialised 0 here would collapse every
        // projective or w-divided lookup the pack performs on this attribute.
        out[3] = 1.0f;
    }

    /**
     * The tangent of one expanded vertex (Neon at_tangent ruling, Wave 3), computed
     * from the expanded triangle the vertex belongs to: {@code T} and {@code B} come
     * from the triangle's position/UV Jacobian, {@code T} is Gram-Schmidt
     * orthogonalised against the vertex normal {@code N} (the layout's smooth normal
     * when it carries one, else the triangle's geometric normal), and {@code w} is
     * the handedness the packs' TBN reconstruction
     * ({@code cross(T, N) * w} parallel to {@code +B}) requires:
     * {@code w = -1} exactly when {@code (T x N) . B < 0}.
     */
    private static void computeTangent(byte[] src, int srcStride, int texOff,
                                       int normalOff, boolean normalFloat,
                                       int expandedVertex, int sourceVertex,
                                       int drawMode, int vertexCount,
                                       boolean useTangentCache, RepackScratch scratch,
                                       float[] out) {
        float[] normalScratch = scratch.normalScratch;
        boolean hasVertexNormal = readVertexNormal(src, srcStride, normalOff, normalFloat,
                sourceVertex, normalScratch);
        boolean resolved = false;
        if (texOff >= 0) {
            int tri = expandedVertex / 3;
            resolved = tangentFromTriangle(scratch, useTangentCache, src, srcStride, texOff,
                    expandedIndex(drawMode, vertexCount, tri * 3),
                    expandedIndex(drawMode, vertexCount, tri * 3 + 1),
                    expandedIndex(drawMode, vertexCount, tri * 3 + 2),
                    hasVertexNormal, normalScratch, out);
            if (!resolved && drawMode == GL_QUADS) {
                // One triangle of the quad is degenerate (a repeated corner or
                // collapsed UVs); the quad's other triangle spans the same face.
                int quadBase = (tri / 2) * 4;
                resolved = (tri & 1) == 0
                        ? tangentFromTriangle(scratch, useTangentCache, src, srcStride, texOff,
                                quadBase, quadBase + 2, quadBase + 3,
                                hasVertexNormal, normalScratch, out)
                        : tangentFromTriangle(scratch, useTangentCache, src, srcStride, texOff,
                                quadBase, quadBase + 1, quadBase + 2,
                                hasVertexNormal, normalScratch, out);
            }
        }
        if (!resolved) {
            fallbackTangent(src, srcStride, expandedVertex, drawMode, vertexCount,
                    hasVertexNormal, normalScratch, scratch.geoNormalScratch, out);
        }
    }

    private static final byte FRAME_VALID_WITH_GEO = 1;
    private static final byte FRAME_VALID_NO_GEO = 2;
    private static final byte FRAME_DEGENERATE = 3;

    private static boolean tangentFromTriangle(RepackScratch scratch, boolean useCache,
                                               byte[] src, int srcStride, int texOff,
                                               int i0, int i1, int i2,
                                               boolean hasVertexNormal, float[] vertexNormal,
                                               float[] out) {
        float tx, ty, tz, bx, by, bz;
        boolean hasGeoNormal;
        float gx = 0.0f, gy = 0.0f, gz = 0.0f;

        if (useCache) {
            long key = ((long) i0 << 42) | ((long) i1 << 21) | (long) i2;
            int slot = scratch.findTangentSlot(key);
            if (slot < 0) {
                float[] frameTmp = scratch.frameScratch;
                byte state = computeTriangleFrame(src, srcStride, texOff, i0, i1, i2, frameTmp);
                slot = scratch.insertTangentSlot(key, state, frameTmp);
            }
            byte state = scratch.tangentStates[slot];
            if (state == FRAME_DEGENERATE) {
                return false;
            }
            int base = slot * 9;
            float[] data = scratch.tangentData;
            tx = data[base];
            ty = data[base + 1];
            tz = data[base + 2];
            bx = data[base + 3];
            by = data[base + 4];
            bz = data[base + 5];
            hasGeoNormal = state == FRAME_VALID_WITH_GEO;
            if (hasGeoNormal) {
                gx = data[base + 6];
                gy = data[base + 7];
                gz = data[base + 8];
            }
        } else {
            float[] frameTmp = scratch.frameScratch;
            byte state = computeTriangleFrame(src, srcStride, texOff, i0, i1, i2, frameTmp);
            if (state == FRAME_DEGENERATE) {
                return false;
            }
            tx = frameTmp[0];
            ty = frameTmp[1];
            tz = frameTmp[2];
            bx = frameTmp[3];
            by = frameTmp[4];
            bz = frameTmp[5];
            hasGeoNormal = state == FRAME_VALID_WITH_GEO;
            if (hasGeoNormal) {
                gx = frameTmp[6];
                gy = frameTmp[7];
                gz = frameTmp[8];
            }
        }

        float nx, ny, nz;
        if (hasVertexNormal) {
            nx = vertexNormal[0];
            ny = vertexNormal[1];
            nz = vertexNormal[2];
        } else if (hasGeoNormal) {
            nx = gx;
            ny = gy;
            nz = gz;
        } else {
            return false;
        }

        float dotNT = nx * tx + ny * ty + nz * tz;
        float ox = tx - nx * dotNT;
        float oy = ty - ny * dotNT;
        float oz = tz - nz * dotNT;
        float orthoLengthSq = ox * ox + oy * oy + oz * oz;
        if (orthoLengthSq < 1.0e-12f) {
            return false;
        }
        float inv = 1.0f / (float) Math.sqrt(orthoLengthSq);
        float rtX = ox * inv;
        float rtY = oy * inv;
        float rtZ = oz * inv;
        float cx = rtY * nz - rtZ * ny;
        float cy = rtZ * nx - rtX * nz;
        float cz = rtX * ny - rtY * nx;
        float w = cx * bx + cy * by + cz * bz < 0.0f ? -1.0f : 1.0f;
        out[0] = rtX;
        out[1] = rtY;
        out[2] = rtZ;
        out[3] = w;
        return true;
    }

    /**
     * Computes one triangle's vertex-independent tangent frame into {@code out9}
     * ({@code [tx, ty, tz, bx, by, bz, gx, gy, gz]}) and returns its state byte.
     */
    private static byte computeTriangleFrame(byte[] src, int srcStride, int texOff,
                                             int i0, int i1, int i2, float[] out9) {
        int b0 = i0 * srcStride;
        int b1 = i1 * srcStride;
        int b2 = i2 * srcStride;
        float p0x = getFloatLE(src, b0);
        float p0y = getFloatLE(src, b0 + 4);
        float p0z = getFloatLE(src, b0 + 8);
        float p1x = getFloatLE(src, b1);
        float p1y = getFloatLE(src, b1 + 4);
        float p1z = getFloatLE(src, b1 + 8);
        float p2x = getFloatLE(src, b2);
        float p2y = getFloatLE(src, b2 + 4);
        float p2z = getFloatLE(src, b2 + 8);

        float e1x = p1x - p0x, e1y = p1y - p0y, e1z = p1z - p0z;
        float e2x = p2x - p0x, e2y = p2y - p0y, e2z = p2z - p0z;

        float u0 = getFloatLE(src, b0 + texOff);
        float v0 = getFloatLE(src, b0 + texOff + 4);
        float d1x = getFloatLE(src, b1 + texOff) - u0;
        float d1y = getFloatLE(src, b1 + texOff + 4) - v0;
        float d2x = getFloatLE(src, b2 + texOff) - u0;
        float d2y = getFloatLE(src, b2 + texOff + 4) - v0;

        float det = d1x * d2y - d2x * d1y;
        if (Math.abs(det) < 1.0e-12f) {
            return FRAME_DEGENERATE;
        }
        float r = 1.0f / det;
        out9[0] = (e1x * d2y - e2x * d1y) * r;
        out9[1] = (e1y * d2y - e2y * d1y) * r;
        out9[2] = (e1z * d2y - e2z * d1y) * r;
        out9[3] = (-e1x * d2x + e2x * d1x) * r;
        out9[4] = (-e1y * d2x + e2y * d1x) * r;
        out9[5] = (-e1z * d2x + e2z * d1x) * r;

        float gx = e1y * e2z - e1z * e2y;
        float gy = e1z * e2x - e1x * e2z;
        float gz = e1x * e2y - e1y * e2x;
        float lengthSq = gx * gx + gy * gy + gz * gz;
        if (lengthSq < 1.0e-12f) {
            return FRAME_VALID_NO_GEO;
        }
        float inv = 1.0f / (float) Math.sqrt(lengthSq);
        out9[6] = gx * inv;
        out9[7] = gy * inv;
        out9[8] = gz * inv;
        return FRAME_VALID_WITH_GEO;
    }

    /**
     * Reusable per-thread scratch and caches for {@link #fillExpanded}: eliminates
     * per-draw allocations for attribute metadata arrays, scratch vectors, quad
     * centroid caches, and triangle tangent frame caches.
     */
    private static final class RepackScratch {
        Semantic[] semantics = new Semantic[16];
        int[] components = new int[16];
        Scalar[] scalars = new Scalar[16];
        final float[] attrScratch = new float[4];
        final float[] uvScratch = new float[4];
        final float[] normalScratch = new float[3];
        final float[] geoNormalScratch = new float[3];
        final float[] frameScratch = new float[9];

        float[] midCentroids;
        boolean[] midFilled;

        // Open-addressed primitive table for triangle tangent frames, cleared in O(1)
        // via generation counter.
        long[] tangentKeys;
        int[] tangentGens;
        byte[] tangentStates;
        float[] tangentData;
        int tangentGen;
        int tangentCount;

        void ensureAttributes(int count) {
            if (count > semantics.length) {
                int next = Math.max(count, semantics.length * 2);
                semantics = new Semantic[next];
                components = new int[next];
                scalars = new Scalar[next];
            }
        }

        void prepareMidCache(int quadCount) {
            if (midCentroids == null || midFilled.length < quadCount) {
                int cap = Math.max(quadCount, midFilled == null ? 64 : midFilled.length * 2);
                midCentroids = new float[cap * 2];
                midFilled = new boolean[cap];
            }
            Arrays.fill(midFilled, 0, quadCount, false);
        }

        void resetTangentCache() {
            if (tangentKeys == null) {
                initTangentTable(64);
            }
            tangentCount = 0;
            tangentGen++;
            if (tangentGen == 0) {
                Arrays.fill(tangentGens, 0);
                tangentGen = 1;
            }
        }

        private void initTangentTable(int capacity) {
            tangentKeys = new long[capacity];
            tangentGens = new int[capacity];
            tangentStates = new byte[capacity];
            tangentData = new float[capacity * 9];
            tangentGen = 1;
            tangentCount = 0;
        }

        private static int hashSlot(long key, int mask) {
            long h = key;
            h ^= h >>> 33;
            h *= 0xff51afd7ed558ccdL;
            h ^= h >>> 33;
            return (int) h & mask;
        }

        int findTangentSlot(long key) {
            int mask = tangentKeys.length - 1;
            int slot = hashSlot(key, mask);
            int gen = tangentGen;
            while (tangentGens[slot] == gen) {
                if (tangentKeys[slot] == key) {
                    return slot;
                }
                slot = (slot + 1) & mask;
            }
            return -1;
        }

        int insertTangentSlot(long key, byte state, float[] frame9) {
            if ((tangentCount + 1) * 3 > tangentKeys.length * 2) {
                growTangentTable();
            }
            int mask = tangentKeys.length - 1;
            int slot = hashSlot(key, mask);
            int gen = tangentGen;
            while (tangentGens[slot] == gen) {
                if (tangentKeys[slot] == key) {
                    break;
                }
                slot = (slot + 1) & mask;
            }
            if (tangentGens[slot] != gen) {
                tangentCount++;
            }
            tangentKeys[slot] = key;
            tangentGens[slot] = gen;
            tangentStates[slot] = state;
            if (state != FRAME_DEGENERATE) {
                System.arraycopy(frame9, 0, tangentData, slot * 9, 9);
            }
            return slot;
        }

        private void growTangentTable() {
            long[] oldKeys = tangentKeys;
            int[] oldGens = tangentGens;
            byte[] oldStates = tangentStates;
            float[] oldData = tangentData;
            int gen = tangentGen;
            int newCap = oldKeys.length * 2;
            int newMask = newCap - 1;
            long[] newKeys = new long[newCap];
            int[] newGens = new int[newCap];
            byte[] newStates = new byte[newCap];
            float[] newData = new float[newCap * 9];
            for (int i = 0; i < oldKeys.length; i++) {
                if (oldGens[i] != gen) {
                    continue;
                }
                long k = oldKeys[i];
                int slot = hashSlot(k, newMask);
                while (newGens[slot] == gen) {
                    slot = (slot + 1) & newMask;
                }
                newKeys[slot] = k;
                newGens[slot] = gen;
                newStates[slot] = oldStates[i];
                if (oldStates[i] != FRAME_DEGENERATE) {
                    System.arraycopy(oldData, i * 9, newData, slot * 9, 9);
                }
            }
            tangentKeys = newKeys;
            tangentGens = newGens;
            tangentStates = newStates;
            tangentData = newData;
        }
    }

    /**
     * The named fallback when no triangle tangent exists: a unit vector orthogonal
     * to the normal - the vertex's own smooth normal, else its expanded triangle's
     * geometric normal - with {@code w = +1}.
     */
    private static void fallbackTangent(byte[] src, int srcStride, int expandedVertex,
                                        int drawMode, int vertexCount,
                                        boolean hasNormal, float[] normal,
                                        float[] geoScratch, float[] out) {
        float nx, ny, nz;
        if (hasNormal) {
            nx = normal[0];
            ny = normal[1];
            nz = normal[2];
        } else {
            int tri = expandedVertex / 3;
            int b0 = expandedIndex(drawMode, vertexCount, tri * 3) * srcStride;
            int b1 = expandedIndex(drawMode, vertexCount, tri * 3 + 1) * srcStride;
            int b2 = expandedIndex(drawMode, vertexCount, tri * 3 + 2) * srcStride;
            float p0x = getFloatLE(src, b0);
            float p0y = getFloatLE(src, b0 + 4);
            float p0z = getFloatLE(src, b0 + 8);
            float e1x = getFloatLE(src, b1) - p0x;
            float e1y = getFloatLE(src, b1 + 4) - p0y;
            float e1z = getFloatLE(src, b1 + 8) - p0z;
            float e2x = getFloatLE(src, b2) - p0x;
            float e2y = getFloatLE(src, b2 + 4) - p0y;
            float e2z = getFloatLE(src, b2 + 8) - p0z;
            if (!computeGeometricNormal(e1x, e1y, e1z, e2x, e2y, e2z, geoScratch)) {
                out[0] = 1.0f;
                out[1] = 0.0f;
                out[2] = 0.0f;
                out[3] = 1.0f;
                return;
            }
            nx = geoScratch[0];
            ny = geoScratch[1];
            nz = geoScratch[2];
        }
        // cross(ref, N) for a unit axis ref chosen never parallel to N; the cross
        // product's length is sin(angle) which the choice keeps at >= ~0.43, and
        // the explicit normalisation makes the result exact.
        float refX = Math.abs(nx) < 0.9f ? 1.0f : 0.0f;
        float refZ = Math.abs(nx) < 0.9f ? 0.0f : 1.0f;
        float cx = -refZ * ny;
        float cy = refZ * nx - refX * nz;
        float cz = refX * ny;
        float inv = 1.0f / (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
        out[0] = cx * inv;
        out[1] = cy * inv;
        out[2] = cz * inv;
        out[3] = 1.0f;
    }

    /** The normalised cross product of two edge vectors into {@code out}; false when it vanishes. */
    private static boolean computeGeometricNormal(float e1x, float e1y, float e1z,
                                                  float e2x, float e2y, float e2z,
                                                  float[] out) {
        float gx = e1y * e2z - e1z * e2y;
        float gy = e1z * e2x - e1x * e2z;
        float gz = e1x * e2y - e1y * e2x;
        float lengthSq = gx * gx + gy * gy + gz * gz;
        if (lengthSq < 1.0e-12f) {
            return false;
        }
        float inv = 1.0f / (float) Math.sqrt(lengthSq);
        out[0] = gx * inv;
        out[1] = gy * inv;
        out[2] = gz * inv;
        return true;
    }

    /**
     * One source vertex's normal, normalised, in the same decode the NORMAL
     * semantic reads (float storage verbatim, byte storage signed /127 clamped);
     * returns false when the layout carries no normal field or the stored vector is zero.
     */
    private static boolean readVertexNormal(byte[] src, int srcStride, int normalOff,
                                            boolean normalFloat, int sourceVertex, float[] out) {
        if (normalOff < 0) {
            return false;
        }
        int at = sourceVertex * srcStride + normalOff;
        float x;
        float y;
        float z;
        if (normalFloat) {
            x = getFloatLE(src, at);
            y = getFloatLE(src, at + 4);
            z = getFloatLE(src, at + 8);
        } else {
            x = Math.max(-1.0f, Math.min(1.0f, src[at] / 127.0f));
            y = Math.max(-1.0f, Math.min(1.0f, src[at + 1] / 127.0f));
            z = Math.max(-1.0f, Math.min(1.0f, src[at + 2] / 127.0f));
        }
        float lengthSq = x * x + y * y + z * z;
        if (lengthSq < 1.0e-12f) {
            return false;
        }
        float inv = 1.0f / (float) Math.sqrt(lengthSq);
        out[0] = x * inv;
        out[1] = y * inv;
        out[2] = z * inv;
        return true;
    }

    private PackVertexRepack() {
    }
}
