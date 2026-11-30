package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.celtium.core.glcompat.PrimitiveTopology;
import org.soutalab.celtium.core.state.LightStateRegister;
import org.soutalab.celtium.glcompat.DisplayListManager;
import org.soutalab.celtium.glcompat.DirectGlDispatcher;
import org.soutalab.celtium.glcompat.GLContextState;
import org.soutalab.celtium.glcompat.GLSMDraws;
import org.soutalab.celtium.glcompat.GLStateManager;
import org.soutalab.celtium.glcompat.capture.ClientArrayRange;
import org.soutalab.celtium.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.celtium.glcompat.capture.GlFn;
import org.soutalab.celtium.vulkan.FramebufferBindings;
import org.soutalab.celtium.vulkan.lane2.Lane2StateMirror;

/**
 * The wiring-level contract for the client-array draw family the rewrite regression
 * audit (2026-11-30) found detector-less, driven through the production GLSM entry
 * points against the production executor singleton - the same harness shape as
 * {@link Lane3WiringDrawTest}, whose single-attribute client draw this extends.
 * <p>
 * Row 19 (#424, Efficient Entities): a batched entity model is several conventional
 * client arrays at once - position, normal and texcoord, each its own pointer into
 * the caller's allocation. The 0.3-era failure refused such draws outright; the
 * contract is that a multi-attribute client-array draw is materialised by
 * {@code prepareClientArrays} and reaches the sink with no drop.
 * <p>
 * Row 20 (#407/#415, OpenComputers' radial GUI): an immediate-mode
 * {@code GL_TRIANGLE_FAN} draw - and a {@code GL_POLYGON}, which GLSM issues as a
 * fan - must reach the sink as a fan, not fall out of the draw path. (The Lane 2
 * emitter's fan expansion is pinned separately by {@code TopologyIndexEmitterTest};
 * this is the GLSM-to-sink pass-through.)
 */
