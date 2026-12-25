package org.soutalab.facet.vulkan.shader;

import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * GLSM stage 1 (glsm-stage1-design.md): the pack route's program-state machine.
 * <p>
 * The registry's single scalar uniform version made every write - including the chunk interface's
 * per-region offset write - invalidate a program's whole uniform block, so the terrain pack loop
 * re-packed, re-copied and re-claimed the block for every region. This class is the classification
 * and shared-state half of the fix:
 * <ul>
 * <li>Every lowered block member is classified at link into a frequency bucket
 * ({@link Bucket}). The classification is static and name-isolated here, so the census the design
 * calls for (which real pack name the region offset travels under, which standard members a pack
 * actually uses) has exactly one place to correct.</li>
 * <li>{@code REGION} members leave the program block entirely: the translator emits the built-in
 * route's indexed SSBO table ({@code FacetRegionOffsets}) for them and the backend delivers the
 * offset through the draw's {@code firstInstance} instead of a uniform write.</li>
 * <li>{@code PER_FRAME} members - only the interface/Iris standard names whose cross-program
 * equality is contractual - leave the program block for one shared block
 * ({@link #PER_FRAME_MEMBERS}, a fixed std140 layout every program declares identically, the
 * Angelica PerFrameUniformBlock contract).</li>
 * <li>{@code PER_PASS} / {@code PER_TICK} members stay in the program block in this stage, but the
 * registry tracks a version per bucket, so their writes no longer invalidate the {@code DYNAMIC}
 * members' pack (and vice versa). {@code ONCE} is emergent rather than classified: a member no
 * write ever reaches is never dirtied, so the incremental packer never rewrites it after the
 * first full pack.</li>
 * <li>Everything else is {@code DYNAMIC}: program-private, packed by the member-dirty incremental
 * packer alpha-pack-uniform built (its {@code -Dfacet.vulkan.packUniformIncremental} flag was
 * absorbed here and removed at the on-default landing - the incremental packer is the DYNAMIC
 * packer).</li>
 * </ul>
 * Angelica (LGPL-3.0) is the reference for the per-frame shared block's shape - one block, packed
 * once per frame, declared whole by every program - reimplemented here against facet's own
 * lowering; no Angelica code is copied in this stage.
 */
public final class GlsmPackState {

    /** The frequency bucket a lowered block member belongs to; decided at link, never per frame. */
    public enum Bucket {
        REGION, PER_FRAME, PER_PASS, PER_TICK, DYNAMIC
    }

    /**
     * The names the chunk interface's region offset may travel under - the one isolated place the
     * design (§7) asks for. The interface contract name is {@code u_RegionOffset} (the built-in
     * block's field of the same role); {@code chunkOffset} is the Iris-standard name gbuffers
     * programs declare. The merge-phase census confirms which name a real pack's link produces;
     * until then both are recognised, and a name that matches neither stays DYNAMIC (safe side).
     */
    private static final Set<String> REGION_NAMES = Set.of("u_RegionOffset", "chunkOffset", "regionOffset");

    /**
     * The PER_FRAME standard members and their contractual types, in shared-block order. Only a
     * member whose lowered type matches the type here is shared; a same-named member of another
     * type (a pack-defined custom uniform shadowing a standard name) stays DYNAMIC, as does any
     * member not listed. The list is the Iris/interface standard set the guest supplies identically
     * to every program each frame: the view/projection matrices, the camera position and the
     * frame-time family.
     */
    public static final Map<String, String> PER_FRAME_MEMBERS;
    /** The PER_PASS standard members: the shadow pass' own matrices, re-supplied per pass. */
    private static final Map<String, String> PER_PASS_MEMBERS;
    /** The PER_TICK standard members: values that move on the tick boundary, not the frame. */
    private static final Set<String> PER_TICK_NAMES = Set.of("worldTime", "tickTime", "worldDay");

    static {
        // Freeze both tables once built, in declaration order: the
        // per-frame table is public and its order is the shared block's
        // std140 layout every program declares, so a holder writing
        // through it could move members or retype them for every
        // program after some had already declared the block.
        Map<String, String> perFrameMembers = new LinkedHashMap<>();
        perFrameMembers.put("modelViewMatrix", "mat4");
        perFrameMembers.put("modelViewMatrixInverse", "mat4");
        perFrameMembers.put("projectionMatrix", "mat4");
        perFrameMembers.put("projectionMatrixInverse", "mat4");
        perFrameMembers.put("textureMatrix", "mat4");
        perFrameMembers.put("normalMatrix", "mat3");
        perFrameMembers.put("cameraPosition", "vec3");
        perFrameMembers.put("cameraUp", "vec3");
        perFrameMembers.put("frameTime", "float");
        perFrameMembers.put("frameTimeCounter", "float");
        perFrameMembers.put("frameCounter", "int");
        perFrameMembers.put("sunAngle", "float");
        perFrameMembers.put("shadowAngle", "float");

        Map<String, String> perPassMembers = new LinkedHashMap<>();
        perPassMembers.put("shadowModelView", "mat4");
        perPassMembers.put("shadowModelViewInverse", "mat4");
        perPassMembers.put("shadowProjection", "mat4");
        perPassMembers.put("shadowProjectionInverse", "mat4");
        PER_FRAME_MEMBERS = Collections.unmodifiableMap(perFrameMembers);
        PER_PASS_MEMBERS = Collections.unmodifiableMap(perPassMembers);
    }

    /** The shared per-frame block's std140 layout: member name -> {offset, size}, in declaration order. */
    private static final Map<String, int[]> PER_FRAME_LAYOUT = new LinkedHashMap<>();
    /** The shared per-frame block's total std140 size in bytes. */
    public static final int PER_FRAME_BLOCK_BYTES;

    static {
        int offset = 0;
        for (Map.Entry<String, String> member : PER_FRAME_MEMBERS.entrySet()) {
            int[] layout = ModGlslTranslator.std140(member.getValue(), 0);
            offset = (offset + layout[0] - 1) / layout[0] * layout[0];
            PER_FRAME_LAYOUT.put(member.getKey(), new int[] {offset, layout[1]});
            offset += layout[1];
        }
        PER_FRAME_BLOCK_BYTES = (offset + 15) / 16 * 16;
    }

    private GlsmPackState() {
    }

    /** {@return whether {@code name} is a region-offset candidate name} (see {@link #REGION_NAMES}). */
    public static boolean isRegionName(String name) {
        return REGION_NAMES.contains(name);
    }

    /**
     * {@return the bucket for one lowered member}. REGION requires the scalar/vector shape the
     * indexed table can carry (a plain vec3/vec4, no array, no matrix): an offset that arrives as
     * part of an array or struct is not extractable in this form, is counted by the translator as
     * unextractable, and stays DYNAMIC. PER_FRAME requires the contractual type. Everything
     * unrecognised is DYNAMIC - the safe side, whose only cost is the pack the member already had.
     */
    public static Bucket classify(String name, String type, int arrayLength) {
        if (REGION_NAMES.contains(name)) {
            return ("vec3".equals(type) || "vec4".equals(type)) && arrayLength == 0
                    ? Bucket.REGION : Bucket.DYNAMIC;
        }
        String perFrameType = PER_FRAME_MEMBERS.get(name);
        if (perFrameType != null) {
            return perFrameType.equals(type) && arrayLength == 0 ? Bucket.PER_FRAME : Bucket.DYNAMIC;
        }
        String perPassType = PER_PASS_MEMBERS.get(name);
        if (perPassType != null) {
            return perPassType.equals(type) && arrayLength == 0 ? Bucket.PER_PASS : Bucket.DYNAMIC;
        }
        if (PER_TICK_NAMES.contains(name)) {
            return Bucket.PER_TICK;
        }
        return Bucket.DYNAMIC;
    }

    /** {@return the shared block's {offset, size} for a PER_FRAME member}, or null when not shared. */
    public static int[] perFrameLayout(String name) {
        int[] layout = PER_FRAME_LAYOUT.get(name);
        // Hand out a copy: the table's own array is the shared block's
        // offset/size for every program, not the caller's to rewrite.
        return layout == null ? null : layout.clone();
    }

    /** Programs whose lowering extracted a REGION member into the SSBO table. */
    private static long regionExtracted;
    /** REGION-named members whose shape refused extraction (array / matrix / struct part). */
    private static long regionUnextractable;

    public static synchronized void noteRegionExtracted() {
        regionExtracted++;
    }

    public static synchronized void noteRegionUnextractable() {
        regionUnextractable++;
    }

    public static long regionExtracted() {
        return regionExtracted;
    }

    public static long regionUnextractable() {
        return regionUnextractable;
    }

    /** Test support: forget the counters. Public while the legacy registry still resets it. */
    public static synchronized void clear() {
        regionExtracted = 0;
        regionUnextractable = 0;
    }
}
