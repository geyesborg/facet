package org.soutalab.facet.glcompat.debug;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.function.BooleanSupplier;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.ffp.VAOManager;
import org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.DefaultVertexFormat;
import org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.VertexFormat;
import org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.VertexFormatElement;

/** Bounded draw and upload logs. The per-category counters belong to the render thread. */
public final class DrawDiagnostics {
    private static final Logger LOGGER = LogManager.getLogger("GLSMDebug");
    // Frozen: the index is the GL primitive mode itself (GL_POINTS 0
    // through GL_POLYGON 9), so a writable array would let a held
    // reference rename a mode and mislabel which primitive a bounded
    // draw log reported.
    private static final List<String> MODE_NAMES = List.of(
        "POINTS", "LINES", "LINE_LOOP", "LINE_STRIP", "TRIANGLES", "TRIANGLE_STRIP",
        "TRIANGLE_FAN", "QUADS", "QUAD_STRIP", "POLYGON");
    private static volatile boolean enabled = resolveEnabled(
        System.getProperty("facet.debug.drawDiagnostics"),
        org.soutalab.facet.core.FacetDebugFlags.probeString("facet.debug.drawDiagnostics", null),
        org.soutalab.facet.core.DebugProps.bool("facet.glsm.verboseDrawLogs"), org.soutalab.facet.core.DebugProps.bool("facet.glDebug"));
    private static volatile BooleanSupplier worldLoaded = () -> true;

    private DrawDiagnostics() {}

    /**
     * The explicit {@code facet.debug.drawDiagnostics} token resolved through
     * the {@code DebugProps} switch grammar - {@code 1}/{@code true} on,
     * {@code 0}/{@code false} off (explicit false still wins over a
     * legacy-on), surrounding ASCII whitespace ignored, unset or
     * unrecognised resolving to the legacy state.
     * {@code Boolean.parseBoolean} read {@code "1"} and a padded
     * {@code " true "} as off and let any unrecognised value force
     * diagnostics off over a legacy-on, the silent shape {@code DebugProps}
     * exists to repair; the legacy switches already resolve through it. A
     * control or Unicode pad is not switch whitespace and stays
     * unrecognised.
     */
    static boolean resolveEnabled(String primary, boolean legacyVerbose, boolean legacyDebug) {
        return org.soutalab.facet.core.DebugProps.parse(primary, legacyVerbose || legacyDebug);
    }

    /**
     * Direct-or-probe selection for the explicit switch. The key is
     * registered in {@code FacetDebugFlags.REGISTERED_PROPERTIES} as a
     * direct property, but it was read only through
     * {@code FacetDebugFlags.probeString}, which searches the
     * {@code facet.debug.probes} token list and never the direct
     * property - so {@code -Dfacet.debug.drawDiagnostics=true} never
     * enabled the bounded draw logs and {@code =false} could not
     * override a legacy-on, the explicit-false-wins behaviour above
     * only working as a probe token. A non-blank direct value now
     * wins, an ASCII-blank direct value falls through to the probe
     * token (the shadow-cache {@code propertyOrProbe} precedent), and
     * probe-only and legacy configurations resolve exactly as before
     * through the same {@code DebugProps.parse} grammar. Pure and
     * package-visible so the contract test can drive it.
     */
    static boolean resolveEnabled(String direct, String probe, boolean legacyVerbose,
            boolean legacyDebug) {
        String selected = direct != null && !asciiTrim(direct).isEmpty() ? direct : probe;
        return resolveEnabled(selected, legacyVerbose, legacyDebug);
    }

    /** Trims ASCII whitespace only; a control pad is not switch whitespace. */
    private static String asciiTrim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isAsciiWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\f';
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** Changes whether logs can be emitted for the remaining category budgets. */
    public static void setEnabled(boolean value) {
        enabled = value;
    }

    /** Installs a predicate evaluated on the render thread when diagnostics are enabled. */
    public static void setWorldLoadedSupplier(BooleanSupplier supplier) {
        worldLoaded = Objects.requireNonNull(supplier, "supplier");
    }

    public static boolean shouldLogDrawDiagnostics() {
        return enabled && worldLoaded.getAsBoolean();
    }

    enum Category {
        STREAM(128), QUAD(512), FFP(512), DRAW(256), CLIENT_ARRAY(64),
        BUFFER_BUILDER(512), VERTEX_BUFFER(256), PROGRAM_DRAW(1024);

        private final int limit;
        private int emitted;

        Category(int limit) {
            this.limit = limit;
        }

        // Called on the render thread. Saturation keeps the cap in effect for the process lifetime.
        int reserveLine() {
            if (!enabled || emitted == limit || !worldLoaded.getAsBoolean()) {
                return 0;
            }
            return ++emitted;
        }

