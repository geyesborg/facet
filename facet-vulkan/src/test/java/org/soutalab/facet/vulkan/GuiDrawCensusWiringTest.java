package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-118's GUI draw census, executed: the census classifies every accepted immediate group by
 * the screen-space bounds of its vertices, prints one {@code FACET_GUI_DRAW_CENSUS} line per
 * draw crossing the watched rectangle, suppresses past a per-frame cap and rolls a
 * {@code FACET_GUI_DRAW_CENSUS_FRAME} summary per frame. Every one of those decisions is CPU
 * arithmetic over the group's own vertex memory, projection and viewport, so the original
 * source-only pins are replaced here by executions against real groups backed by real vertex
 * memory: crossing and non-crossing quads, the unknown-bounds records, the frame roll, the
 * suppression cap, the transform's effect on the bounds and the rectangle parser.
 * <p>
 * The seat guards ({@code if (GuiDrawCensus.ENABLED)}) sit inside the device-bound accept and
 * submit paths of {@code Lane2ImmediateRecorder} and {@code VulkanDirectGlSink}, so they
 * remain documented structural exceptions per {@code docs/test-contracts.md}.
 */
class GuiDrawCensusWiringTest {

    /** Distinct frame-id ranges per test, so the static ledger's roll never crosses tests. */
    private static final AtomicLong FRAME_BASE = new AtomicLong(1_000_000L);

    private final ByteArrayOutputStream capturedOut = new ByteArrayOutputStream();
    private PrintStream savedOut;

    @BeforeEach
    void captureStdout() {
        this.savedOut = System.out;
        System.setOut(new PrintStream(this.capturedOut));
    }

    @AfterEach
    void restoreStdout() {
        System.setOut(this.savedOut);
    }

    private String output() {
        System.out.flush();
        return this.capturedOut.toString();
    }

