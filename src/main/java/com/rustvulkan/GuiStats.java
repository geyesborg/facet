package com.rustvulkan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Dev-only diagnostic ({@code guiStats=true} in rustvulkan-dev.properties):
 * attributes every captured GUI draw to its semantic caller — font, item,
 * gui:<screen>, rndr:<class>, mod:<class> — and reports per-category
 * draws/vertices/vertex-bytes plus record counts every 10 s.
 *
 * Uses a StackWalker walk per emit (~0.5 ms at ~1200 draws/frame): strictly a
 * measurement build, never part of the hot path. Answers the PLAN-GL-SHADOW
 * M5 question of how much GUI traffic actually flows through FontRenderer /
 * RenderItem / Gui helpers versus raw Tessellator or mod paths. */
public final class GuiStats {
    private GuiStats() {}

    public static boolean enabled;

    /** draws, vertices, vertex bytes. */
    private static final HashMap<String, long[]> CATS = new HashMap<>();
    private static long windowStart;
    private static int records, fullRecords;
    private static long recordBytes;
    private static long meshBytes;

    private static final java.lang.StackWalker WALKER =
            java.lang.StackWalker.getInstance(java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE);

    /** GL plumbing between the semantic caller and the emit — skipped when
     * walking the stack. Mixin handler frames appear as these classes too. */
    private static boolean plumbing(Class<?> c) {
        Package p = c.getPackage();
        String pkg = p == null ? "" : p.getName();
        if (pkg.startsWith("com.rustvulkan") || pkg.startsWith("org.lwjgl")
                || pkg.startsWith("java.") || pkg.startsWith("jdk.")) {
            return true;
        }
        String name = c.getName();
        return name.equals("net.minecraft.client.renderer.Tessellator")
                || name.equals("net.minecraft.client.renderer.BufferBuilder")
                || name.equals("net.minecraft.client.renderer.WorldVertexBufferUploader")
                || name.startsWith("net.minecraft.client.renderer.GlStateManager")
                || name.startsWith("net.minecraft.client.renderer.OpenGlHelper");
    }

    /** Called once per emit, after the snap* header describes the draw. */
    public static void draw() {
        if (windowStart == 0) {
            windowStart = System.nanoTime();
        }
        List<String> callers = WALKER.walk(frames -> frames
                .map(java.lang.StackWalker.StackFrame::getDeclaringClass)
                .filter(c -> !plumbing(c))
                .map(Class::getName)
                .limit(2)
                .collect(java.util.stream.Collectors.toList()));
        String cat = bucket(callers);
        long[] c = CATS.computeIfAbsent(cat, k -> new long[3]);
        c[0]++;
        c[1] += EntityCapture.snapVertices;
        c[2] += EntityCapture.snapLen;
        report();
    }

    /** One draw record emitted (a group started). {@code full} is a full-state
     * writeDraw miss vs a TAG_GUI_DRAW_SAME hit. {@code field} is the first
     * differing probe index (see {@code GuiCapture.probe}). */
    public static void record(boolean full, int field) {
        records++;
        if (full) {
            fullRecords++;
            recordBytes += 904;
            MISS_FIELDS[bucketIndex(field)]++;
        } else {
            recordBytes += 12;
        }
    }

    /** First-differing probe index histogram: which field family breaks the
     * SAME replay. Ranges match {@code GuiCapture.probe}'s write order. */
    private static final long[] MISS_FIELDS = new long[15];
    private static final String[] MISS_NAMES = {
            "unit", "bind0", "bind1", "state", "enables", "scissor", "viewport",
            "color", "normal", "mv", "proj", "tm0", "tm1", "tm2", "len"};

    private static int bucketIndex(int i) {
        if (i == 0) return 0;
        if (i == 1) return 1;
        if (i == 2) return 2;
        if (i < 0 || i >= 104) return 14;
        if (i < 8) return 3;
        if (i == 8) return 4;
        if (i < 13) return 5;
        if (i < 17) return 6;
        if (i < 21) return 7;
        if (i < 24) return 8;
        if (i < 40) return 9;
        if (i < 56) return 10;
        if (i < 72) return 11;
        if (i < 88) return 12;
        return 13;
    }

    /** A retained GUI mesh upload at group flush. */
    public static void mesh(int vertexBytes) {
        meshBytes += vertexBytes;
    }

