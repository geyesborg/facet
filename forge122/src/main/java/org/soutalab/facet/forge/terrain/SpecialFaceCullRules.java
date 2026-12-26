package org.soutalab.facet.forge.terrain;

import java.util.ArrayList;
import java.util.List;

/**
 * The state-dependent face-culling rule table of #429 section 10 (MoreCulling-family
 * imports), expressed Facet-native: the table is the <em>specification checklist</em>
 * ("which faces the greedy/axis extraction already removes and which remain") plus the
 * rules that are actually executed at bake or mesh time.
 *
 * <p>Why a table and not a set of scattered predicates: the MoreCulling family removes
 * faces by block-class special cases, and in Facet most of those special cases are
 * already structural - a full cube's six faces are extracted by the word-parallel axis
 * boards, a liquid's faces thin by material group, a pane's unconnected faces never
 * exist in its model. The remaining question is therefore not "add the mod's rules" but
 * "for each subject, which Facet mechanism covers it, and what is genuinely left".
 * Every subject below carries exactly one {@link Coverage}, and only the
 * {@link Coverage#SELF_RULE} rows change behaviour from this file.
 *
 * <p>The implemented rows:
 * <ul>
 *   <li>{@link Subject#DUPLICATE_MODEL_QUAD} - a signed duplicate quad in one state's
 *       baked model (same four corners, same normal, same sprite and tint) draws the
 *       identical geometry twice; every occurrence but the first is dropped at mesh
 *       time. Pixel-identical by construction (same vertices, same light cell, same
 *       record), so this cannot open a hole. This is the safest member of the family
 *       and the one that fires on real models (overlapping elements in vanilla and
 *       modded models are common).</li>
 *   <li>{@link Subject#ITEM_FRAME} - the frame's back quad is dropped when the plate
 *       hangs flush on a wall whose side toward the frame is solid. The rule is
 *       evaluated by {@link #cullItemFrameQuad}; the entity draw seat consumes it.</li>
 * </ul>
 *
 * <p>Licence provenance: MoreCulling's licence survey split between GPL and LGPL
 * (#429 section 10), so nothing here is a port - the subject list is taken as a
 * <em>specification</em> (which faces a renderer may legitimately drop), and every
 * decision below is derived from vanilla 1.12.2 semantics through Facet's own
 * {@link BlockFaceData} rows. No MoreCulling code, structure or naming is carried.
 */
public final class SpecialFaceCullRules {

    private SpecialFaceCullRules() {
    }

    /** Which Facet mechanism decides a subject's faces; only {@link #SELF_RULE} is executed here. */
    public enum Coverage {
        /** Full-cube faces are extracted by the axis boards; nothing is drawn twice. */
        STRUCTURAL_AXIS,
        /** Faces between two cells of the same state / same breakable block thin by the row's thinning flags. */
        SAME_STATE_THINNING,
        /** A quad baked for a facing is dropped when the neighbouring cell's own row occludes it. */
        DECLARED_FACE_OCCLUSION,
        /** Executed by this table (the two rows below). */
        SELF_RULE,
        /** Lane 2 (entity/TESR) draw condition; not a terrain-mesher rule. */
        LANE2_CONDITION,
        /** No static face exists to drop (shader effect, always dynamic, or editing-time only). */
        NOT_CULLABLE
    }

