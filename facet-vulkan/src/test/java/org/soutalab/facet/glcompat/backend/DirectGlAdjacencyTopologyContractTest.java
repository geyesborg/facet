package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.PrimitiveTopology;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

/**
 * The adjacency-topology contract: the geometry-shader converter fix left a geometry
 * program declaring {@code layout(lines_adjacency / triangles_adjacency) in} able to
 * lower, link and pipeline while no draw could feed it - the assembler's mode mapping
 * had no adjacency forms and silently served such draws as TRIANGLES. The contract is
 * that the four adjacency GL modes now reach the sink as their own topologies, that a
 * device without the geometryShader feature refuses them counted (a WITH_ADJACENCY
 * pipeline there is a validation error, not a draw), and that every pre-existing
 * mode's mapping is unchanged - the whole table pinned in one place.
 */
final class DirectGlAdjacencyTopologyContractTest {

    private static final int GL_POINTS = 0x0000;
    private static final int GL_LINES = 0x0001;
    private static final int GL_LINE_LOOP = 0x0002;
    private static final int GL_LINE_STRIP = 0x0003;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_TRIANGLE_STRIP = 0x0005;
    private static final int GL_TRIANGLE_FAN = 0x0006;
    private static final int GL_QUADS = 0x0007;
    private static final int GL_LINES_ADJACENCY = 0x000A;
    private static final int GL_LINE_STRIP_ADJACENCY = 0x000B;
    private static final int GL_TRIANGLES_ADJACENCY = 0x000C;
    private static final int GL_TRIANGLE_STRIP_ADJACENCY = 0x000D;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    @AfterEach
    void clearDevicePublication() {
        PackCompilerCapabilities.publishDevice(null);
    }

    // -- (a) adjacency forms reach the sink ------------------------------------------

    @Test
    void adjacencyModesReachTheSinkAsTheirOwnTopologies() {
        PackCompilerCapabilities.publishDevice(PackCompilerCapabilities.forDevice(true));
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindVertexArray(executor);

        executor.drawArrays(GL_LINES_ADJACENCY, 0, 4);
        executor.drawArrays(GL_LINE_STRIP_ADJACENCY, 0, 6);
        executor.drawArrays(GL_TRIANGLES_ADJACENCY, 0, 6);
        executor.drawArrays(GL_TRIANGLE_STRIP_ADJACENCY, 0, 8);

        assertEquals(0, executor.droppedDraws(), "adjacency draws are served, not dropped");
        assertEquals(4, sink.draws.size());
        assertEquals(PrimitiveTopology.LINES_ADJACENCY, sink.draws.get(0).state().topology());
        assertEquals(PrimitiveTopology.LINE_STRIP_ADJACENCY, sink.draws.get(1).state().topology());
        assertEquals(PrimitiveTopology.TRIANGLES_ADJACENCY, sink.draws.get(2).state().topology());
        assertEquals(PrimitiveTopology.TRIANGLE_STRIP_ADJACENCY,
                sink.draws.get(3).state().topology());
    }

    // -- (b) the geometry feature gate ------------------------------------------------

    @Test
    void adjacencyDrawWithoutGeometryFeatureIsRefusedAndCounted() {
        PackCompilerCapabilities.publishDevice(PackCompilerCapabilities.forDevice(false));
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindVertexArray(executor);
        long reasonBefore = DirectGlDropCensus.count(
                DirectGlDropCensus.Reason.ADJACENCY_REQUIRES_GEOMETRY_SHADER);
        int droppedBefore = executor.droppedDraws();

        executor.drawArrays(GL_TRIANGLES_ADJACENCY, 0, 6);

        assertEquals(droppedBefore + 1, executor.droppedDraws(),
                "the unservable draw is dropped, not submitted with an invalid topology");
        assertEquals(reasonBefore + 1, DirectGlDropCensus.count(
                        DirectGlDropCensus.Reason.ADJACENCY_REQUIRES_GEOMETRY_SHADER),
                "the refusal is counted under the reason naming the missing feature");
        assertTrue(sink.draws.isEmpty(), "no draw reaches the sink");

        // The gate is adjacency-only: an ordinary draw under the same publication draws.
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(1, sink.draws.size());
        assertEquals(PrimitiveTopology.TRIANGLES, sink.draws.get(0).state().topology());
    }

    // -- (c) the whole mode table, pinned in one place --------------------------------

