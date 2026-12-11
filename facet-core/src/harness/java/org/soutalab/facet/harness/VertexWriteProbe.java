package org.soutalab.facet.harness;

import java.lang.management.ManagementFactory;

/**
 * The vertex-write path probe (issue #429 section 14: measuring the vertex-write path's JIT
 * blind spot).
 * <p>
 * The claim under test is DUATAR's: that Java + LWJGL vertex writes fall out of the JIT's optimised shape, so
 * a per-element builder call chain costs several times what the same bytes cost when written in bulk. Facet's
 * Lane 2 has both shapes - the generic {@code BufferBuilder} chain every mod uses, and the bulk
 * {@code addVertexData(int[])} fast path the particle renderer takes - so the question is whether the bulk
 * path is actually buying anything on this JVM.
 * <p>
 * This is a self-contained micro-measurement, not a benchmark suite: three write shapes writing the same
 * 7-int vertex (position 3F, uv 2F, colour 4UB, light 2Short), warmed up, then timed over enough vertices that
 * a timer read is not noise, with per-thread allocation bytes counted beside the time. The shape of the answer
 * (per-element chains costing more per vertex, and allocating, and the bulk write not allocating) is what the
 * particle fast path's design assumes; the absolute numbers belong to the machine it ran on.
 * <p>
 * Run: {@code java -cp <harness classes> org.soutalab.facet.harness.VertexWriteProbe [vertices]}.
 */
public final class VertexWriteProbe {

    /** The per-element chain a {@code BufferBuilder} user calls, as an interface so the JIT cannot inline it away. */
    interface VertexSink {
        VertexSink pos(float x, float y, float z);

        VertexSink tex(float u, float v);

        VertexSink color(float r, float g, float b, float a);

        VertexSink lightmap(int block, int sky);

        void endVertex();
    }

    /** Shape A: the per-element chain writing into an int[] one field at a time (the generic recording shape). */
    static final class ElementSink implements VertexSink {
        int[] data;
        int cursor;

        ElementSink(int capacityWords) {
            this.data = new int[capacityWords];
        }

        private void ensure(int words) {
            if (cursor + words > data.length) {
                int[] grown = new int[data.length * 2];
                System.arraycopy(data, 0, grown, 0, data.length);
                data = grown;
            }
        }

        @Override
        public VertexSink pos(float x, float y, float z) {
            ensure(3);
            data[cursor++] = Float.floatToRawIntBits(x);
            data[cursor++] = Float.floatToRawIntBits(y);
            data[cursor++] = Float.floatToRawIntBits(z);
            return this;
        }

        @Override
        public VertexSink tex(float u, float v) {
            ensure(2);
            data[cursor++] = Float.floatToRawIntBits(u);
            data[cursor++] = Float.floatToRawIntBits(v);
            return this;
        }

        @Override
        public VertexSink color(float r, float g, float b, float a) {
            ensure(1);
            data[cursor++] = (int) (r * 255) | ((int) (g * 255) << 8) | ((int) (b * 255) << 16)
                    | ((int) (a * 255) << 24);
            return this;
        }

        @Override
        public VertexSink lightmap(int block, int sky) {
            ensure(1);
            data[cursor++] = (block & 0xFFFF) | (sky << 16);
            return this;
        }

        @Override
        public void endVertex() {
        }
    }

    /** Shape B: the same vertex written as one bulk array copy (the particle fast path's shape). */
    static final class BulkSink {
        int[] data;
        int cursor;
        final int[] quad = new int[28];

        BulkSink(int capacityWords) {
            this.data = new int[capacityWords];
        }

        private void ensure(int words) {
            if (cursor + words > data.length) {
                int[] grown = new int[data.length * 2];
                System.arraycopy(data, 0, grown, 0, data.length);
                data = grown;
            }
        }

