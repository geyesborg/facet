package org.soutalab.facet.vulkan;

/**
 * Captures the quads Minecraft compiles into model display lists, which is the geometry this renderer cannot see.
 * <p>
 * {@code ModelRenderer} compiles each model part's {@code TexturedQuad}s into a GL display list once and replays it with
 * {@code GlStateManager.callList}; the replay never touches {@code WorldVertexBufferUploader}, so the immediate funnel
 * misses it - measured, the entity layout has zero arrivals even in third person where the player model is drawn, while
 * the replay census sees the sky and stars twice a frame and the player's ten model parts when the player is visible.
 * <p>
 * The capture is deliberately a measurement first: it records what the quads contain (vertices, texture coordinates and
 * the plane the normal is derived from) and how many arrive, without changing a single pixel of the rendering.
 * <p>
 * The geometry's identity is read from GL rather than assumed: the list being compiled comes from the shared
 * register, the list being executed from the recorded-list probe boundary, and the bound texture from the state
 * the GL-less stub records when the game calls {@code glBindTexture}. Under a real
 * context the capture behaves exactly as before. A quad whose list or texture cannot be established, and a quad whose
 * four vertices carry no area, are refused with a named reason and counted instead of being filed under an id no replay
 * can find.
 * <p>
 * The vertices are stored in model space and pair with the matrix current at replay, which is what a display list does:
 * {@link #matrixForList(int)} answers the identity for that reason, and the reply-time modelview is the renderer's to
 * supply. The modelview the list was compiled under is still recorded per list, as a measurement
 * ({@link #compileMatrixForList(int)}) - and it is what showed the tile entity transform missing from the mirror.
 */
public final class VulkanModelQuadCapture {

    /** What a GL query that did not answer returns. Zero is a real answer, so it cannot mean "unknown". */
    private static final int UNKNOWN = Integer.MIN_VALUE;
    /** The id a quad drawn outside any display list is filed under. Zero means "the read failed". */
    private static final int NO_LIST = -1;

    /** Refusal reasons, in the order the counters are reported. */
    private static final int REFUSED_UNKNOWN_LIST = 0;
    private static final int REFUSED_UNKNOWN_TEXTURE = 1;
    private static final int REFUSED_DEGENERATE = 2;
    static final java.util.List<String> REFUSAL_NAMES =
            java.util.List.of("unknown-list", "unknown-texture", "degenerate-quad");
    private static final long[] REFUSALS = new long[REFUSAL_NAMES.size()];
    /** One print per reason is the whole story; the counters carry the rest. */
    private static final it.unimi.dsi.fastutil.ints.IntOpenHashSet REFUSAL_REPORTED =
            new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

    /** The call site the vertices arrive from, named from the stack when the first quad appears. */
    private static String source = "not seen yet";
    private static boolean sourceReported;

    /** Per-display-list geometry, keyed by the list GL is compiling into. */
    // Primitive-keyed and insertion-ordered: model replay asks it per list several times a frame (matrixForList,
    // generationOf, textureForList), and a boxed Integer key was a hash of a box per ask.
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap<ListGeometry> LISTS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap<ListGeometry>();

    /**
     * Quads submitted per list, captured and refused, keyed the way {@link #LISTS} is.
     * <p>
     * A list that received quads and captured none is a different fact from a list that was never compiled, and the
     * two look identical in the geometry table - which holds only what was kept. The submitted count is what makes
     * them distinguishable, and {@code {submitted, captured, refused, texture}} is all the close line needs.
     */
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap<int[]> LIST_TOTALS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap<int[]>();
    /** How many lists print an open and a close line, so a scene with forty model parts cannot flood the log. */
    private static final int TRACE_LISTS = 24;
    private static int tracedLists;
    private static int closedLists;
    /** The list the last submitted quad belonged to, so a change of list is the boundary between two compiles. */
    private static int lastTracedList = Integer.MIN_VALUE;

    private static final class ListGeometry {
        int quads;
        int listId;
        /**
         * The compile this geometry was captured from, taken from the global {@link #generations} counter.
         * <p>
         * This is the identity the mesh lifetime is built on: a {@code glNewList} for this id takes the next number, so
         * a mesh that records the generation it was built from can never be taken for the geometry of a later compile
         * of the same id - which is what a recompile, a delete/re-use or a load that reallocates the name would
         * otherwise inherit (audit N02).
         */
        int generation;
        /** Whether the first quad of a compile is still to arrive, so its texture and matrix are read then. */
        boolean fresh;
        /** The texture the list's first captured quad arrived under, or {@link #UNKNOWN}. */
        int texture = UNKNOWN;
        float[] modelView = new float[16];
        /** Where the vertices came from, named from the stack rather than assumed. */
        String source = "unknown";
        /** Model-space vertex data, three floats per vertex, four vertices per quad, in submission order. */
        float[] positions = new float[4 * 3 * 64];
        /** Texture coordinates, two floats per vertex. */
        float[] uvs = new float[4 * 2 * 64];
        /** The plane normal the quad was drawn with, three floats per quad. */
        float[] normals = new float[3 * 64];
        int vertices;
        /** Quads whose modelview differs from the list's first quad, which is the one the list keeps. */
        int quadsWithOtherMatrix;
        /** Quads whose bound texture differs from the list's first quad, for the same reason. */
        int quadsWithOtherTexture;

        void ensure() {
            if (quads * 4 + 4 <= positions.length / 3) {
                return;
            }
            positions = java.util.Arrays.copyOf(positions, positions.length * 2);
            uvs = java.util.Arrays.copyOf(uvs, uvs.length * 2);
            normals = java.util.Arrays.copyOf(normals, normals.length * 2);
        }

        /**
         * Starts a new compile of this list under the given generation.
         * <p>
         * {@code glNewList} replaces the list with that name; it does not extend it. The capture has to do the same or
         * a recompile appends its quads to the previous compile's - measured as the defect itself: a list compiled
         * twice held both compiles' geometry, so the mesh grew every time the game recompiled it. The arrays keep their
         * capacity, so this is a reset and not an allocation.
         */
        void beginCompile(int generation) {
            this.generation = generation;
            this.fresh = true;
            this.quads = 0;
            this.vertices = 0;
            this.texture = UNKNOWN;
            this.source = "unknown";
            this.quadsWithOtherMatrix = 0;
            this.quadsWithOtherTexture = 0;
        }
    }

