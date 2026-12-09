package com.rustvulkan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;

/** Generic baked-quad GUI path. Forge's {@code LightUtil.renderQuadColor} is how
 * {@code RenderItem.renderQuads} and mods' own item renderers (HEI's ingredient
 * list, for one) write a model's quads, so each call is claimed. When a GUI
 * Tessellator draw holds exactly the claimed quads, it draws as retained meshes
 * — one per colour, registered once per quad sequence — under the current GL
 * state, instead of capturing the vertex data every frame. Anything else
 * (unclaimed vertices in the buffer, misaligned claims) keeps the captured path. */
public final class GuiQuadCapture {
    private static final int MAX_RUNS = 4096;
    private static BakedQuad[] quads = new BakedQuad[256];
    private static int[] colors = new int[256];
    private static int count;

    /** A claimed quad sequence and colours, by content: dynamic models (and
     * mod renderers) build fresh quad objects every frame, so identity would
     * miss and re-register meshes each frame. The stored key holds copies. */
    private static final class Key {
        final BakedQuad[] quads;
        final int[][] data;
        final int[] colors;
        final int hash;

        Key(BakedQuad[] quads, int[] colors) {
            this.quads = quads;
            this.colors = colors;
            data = new int[quads.length][];
            int h = Arrays.hashCode(colors);
            for (int i = 0; i < quads.length; i++) {
                data[i] = quads[i].getVertexData();
                h = h * 31 + Arrays.hashCode(data[i]);
            }
            hash = h;
        }