        void resetForTest() {
            emitted = 0;
        }
    }

    public static void logFfpPreDraw(int flags) {
        int line = Category.FFP.reserveLine();
        if (line != 0) {
            LOGGER.info("ffp-predraw #{} flags=0x{}", line, hex(flags));
        }
    }

    public static void logDrawArrays(String path, int mode, int first, int count) {
        int line = Category.DRAW.reserveLine();
        if (line != 0) {
            LOGGER.info("draw-arrays #{} path={} mode={} first={} count={} vao={} vbo={} ebo={} attribs=[{}]",
                line, path, modeName(mode), first, count, GLStateManager.getBoundVAO(),
                GLStateManager.getBoundVBO(), GLStateManager.getBoundEBO(), attributes());
        }
    }

    public static void logDrawElements(String path, int mode, int count, int type, long offset) {
        int line = Category.DRAW.reserveLine();
        if (line != 0) {
            LOGGER.info("draw-elements #{} path={} mode={} count={} type=0x{} offset={} vao={} vbo={} ebo={} attribs=[{}]",
                line, path, modeName(mode), count, hex(type), offset, GLStateManager.getBoundVAO(),
                GLStateManager.getBoundVBO(), GLStateManager.getBoundEBO(), attributes());
        }
    }

    public static void logDrawOnActiveProgram(String path, int drawMode, int flags, int vertexCount, int program) {
        int line = Category.PROGRAM_DRAW.reserveLine();
        if (line != 0) {
            LOGGER.info("program-draw #{} path={} program={} mode={} flags=0x{} vertices={} attribs=[{}]",
                line, path, program, modeName(drawMode), hex(flags), vertexCount, attributes());
        }
    }

    public static void logStreamingDraw(int drawMode, int flags, int vertexSize, int vertexCount,
                                        int byteCount, int firstVertex, boolean persistent, int vao,
                                        int bufferId, ByteBuffer packed) {
        int line = Category.STREAM.reserveLine();
        if (line != 0) {
            LOGGER.info("stream-draw #{} thread={} mode={} flags=0x{} vertexSize={} vertices={} bytes={} firstVertex={} path={} vao={} vbo={} cachedVao={} cachedVbo={} cachedEbo={} attribs=[{}] sample=[{}]",
                line, Thread.currentThread().getName(), modeName(drawMode), hex(flags), vertexSize, vertexCount,
                byteCount, firstVertex, persistent ? "persistent" : "orphan", vao, bufferId,
                GLStateManager.getBoundVAO(), GLStateManager.getBoundVBO(), GLStateManager.getBoundEBO(),
                attributes(), sampleVertices(packed, flags, vertexSize, vertexCount));
        }
    }

    public static void logQuadConversion(int firstVertex, int vertexCount, int eboId, int prevEbo, long indexOffset) {
        int line = Category.QUAD.reserveLine();
        if (line == 0) return;

        int queriedVao = -1;
        int queriedEbo = -1;
        try {
            queriedVao = DirectGlExecutor.EXECUTOR.getInteger(GL30.GL_VERTEX_ARRAY_BINDING);
            queriedEbo = DirectGlExecutor.EXECUTOR.getInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
        } catch (RuntimeException ignored) {
            // The cached EBO and conversion parameters are still available.
        }
        LOGGER.info("quad-convert #{} firstVertex={} vertices={} quads={} maxVertex={} indexOffset={} ebo={} prevEbo={} cachedEbo={} actualVao={} actualEbo={}",
            line, firstVertex, vertexCount, vertexCount / 4, firstVertex + Math.max(0, vertexCount - 1),
            indexOffset, eboId, prevEbo, GLStateManager.getBoundEBO(), queriedVao, queriedEbo);
    }

    public static void logClientArrayUpload(int totalBytes, int capacity, int targetVbo, int savedVbo, int[] offsets) {
        int line = Category.CLIENT_ARRAY.reserveLine();
        if (line == 0) return;

        StringJoiner inputs = new StringJoiner(" ");
        for (int index = 0; index < VAOManager.MAX_ATTRIBS; index++) {
            if (offsets[index] < 0) continue;
            VAOManager.Attrib a = GLStateManager.getVertexAttrib(index);
            var pointer = a.clientPointer;
            inputs.add(index + ":dst=" + offsets[index]
                + ",remaining=" + (pointer == null ? -1 : pointer.remaining())
                + ",pos=" + (pointer == null ? -1 : pointer.position())
                + ",lim=" + (pointer == null ? -1 : pointer.limit())
                + ",size=" + a.size + ",type=0x" + hex(a.type) + ",stride=" + a.stride + ",norm=" + a.normalized);
        }
        LOGGER.info("client-array-upload #{} totalBytes={} capacity={} targetVbo={} savedVbo={} vao={} attribs=[{}]",
            line, totalBytes, capacity, targetVbo, savedVbo, GLStateManager.getBoundVAO(), inputs);
    }