    /** One row of the #429 section 10 checklist. */
    public enum Subject {
        LEAVES(Coverage.SAME_STATE_THINNING,
                "leaf faces thin through the D-57 leaf boards (NativeLeafCulling) and the same-state board"),
        GLASS_AND_BREAKABLE(Coverage.SAME_STATE_THINNING,
                "rows carry cullsSameState/sameBlockCullGroup from vanilla's shouldSideBeRendered rule"),
        ICE_AND_TRANSLUCENT_BLOCKS(Coverage.SAME_STATE_THINNING,
                "translucent breakables (ice, slime, glowstone-family) join the same-state board like glass"),
        LIQUID_SURFACE(Coverage.SAME_STATE_THINNING,
                "liquid faces thin by material group; the up face above the surface stays by design"),
        PANE_AND_BARS(Coverage.STRUCTURAL_AXIS,
                "unconnected pane/iron-bar faces do not exist in the model; connections are resolved in the state"),
        FENCE_AND_WALL(Coverage.STRUCTURAL_AXIS,
                "the multipart model already omits the faces of unconnected elements"),
        DOUBLE_PLANT(Coverage.STRUCTURAL_AXIS,
                "each half is a cross model with no horizontal seam face; nothing static to drop"),
        CAKE(Coverage.DECLARED_FACE_OCCLUSION,
                "the cake model is one box; its declared faces are dropped against occluders by the general-path rule"),
        BREWING_STAND(Coverage.DECLARED_FACE_OCCLUSION,
                "declared faces are occluder-tested; the rod interior is part of the model's own shape"),
        DOOR_AND_TRAPDOOR(Coverage.DECLARED_FACE_OCCLUSION,
                "edge faces are declared facings and fall to the general-path occlusion test"),
        CHEST_FAMILY(Coverage.LANE2_CONDITION,
                "drawn by a TESR, not by the mesher; the static-BE bake table (#429 section 2) owns its routing"),
        SIGN(Coverage.LANE2_CONDITION,
                "board is a TESR draw; the text layer is the Lane 2 font path"),
        BANNER(Coverage.LANE2_CONDITION,
                "TESR draw; pattern layering is a texture-cache question, not a face rule"),
        SKULL(Coverage.LANE2_CONDITION,
                "TESR draw; the player-skin texture is dynamic"),
        ITEM_FRAME(Coverage.SELF_RULE,
                "the frame plate is a baked block model drawn in the entity pass; its back quad is dropped "
                        + "when the wall side facing the frame is solid (cullItemFrameQuad)"),
        DUPLICATE_MODEL_QUAD(Coverage.SELF_RULE,
                "a signed duplicate quad of one state (same corners, normal, sprite, tint) draws identical "
                        + "geometry twice; all but the first are dropped at mesh time"),
        END_PORTAL_AND_GATEWAY(Coverage.NOT_CULLABLE,
                "shader effect with no static geometry"),
        BEACON_BEAM(Coverage.NOT_CULLABLE,
                "always-dynamic beam; nothing static to drop"),
        PISTON(Coverage.NOT_CULLABLE,
                "the TESR runs only while the piston moves; there is no static face to bake"),
        STRUCTURE_BLOCK_OUTLINE(Coverage.NOT_CULLABLE,
                "editing-time overlay only");

        private final Coverage coverage;
        private final String note;

        Subject(Coverage coverage, String note) {
            this.coverage = coverage;
            this.note = note;
        }

        public Coverage coverage() {
            return coverage;
        }

        public String note() {
            return note;
        }
    }

    /** The checklist in declaration order, built once; the contract test pins that it covers every subject. */
    private static final List<Subject> SUBJECTS = buildSubjects();

    /** The subjects this table executes (the only rows that may change pixels), built once. */
    private static final List<Subject> EXECUTED = buildExecuted();

    private static List<Subject> buildSubjects() {
        Subject[] values = Subject.values();
        List<Subject> subjects = new ArrayList<>(values.length);
        for (Subject subject : values) {
            subjects.add(subject);
        }
        return List.copyOf(subjects);
    }

    private static List<Subject> buildExecuted() {
        List<Subject> executed = new ArrayList<>();
        for (Subject subject : SUBJECTS) {
            if (subject.coverage() == Coverage.SELF_RULE) {
                executed.add(subject);
            }
        }
        return List.copyOf(executed);
    }

    /** The checklist in declaration order; the contract test pins that it covers every subject. */
    public static List<Subject> subjects() {
        return SUBJECTS;
    }

    /** The subjects this table executes (the only rows that may change pixels). */
    public static List<Subject> executed() {
        return EXECUTED;
    }

    // ---------------------------------------------------------------------------------------------
    // Duplicate model quads (Lane 1, mesh time)
    // ---------------------------------------------------------------------------------------------

    /**
     * Marks, in {@code duplicate}, every quad that repeats an earlier quad of the same state
     * identically: the same four corner positions (as an unordered multiset, so a rotated
     * corner order still matches) with matching per-corner packed UVs when supplied, the same
     * packed normal, the same bindless sprite index, the same tint index, the same shade/alpha
     * word, and the same cull/layer facings when supplied. Two such quads produce the exact same
     * record in the same cell under the same occlusion and lighting rules, so dropping the later
     * one cannot change a pixel or open a hole - it only removes a duplicate submission.
     *
     * <p>A quad whose {@code duplicate} byte is already non-zero is left alone (the first
     * occurrence stays clear), and an {@code alpha} below 255 or a {@code translucent} cell is
     * still checked by the caller: identical geometry blended twice is not the same as once, so
     * {@link SectionMesher} applies this mask to opaque records only.
     *
     * <p>Pool layout: {@code positions[poolIndex * 12 ..]}, {@code meta[poolIndex * 4 ..]},
     * {@code uvs[poolIndex * 4 ..]}, {@code cullFaces[poolIndex]} and
     * {@code layerFaces[poolIndex]} are the record of one quad; {@code basePoolIndex} is the
     * state's first quad in the pool.
     */
    public static void markDuplicateQuads(float[] positions, int[] meta, int basePoolIndex,
                                          int quadCount, byte[] duplicate) {
        markDuplicateQuads(positions, meta, null, null, null, basePoolIndex, quadCount, duplicate);
    }