    private static long nextFrame() {
        return FRAME_BASE.getAndIncrement();
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static float[] identity() {
        float[] m = new float[16];
        m[0] = m[5] = m[10] = m[15] = 1.0f;
        return m;
    }

    /** A mesh shell whose vertex memory is a real native allocation of position-only vertices. */
    private static final class MeshFixture implements AutoCloseable {
        final VulkanDynamicMesh mesh;
        private final ByteBuffer memory;

        MeshFixture(float[][] vertices) throws ReflectiveOperationException {
            int stride = 12;
            this.memory = MemoryUtil.memAlloc(vertices.length * stride);
            for (int v = 0; v < vertices.length; v++) {
                long offset = MemoryUtil.memAddress(this.memory) + (long) v * stride;
                MemoryUtil.memPutFloat(offset, vertices[v][0]);
                MemoryUtil.memPutFloat(offset + 4, vertices[v][1]);
                MemoryUtil.memPutFloat(offset + 8, vertices[v][2]);
            }
            VulkanHostBuffer host = TestInstances.allocate(VulkanHostBuffer.class);
            setField(host, "mapped", MemoryUtil.memAddress(this.memory));
            this.mesh = TestInstances.allocate(VulkanDynamicMesh.class);
            setField(this.mesh, "vertices", host);
            setField(this.mesh, "vertexCount", vertices.length);
            setField(this.mesh, "layout", VulkanDynamicMesh.Layout.positionOnly(stride));
        }

        @Override
        public void close() {
            MemoryUtil.memFree(this.memory);
        }
    }

    private static ImmediateGroup group(VulkanDynamicMesh mesh, float[] modelView) {
        ImmediateGroup group = new ImmediateGroup(mesh, identity(), modelView, 3, 42, 0L, null, 0x10L);
        group.viewportValues = new int[] {0, 0, 1280, 720};
        group.batches = 2;
        return group;
    }

    // ---- Execution tests -------------------------------------------------------

    @Test
    void crossingGroupPrintsItsCensusLineWithTheSeatsFacts() throws Exception {
        try (MeshFixture fixture = new MeshFixture(new float[][] {
                {-1.0f, -1.0f, 0.0f}, {1.0f, -1.0f, 0.0f}, {1.0f, 1.0f, 0.0f}, {-1.0f, 1.0f, 0.0f}})) {
            long frame = nextFrame();
            GuiDrawCensus.noteGroup("lane2", frame, group(fixture.mesh, identity()), "the-opening-caller");
            String line = output();
            assertTrue(line.contains("FACET_GUI_DRAW_CENSUS frame=" + frame),
                    "a full-screen quad crosses the watched rectangle: " + line);
            assertTrue(line.contains("lane=lane2"), "the lane is recorded");
            assertTrue(line.contains("mode=QUADS(7)"), "the draw mode is named: " + line);
            assertTrue(line.contains("fmt=3"), "the format id is recorded");
            assertTrue(line.contains("verts=4"), "the vertex count is recorded");
            assertTrue(line.contains("batches=2"), "the merged batch count is recorded");
            assertTrue(line.contains("tex=42"), "the texture is recorded");
            assertTrue(line.contains("bboxPx=["), "the pixel bounds print: " + line);
            assertTrue(line.contains("vp=0,0 1280x720"), "the viewport prints: " + line);
            assertTrue(line.contains("stack=the-opening-caller"),
                    "the caller stack captured at the seat prints, not a capture-here stack");
        }
    }

    @Test
    void groupOutsideTheRectanglePrintsNothing() throws Exception {
        // The far top-right of the frame, well outside x 520..585 / y 5..205 in either row order.
        try (MeshFixture fixture = new MeshFixture(new float[][] {
                {0.90f, 0.90f, 0.0f}, {0.95f, 0.90f, 0.0f}, {0.95f, 0.95f, 0.0f}, {0.90f, 0.95f, 0.0f}})) {
            GuiDrawCensus.noteGroup("lane2", nextFrame(), group(fixture.mesh, identity()), "stack");
            assertFalse(output().contains("FACET_GUI_DRAW_CENSUS frame="),
                    "a quad that does not cross the rectangle records nothing: " + output());
        }
    }

    @Test
    void theTransformMovesTheBoundsIntoAndOutOfTheRectangle() throws Exception {
        // A quad tall in y but narrow in x at the NDC centre does not cross the rectangle's x
        // range; translating it in x onto the rectangle does - the projection x modelView
        // multiplication is what moves it. The tall y span overlaps the rectangle in either row
        // order, so the x arithmetic is what the test discriminates.
        float[][] corners = {
                {-0.05f, -0.7f, 0.0f}, {0.05f, -0.7f, 0.0f}, {0.05f, 0.7f, 0.0f}, {-0.05f, 0.7f, 0.0f}};
        try (MeshFixture fixture = new MeshFixture(corners)) {
            GuiDrawCensus.noteGroup("lane2", nextFrame(), group(fixture.mesh, identity()), "stack");
            assertFalse(output().contains("FACET_GUI_DRAW_CENSUS frame="),
                    "the untranslated centre quad misses x 520..585: " + output());

            this.capturedOut.reset();
            float[] moved = identity();
            // ndc x -0.19..-0.09 is pixel x 518..582 of 1280 - inside the rectangle's 520..585.
            moved[12] = -0.14f;
            GuiDrawCensus.noteGroup("lane2", nextFrame(), group(fixture.mesh, moved), "stack");
            assertTrue(output().contains("FACET_GUI_DRAW_CENSUS frame="),
                    "the translated quad crosses: " + output());
        }
    }

    @Test
    void missingInputsRecordTheUnknownBoundsReason() throws Exception {
        long frame = nextFrame();
        ImmediateGroup noMesh = group(null, identity());
        GuiDrawCensus.noteGroup("lane2", frame, noMesh, "stack");
        assertTrue(output().contains("bbox=unknown(noVertexMemory)"),
                "a meshless group is recorded, not dropped: " + output());

        this.capturedOut.reset();
        try (MeshFixture fixture = new MeshFixture(new float[][] {
                {-1.0f, -1.0f, 0.0f}, {1.0f, -1.0f, 0.0f}, {1.0f, 1.0f, 0.0f}, {-1.0f, 1.0f, 0.0f}})) {
            ImmediateGroup noViewport = group(fixture.mesh, identity());
            noViewport.viewportValues = null;
            GuiDrawCensus.noteGroup("lane2q", frame, noViewport, "stack");
            assertTrue(output().contains("bbox=unknown(noViewport)"),
                    "a groupless viewport is recorded with its own reason: " + output());
            assertTrue(output().contains("lane=lane2q"), "the queueing lane is recorded");
        }
    }

    @Test
    void theFrameRollSummarizesThePreviousFrame() throws Exception {
        try (MeshFixture fixture = new MeshFixture(new float[][] {
                {-1.0f, -1.0f, 0.0f}, {1.0f, -1.0f, 0.0f}, {1.0f, 1.0f, 0.0f}, {-1.0f, 1.0f, 0.0f}})) {
            long frame = nextFrame();
            GuiDrawCensus.noteGroup("lane2", frame, group(fixture.mesh, identity()), "stack");
            this.capturedOut.reset();
            // The next frame's first note emits the finished frame's summary first.
            GuiDrawCensus.noteGroup("lane2", nextFrame(), group(fixture.mesh, identity()), "stack");
            String line = output();
            assertTrue(line.contains("FACET_GUI_DRAW_CENSUS_FRAME frame=" + frame
                    + " hits=1 printed=1 suppressed=0 unknown=0"),
                    "the frame summary carries the frame's own totals: " + line);
        }
    }

    @Test
    void thePerFrameCapSuppressesAndTheSummaryCountsTheSuppression() throws Exception {
        try (MeshFixture fixture = new MeshFixture(new float[][] {
                {-1.0f, -1.0f, 0.0f}, {1.0f, -1.0f, 0.0f}, {1.0f, 1.0f, 0.0f}, {-1.0f, 1.0f, 0.0f}})) {
            long frame = nextFrame();
            int noted = 64 + 2;
            for (int i = 0; i < noted; i++) {
                GuiDrawCensus.noteGroup("lane2", frame, group(fixture.mesh, identity()), "stack");
            }
            long printed = output().lines()
                    .filter(line -> line.contains("FACET_GUI_DRAW_CENSUS frame=" + frame)).count();
            assertEquals(64, printed,
                    "the cap holds the frame at 64 printed lines whatever the draw count");

            this.capturedOut.reset();
            GuiDrawCensus.noteGroup("lane2", nextFrame(), group(fixture.mesh, identity()), "stack");
            assertTrue(output().contains("hits=66 printed=64 suppressed=2"),
                    "suppression is counted, never silent: " + output());
        }
    }

    @Test
    void parseRectNormalizesInvertedCornersAndFallsBackOnGarbage() throws Exception {
        Method parseRect = GuiDrawCensus.class.getDeclaredMethod("parseRect", String.class);
        parseRect.setAccessible(true);
        assertArrayEquals(new int[] {520, 5, 585, 205}, (int[]) parseRect.invoke(null, (Object) null),
                "no override is the measured streak's default rectangle");
        assertArrayEquals(new int[] {520, 5, 585, 205}, (int[]) parseRect.invoke(null, "585,205,520,5"),
                "inverted corners normalize to min/max");
        assertArrayEquals(new int[] {520, 5, 585, 205}, (int[]) parseRect.invoke(null, "garbage"),
                "a malformed override falls back to the default");
        assertArrayEquals(new int[] {1, 2, 3, 4}, (int[]) parseRect.invoke(null, "1,2,3,4"),
                "a well-formed override parses");
    }

    // ---- Documented structural exception (docs/test-contracts.md) --------------

    /**
     * Structural exception: the {@code if (GuiDrawCensus.ENABLED)} seat guards sit inside the
     * device-bound accept path of {@code Lane2ImmediateRecorder} and the submit path of
     * {@code VulkanDirectGlSink}, so their placement cannot execute on a CPU-only harness. The
     * census behaviour behind the guards is executed above; this pin certifies the seats stay
     * wired and gated.
     */
    @Test
    void everySeatStaysBehindTheEnabledGuard() throws IOException {
        String recorder = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        assertGuarded(recorder, "GuiDrawCensus.callerStack()", 400);
        assertGuarded(recorder, "GuiDrawCensus.noteGroup(", 400);
        String sink = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        assertGuarded(sink, "GuiDrawCensus.noteLane3Draw(", 400);
        String census = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GuiDrawCensus.java");
        assertTrue(census.contains(
                "public static final boolean ENABLED = DebugProps.bool(\"facet.debug.guiDrawCensus\");"),
                "the gate resolves through DebugProps under facet.debug.guiDrawCensus");
    }

    private static void assertGuarded(String text, String call, int window) {
        int count = 0;
        for (int at = text.indexOf(call); at >= 0; at = text.indexOf(call, at + call.length())) {
            count++;
            String before = text.substring(Math.max(0, at - window), at);
            assertTrue(before.contains("GuiDrawCensus.ENABLED"),
                    "unguarded census call at index " + at + ": ..." + before);
        }
        assertTrue(count > 0, "census call missing entirely: " + call);
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