    /**
     * One number per {@code glNewList}, never reused.
     * <p>
     * Deliberately global rather than per list: a list id that is deleted and handed out again - by the driver, by the
     * game's own allocation, or by a probe that compiles the same id twice - must not be able to match a mesh built from
     * an earlier compile of that id. A per-list counter would restart at one and do exactly that.
     */
    private static int generations;
    private static long compileStarts;
    private static long compileResets;
    private static long listDeletes;
    private static long deletedEntries;


    private static long quads;
    private static long vertices;
    private static float minX = Float.MAX_VALUE;
    private static float maxX = -Float.MAX_VALUE;
    private static float minU = Float.MAX_VALUE;
    private static float maxU = -Float.MAX_VALUE;
    private static boolean reportedFirst;
    private static String firstSummary = "none";

    private VulkanModelQuadCapture() {
    }

    /**
     * Groups the quads by the display list GL is compiling into and keeps the modelview matrix and the texture of the
     * first quad of each list.
     * <p>
     * The identity is read, not assumed. The list id comes from {@code GL_LIST_INDEX} - the list {@code glNewList}
     * opened, 0 when none is being compiled - and the texture from {@code GL_TEXTURE_BINDING_2D} on the unit
     * {@code GL_ACTIVE_TEXTURE} names. Under the stub both answers are the game's own recorded calls rather than a
     * context's leftovers, which is what makes them usable at all: while {@code GL_LIST_INDEX} answered 0 for
     * everything, every quad landed in list 0 and no replay could ever find its mesh.
     * <p>
     * The vertices arrive as Java arrays: the capture hook on {@code TexturedQuad.draw} reads
     * {@code TexturedQuad.vertexPositions} - the model's own objects - and passes them here, exactly the values the
     * vanilla body submits to the Tessellator. Nothing in this class reads a GL buffer, so nothing here depends on the
     * stub's buffer store; what the stub does decide is the identity, and a quad whose list or texture cannot be
     * established is refused and counted rather than filed under an id no replay can find.
     *
     * @param count how many vertices the quad has (four in every vanilla model)
     * @param xs    x of each vertex, already scaled by the model's scale
     * @param us    u of each vertex
     */
    public static synchronized void quad(int count, float[] xs, float[] ys, float[] zs, float[] us, float[] vs,
            float nx, float ny, float nz) {
        facet$noteSourceOnce();
        // The list being compiled is fixed-function state and is read from the shared register
        // (G2-07 ruling; the register's compiling id is published by both list-opening systems).
        int listId = org.soutalab.facet.vulkan.lane2.Lane2StateMirror.current().register().compilingListId();
        if (listId <= 0) {
            // GL_LIST_INDEX names the list under construction and the spec keeps it at 0 while one is being executed.
            // A compiled model is drawn by glCallList, so its quads arrive with the query answering 0 while a list is
            // in fact executing - which is how every model in the game came to be refused with `list=0`. The recorded
            // store knows which list it is replaying; ask it through the RecordedListProbe boundary (E5 seat C), and
            // keep the compile-side answer for the compile side.
            listId = org.soutalab.facet.core.state.RecordedListProbes.current().executingListId();
        }
        int texture = UNKNOWN;
        if (listId <= 0) {
            // A quad drawn outside a display list is not an error and must not be refused. Measured on leg
            // gv-cohort-dl8: the transformer's own census reports glNewList arriving (glEndList=49,
            // glCallList=36040), while the capture ran exactly once in the whole run - before the first
            // glNewList - and refused that one quad, so no model geometry was ever captured. GL_LIST_INDEX
            // is 0 for a quad drawn immediately rather than compiled into a list, and 0 is a real answer.
            // It is filed under a synthetic id so the census still separates the two cases.
            listId = NO_LIST;
        }
        texture = NativeTextureBindings.current().texture2d(0);
        if (texture <= 0) {
            // A model quad is drawn with a texture bound (the arm above is compiled under the player's 64x64 skin),
            // so a name of 0 here is the read failing, not a textureless draw.
            facet$trace(listId, texture, false);
            facet$refuse(REFUSED_UNKNOWN_TEXTURE,
                    "list=" + listId + " texture=" + facet$value(texture) + " " + facet$textureDiagnostic(),
                    count);
            return;
        }
        String unusable = facet$unusable(count, xs, ys, zs, us, vs);
        if (unusable != null) {
            // A model face is a rectangle in one plane, so one constant coordinate is normal - the first quad this
            // capture saw had x constant at 0.063 and the normal (1,0,0) that says it is a box's +X face. What is
            // refused here is the area the four vertices span, not a coordinate.
            facet$trace(listId, texture, false);
            facet$refuse(REFUSED_DEGENERATE, "list=" + listId + " " + unusable, count);
            return;
        }
        ListGeometry geometry = LISTS.get(listId);
        if (geometry == null) {
            geometry = new ListGeometry();
            geometry.listId = listId;
            // A list whose compile never announced itself - no glNewList hook saw it - still gets an identity here: the
            // next global generation, which no earlier mesh can carry. The generation is what the renderer keys the
            // mesh's staleness on, so this is the difference between "geometry arrived" and "geometry arrived with an
            // identity" (audit N02).
            geometry.generation = ++generations;
            geometry.fresh = true;
            LISTS.put(listId, geometry);
        }
        if (geometry.fresh) {
            geometry.fresh = false;
            geometry.texture = texture;
            // The call site of *this* list's first quad, not the first quad the capture ever saw: with the global value
            // every list was attributed to whichever model happened to compile first, which is the one thing a per-list
            // table must not do when the question is "who compiled the book". A recompile reads it again, because a new
            // compile can be a different model part.
            geometry.source = facet$callSite(6);
            try {
                MATRIX_SCRATCH.clear();
                org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_MODELVIEW_MATRIX, MATRIX_SCRATCH);
                MATRIX_SCRATCH.get(0, geometry.modelView, 0, 16);
            } catch (RuntimeException | LinkageError ignored) {
                // A missing matrix is not a wrong quad; matrixForList then reports the identity, exactly as before.
            }
        } else {
            if (texture != UNKNOWN && texture != geometry.texture) {
                // One texture per list, the first quad's, the same approximation the matrix keeps. A model part binds
                // one texture; counting the quads that arrive under another says how much of that approximation is real.
                geometry.quadsWithOtherTexture++;
            }
            // The capture keeps one matrix per list, the first quad's - but a list is compiled part by part and each part
            // can set its own transform. Counting the quads whose matrix differs from the first says how much of the model
            // path's residual that approximation can explain.
            try {
                MATRIX_SCRATCH.clear();
                org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_MODELVIEW_MATRIX, MATRIX_SCRATCH);
                boolean same = true;
                for (int i = 0; i < 16; i++) {
                    if (Math.abs(MATRIX_SCRATCH.get(i) - geometry.modelView[i]) > 1e-4f) {
                        same = false;
                        break;
                    }
                }
                if (!same) {
                    geometry.quadsWithOtherMatrix++;
                }
            } catch (RuntimeException | LinkageError ignored) {
                // A missing count is not a wrong draw.
            }
        }
        geometry.ensure();
        facet$trace(listId, texture, true);
        int base = geometry.quads * 4;
        for (int i = 0; i < count && i < 4; i++) {
            geometry.positions[(base + i) * 3] = xs[i];
            geometry.positions[(base + i) * 3 + 1] = ys[i];
            geometry.positions[(base + i) * 3 + 2] = zs[i];
            geometry.uvs[(base + i) * 2] = us[i];
            geometry.uvs[(base + i) * 2 + 1] = vs[i];
        }
        int normalBase = geometry.quads * 3;
        geometry.normals[normalBase] = nx;
        geometry.normals[normalBase + 1] = ny;
        geometry.normals[normalBase + 2] = nz;
        geometry.vertices += count;
        geometry.quads++;
        quads++;
        vertices += count;
        for (int i = 0; i < count; i++) {
            minX = Math.min(minX, xs[i]);
            maxX = Math.max(maxX, xs[i]);
            minU = Math.min(minU, us[i]);
            maxU = Math.max(maxU, us[i]);
        }
        if (!reportedFirst) {
            reportedFirst = true;
            // The identity and the normal are printed with the shape: a constant coordinate alone reads as a degenerate
            // quad, while a normal of (1,0,0) next to x=0.063 says it is a box's +X face, which is what the first quad
            // this capture ever saw was (the right arm's box, compiled under the player's 64x64 skin).
            firstSummary = "vertices=" + count + " list=" + listId + " texture=" + facet$value(texture)
                    + " x=" + round(xs[0]) + ".." + round(xs[count - 1]) + " u=" + round(us[0]) + ".."
                    + round(us[count - 1]) + " n=(" + round(nx) + "," + round(ny) + "," + round(nz) + ")";
            System.out.println("[Facet] FACET_MODEL_QUAD first: " + firstSummary);
        }
    }

    /**
     * {@return the GL integer for {@code pname}, or {@link #UNKNOWN} when GL could not answer}.
     * <p>
     * Under the stub these are the recorded values themselves: {@code GL_LIST_INDEX} is the list {@code glNewList}
     * opened and {@code GL_TEXTURE_BINDING_2D} the name {@code glBindTexture} put on the active unit.
     */
    private static int facet$glInt(int pname) {
        try {
            return org.lwjgl.opengl.GL11.glGetInteger(pname);
        } catch (RuntimeException | LinkageError error) {
            return UNKNOWN;
        }
    }

    /** {@return an int as text, with the sentinel spelled out rather than printed as a number}. */
    private static String facet$value(int value) {
        return value == UNKNOWN ? "unknown" : String.valueOf(value);
    }

    /**
     * Records one submitted quad against the list it was submitted for and prints the list's boundaries.
     * <p>
     * This is the compile-site accounting the geometry table cannot give: every quad {@code ModelRenderer} compiles is
     * counted here whether it was kept or refused, so a list that was compiled and captured nothing reads as
     * {@code submitted=N captured=0} rather than as "never compiled". The boundary is the change of list id between two
     * submitted quads, which is what makes a line correspond to one {@code glNewList}/{@code glEndList} pair: the open
     * line carries the texture and the owner (the frame after the last {@code ModelRenderer} call, which is the renderer
     * that asked for the model - {@code RenderPlayer.func_177138_b} for the first-person arm, the TESR's own method for
     * a tile entity) and the close line carries the totals. A quad with no list identity is not traced: the refusal line
     * already names its reason and call site.
     */
    private static void facet$trace(int listId, int texture, boolean captured) {
        if (listId <= 0) {
            return;
        }
        int[] totals = LIST_TOTALS.get(listId);
        if (totals == null) {
            totals = new int[] { 0, 0, 0, texture };
            LIST_TOTALS.put(listId, totals);
            if (tracedLists < TRACE_LISTS) {
                tracedLists++;
                System.out.println("[Facet] FACET_MODEL_LIST_OPEN list=" + listId + " texture=" + facet$value(texture)
                        + " owner=" + facet$owner(facet$callSite(6)));
            }
        }
        totals[0]++;
        totals[captured ? 1 : 2]++;
        if (listId != lastTracedList) {
            facet$closeTracedList();
            lastTracedList = listId;
        }
    }

    /** Prints the totals of the list whose quads stopped arriving, once per list, for the first {@link #TRACE_LISTS}. */
    private static void facet$closeTracedList() {
        if (lastTracedList <= 0 || closedLists >= TRACE_LISTS) {
            return;
        }
        int[] totals = LIST_TOTALS.get(lastTracedList);
        if (totals == null) {
            return;
        }
        closedLists++;
        System.out.println("[Facet] FACET_MODEL_LIST_CLOSE list=" + lastTracedList
                + " submitted=" + totals[0] + " captured=" + totals[1] + " refused=" + totals[2]
                + " texture=" + facet$value(totals[3]));
    }

    /**
     * {@return the renderer that asked for the model, read from a call site string}.
     * <p>
     * The frames between {@code TexturedQuad.draw} and the caller are the model library's own
     * ({@code ModelBox}, {@code ModelRenderer.compileDisplayList}, {@code ModelRenderer.render}), so the interesting
     * frame is the first one after the last of them. Naming it makes "the book's list" a name in the log
     * ({@code TileEntityEnchantmentTableRenderer.render} / {@code ModelBook.func_78088_a}) rather than an id.
     */
    static String facet$owner(String callSite) {
        // Index scan instead of split: this runs once per captured list, and split allocated a String[] and a
        // substring per frame for an answer that is two indexOf calls. The owner frame is also read from
        // bounds: copying it out with substring only to copy its last two segments again paid a second
        // throwaway string per captured list.
        int modelFrame = callSite.lastIndexOf(".ModelRenderer.");
        if (modelFrame < 0) {
            return "unknown";
        }
        int separator = callSite.indexOf(" <- ", modelFrame);
        if (separator < 0) {
            return "unknown";
        }
        int start = separator + 4;
        int end = callSite.indexOf(" <- ", start);
        int ownerEnd = end < 0 ? callSite.length() : end;
        int dot = callSite.lastIndexOf('.', ownerEnd - 1);
        int previous = dot < 0 ? -1 : callSite.lastIndexOf('.', dot - 1);
        // A dot before the owner frame is not the owner's: with fewer than two dots inside the frame the
        // whole frame is the answer, exactly as the copied-owner form ruled.
        return callSite.substring(previous < start ? start : previous + 1, ownerEnd);
    }

    /** {@return how many quads were submitted for this list, captured or refused, or 0 when it never received one}. */
    public static synchronized int submittedForList(int listId) {
        int[] totals = LIST_TOTALS.get(listId);
        return totals == null ? 0 : totals[0];
    }

    /** {@return how many quads this list captured, which is what a mesh can be built from}. */
    public static synchronized int quadsForList(int listId) {
        ListGeometry geometry = LISTS.get(listId);
        return geometry == null ? 0 : geometry.quads;
    }

    /** {@return how the texture was read, so a refusal says which unit and which name it found}. */
    private static String facet$textureDiagnostic() {
        int unit = facet$glInt(org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE);
        int texture = facet$glInt(org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D);
        return "read=GL_TEXTURE_BINDING_2D unit=" + facet$value(unit) + " texture=" + facet$value(texture);
    }

    /**
     * {@return why the submitted vertices cannot be geometry, or {@code null} when they can}.
     * <p>
     * The test is the area the vertices span against their own longest edge: a box face is a rectangle in one plane, so
     * a constant x (or y, or z) is legitimate - the first quad captured had x constant at 0.063, which is 1/16 in model
     * units and the +X face of the right arm - while a quad with no area covers no pixel and would only put a
     * degenerate mesh into the native path. Vertices that cannot be used at all (too few, more than the four the mesh
     * layout holds, arrays shorter than the count, or not finite) are refused under the same reason: both mean the
     * arguments hold no geometry.
     */
    private static String facet$unusable(int count, float[] xs, float[] ys, float[] zs, float[] us, float[] vs) {
        if (count < 3 || count > 4 || xs == null || ys == null || zs == null || us == null || vs == null
                || xs.length < count || ys.length < count || zs.length < count || us.length < count
                || vs.length < count) {
            return "detail=vertices-unusable count=" + count;
        }
        for (int i = 0; i < count; i++) {
            if (!Float.isFinite(xs[i]) || !Float.isFinite(ys[i]) || !Float.isFinite(zs[i])) {
                return "detail=vertices-unusable vertex=" + i + " value=(" + xs[i] + "," + ys[i] + "," + zs[i] + ")";
            }
        }
        // The two triangles of the fan triangulation: both flat means the quad covers nothing.
        double first = facet$triangleArea(count, 0, 1, 2, xs, ys, zs);
        double second = facet$triangleArea(count, 0, 2, count - 1, xs, ys, zs);
        double longest = 0.0;
        for (int i = 0; i < count; i++) {
            int next = (i + 1) % count;
            double dx = (double) xs[next] - xs[i];
            double dy = (double) ys[next] - ys[i];
            double dz = (double) zs[next] - zs[i];
            longest = Math.max(longest, Math.sqrt(dx * dx + dy * dy + dz * dz));
        }
        // Relative, so a legitimately small face (a sixteenth of a block is 0.0625 on a side) is not mistaken for a
        // sliver, while a quad whose area is a billionth of its own edge squared is.
        if (longest <= 0.0 || first + second <= 1.0e-9 * longest * longest) {
            return "detail=zero-area longestEdge=" + round((float) longest) + " area=" + round((float) (first + second));
        }
        return null;
    }

    /** {@return the area of one triangle of the quad, or 0 when the indices do not name three distinct vertices}. */
    private static double facet$triangleArea(int count, int a, int b, int c, float[] xs, float[] ys, float[] zs) {
        if (a >= count || b >= count || c >= count || a == b || b == c || a == c) {
            return 0.0;
        }
        double abx = (double) xs[b] - xs[a], aby = (double) ys[b] - ys[a], abz = (double) zs[b] - zs[a];
        double acx = (double) xs[c] - xs[a], acy = (double) ys[c] - ys[a], acz = (double) zs[c] - zs[a];
        double cx = aby * acz - abz * acy;
        double cy = abz * acx - abx * acz;
        double cz = abx * acy - aby * acx;
        return 0.5 * Math.sqrt(cx * cx + cy * cy + cz * cz);
    }

    /** Records one refused quad, with the reason, the first call site of each reason and a periodic count. */
    private static void facet$refuse(int reason, String detail, int count) {
        REFUSALS[reason]++;
        if (REFUSAL_REPORTED.add(reason)) {
            System.out.println("[Facet] FACET_MODEL_QUAD_REFUSED reason=" + REFUSAL_NAMES.get(reason) + " " + detail
                    + " vertices=" + count + " callSite=" + facet$callSite(4)
                    + " (kept out of the census: " + refusals() + ")");
        }
        long refused = REFUSALS[REFUSED_UNKNOWN_LIST] + REFUSALS[REFUSED_UNKNOWN_TEXTURE]
                + REFUSALS[REFUSED_DEGENERATE];
        if (refused > 0 && refused % 500 == 0 && PeriodicLog.enabled()) {
            System.out.println("[Facet] FACET_MODEL_QUAD_REFUSALS " + refusals());
        }
    }

    /** Names the call site the vertices arrive from, once, so the source is read from the stack and not assumed. */
    private static void facet$noteSourceOnce() {
        if (sourceReported) {
            return;
        }
        sourceReported = true;
        source = facet$callSite(4);
        // The vertices are the caller's float arrays - the model's own PositionTextureVertex data - and no GL buffer is
        // read to get them. Saying so here makes the next run answer "where did they come from" without a debugger.
        System.out.println("[Facet] FACET_MODEL_QUAD_SOURCE data=java-float-arrays-no-gl-buffer-read source=" + source);
    }

    /** {@return up to {@code frames} stack frames naming where the capture was entered from}. */
    private static String facet$callSite(int frames) {
        StackTraceElement[] trace = new Throwable().getStackTrace();
        StringBuilder text = new StringBuilder();
        int taken = 0;
        for (StackTraceElement frame : trace) {
            if (frame.getClassName().startsWith("org.soutalab.facet.vulkan.VulkanModelQuadCapture")) {
                continue;
            }
            if (taken > 0) {
                text.append(" <- ");
            }
            text.append(frame.getClassName()).append('.').append(frame.getMethodName());
            if (++taken >= frames) {
                break;
            }
        }
        return taken == 0 ? "unknown" : text.toString();
    }

    private static String round(float value) {
        return String.valueOf(Math.round(value * 1000.0f) / 1000.0f);
    }

    /** One list's geometry, copied out so the renderer can build a mesh without holding the capture's lock. */
    public static final class Snapshot {
        public final int listId;
        /**
         * The compile this geometry came from. The renderer stamps the mesh it builds with this, and rebuilds only when
         * the list's generation has moved on (audit N02).
         */
        public final int generation;
        public final int quads;
        public final float[] positions;
        public final float[] uvs;
        /**
         * The plane normal each quad was submitted with, three floats per quad.
         * <p>
         * Carried because the native model draw needs it now: vanilla renders entities with
         * {@code RenderHelper.enableStandardItemLighting()} in effect ({@code EntityRenderer:1397-1402}, immediately
         * before {@code renderEntities}), so the normal is the input the fixed-function lighting evaluates per face.
         * It was captured from the first quad on and thrown away by every mesh built before this.
         */
        public final float[] normals;

        Snapshot(int listId, int generation, int quads, float[] positions, float[] uvs, float[] normals) {
            this.listId = listId;
            this.generation = generation;
            this.quads = quads;
            this.positions = positions;
            this.uvs = uvs;
            this.normals = normals;
        }
    }

    /**
     * A display list's compile started, which is a {@code glNewList} for {@code listId}.
     * <p>
     * The list with that name is replaced, not extended: whatever the capture held for it belongs to a compile that no
     * longer exists in GL. The geometry is therefore reset under a new global generation, so that
     * <ul>
     *   <li>a recompile cannot append its quads to the previous compile's (the audit's finding that a
 *       recompile could append to the old geometry),
     *       and</li>
     *   <li>the mesh the renderer built from the previous compile is recognisably stale - its recorded generation is no
     *       longer this list's - so it is retired and rebuilt rather than reused.</li>
     * </ul>
     * A list that has never captured a quad is left alone: chunk render lists are compiled thousands of times a session
     * and hold no model geometry, so creating an entry for each would grow this table without bound. The first captured
     * quad of such a compile creates the entry with a generation of its own.
     *
     * @param listId the list {@code glNewList} opened, as {@code GL_LIST_INDEX} reports it
     */
    public static synchronized void listCompileStarted(int listId) {
        if (listId <= 0) {
            return;
        }
        compileStarts++;
        ListGeometry geometry = LISTS.get(listId);
        if (geometry == null) {
            return;
        }
        compileResets++;
        geometry.beginCompile(++generations);
        // The accounting of the compile that just ended is superseded with it, so the trace prints this compile's own
        // open and close lines rather than merging two compiles of one id into one set of totals.
        LIST_TOTALS.remove(listId);
    }

    /**
     * A {@code glDeleteLists} retired a range of display lists.
     * <p>
     * The geometry of those lists is dropped, because a name that is handed out again must not inherit it: the audit's
     * delete/re-use acceptance is exactly this case, and with the entry gone the next compile of that id starts from
     * nothing and takes a new generation. The renderer sees the same fact as a generation of 0, which is what retires
     * the mesh built from the deleted list.
     *
     * @param first the first list name deleted
     * @param count how many consecutive names were deleted, as GL takes them
     */
    public static synchronized void listsDeleted(int first, int count) {
        if (first <= 0 || count <= 0) {
            return;
        }
        listDeletes++;
        long last = (long) first + (long) count;
        // Iterated over the entries rather than over the range: a driver-level range can be large, while this table only
        // ever holds the lists that actually captured geometry.
        java.util.Iterator<java.util.Map.Entry<Integer, ListGeometry>> entries = LISTS.entrySet().iterator();
        while (entries.hasNext()) {
            int id = entries.next().getKey().intValue();
            if (id >= first && id < last) {
                entries.remove();
                deletedEntries++;
            }
        }
        java.util.Iterator<Integer> totals = LIST_TOTALS.keySet().iterator();
        while (totals.hasNext()) {
            int id = totals.next().intValue();
            if (id >= first && id < last) {
                totals.remove();
            }
        }
    }

    /**
     * A value that changes whenever any list's geometry generation moves.
     * <p>
     * The model geometry cache is rebuilt from the captured lists, and the table can only change when a compile starts
     * (which is the one place {@code generations} moves) or when quads are captured into a running compile. A caller
     * that sees the same stamp twice has nothing to rebuild, which is the common frame: the world holds the same display
     * lists until something in it changes.
     *
     * @return the current capture stamp
     */
    public static synchronized long stamp() {
        // Every counter that can move a list's geometry or remove it: starts and resets move the generation, captures
        // add quads, and deletes take a list away - a deletion does not move {@code generations}, so leaving it out would
        // keep a retired list's mesh in the table forever.
        long mix = ((long) generations << 32) ^ quads;
        mix = mix * 31 + compileStarts;
        mix = mix * 31 + compileResets;
        mix = mix * 31 + listDeletes;
        mix = mix * 31 + deletedEntries;
        return mix;
    }

    /** {@return the compile generation of this list's current geometry, or 0 when it has none}. */
    public static synchronized int generationOf(int listId) {
        ListGeometry geometry = LISTS.get(listId);
        return geometry == null ? 0 : geometry.generation;
    }

    /**
     * {@return a counter that moves whenever captured geometry changes}.
     *
     * <p>It is the global generation: one step per list compiled or recompiled. A reader that builds something from
     * the whole table keys its own build on this, so a list captured after the build can be told apart from one that
     * was already there - the model draw path uses it to ask for exactly one rebuild per new capture instead of one
     * per frame or one per list.
     */
    public static synchronized int captureVersion() {
        return generations;
    }

    /** {@return the display-list compile and delete counters, for the run summary}. */
    public static synchronized String lifecycle() {
        int withQuads = 0;
        for (ListGeometry geometry : LISTS.values()) {
            if (geometry.quads > 0) {
                withQuads++;
            }
        }
        return "compileStarts=" + compileStarts + " compileResets=" + compileResets + " generation=" + generations
                + " deletes=" + listDeletes + " deletedEntries=" + deletedEntries
                + " lists=" + LISTS.size() + " listsWithQuads=" + withQuads;
    }

    /** {@return how many display-list compiles have started, whether or not they captured anything}. */
    public static synchronized long compileStarts() {
        return compileStarts;
    }

    /** {@return how many compiles replaced a list the capture already held geometry for}. */
    public static synchronized long compileResets() {
        return compileResets;
    }

    /** {@return how many {@code glDeleteLists} ranges this capture has seen}. */
    public static synchronized long listDeletes() {
        return listDeletes;
    }

    /** {@return whether this list's geometry has been captured}. */
    public static synchronized boolean hasList(int listId) {
        return LISTS.get(listId) != null;
    }

    /**
     * {@return the geometry of one captured list, or null}.
     * <p>
     * The positions come back in model space, exactly as {@code TexturedQuad.draw} submitted them, and the caller
     * applies the matrix that is current at replay - measured, not assumed: the same list shows a different translation
     * at compile and replay time while still drawing correctly, so a display list is replayed under the current matrix.
     */
    public static synchronized Snapshot snapshot(int listId) {
        ListGeometry geometry = LISTS.get(listId);
        if (geometry == null || geometry.quads == 0) {
            return null;
        }
        int floats = geometry.quads * 4;
        float[] positions = new float[floats * 3];
        float[] uvs = new float[floats * 2];
        float[] normals = new float[geometry.quads * 3];
        System.arraycopy(geometry.positions, 0, positions, 0, positions.length);
        System.arraycopy(geometry.uvs, 0, uvs, 0, uvs.length);
        System.arraycopy(geometry.normals, 0, normals, 0, normals.length);
        return new Snapshot(geometry.listId, geometry.generation, geometry.quads, positions, uvs, normals);
    }

    /**
     * Reusable destination for {@link #snapshotInto}: the three arrays are grown as needed and then overwritten in place.
     * <p>
     * {@link #snapshot} copies a list's geometry into three fresh arrays, and the mesh builder consumes them immediately - so one
     * caller rebuilding hundreds of lists allocated 1.3 GB of float[] in a single JFR of the world window. A caller that only reads
     * the arrays until the next call can hand its own scratch in instead.
     */
    public static final class Scratch {
        public int listId;
        public int generation;
        public int quads;
        public float[] positions = EMPTY_FLOATS;
        public float[] uvs = EMPTY_FLOATS;
        public float[] normals = EMPTY_FLOATS;
    }

    private static final float[] EMPTY_FLOATS = new float[0];
    private static final java.nio.FloatBuffer MATRIX_SCRATCH = org.lwjgl.BufferUtils.createFloatBuffer(16);

    /** {@return whether the list was captured with geometry}, filling {@code out} in place. */
    public static synchronized boolean snapshotInto(int listId, Scratch out) {
        ListGeometry geometry = LISTS.get(listId);
        if (geometry == null || geometry.quads == 0) {
            return false;
        }
        int floats = geometry.quads * 4;
        if (out.positions.length < floats * 3) {
            out.positions = new float[floats * 3];
        }
        if (out.uvs.length < floats * 2) {
            out.uvs = new float[floats * 2];
        }
        if (out.normals.length < geometry.quads * 3) {
            out.normals = new float[geometry.quads * 3];
        }
        out.listId = geometry.listId;
        out.generation = geometry.generation;
        out.quads = geometry.quads;
        System.arraycopy(geometry.positions, 0, out.positions, 0, floats * 3);
        System.arraycopy(geometry.uvs, 0, out.uvs, 0, floats * 2);
        System.arraycopy(geometry.normals, 0, out.normals, 0, geometry.quads * 3);
        return true;
    }

    /** {@return every captured list id, for the renderer to walk}. */
    public static synchronized int[] listIds() {
        int[] ids = new int[LISTS.size()];
        int i = 0;
        for (Integer id : LISTS.keySet()) {
            ids[i++] = id.intValue();
        }
        return ids;
    }

    /** {@return the total number of stored vertex floats, for the native path's buffer sizing}. */
    public static synchronized long storedFloats() {
        long total = 0;
        for (ListGeometry geometry : LISTS.values()) {
            total += (long) geometry.quads * 4 * 5 + (long) geometry.quads * 3;
        }
        return total;
    }

    /** {@return the translation of the first stored list's compile-time modelview, as "x,y,z"}. */
    public static synchronized String firstStoredMatrixTranslation() {
        for (ListGeometry geometry : LISTS.values()) {
            return round(geometry.modelView[12]) + "," + round(geometry.modelView[13]) + ","
                    + round(geometry.modelView[14]);
        }
        return "none";
    }

    /**
     * {@return the matrix the geometry of this list still needs before the replay-time modelview: the identity}.
     * <p>
     * The stored positions are model space - exactly the values {@code TexturedQuad.draw} submits to the Tessellator,
     * measured: a model part ranges over about +/-0.6 - and a GL display list does not bake a matrix in, so GL
     * transforms them with whatever modelview is current when {@code callList} runs. The caller already holds that
     * matrix, so the honest answer for the vertices' own pairing is the identity.
     * <p>
     * This used to return the modelview the list was compiled under, which the replay path composed as
     * {@code now * compile^-1}. That composition is only correct when the stored vertices are already in the view space
     * of the compile moment, and they are not. What made it look plausible is that the mirror did not see the
     * {@code GlStateManager.translate(float, float, float)} which places an entity or a tile entity, so the two
     * matrices were the camera's and their ratio was near the identity - measured with an enchanting table placed at
     * runtime: every model list, including the book compiled by the tile entity renderer, carried
     * {@code compileT=(0,0,0)} although that renderer had just translated to a block up to thirty blocks away, and the
     * models were drawn at the camera. The compile-time matrix is still recorded and reported, as a measurement, by
     * {@link #compileMatrixForList(int)}.
     */
    public static synchronized float[] matrixForList(int listId) {
        // The shared constant, not a copy: this is the identity for every list that exists, callers only read it or
        // hand it to a matrix parser, and cloning it per model replay allocated a float[16] ~128 times a frame.
        return LISTS.containsKey(listId) ? IDENTITY : null;
    }

    /**
     * {@return a copy of the modelview a list was compiled under}, or {@code null} when that list was never seen.
     * <p>
     * A measurement, not a transform: the stored vertices are model space, so nothing has to be composed with this to
     * place them - the matrix current at replay does that. It is what says whether the mirror could see the transform
     * the renderer applied: a list compiled inside a tile entity renderer that translated to its block must show a
     * translation, and a zero there is the missing {@code translate(float,float,float)} hook.
     */
    public static synchronized float[] compileMatrixForList(int listId) {
        ListGeometry geometry = LISTS.get(listId);
        if (geometry == null) {
            return null;
        }
        return geometry.modelView.clone();
    }

    /** The identity, column-major, in the layout GL hands out: what model-space vertices pair with. */
    private static final float[] IDENTITY = {
        1.0f, 0.0f, 0.0f, 0.0f,
        0.0f, 1.0f, 0.0f, 0.0f,
        0.0f, 0.0f, 1.0f, 0.0f,
        0.0f, 0.0f, 0.0f, 1.0f,
    };

    /**
     * {@return the coordinate range of the largest list's stored vertices and its compile-time translation}.
     * <p>
     * Which space the vertices are in is the question the model path's residual turns on: a range of a few units means
     * model space and the replay matrix has to place them, a range of tens or hundreds means world space and it must not.
     */
    public static synchronized String storedBoundsSummary() {
        ListGeometry largest = null;
        for (ListGeometry geometry : LISTS.values()) {
            if (largest == null || geometry.vertices > largest.vertices) {
                largest = geometry;
            }
        }
        if (largest == null || largest.vertices == 0) {
            return "no vertices";
        }
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        float minZ = Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        for (int i = 0; i < largest.vertices; i++) {
            float x = largest.positions[i * 3], y = largest.positions[i * 3 + 1], z = largest.positions[i * 3 + 2];
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }
        int others = 0;
        int otherTextures = 0;
        for (ListGeometry geometry : LISTS.values()) {
            others += geometry.quadsWithOtherMatrix;
            otherTextures += geometry.quadsWithOtherTexture;
        }
        return "list " + largest.listId + " vertices=" + largest.vertices
                + " x=" + round(minX) + ".." + round(maxX) + " y=" + round(minY) + ".." + round(maxY)
                + " z=" + round(minZ) + ".." + round(maxZ)
                + " compileT=(" + round(largest.modelView[12]) + "," + round(largest.modelView[13]) + ","
                + round(largest.modelView[14]) + ") quadsWithOtherMatrix=" + others + "/" + quads
                + " quadsWithOtherTexture=" + otherTextures + "/" + quads;
    }

    /** {@return the largest list's first stored vertex, as a shape sanity check}. */
    public static synchronized String firstStoredVertex() {
        ListGeometry largest = null;
        for (ListGeometry geometry : LISTS.values()) {
            if (largest == null || geometry.quads > largest.quads) {
                largest = geometry;
            }
        }
        if (largest == null || largest.quads == 0) {
            return "none";
        }
        return "list " + largest.listId + " v0=(" + round(largest.positions[0]) + "," + round(largest.positions[1]) + ","
                + round(largest.positions[2]) + ") uv0=(" + round(largest.uvs[0]) + "," + round(largest.uvs[1]) + ") n0=("
                + round(largest.normals[0]) + "," + round(largest.normals[1]) + "," + round(largest.normals[2]) + ")";
    }


    /**
     * {@return a comparison of the compile-time and replay-time modelview matrices for the captured lists}.
     * <p>
     * Translation and scale are enough to see the relationship: if the replay matrix is the compile matrix preceded by
     * an entity transform, the translations differ; if the list baked the transform, they agree.
     */
    public static synchronized String matrixComparison() {
        StringBuilder text = new StringBuilder();
        int shown = 0;
        for (ListGeometry geometry : LISTS.values()) {
            if (shown >= 3) {
                break;
            }
            float[] replay = VulkanDisplayListCensus.replayMatrix(geometry.listId);
            if (replay == null) {
                continue;
            }
            shown++;
            if (text.length() > 0) {
                text.append(" | ");
            }
            text.append("list ").append(geometry.listId)
                    .append(" compile(t=").append(round(geometry.modelView[12])).append(',')
                    .append(round(geometry.modelView[13])).append(',').append(round(geometry.modelView[14])).append(')')
                    .append(" replay(t=").append(round(replay[12])).append(',').append(round(replay[13])).append(',')
                    .append(round(replay[14])).append(')');
        }
        return text.length() == 0 ? "no list seen both ways" : text.toString();
    }

    /** {@return how many distinct display lists the captured quads belong to}. */
    public static synchronized int lists() {
        return LISTS.size();
    }

    /**
     * {@return per-list geometry, largest first, capped for one summary line}.
     * <p>
     * Each entry carries the accounting the geometry table alone cannot: how many quads the list was submitted,
     * how many it captured, the texture it was compiled under and the renderer that owns it. A list that appears here
     * with {@code captured=0} is a compile whose quads were all refused (the refusal line names the reason); a list that
     * does not appear at all never received a quad, which is a different fact and the one "the book is not drawn" has
     * to be told apart from.
     */
    public static synchronized String listSummary() {
        if (LISTS.isEmpty() && LIST_TOTALS.isEmpty()) {
            return "none";
        }
        java.util.List<ListGeometry> all = new java.util.ArrayList<ListGeometry>(LISTS.values());
        all.sort((a, b) -> b.quads - a.quads);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < Math.min(all.size(), 8); i++) {
            ListGeometry geometry = all.get(i);
            int[] totals = LIST_TOTALS.get(geometry.listId);
            if (i > 0) {
                text.append(" | ");
            }
            text.append(geometry.listId).append(" quads=").append(geometry.quads)
                    .append(" submitted=").append(totals == null ? geometry.quads : totals[0])
                    .append(" refused=").append(totals == null ? 0 : totals[2])
                    .append(" texture=").append(facet$value(geometry.texture))
                    .append(" owner=").append(facet$owner(geometry.source));
        }
        if (all.size() > 8) {
            text.append(" +").append(all.size() - 8).append(" more");
        }
        // Lists that were compiled and captured nothing: named here as well as in the trace, because the summary is the
        // line the report keeps and the trace only prints to stdout.
        StringBuilder empty = new StringBuilder();
        for (java.util.Map.Entry<Integer, int[]> entry : LIST_TOTALS.entrySet()) {
            if (LISTS.containsKey(entry.getKey())) {
                continue;
            }
            if (empty.length() > 0) {
                empty.append(' ');
            }
            empty.append(entry.getKey()).append(":submitted=").append(entry.getValue()[0])
                    .append(" captured=0 refused=").append(entry.getValue()[2])
                    .append(" texture=").append(facet$value(entry.getValue()[3]));
        }
        if (empty.length() > 0) {
            if (text.length() > 0) {
                text.append(" | ");
            }
            text.append("capturedNothing[").append(empty).append(']');
        }
        if (text.length() > 0) {
            text.append(" | ");
        }
        text.append(owners());
        return text.length() == 0 ? "none" : text.toString();
    }

    /**
     * {@return every captured list id under the renderer that compiled it, ranges compressed}.
     * <p>
     * The eight-list sample above is ordered by quad count, which in a scene where every model part is one six-quad box
     * says nothing about which family was captured: the creeper's six lists, the chest's three and the sign's two all
     * sort arbitrarily among each other. The acceptance is per family - "the mobs, the chest, the sign, the held and
     * dropped items" - so the family has to be the key of the line, and the ids have to be on it, because the ids are
     * what {@code notDrawn[...]}, {@code FACET_MODEL_MISSING list=N} and the display-list census name a missing
     * family by. Measured with it: the chest (three lists) and the sign (two) are captured, built and replayed exactly
     * like the mobs, which is what moved their difference off the capture and onto the draw.
     * <p>
     * The owner is the first frame above {@code ModelRenderer} in the compile stack, so a family is one entry whether
     * its model has one box or twenty (the spider's eleven). Capped at {@link #OWNER_TABLE_LIMIT} families for a scene
     * that compiles a different model in every block.
     */
    public static synchronized String owners() {
        java.util.Map<String, java.util.List<Integer>> byOwner =
                new java.util.LinkedHashMap<String, java.util.List<Integer>>();
        for (ListGeometry geometry : LISTS.values()) {
            String owner = facet$owner(geometry.source);
            java.util.List<Integer> ids = byOwner.get(owner);
            if (ids == null) {
                ids = new java.util.ArrayList<Integer>();
                byOwner.put(owner, ids);
            }
            ids.add(Integer.valueOf(geometry.listId));
        }
        StringBuilder text = new StringBuilder("capturedOwners=");
        int shown = 0;
        for (java.util.Map.Entry<String, java.util.List<Integer>> entry : byOwner.entrySet()) {
            if (shown++ >= OWNER_TABLE_LIMIT) {
                text.append(" +").append(byOwner.size() - OWNER_TABLE_LIMIT).append(" owners");
                break;
            }
            java.util.Collections.sort(entry.getValue());
            if (shown > 1) {
                text.append(' ');
            }
            text.append(entry.getKey()).append('[');
            int runStart = -1;
            int previous = Integer.MIN_VALUE;
            for (Integer id : entry.getValue()) {
                if (runStart < 0) {
                    runStart = id.intValue();
                } else if (id.intValue() != previous + 1) {
                    facet$appendRange(text, runStart, previous);
                    runStart = id.intValue();
                }
                previous = id.intValue();
            }
            if (runStart >= 0) {
                facet$appendRange(text, runStart, previous);
            }
            text.append(']');
        }
        return byOwner.isEmpty() ? "capturedOwners=none" : text.toString();
    }

    /** Appends one id, or {@code first-last} when a run of ids is longer than one. */
    private static void facet$appendRange(StringBuilder text, int first, int last) {
        if (text.charAt(text.length() - 1) != '[') {
            text.append(',');
        }
        text.append(first);
        if (last != first) {
            text.append('-').append(last);
        }
    }

    /** How many families {@link #owners()} names before it summarises the rest. */
    private static final int OWNER_TABLE_LIMIT = 12;

    /** {@return how many quads have been captured}. */
    public static synchronized long quads() {
        return quads;
    }

    /** {@return how many vertices those quads carried}. */
    public static synchronized long vertices() {
        return vertices;
    }

    /** {@return the four counters, as one string for the run summary}. */
    public static synchronized String refusals() {
        return "captured=" + quads + " refusedUnknownList=" + REFUSALS[REFUSED_UNKNOWN_LIST]
                + " refusedUnknownTexture=" + REFUSALS[REFUSED_UNKNOWN_TEXTURE]
                + " refusedDegenerate=" + REFUSALS[REFUSED_DEGENERATE];
    }

    /** {@return quads refused because the display list being compiled could not be established}. */
    public static synchronized long refusedUnknownList() {
        return REFUSALS[REFUSED_UNKNOWN_LIST];
    }

    /** {@return quads refused because the texture bound at capture could not be established}. */
    public static synchronized long refusedUnknownTexture() {
        return REFUSALS[REFUSED_UNKNOWN_TEXTURE];
    }

    /** {@return quads refused because their vertices span no area}. */
    public static synchronized long refusedDegenerate() {
        return REFUSALS[REFUSED_DEGENERATE];
    }

    /** {@return the call site the captured vertices arrived from, named from the stack}. */
    public static synchronized String source() {
        return source;
    }

    /**
     * {@return the texture this list's first captured quad arrived under, or 0 when it is not known}.
     * <p>
     * This is the capture-time binding, read from the same recorded state the backend's replay-time read uses. The
     * backend still asks GL at replay (a display list does not bake the texture in), so this is the value a native draw
     * can be cross-checked against rather than the one it draws with.
     */
    public static synchronized int textureForList(int listId) {
        ListGeometry geometry = LISTS.get(listId);
        return geometry == null || geometry.texture == UNKNOWN || geometry.texture <= 0 ? 0 : geometry.texture;
    }

    /** {@return the renderer that compiled this list, named from the first quad's stack, or "unknown"}. */
    public static synchronized String ownerForList(int listId) {
        ListGeometry geometry = LISTS.get(listId);
        return geometry == null ? "not-captured" : facet$owner(geometry.source);
    }

    /** {@return a one-line description of the captured extent, for the run summary}. */
    public static synchronized String summary() {
        long refused = REFUSALS[REFUSED_UNKNOWN_LIST] + REFUSALS[REFUSED_UNKNOWN_TEXTURE]
                + REFUSALS[REFUSED_DEGENERATE];
        if (quads == 0 && refused == 0) {
            return "none";
        }
        String counts = refusals();
        if (quads == 0) {
            // Every quad was refused: the counters are the whole result, so they are reported where the "none" used to
            // be - a run whose capture is entirely refused must not look like a run that saw no quads at all.
            return "no quads " + counts + " source=" + source;
        }
        return quads + " quads/" + vertices + " verts x[" + round(minX) + ".." + round(maxX) + "] u["
                + round(minU) + ".." + round(maxU) + "] " + counts + " source=" + source;
    }

    /** {@return the first captured quad's shape}. */
    public static synchronized String firstSummary() {
        return firstSummary;
    }
}