    public static void logBufferBuilderUpload(String format, int drawMode, int vertexFlags, int stride,
                                               int vertexCount, int byteCount, int vao, int vbo) {
        int line = Category.BUFFER_BUILDER.reserveLine();
        if (line != 0) {
            LOGGER.info("bufferbuilder-upload #{} mode={} flags=0x{} stride={} vertices={} bytes={} vao={} vbo={} format={}",
                line, modeName(drawMode), hex(vertexFlags), stride, vertexCount, byteCount, vao, vbo, format);
        }
    }

    public static void logVertexBufferUpload(String format, int vertexFlags, int stride, int byteCount, int vbo, int vao) {
        int line = Category.VERTEX_BUFFER.reserveLine();
        if (line != 0) {
            LOGGER.info("vertexbuffer-upload #{} flags=0x{} stride={} bytes={} vao={} vbo={} format={}",
                line, hex(vertexFlags), stride, byteCount, vao, vbo, format);
        }
    }

    public static void logVertexBufferDraw(String format, int drawMode, int vertexFlags, int stride,
                                            int vertexCount, int vbo, int vao) {
        int line = Category.VERTEX_BUFFER.reserveLine();
        if (line != 0) {
            LOGGER.info("vertexbuffer-draw #{} mode={} flags=0x{} stride={} vertices={} vao={} vbo={} format={}",
                line, modeName(drawMode), hex(vertexFlags), stride, vertexCount, vao, vbo, format);
        }
    }

    private static String attributes() {
        StringJoiner result = new StringJoiner(" ");
        for (int index = 0; index < 5; index++) {
            VAOManager.Attrib a = GLStateManager.getVertexAttrib(index);
            result.add(index + ":en=" + a.enabled + ",size=" + a.size + ",type=0x" + hex(a.type)
                + ",norm=" + a.normalized + ",stride=" + a.stride + ",off=" + a.offset + ",vbo=" + a.vboId);
        }
        return result.toString();
    }

    private static String sampleVertices(ByteBuffer packed, int flags, int stride, int count) {
        if (packed == null || stride <= 0 || count <= 0) return "none";

        ByteBuffer bytes = packed.duplicate().order(ByteOrder.nativeOrder());
        VertexFormat[] formats = DefaultVertexFormat.ALL_FORMATS;
        VertexFormat format = flags >= 0 && flags < formats.length ? formats[flags] : DefaultVertexFormat.POSITION;
        StringJoiner samples = new StringJoiner(" ");
        for (int index = 0; index < Math.min(count, 2); index++) {
            long base = bytes.position() + (long) index * stride;
            if (base + stride > bytes.limit() || stride < format.getVertexSize()) {
                samples.add("v" + index + "=out-of-range(base=" + base + ",limit=" + bytes.limit() + ")");
                continue;
            }
            samples.add("v" + index + "={" + describeVertex(bytes, (int) base, format) + "}");
        }
        return samples.toString();
    }

    private static String describeVertex(ByteBuffer bytes, int offset, VertexFormat format) {
        StringBuilder fields = new StringBuilder();
        for (VertexFormatElement element : format.getElements()) {
            switch (element.getUsage()) {
                case POSITION -> fields.append(String.format("pos=(%.5f,%.5f,%.5f)",
                    bytes.getFloat(offset), bytes.getFloat(offset + 4), bytes.getFloat(offset + 8)));
                case PRIMARY_UV -> fields.append(String.format(" uv=(%.5f,%.5f)",
                    bytes.getFloat(offset), bytes.getFloat(offset + 4)));
                case COLOR -> fields.append(String.format(" color=0x%08X", bytes.getInt(offset)));
                case SECONDARY_UV -> fields.append(String.format(" light=0x%08X", bytes.getInt(offset)));
                case NORMAL -> {
                    int normal = bytes.getInt(offset);
                    fields.append(String.format(" normal=0x%08X(%d,%d,%d)",
                        normal, (byte) normal, (byte) (normal >> 8), (byte) (normal >> 16)));
                }
                default -> { }
            }
            offset += element.getByteSize();
        }
        return fields.toString();
    }

    private static String modeName(int mode) {
        return mode >= GL11.GL_POINTS && mode <= GL11.GL_POLYGON ? MODE_NAMES.get(mode) : "0x" + hex(mode);
    }

    private static String hex(int value) {
        return Integer.toHexString(value);
    }
}