final class ClientArrayDrawContractTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_TRIANGLE_FAN = 0x0006;
    private static final int GL_POLYGON = 0x0009;
    private static final int GL_VERTEX_ARRAY = 0x8074;
    private static final int GL_NORMAL_ARRAY = 0x8075;
    private static final int GL_TEXTURE_COORD_ARRAY = 0x8078;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    private DirectGlExecutorTest.FakeSink sink;
    private long droppedBefore;

    @BeforeEach
    void connectProductionSink() {
        FramebufferBindings.current().reset();
        this.sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor.EXECUTOR.setSink(this.sink);
        LightStateRegister register = Lane2StateMirror.current().register();
        DirectGlDispatcher.attachRegister(register);
        GLContextState ctx = GLStateManager.ctx();
        if (!ctx.vaos.isInitialized()) {
            ctx.defaultVAO = DirectGlExecutor.EXECUTOR.genVertexArrays();
            ctx.boundVAO = ctx.defaultVAO;
            ctx.vaos.init(ctx.defaultVAO);
        }
        this.droppedBefore = DirectGlExecutor.EXECUTOR.droppedDraws();
    }

    @AfterEach
    void disconnect() throws Exception {
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        uninstallEntry();
        ClientArrayRange.consumePublished();
        DirectGlExecutor.EXECUTOR.setSink(null);
        FramebufferBindings.current().reset();
    }

    /** The draw tests need the shader compiler, the same availability gate the executor tests use. */
    private void assumeShaderCompiler() {
        DirectGlExecutor probe = new DirectGlExecutor();
        probe.setSink(new DirectGlExecutorTest.FakeSink());
        int program = probe.createProgram();
        int vs = probe.createShader(GL_VERTEX_SHADER);
        probe.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
                """);
        probe.attachShader(program, vs);
        int fs = probe.createShader(GL_FRAGMENT_SHADER);
        probe.shaderSource(fs, """
                #version 120
                uniform sampler2D tex;
                void main() { gl_FragColor = texture2D(tex, vec2(0.5)); }
                """);
        probe.attachShader(program, fs);
        probe.linkProgram(program);
        Assumptions.assumeTrue(probe.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
    }

    private void assertNoNewDrops() {
        assertEquals(this.droppedBefore, DirectGlExecutor.EXECUTOR.droppedDraws(),
                "no draw on the wired path may be dropped");
    }

    @Test
    void multiAttributeClientArraysReachTheSink() throws Exception {
        assumeShaderCompiler();
        installEntry();
        // One caller allocation holding the three conventional arrays of a batched
        // model: positions at 0, normals at 36, texcoords at 72.
        ByteBuffer data = ByteBuffer.allocateDirect(96).order(ByteOrder.nativeOrder());
        data.asFloatBuffer().put(new float[] {
                0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f,
                0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f,
                0f, 0f, 1f, 0f, 0f, 1f});
        long base = MemoryUtil.memAddress(data);
        ClientArrayRange.publish(base, 96);
        try {
            GLStateManager.glEnableClientState(GL_VERTEX_ARRAY);
            GLStateManager.glEnableClientState(GL_NORMAL_ARRAY);
            GLStateManager.glEnableClientState(GL_TEXTURE_COORD_ARRAY);
            call("glVertexPointer", 3, GL_FLOAT, 0, base);
            call("glNormalPointer", GL_FLOAT, 0, base + 36);
            call("glTexCoordPointer", 2, GL_FLOAT, 0, base + 72);
            int drawsBefore = this.sink.draws.size();
            GLSMDraws.glDrawArrays(GL_TRIANGLES, 0, 3);
            assertEquals(drawsBefore + 1, this.sink.draws.size(),
                    "the multi-attribute client-array draw reaches the sink");
            assertNoNewDrops();
        } finally {
            GLStateManager.glDisableClientState(GL_TEXTURE_COORD_ARRAY);
            GLStateManager.glDisableClientState(GL_NORMAL_ARRAY);
            GLStateManager.glDisableClientState(GL_VERTEX_ARRAY);
        }
    }

    @Test
    void fanAndPolygonDrawsReachTheSinkAsFans() throws Exception {
        assumeShaderCompiler();
        installEntry();
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * 3 * 4).order(ByteOrder.nativeOrder());
        vertices.asFloatBuffer().put(new float[] {0f, 0f, 0f, 1f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f});
        long address = MemoryUtil.memAddress(vertices);
        ClientArrayRange.publish(address, 4 * 3 * 4);
        try {
            GLStateManager.glEnableClientState(GL_VERTEX_ARRAY);
            call("glVertexPointer", 3, GL_FLOAT, 0, address);
            int drawsBefore = this.sink.draws.size();
            GLSMDraws.glDrawArrays(GL_TRIANGLE_FAN, 0, 4);
            assertEquals(drawsBefore + 1, this.sink.draws.size(),
                    "the fan draw reaches the sink");
            assertEquals(PrimitiveTopology.TRIANGLE_FAN,
                    this.sink.draws.get(this.sink.draws.size() - 1).state().topology(),
                    "and is submitted as a fan");
            GLSMDraws.glDrawArrays(GL_POLYGON, 0, 4);
            assertEquals(drawsBefore + 2, this.sink.draws.size(),
                    "the polygon draw reaches the sink");
            assertEquals(PrimitiveTopology.TRIANGLE_FAN,
                    this.sink.draws.get(this.sink.draws.size() - 1).state().topology(),
                    "a polygon is issued as a fan and submitted as one");
            assertNoNewDrops();
        } finally {
            GLStateManager.glDisableClientState(GL_VERTEX_ARRAY);
        }
    }

    // ------------------------------------------------------- entry driving

    private static void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry stub = ctor.newInstance();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, stub);
    }

    private static void uninstallEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
    }

    private static void call(String name, long... callArgs) throws Exception {
        var dispatch = DirectGlCaptureEntry.class.getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }
}