    /** Upload classifier: {@code hash} repeats mean the same content landed on
     * a different slot (aliasing churn — a content-keyed mesh dedups it);
     * {@code diff} is the first byte offset of the change, -2 for a fresh
     * mesh, -1 for byte-identical content (signature-only churn). */
    private static final java.util.HashSet<Long> SEEN = new java.util.HashSet<>();
    private static long uploads, repeatUploads, freshUploads, sigOnlyUploads;
    private static final java.util.HashMap<Integer, int[]> DIFFS = new java.util.HashMap<>();

    public static void upload(long hash, int diff) {
        uploads++;
        if (!SEEN.add(hash)) {
            repeatUploads++;
        }
        if (diff == -2) {
            freshUploads++;
        } else if (diff == -1) {
            sigOnlyUploads++;
        } else {
            int[] bucket = DIFFS.computeIfAbsent(diff / 64, k -> new int[1]);
            bucket[0]++;
        }
    }

    private static String simple(String name) {
        String s = name.substring(name.lastIndexOf('.') + 1);
        int dollar = s.indexOf('$');
        return dollar >= 0 ? s.substring(0, dollar) : s;
    }

    private static String bucket(List<String> callers) {
        if (callers.isEmpty()) {
            return "unknown";
        }
        String first = callers.get(0);
        if (first.equals("net.minecraft.client.gui.FontRenderer")) {
            return "font";
        }
        if (first.equals("net.minecraft.client.renderer.RenderItem")) {
            return "item";
        }
        // Generic helper methods (Gui.drawRect etc.) show the declaring class as
        // the frame — attribute to the screen that invoked it instead.
        if (first.equals("net.minecraft.client.gui.Gui") && callers.size() > 1) {
            first = callers.get(1);
        }
        String s = simple(first);
        if (first.startsWith("net.minecraft.client.gui.")) {
            return "gui:" + s;
        }
        if (first.startsWith("net.minecraft.client.renderer.")) {
            return "rndr:" + s;
        }
        if (first.startsWith("net.minecraft.client.")) {
            return "mc:" + s;
        }
        if (first.startsWith("net.minecraft.")) {
            return "mc:" + s;
        }
        if (first.startsWith("net.minecraftforge.")) {
            return "forge:" + s;
        }
        return "mod:" + s;
    }

    private static void report() {
        long now = System.nanoTime();
        if (now - windowStart < 10_000_000_000L) {
            return;
        }
        double seconds = (now - windowStart) / 1e9;
        List<Map.Entry<String, long[]>> top = new ArrayList<>(CATS.entrySet());
        top.sort(Comparator.comparingLong((Map.Entry<String, long[]> e) -> e.getValue()[2]).reversed());
        StringBuilder sb = new StringBuilder("gui stats:");
        for (Map.Entry<String, long[]> e : top) {
            long[] c = e.getValue();
            sb.append(String.format(" %s[%.0f draws/s %.0f verts/s %.1fKB/s]",
                    e.getKey(), c[0] / seconds, c[1] / seconds, c[2] / seconds / 1024.0));
        }
        sb.append(String.format(" | %.0f records/s (%.0f full, %.1fKB) mesh %.1fKB/s",
                records / seconds, (double) fullRecords / seconds,
                recordBytes / 1024.0, meshBytes / seconds / 1024.0));
        if (fullRecords > 0) {
            StringBuilder fields = new StringBuilder(" | miss fields");
            java.util.stream.IntStream.range(0, MISS_FIELDS.length)
                    .filter(i -> MISS_FIELDS[i] > 0)
                    .boxed().sorted(java.util.Comparator.comparingLong(i -> -MISS_FIELDS[i]))
                    .limit(5).forEach(i -> fields.append(String.format(" %s:%.0f",
                            MISS_NAMES[i], MISS_FIELDS[i] / seconds)));
            sb.append(fields);
            java.util.Arrays.fill(MISS_FIELDS, 0);
        }
        if (uploads > 0) {
            sb.append(String.format(" | uploads %.0f/s (repeat %.0f%% sigonly %.0f%% fresh %.0f%%)",
                    uploads / seconds, repeatUploads * 100.0 / uploads,
                    sigOnlyUploads * 100.0 / uploads, freshUploads * 100.0 / uploads));
            DIFFS.entrySet().stream().sorted(java.util.Comparator.<Map.Entry<Integer, int[]>>comparingInt(e -> -e.getValue()[0]))
                    .limit(4).forEach(e -> sb.append(String.format(" d%dx%d", e.getKey() * 64, e.getValue()[0])));
        }
        RustVulkanMod.LOGGER.info(sb.toString());
        CATS.clear();
        DIFFS.clear();
        records = fullRecords = 0;
        uploads = repeatUploads = freshUploads = sigOnlyUploads = 0;
        recordBytes = meshBytes = 0;
        windowStart = now;
    }
}
