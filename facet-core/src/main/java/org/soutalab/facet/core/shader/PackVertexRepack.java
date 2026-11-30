/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.core.shader;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
 * 3 lightmap UV, 4 normal, 5 {@code mc_midTexCoord}, 10 the {@code iris_Entity} info
 * vector, 13 tangent. The {@code Location} decoration is not stripped, so the fallback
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
     * and how many attributes no name here could fill.
     */
    public record Result(byte[] vertices, int vertexCount, int strideBytes,
                         long filledMask, int unknownAttributes) {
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
     * declare themselves (5 mc_midTexCoord, 13 at_tangent) by name before any
     * free assignment. Locations outside the contract stay UNKNOWN.
     */
    private static Semantic semanticOfLocation(int location) {
        return switch (location) {
            case 0 -> Semantic.POSITION;
            case 1 -> Semantic.COLOR;
            case 2 -> Semantic.TEXCOORD;
            case 3 -> Semantic.LIGHTMAP;
            case 4 -> Semantic.NORMAL;
            case 5 -> Semantic.MID_TEXCOORD;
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
            case GL_QUADS -> vertexCount % 4 == 0 ? (vertexCount / 4) * 6 : -1;
            case GL_TRIANGLE_STRIP, GL_TRIANGLE_FAN, GL_POLYGON ->
                    vertexCount >= 3 ? (vertexCount - 2) * 3 : -1;
            case GL_QUAD_STRIP -> vertexCount >= 4 ? ((vertexCount - 2) / 2) * 6 : -1;
            default -> -1;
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
    public static Result repackExpanded(byte[] source, int formatId, int vertexCount,
                                        int drawMode, List<Attribute> attributes,
                                        int entityId, DrawConstants constants) {
        GlVertexLayout.Layout layout = GlVertexLayout.layout(formatId);
        int expanded = topologyVertexCount(drawMode, vertexCount);
        if (layout == null || expanded < 0 || source == null
                || source.length < (long) layout.strideBytes() * vertexCount) {
            return null;
        }
        int stride = 0;
        for (Attribute attribute : attributes) {
            stride += Math.max(1, Math.min(attribute.components(), 4)) * 4;
        }
        if (stride == 0) {
            return null;
        }
        ByteBuffer in = ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer out = ByteBuffer.allocate(stride * Math.max(expanded, 0))
                .order(ByteOrder.LITTLE_ENDIAN);
        long filledMask = 0L;
        int unknown = 0;
        Semantic[] semantics = new Semantic[attributes.size()];
        for (int i = 0; i < attributes.size(); i++) {
            semantics[i] = semanticOf(attributes.get(i));
            if (semantics[i] == Semantic.UNKNOWN) {
                unknown++;
            } else if (sourceAvailable(semantics[i], layout, constants)) {
                filledMask |= (1L << i);
            }
        }
        float[] scratch = new float[4];
        for (int v = 0; v < expanded; v++) {
            int sourceVertex = expandedIndex(drawMode, vertexCount, v);
            int sourceBase = sourceVertex * layout.strideBytes();
            for (int i = 0; i < attributes.size(); i++) {
                Attribute attribute = attributes.get(i);
                int components = Math.max(1, Math.min(attribute.components(), 4));
                readSemantic(semantics[i], in, layout, sourceBase, sourceVertex,
                        drawMode, vertexCount, entityId, constants, scratch);
                for (int c = 0; c < components; c++) {
                    float value = scratch[c];
                    switch (attribute.scalar()) {
                        case FLOAT -> out.putFloat(value);
                        case UINT, SINT -> out.putInt(Math.round(value));
                    }
                }
                // ENTITY_ID as an unsigned int must carry the id bit-exact, not rounded
                // through a float (ids above 2^24 would lose bits); rewrite it directly.
                if (semantics[i] == Semantic.ENTITY_ID && attribute.scalar() != Scalar.FLOAT) {
                    out.position(out.position() - components * 4);
                    for (int c = 0; c < components; c++) {
                        out.putInt(c == 0 ? entityId : 0);
                    }
                }
            }
        }
        return new Result(out.array(), expanded, stride, filledMask, unknown);
    }

    private static boolean sourceAvailable(Semantic semantic, GlVertexLayout.Layout layout,
                                           DrawConstants constants) {
        return switch (semantic) {
            case POSITION -> true;
            case COLOR -> layout.field(GlVertexLayout.Field.COLOR) != null
                    || constants.color() != null;
            case TEXCOORD -> layout.field(GlVertexLayout.Field.TEXCOORD) != null
                    || constants.texCoord() != null;
            case LIGHTMAP -> layout.field(GlVertexLayout.Field.LIGHTMAP) != null
                    || constants.lightmap() != null;
            case NORMAL -> layout.field(GlVertexLayout.Field.NORMAL) != null;
            case MID_TEXCOORD -> layout.field(GlVertexLayout.Field.TEXCOORD) != null
                    || constants.texCoord() != null;
            case TANGENT -> layout.field(GlVertexLayout.Field.TEXCOORD) != null;
            case ENTITY_ID, ENTITY_INFO -> true;
            case UNKNOWN -> false;
        };
    }

    /** Reads one semantic field of one source vertex into {@code out} (4 components). */
    private static void readSemantic(Semantic semantic, ByteBuffer in,
                                     GlVertexLayout.Layout layout, int sourceBase,
                                     int sourceVertex, int drawMode, int vertexCount,
                                     int entityId, DrawConstants constants, float[] out) {
        out[0] = 0.0f;
        out[1] = 0.0f;
        out[2] = 0.0f;
        out[3] = 0.0f;
        switch (semantic) {
            case POSITION -> {
                out[0] = in.getFloat(sourceBase);
                out[1] = in.getFloat(sourceBase + 4);
                out[2] = in.getFloat(sourceBase + 8);
                out[3] = 1.0f;
            }
            case COLOR -> {
                GlVertexLayout.FieldSpec spec = layout.field(GlVertexLayout.Field.COLOR);
                if (spec != null) {
                    for (int c = 0; c < 4; c++) {
                        out[c] = (in.get(sourceBase + spec.offsetBytes() + c) & 0xFF) / 255.0f;
                    }
                } else if (constants.color() != null) {
                    System.arraycopy(constants.color(), 0, out, 0,
                            Math.min(4, constants.color().length));
                } else {
                    out[0] = 1.0f;
                    out[1] = 1.0f;
                    out[2] = 1.0f;
                    out[3] = 1.0f;
                }
            }
            case TEXCOORD -> readTexCoord(in, layout, sourceBase, constants, out);
            case LIGHTMAP -> {
                GlVertexLayout.FieldSpec spec = layout.field(GlVertexLayout.Field.LIGHTMAP);
                if (spec != null) {
                    // Raw Minecraft light values (0..240), the space the terrain
                    // path emits and the constants below already travel in; the
                    // lightmap texture matrix performs the only normalisation.
                    out[0] = in.getShort(sourceBase + spec.offsetBytes()) & 0xFFFF;
                    out[1] = in.getShort(sourceBase + spec.offsetBytes() + 2) & 0xFFFF;
                } else if (constants.lightmap() != null) {
                    out[0] = constants.lightmap()[0];
                    out[1] = constants.lightmap().length > 1 ? constants.lightmap()[1] : 0.0f;
                }
                // The lightmap texture matrix is applied to this attribute as
                // matrix * vec4(lm, 0, 1) everywhere it is consumed (the GL
                // default w, and the form the transformer's own substitutions
                // write); a zero w would drop the matrix's bias column and
                // with it the texel-centre offset the matrix exists for.
                out[3] = 1.0f;
            }
            case NORMAL -> {
                GlVertexLayout.FieldSpec spec = layout.field(GlVertexLayout.Field.NORMAL);
                if (spec != null) {
                    if (spec.storage() == GlVertexLayout.Storage.FLOAT32) {
                        out[0] = in.getFloat(sourceBase + spec.offsetBytes());
                        out[1] = in.getFloat(sourceBase + spec.offsetBytes() + 4);
                        out[2] = in.getFloat(sourceBase + spec.offsetBytes() + 8);
                    } else {
                        for (int c = 0; c < 3; c++) {
                            float value = in.get(sourceBase + spec.offsetBytes() + c) / 127.0f;
                            out[c] = Math.max(-1.0f, Math.min(1.0f, value));
                        }
                    }
                }
            }
            case MID_TEXCOORD -> {
                // The quad's own centroid where the draw is a quad stream (the value the
                // attribute names); the vertex's own coordinate everywhere else.
                if (drawMode == GL_QUADS && vertexCount % 4 == 0) {
                    int quadBase = (sourceVertex / 4) * 4;
                    float[] uv = new float[4];
                    float acc0 = 0.0f;
                    float acc1 = 0.0f;
                    for (int k = 0; k < 4; k++) {
                        readTexCoord(in, layout, (quadBase + k) * layout.strideBytes(),
                                constants, uv);
                        acc0 += uv[0];
                        acc1 += uv[1];
                    }
                    out[0] = acc0 / 4.0f;
                    out[1] = acc1 / 4.0f;
                } else {
                    readTexCoord(in, layout, sourceBase, constants, out);
                }
            }
            case ENTITY_ID -> {
                // The float view of the id; integer scalars are rewritten bit-exact by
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
                // A per-quad tangent from positions and UVs where both exist; the
                // axis default otherwise (the attribute is a direction, and a wrong
                // computed one is worse than a named default).
                float[] tangent = computeTangent(in, layout, sourceVertex, drawMode, vertexCount);
                System.arraycopy(tangent, 0, out, 0, 4);
            }
            case UNKNOWN -> {
            }
        }
    }

    private static void readTexCoord(ByteBuffer in, GlVertexLayout.Layout layout,
                                     int sourceBase, DrawConstants constants, float[] out) {
        GlVertexLayout.FieldSpec spec = layout.field(GlVertexLayout.Field.TEXCOORD);
        if (spec != null) {
            out[0] = in.getFloat(sourceBase + spec.offsetBytes());
            out[1] = in.getFloat(sourceBase + spec.offsetBytes() + 4);
        } else if (constants.texCoord() != null) {
            out[0] = constants.texCoord()[0];
            out[1] = constants.texCoord().length > 1 ? constants.texCoord()[1] : 0.0f;
        }
        // A texture coordinate's w is 1 (the GL default and the value the fixed path
        // works in); leaving the zero-initialised 0 here would collapse every
        // projective or w-divided lookup the pack performs on this attribute.
        out[3] = 1.0f;
    }

    private static float[] computeTangent(ByteBuffer in, GlVertexLayout.Layout layout,
                                          int sourceVertex, int drawMode, int vertexCount) {
        float[] fallback = {1.0f, 0.0f, 0.0f, 1.0f};
        if (drawMode != GL_QUADS || vertexCount % 4 != 0
                || layout.field(GlVertexLayout.Field.TEXCOORD) == null) {
            return fallback;
        }
        int stride = layout.strideBytes();
        int base = (sourceVertex / 4) * 4;
        float[][] p = new float[4][3];
        float[][] uv = new float[4][2];
        GlVertexLayout.FieldSpec uvSpec = layout.field(GlVertexLayout.Field.TEXCOORD);
        for (int k = 0; k < 4; k++) {
            int at = (base + k) * stride;
            p[k][0] = in.getFloat(at);
            p[k][1] = in.getFloat(at + 4);
            p[k][2] = in.getFloat(at + 8);
            uv[k][0] = in.getFloat(at + uvSpec.offsetBytes());
            uv[k][1] = in.getFloat(at + uvSpec.offsetBytes() + 4);
        }
        float e1x = p[1][0] - p[0][0], e1y = p[1][1] - p[0][1], e1z = p[1][2] - p[0][2];
        float e2x = p[3][0] - p[0][0], e2y = p[3][1] - p[0][1], e2z = p[3][2] - p[0][2];
        float d1x = uv[1][0] - uv[0][0], d1y = uv[1][1] - uv[0][1];
        float d2x = uv[3][0] - uv[0][0], d2y = uv[3][1] - uv[0][1];
        float det = d1x * d2y - d2x * d1y;
        if (Math.abs(det) < 1.0e-12f) {
            return fallback;
        }
        float r = 1.0f / det;
        float tx = (e1x * d2y - e2x * d1y) * r;
        float ty = (e1y * d2y - e2y * d1y) * r;
        float tz = (e1z * d2y - e2z * d1y) * r;
        float length = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (length < 1.0e-12f) {
            return fallback;
        }
        return new float[]{tx / length, ty / length, tz / length, det > 0.0f ? 1.0f : -1.0f};
    }

    private PackVertexRepack() {
    }
}