        void vertex(int at, float x, float y, float z, float u, float v, int colour, int light) {
            quad[at] = Float.floatToRawIntBits(x);
            quad[at + 1] = Float.floatToRawIntBits(y);
            quad[at + 2] = Float.floatToRawIntBits(z);
            quad[at + 3] = Float.floatToRawIntBits(u);
            quad[at + 4] = Float.floatToRawIntBits(v);
            quad[at + 5] = colour;
            quad[at + 6] = light;
        }

        void addVertexData(int[] source, int length) {
            ensure(length);
            System.arraycopy(source, 0, data, cursor, length);
            cursor += length;
        }
    }

    /**
     * Shape C: the generic recording shape vanilla's {@code BufferBuilder} has - one call per vertex element, each
     * one switching on the element's kind and advancing an offset. The interface plus the switch is what the bulk
     * path removes; a shape without it would compare the bulk copy against an already-inlined loop.
     */
    static final class SwitchSink implements VertexSink {
        int[] data;
        int cursor;
        int offset;
        int vertexCount;
        /** The format's element kinds, as the builder would have resolved them once. */
        static final int[] KINDS = {0, 0, 0, 1, 1, 2, 3};

        SwitchSink(int capacityWords) {
            this.data = new int[capacityWords];
        }

        private void put(int word) {
            int kind = KINDS[offset];
            int value;
            switch (kind) {
                case 0 -> value = word;                       // float bits, written raw
                case 1 -> value = Float.floatToRawIntBits(Float.intBitsToFloat(word) * 0.5f);
                case 2 -> value = word & 0xFF00FF00;          // colour, masked per element
                default -> value = word | 0x000F0000;         // lightmap, normalised
            }
            data[cursor++] = value;
            offset++;
        }

        @Override
        public VertexSink pos(float x, float y, float z) {
            put(Float.floatToRawIntBits(x));
            put(Float.floatToRawIntBits(y));
            put(Float.floatToRawIntBits(z));
            return this;
        }

        @Override
        public VertexSink tex(float u, float v) {
            put(Float.floatToRawIntBits(u));
            put(Float.floatToRawIntBits(v));
            return this;
        }

        @Override
        public VertexSink color(float r, float g, float b, float a) {
            put((int) (r * 255) | ((int) (g * 255) << 8));
            return this;
        }

        @Override
        public VertexSink lightmap(int block, int sky) {
            put((block & 0xFFFF) | (sky << 16));
            return this;
        }

        @Override
        public void endVertex() {
            offset = 0;
            vertexCount++;
        }
    }

    private VertexWriteProbe() {
    }