        /** A stored copy, immune to later in-place quad mutation. */
        Key copy() {
            Key key = new Key(quads, colors);
            for (int i = 0; i < key.data.length; i++) {
                key.data[i] = key.data[i].clone();
            }
            return key;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Key key) || key.hash != hash || key.data.length != data.length
                    || !Arrays.equals(key.colors, colors)) {
                return false;
            }
            for (int i = 0; i < data.length; i++) {
                if (!Arrays.equals(key.data[i], data[i])) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    /** Retained meshes for a run, with the colour each draws under. */
    private record Run(int[] meshes, int[] colors) {
    }

    private static final Map<Key, Run> RUNS = new HashMap<>();

    private GuiQuadCapture() {
    }

    /** Identity fast path: the same quad objects and colours as a previous
     * draw reuse its run without reading vertex data. Bounded — dynamic models
     * that rebuild quads every frame only ever hit the content map. */
    private static final class IdentityKey {
        final BakedQuad[] quads;
        final int[] colors;
        final int hash;

        IdentityKey(BakedQuad[] quads, int[] colors) {
            this.quads = quads;
            this.colors = colors;
            int h = Arrays.hashCode(colors);
            for (BakedQuad quad : quads) {
                h = h * 31 + System.identityHashCode(quad);
            }
            hash = h;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof IdentityKey key) || key.hash != hash || key.quads.length != quads.length
                    || !Arrays.equals(key.colors, colors)) {
                return false;
            }
            for (int i = 0; i < quads.length; i++) {
                if (key.quads[i] != quads[i]) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    private static final Map<IdentityKey, Run> BY_IDENTITY = new HashMap<>();
    /** Set while {@link #draw} writes unconvertible quads back through Forge. */
    private static boolean replaying;

    /** HEAD of {@code LightUtil.renderQuadColor}: true when the quad is claimed
     * and vanilla's vertex write is skipped — the Tessellator draw that follows
     * reaches {@link #draw} (same gate as {@code GuiCapture.onDraw}). */
    public static boolean claim(BufferBuilder buffer, BakedQuad quad, int color) {
        if (replaying || EntityCapture.inEntityPass() || !GuiCapture.tessellatorCaptured()
                || buffer != Tessellator.getInstance().getBuffer() || !plain(quad)) {
            return false;
        }
        if (count == quads.length) {
            quads = Arrays.copyOf(quads, count * 2);
            colors = Arrays.copyOf(colors, count * 2);
        }
        quads[count] = quad;
        colors[count] = color;
        count++;
        return true;
    }

    /** What the retained mesh layout (position, uv, normal) can express: the
     * ITEM vertex format with white vertex colours. Quads carrying their own
     * colours (Forge's dynamic bucket fluid layer, mod-built quads) or another
     * format keep vanilla's vertex write and the captured path. */
    private static boolean plain(BakedQuad quad) {
        int[] data = quad.getVertexData();
        return quad.getFormat() == net.minecraft.client.renderer.vertex.DefaultVertexFormats.ITEM
                && data.length >= 28
                && data[3] == -1 && data[10] == -1 && data[17] == -1 && data[24] == -1;
    }

    /** Head of the Tessellator draw (before the buffer snapshot): the claimed
     * quads go out as retained meshes; whatever the buffer holds besides them
     * stays on the captured path. Anything that can't go native is written
     * back into the buffer so the capture still covers it. */
    static void draw(BufferBuilder buffer) {
        int n = count;
        count = 0;
        if (n == 0) {
            return;
        }
        BakedQuad[] claimed = Arrays.copyOf(quads, n);
        int[] claimedColors = Arrays.copyOf(colors, n);
        boolean javaDrew = false;
        // Java-owned emission: one tessellator draw is one item under one
        // transform, so the modelview rows are snapshotted once here. Quads
        // that fail conversion skip the Java path exactly like they fall back
        // for the Rust mesh path.
        if (JavaText.active()) {
            int texture = com.rustvulkan.gl.GlState.boundTexture(com.rustvulkan.gl.GlState.activeUnit());
            if (texture != 0) {
                com.rustvulkan.javagpu.JavaTextures.captureAtEmission(texture);
                float[] mv = com.rustvulkan.gl.GlState.modelview();
                JavaText.setItemTransform(mv);
                // The texture matrix (enchant glint's animated sweep) applies
                // to UVs alone — texture coordinates have r=0, q=1, so the
                // affine rows fold straight into the quad's uv pair. The
                // convert output is a fresh array per call, mutated in place.
                float[] tm = com.rustvulkan.gl.GlState.textureMatrix(0);
                boolean affine = tm[3] == 0F && tm[7] == 0F && tm[11] == 0F && tm[15] == 1F;
                float tu0 = tm[0], tu1 = tm[4], tu2 = tm[12];
                float tv0 = tm[1], tv1 = tm[5], tv2 = tm[13];
                boolean identity = affine && tu0 == 1F && tu1 == 0F && tu2 == 0F
                        && tv0 == 0F && tv1 == 1F && tv2 == 0F;
                boolean transformUv = affine && !identity;
                // GL_LIGHTING at emission: vanilla enables it for gui3d (cube)
                // items and disables it for flat sprites — the pipeline shades
                // directionally exactly when vanilla did.
                boolean lit = (com.rustvulkan.gl.GlState.state()[0] & 16) != 0;
                // Blend/depth state at emission — the enchant glint pass is
                // SRC_COLOR/ONE additive with EQUAL depth and no writes, and
                // the item pipeline keys variants on this exactly like the
                // mesh floor. STATE layout: flags [0], depthFunc [1],
                // blend srcRGB/dstRGB/srcA/dstA [2..5].
                int[] glState = com.rustvulkan.gl.GlState.state();
                int stateKey = JavaText.pipelineStateKey(glState[0], glState[1],
                        glState[2], glState[3], glState[4], glState[5]);
                // Alpha test rides per quad — masking sprite transparency is
                // what confines the enchant glint to the item's shape (the
                // glint redraws the full model quad under EQUAL depth).
                // Flag bit 32, func in [8], ref bits in [9]; ALWAYS is a no-op.
                int alphaFunc = (glState[0] & 32) != 0 && glState[8] != 519 ? glState[8] : 0;
                float alphaRef = Float.intBitsToFloat(glState[9]);
                javaDrew = true;
                for (int i = 0; i < n; i++) {
                    float[] converted = ItemModels.convert(claimed[i]);
                    if (converted == null) {
                        javaDrew = false;
                    }
                    if (converted != null) {
                        if (transformUv) {
                            for (int v = 0; v < 4; v++) {
                                float u = converted[v * 8 + 3];
                                float t = converted[v * 8 + 4];
                                converted[v * 8 + 3] = tu0 * u + tu1 * t + tu2;
                                converted[v * 8 + 4] = tv0 * u + tv1 * t + tv2;
                            }
                        }
                        JavaText.itemQuad(texture, converted, claimedColors[i], lit, stateKey,
                                alphaFunc, alphaRef);
                    }
                }
            }
        }
        // The Java renderer drew every quad: the Rust renderer's copy of the
        // draw (a retained mesh plus a 908-byte state record per call, the
        // largest remaining source of client-thread allocation) is skipped.
        // -Drustvulkan.feed=true keeps it for comparing the two renderers.
        if (javaDrew && !GuiCapture.wire()) {
            return;
        }
        IdentityKey identity = new IdentityKey(claimed, claimedColors);
        Run run = BY_IDENTITY.get(identity);
        if (run == null) {
            Key key = new Key(claimed, claimedColors);
            run = RUNS.get(key);
            if (run == null) {
                run = register(key);
            }
            if (run != null) {
                if (BY_IDENTITY.size() >= MAX_RUNS) {
                    BY_IDENTITY.clear();
                }
                BY_IDENTITY.put(identity, run);
            }
        }
        if (run == null || !GuiCapture.meshDrawReady()) {
            replay(buffer, claimed, claimedColors);
            return;
        }
        float[] previous = GuiCapture.imColorValues().clone();
        for (int g = 0; g < run.meshes().length; g++) {
            int c = run.colors()[g];
            GlStateManager.color((c >> 16 & 255) / 255.0F, (c >> 8 & 255) / 255.0F, (c & 255) / 255.0F,
                    (c >>> 24) / 255.0F);
            GuiCapture.meshDraw(run.meshes()[g]);
        }
        GlStateManager.color(previous[0], previous[1], previous[2], previous[3]);
    }

    private static void replay(BufferBuilder buffer, BakedQuad[] claimed, int[] claimedColors) {
        replaying = true;
        try {
            for (int i = 0; i < claimed.length; i++) {
                net.minecraftforge.client.model.pipeline.LightUtil.renderQuadColor(buffer, claimed[i], claimedColors[i]);
            }
        } finally {
            replaying = false;
        }
    }

    /** One mesh per distinct colour, in first-use order. */
    private static Run register(Key key) {
        FeedBuffer feed = EntityCapture.feed();
        if (feed == null) {
            return null;
        }
        Map<Integer, List<float[]>> groups = new LinkedHashMap<>();
        for (int i = 0; i < key.quads.length; i++) {
            float[] converted = ItemModels.convert(key.quads[i]);
            if (converted == null) {
                return null;
            }
            groups.computeIfAbsent(key.colors[i], ignored -> new ArrayList<>()).add(converted);
        }
        if (RUNS.size() >= MAX_RUNS) {
            retireAll(feed);
            BY_IDENTITY.clear();
        }
        int[] meshes = new int[groups.size()];
        int[] runColors = new int[groups.size()];
        int g = 0;
        for (Map.Entry<Integer, List<float[]>> group : groups.entrySet()) {
            meshes[g] = EntityCapture.reserveMesh();
            runColors[g] = group.getKey();
            EntityModels.writeMesh(feed, meshes[g], group.getValue());
            g++;
        }
        Run run = new Run(meshes, runColors);
        RUNS.put(key.copy(), run);
        return run;
    }

    /** An empty list reset deletes the mesh on the Rust side. */
    private static void retireAll(FeedBuffer feed) {
        for (Run run : RUNS.values()) {
            for (int mesh : run.meshes()) {
                feed.begin(FeedBuffer.TAG_GL_LIST_RESET, 8).putInt(mesh);
            }
        }
        RUNS.clear();
    }

    static void reset() {
        count = 0;
        RUNS.clear();
        BY_IDENTITY.clear();
    }
}