    @Test
    void theWholeModeTableReachesTheSinkUnchanged() {
        PackCompilerCapabilities.publishDevice(PackCompilerCapabilities.forDevice(true));
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindVertexArray(executor);

        // mode, vertex count, topology the sink must see - the pre-existing rows are
        // the regression pin (LINE_LOOP rides LINE_STRIP, QUADS expand to indexed
        // TRIANGLES), the adjacency rows are the new forms.
        Object[][] table = {
                {GL_POINTS, 3, PrimitiveTopology.POINTS},
                {GL_LINES, 4, PrimitiveTopology.LINES},
                {GL_LINE_LOOP, 4, PrimitiveTopology.LINE_STRIP},
                {GL_LINE_STRIP, 4, PrimitiveTopology.LINE_STRIP},
                {GL_TRIANGLES, 3, PrimitiveTopology.TRIANGLES},
                {GL_TRIANGLE_STRIP, 4, PrimitiveTopology.TRIANGLE_STRIP},
                {GL_TRIANGLE_FAN, 4, PrimitiveTopology.TRIANGLE_FAN},
                {GL_QUADS, 4, PrimitiveTopology.TRIANGLES},
                {GL_LINES_ADJACENCY, 4, PrimitiveTopology.LINES_ADJACENCY},
                {GL_LINE_STRIP_ADJACENCY, 6, PrimitiveTopology.LINE_STRIP_ADJACENCY},
                {GL_TRIANGLES_ADJACENCY, 6, PrimitiveTopology.TRIANGLES_ADJACENCY},
                {GL_TRIANGLE_STRIP_ADJACENCY, 8, PrimitiveTopology.TRIANGLE_STRIP_ADJACENCY},
        };
        for (Object[] row : table) {
            executor.drawArrays((Integer) row[0], 0, (Integer) row[1]);
        }

        assertEquals(0, executor.droppedDraws(), "every mode in the table is served");
        assertEquals(table.length, sink.draws.size());
        for (int i = 0; i < table.length; i++) {
            assertEquals(table[i][2], sink.draws.get(i).state().topology(),
                    "mode 0x" + Integer.toHexString((Integer) table[i][0]));
        }
    }

    // -- (d) the sink's Vulkan mapping (source pin: pipeline creation needs a device) --

    @Test
    void sinkMapsAdjacencyTopologiesToWithAdjacencyForms() throws IOException {
        String sink = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/"
                + "VulkanDirectGlSink.java");
        assertTrue(sink.contains("case LINES_ADJACENCY -> "
                        + "VK10.VK_PRIMITIVE_TOPOLOGY_LINE_LIST_WITH_ADJACENCY;"),
                "lines adjacency reaches the pipeline as LINE_LIST_WITH_ADJACENCY");
        assertTrue(sink.contains("case LINE_STRIP_ADJACENCY -> "
                        + "VK10.VK_PRIMITIVE_TOPOLOGY_LINE_STRIP_WITH_ADJACENCY;"),
                "line strip adjacency reaches the pipeline as LINE_STRIP_WITH_ADJACENCY");
        assertTrue(sink.contains("case TRIANGLES_ADJACENCY -> "
                        + "VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST_WITH_ADJACENCY;"),
                "triangles adjacency reaches the pipeline as TRIANGLE_LIST_WITH_ADJACENCY");
        assertTrue(sink.contains("case TRIANGLE_STRIP_ADJACENCY -> "
                        + "VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP_WITH_ADJACENCY;"),
                "triangle strip adjacency reaches the pipeline as "
                        + "TRIANGLE_STRIP_WITH_ADJACENCY");
    }

    // -- harness ----------------------------------------------------------------------

    private static DirectGlExecutor executorWithProgram(DirectGlExecutorTest.FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
                """);
        executor.attachShader(program, vs);
        int fs = executor.createShader(GL_FRAGMENT_SHADER);
        executor.shaderSource(fs, """
                #version 120
                uniform sampler2D tex;
                void main() { gl_FragColor = texture2D(tex, vec2(0.5)); }
                """);
        executor.attachShader(program, fs);
        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);
        return executor;
    }

    /** One position array with room for the largest draw in the tables (256 vertices). */
    private static void bindVertexArray(DirectGlExecutor executor) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER,
                ByteBuffer.allocateDirect(256 * 8).order(ByteOrder.nativeOrder()),
                GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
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