    public static void main(String[] args) {
        int vertices = args.length > 0 ? Integer.parseInt(args[0]) : 4_000_000;
        int quads = vertices / 4;
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().getId();

        // Warm up every shape on a small count: the measured runs then see compiled code.
        runElement(new ElementSink(40_000 * 7), 40_000);
        runBulk(new BulkSink(10_000 * 28), 10_000);
        runElement(new SwitchSink(40_000 * 7), 40_000);

        // Each shape runs several times and the minimum is reported: a shared machine's noise only ever makes a
        // run slower, so the minimum is the closest estimate of the shape's own cost (a single run on a busy box
        // reports the box, not the shape).
        int reps = 5;
        long elementNanos = Long.MAX_VALUE;
        long bulkNanos = Long.MAX_VALUE;
        long switchNanos = Long.MAX_VALUE;
        long elementAlloc = 0;
        long bulkAlloc = 0;
        long switchAlloc = 0;
        // Capacity sized up front and allocated before the windows: the measurement is about the write shape, not
        // about array growth (a growing sink would measure the copy instead, and both shapes would pay it).
        ElementSink element = new ElementSink(vertices * 7);
        BulkSink bulk = new BulkSink(quads * 28);
        SwitchSink switched = new SwitchSink(vertices * 7);
        for (int rep = 0; rep < reps; rep++) {
            element.cursor = 0;
            long allocBefore = threads.getThreadAllocatedBytes(threadId);
            long start = System.nanoTime();
            runElement(element, vertices);
            long elapsed = System.nanoTime() - start;
            elementNanos = Math.min(elementNanos, elapsed);
            elementAlloc = Math.max(elementAlloc, threads.getThreadAllocatedBytes(threadId) - allocBefore);

            bulk.cursor = 0;
            allocBefore = threads.getThreadAllocatedBytes(threadId);
            start = System.nanoTime();
            runBulk(bulk, quads);
            elapsed = System.nanoTime() - start;
            bulkNanos = Math.min(bulkNanos, elapsed);
            bulkAlloc = Math.max(bulkAlloc, threads.getThreadAllocatedBytes(threadId) - allocBefore);

            switched.cursor = 0;
            allocBefore = threads.getThreadAllocatedBytes(threadId);
            start = System.nanoTime();
            runElement(switched, vertices);
            elapsed = System.nanoTime() - start;
            switchNanos = Math.min(switchNanos, elapsed);
            switchAlloc = Math.max(switchAlloc, threads.getThreadAllocatedBytes(threadId) - allocBefore);
        }

        // Consume both buffers: without a reader the JIT is free to delete the writes, which is exactly the trap
        // this probe exists to expose in a benchmark. The checksum is printed so the numbers are visibly attached
        // to real writes.
        long elementChecksum = checksum(element.data, element.cursor);
        long bulkChecksum = checksum(bulk.data, bulk.cursor);
        long switchChecksum = checksum(switched.data, switched.cursor);

        double elementNsPerVertex = (double) elementNanos / vertices;
        double bulkNsPerVertex = (double) bulkNanos / (quads * 4.0);
        System.out.println("FACET_VERTEX_WRITE_PROBE jvm=" + System.getProperty("java.version")
                + " vertices=" + vertices
                + " elementNsPerVertex=" + String.format("%.2f", elementNsPerVertex)
                + " bulkNsPerVertex=" + String.format("%.2f", bulkNsPerVertex)
                + " ratio=" + String.format("%.2f", elementNsPerVertex / Math.max(0.01, bulkNsPerVertex))
                + " switchNsPerVertex=" + String.format("%.2f", (double) switchNanos / vertices)
                + " switchRatio=" + String.format("%.2f", (double) switchNanos / vertices
                        / Math.max(0.01, bulkNsPerVertex))
                + " switchAllocBytes=" + switchAlloc
                + " elementAllocBytes=" + elementAlloc
                + " bulkAllocBytes=" + bulkAlloc
                + " elementWords=" + element.cursor
                + " bulkWords=" + bulk.cursor
                + " elementChecksum=" + elementChecksum
                + " bulkChecksum=" + bulkChecksum
                + " switchChecksum=" + switchChecksum);
    }

    /** {@return a cheap order-sensitive fold over the written words, so the writes cannot be eliminated}. */
    private static long checksum(int[] data, int length) {
        long sum = 0;
        for (int i = 0; i < length; i++) {
            sum = sum * 31 + data[i];
        }
        return sum;
    }

    private static void runElement(VertexSink sink, int vertices) {
        float t = 0.0f;
        for (int i = 0; i < vertices; i++) {
            t = i * 1.0e-6f;
            sink.pos(t, t + 1, t + 2).tex(0.5f, 0.25f).color(1.0f, 0.75f, 0.5f, 1.0f).lightmap(240, 15)
                    .endVertex();
        }
    }

    private static void runBulk(BulkSink sink, int quads) {
        for (int i = 0; i < quads; i++) {
            float t = i * 1.0e-6f;
            int colour = 0xFF000000 | 0x00FF0000;
            int light = (240 & 0xFFFF) | (15 << 16);
            for (int corner = 0; corner < 4; corner++) {
                sink.vertex(corner * 7, t + corner, t, t, 0.5f, 0.25f, colour, light);
            }
            sink.addVertexData(sink.quad, 28);
        }
    }
}