    /**
     * Full-record overload of {@link #markDuplicateQuads(float[], int[], int, int, byte[])} that
     * also requires matching per-corner packed UVs, cull facing and AO layer facing before a quad
     * is marked duplicate.
     */
    public static void markDuplicateQuads(float[] positions, int[] meta, int[] uvs,
                                          byte[] cullFaces, byte[] layerFaces,
                                          int basePoolIndex, int quadCount, byte[] duplicate) {
        // Build-time only, per state. A pathological model with hundreds of quads would make the
        // pairwise walk quadratic; past this bound the whole pass is skipped for that state (the
        // rule is an optimisation, never a correctness requirement).
        if (quadCount > MAX_PAIRWISE_QUADS) {
            return;
        }
        for (int q = 1; q < quadCount; q++) {
            int qi = basePoolIndex + q;
            for (int p = 0; p < q; p++) {
                int pi = basePoolIndex + p;
                if (duplicate[qi] != 0) {
                    break;
                }
                if (sameQuad(positions, meta, uvs, cullFaces, layerFaces, qi, pi)) {
                    duplicate[qi] = 1;
                }
            }
        }
    }

    /** The pairwise bound of {@link #markDuplicateQuads}; above it the rule is skipped for that state. */
    public static final int MAX_PAIRWISE_QUADS = 256;

    /** Corner-coordinate equality tolerance, in block-local units (1/16 of a texel is 3.9e-3). */
    private static final float CORNER_EPSILON = 1e-4f;

    private static boolean sameQuad(float[] positions, int[] meta, int[] uvs,
                                    byte[] cullFaces, byte[] layerFaces, int a, int b) {
        if (meta[a * 4] != meta[b * 4] || meta[a * 4 + 1] != meta[b * 4 + 1]
                || meta[a * 4 + 2] != meta[b * 4 + 2]
                || meta[a * 4 + 3] != meta[b * 4 + 3]) {
            return false;
        }
        if (cullFaces != null && cullFaces[a] != cullFaces[b]) {
            return false;
        }
        if (layerFaces != null && layerFaces[a] != layerFaces[b]) {
            return false;
        }
        // Unordered corner match: every corner of a must find a distinct equal corner of b
        // (with the same packed UV word when UVs are supplied).
        int used = 0;
        for (int ca = 0; ca < 4; ca++) {
            int match = -1;
            for (int cb = 0; cb < 4; cb++) {
                if ((used & (1 << cb)) != 0) {
                    continue;
                }
                if (uvs != null && uvs[a * 4 + ca] != uvs[b * 4 + cb]) {
                    continue;
                }
                if (sameCorner(positions, a, ca, b, cb)) {
                    match = cb;
                    break;
                }
            }
            if (match < 0) {
                return false;
            }
            used |= 1 << match;
        }
        return true;
    }

    private static boolean sameCorner(float[] positions, int a, int ca, int b, int cb) {
        for (int axis = 0; axis < 3; axis++) {
            float pa = positions[a * 12 + ca * 3 + axis];
            float pb = positions[b * 12 + cb * 3 + axis];
            if (Math.abs(pa - pb) > CORNER_EPSILON) {
                return false;
            }
        }
        return true;
    }

    /** Whether a duplicate quad may be dropped for this state: opaque records only (see the method doc above). */
    public static boolean duplicateDroppable(boolean translucentState, int quadAlpha) {
        return !translucentState && quadAlpha == 255;
    }

    // ---------------------------------------------------------------------------------------------
    // Item frame back face (Lane 2, entity draw seat)
    // ---------------------------------------------------------------------------------------------

    /**
     * Whether the item frame's quad for {@code quadFacing} is the plate's back face and may be
     * dropped: the wall behind the frame is solid toward the frame, and the quad faces into
     * that wall. The frame hangs flush against the wall block (vanilla draws the plate inside
     * the hanging block's cell), so a solid wall side hides the back quad exactly; an
     * unsupported frame (hanging over air after the wall is broken - vanilla keeps the entity
     * until it ticks) keeps every quad.
     *
     * @param quadFacing        the {@code EnumFacing} ordinal the model's quad list was fetched
     *                          for, or a negative value for the unculled list
     * @param wallDirection     the direction from the frame into the wall block
     *                          ({@code facingDirection.getOpposite()})
     * @param wallSideSolid     whether the wall block's side toward the frame is solid
     */
    public static boolean cullItemFrameQuad(int quadFacing, int wallDirection, boolean wallSideSolid) {
        return wallSideSolid && quadFacing >= 0 && quadFacing == wallDirection;
    }
}
