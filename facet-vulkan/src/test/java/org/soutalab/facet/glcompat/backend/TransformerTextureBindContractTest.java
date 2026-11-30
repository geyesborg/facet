package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.foreign.MemorySegment;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.IndexSpan;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.glcompat.GLSMPrograms;
import org.soutalab.facet.glcompat.GLSMVertexInput;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.QuadConverter;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.ffp.ShaderManager;
import org.soutalab.facet.glcompat.gtnh.client.renderer.DirectTessellator;
import org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.VertexFlags;
import org.soutalab.facet.glcompat.recording.ImmediateModeRecorder;
import org.soutalab.facet.glcompat.streaming.OrphanStreamingBuffer;
import org.soutalab.facet.vulkan.FramebufferBindings;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

/**
 * The transformer texture-bind seam contract (glprobe checker residual,
 * sol-checker-consume hunt 2026-11-30): a raw {@code GL11.glBindTexture} /
 * {@code glActiveTexture} from a mod reaches the renderer only through the
 * LWJGL transformer's hint, and the hint recorded those calls in the Native
 * ledger alone. The converter never saw them: its fixed-function fragment
 * key reads the GLSM unit state, and its draw assembler resolves samplers
 * from the binding map an excursion seeds from the shared register - so a
 * fixed-function caller that bound and uploaded its texture through raw
 * calls (the glprobe probe's checker family is the measured case: uploaded
 * as id 172, drawn with bind0 still the mirror's 13) sampled the seed's
 * stale name and the textured quad drew as flat vertex colour.
 * <p>
 * The fix routes the hint through {@link DirectGlCaptureEntry#bindTextureRoute}
 * and {@link DirectGlCaptureEntry#activeTextureRoute} - the same seats the
 * capture dispatch writes, plus the executor's binding map written
 * unconditionally, because the GLSM face is cache-gated and a rebind of the
 * name its cache already holds executes nothing there. These tests enter
 * through those routes (the hint's own delegation is pinned in forge122's
 * FacetGllessHintTextureBindRouteTest) and pin the whole chain: the Native
 * last-bound record, the GLSM unit state, the converter's binding map, the
 * register the next excursion seeds from, and - for the draw itself - the
 * sampler name a fixed-function quad's program is handed at the sink.
 * <p>
 * The draw tests replicate the production streaming sequence with the one
 * substitution {@link DirectGlStreamingDrawUvContractTest} documents:
 * {@code VertexFormat.setupBufferState}'s raw LWJGL calls abort a
 * transformer-less JVM, so the identical pointer/enable sequence is issued
 * through the GLSM statics.
 */
final class TransformerTextureBindContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE0 = 0x84C0;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_QUADS = 0x0007;
    private static final int GL_VERTEX_ARRAY = 0x8074;
    private static final int GL_COLOR_ARRAY = 0x8076;
    private static final int GL_TEXTURE_COORD_ARRAY = 0x8078;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** The name the game's own mirror held when the probe bound its checker. */
    private static final int STALE = 13;
    /** The checker's name, in the shape of the measured leg (uploaded id=172). */
    private static final int CHECKER = 172;
    private static final int OTHER = 7654341;

    /** POSITION_TEXTURE_COLOR: pos f32x3 @0, uv f32x2 @12, colour u8x4 @20. */
    private static final int STRIDE = 24;

    private RecordingSink sink;
    private LightStateRegister register;
    private OrphanStreamingBuffer orphan;
    private long droppedBefore;

    /** The executor test sink, plus the two shader-ops calls it leaves as no-ops. */
    private static final class RecordingSink implements DirectGlVulkanSink {
        final DirectGlExecutorTest.FakeSink inner = new DirectGlExecutorTest.FakeSink();
        final Map<Long, long[]> samplerPushes = new HashMap<>();
        final Map<Long, Integer> programSamplerCounts = new HashMap<>();

        @Override
        public void submitDraw(DirectGlDrawState state, VertexBindingSpan vertices, IndexSpan indices,
                               org.soutalab.facet.core.glcompat.DrawCommand draw) {
            inner.submitDraw(state, vertices, indices, draw);
        }

        @Override
        public void dispatchCompute(org.soutalab.facet.core.glcompat.ComputeProgramHandle program,
                                    int x, int y, int z) {
            inner.dispatchCompute(program, x, y, z);
        }

        @Override
        public void setExtendedFixedState(
                org.soutalab.facet.core.glcompat.DirectGlVulkanSink.ExtendedFixedState state) {
            inner.setExtendedFixedState(state);
        }

        @Override
        public TextureOps textureOps() {
            return inner.textureOps();
        }

        @Override
        public BufferOps bufferOps() {
            return inner.bufferOps();
        }

        @Override
        public FramebufferOps framebufferOps() {
            return inner.framebufferOps();
        }

        @Override
        public ShaderOps shaderOps() {
            ShaderOps delegate = inner.shaderOps();
            return new ShaderOps() {
                @Override
                public long createProgram(
                        org.soutalab.facet.core.shader.SpirvModuleBundle bundle) {
                    return delegate.createProgram(bundle);
                }

                @Override
                public org.soutalab.facet.core.glcompat.ComputeProgramHandle createComputeProgram(
                        org.soutalab.facet.core.shader.SpirvModuleBundle bundle) {
                    return delegate.createComputeProgram(bundle);
                }

                @Override
                public void uploadUniforms(long programHandle, MemorySegment values) {
                    delegate.uploadUniforms(programHandle, values);
                }

                @Override
                public void destroyProgram(long programHandle) {
                    delegate.destroyProgram(programHandle);
                }

                @Override
                public void registerProgramAttribs(long programHandle, AttribDesc[] attribs) {
                    delegate.registerProgramAttribs(programHandle, attribs);
                }

                @Override
                public void registerProgramResources(long programHandle, int samplerCount,
                                                     int fragmentOutputs) {
                    programSamplerCounts.put(programHandle, samplerCount);
                }

                @Override
                public void setProgramSamplerTextures(long programHandle, long[] textures) {
                    samplerPushes.put(programHandle, textures.clone());
                }

                @Override
                public void registerProgramBlocks(long programHandle, BlockDesc[] blocks) {
                    delegate.registerProgramBlocks(programHandle, blocks);
                }

                @Override
                public void setProgramBlockBuffers(long programHandle, BlockBufferDesc[] buffers) {
                    delegate.setProgramBlockBuffers(programHandle, buffers);
                }
            };
        }
    }

    @BeforeEach
    void connectProductionSink() throws Exception {
        FramebufferBindings.current().reset();
        sink = new RecordingSink();
        // The production singleton: this connection is what fires the C1 wiring
        // (the FFP ShaderManager enable and the direct-drawer install).
        DirectGlExecutor.EXECUTOR.setSink(sink);
        register = Lane2StateMirror.current().register();
        DirectGlDispatcher.attachRegister(register);
        GLContextState ctx = GLStateManager.ctx();
        if (!ctx.vaos.isInitialized()) {
            ctx.defaultVAO = DirectGlExecutor.EXECUTOR.genVertexArrays();
            ctx.boundVAO = ctx.defaultVAO;
            ctx.vaos.init(ctx.defaultVAO);
        }
        resetStreamSinkIds();
        normalize();
        droppedBefore = DirectGlExecutor.EXECUTOR.droppedDraws();
    }

    @AfterEach
    void disconnect() throws Exception {
        if (orphan != null) {
            orphan.destroy();
            orphan = null;
        }
        GLSMVertexInput.glDisableClientState(GL_COLOR_ARRAY);
        GLSMVertexInput.glDisableClientState(GL_TEXTURE_COORD_ARRAY);
        GLSMVertexInput.glDisableClientState(GL_VERTEX_ARRAY);
        GLSMBuffers.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, 0);
        GLSMVertexInput.glBindVertexArray(0);
        normalize();
        DirectGlDispatcher.attachRegister(null);
        DirectGlExecutor.EXECUTOR.setSink(null);
        FramebufferBindings.current().reset();
        resetStreamSinkIds();
    }

    /** Every unit unbound and disabled, unit 0 active, the register at its empty form. */
    private void normalize() {
        GLSMPrograms.glUseProgram(0);
        for (int unit = 0; unit < 4; unit++) {
            DirectGlCaptureEntry.activeTextureRoute(GL_TEXTURE0 + unit);
            DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, 0);
            DirectGlCaptureEntry.setCapability(GL_TEXTURE_2D, false);
        }
        DirectGlCaptureEntry.activeTextureRoute(GL_TEXTURE0);
        register.setBoundTextureId(0);
        register.setActiveProgramId(0);
        register.setKey(RenderStateKey.builder().activeTextureUnit(0).build());
    }

    // ------------------------------------------------------------ the ledgers

    @Test
    void routeBindReachesEveryLedgerFromAStaleSeed() throws Exception {
        // Lane 2's mirror holds the older name; the raw caller's bind is the
        // only newer fact, and nothing else will publish it.
        register.setBoundTextureId(STALE);
        DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, CHECKER);

        assertEquals(CHECKER, NativeTextureBindings.current().lastBoundTexture(),
                "the Native last-bound record the upload/param paths read names the checker");
        assertEquals(CHECKER, NativeTextureBindings.current().texture2d(),
                "the Native per-unit binding names the checker");
        assertEquals(CHECKER, glsmBinding(0),
                "the GLSM unit state the fragment key reads names the checker");
        assertEquals(CHECKER, converterBinding(0),
                "the converter's binding map the assembler resolves from names the checker");
        assertEquals(CHECKER, register.boundTextureId(),
                "the excursion's exit publishes the bind to the register the next excursion seeds from");
    }

    @Test
    void routeActiveTextureMovesTheBindTarget() throws Exception {
        DirectGlCaptureEntry.activeTextureRoute(GL_TEXTURE0 + 2);
        DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, OTHER);

        assertEquals(2, NativeTextureBindings.current().activeUnit(),
                "the Native ledger's active unit moved");
        assertEquals(OTHER, glsmBinding(2), "the bind landed on GLSM unit 2");
        assertEquals(0, glsmBinding(0), "unit 0 was not touched");
        assertEquals(OTHER, converterBinding(2), "the converter map names it on unit 2");
        assertEquals(2, register.key().activeTextureUnit(),
                "the excursion publishes the excursion's final active unit with the key");
        assertEquals(OTHER, register.boundTextureId(),
                "and the binding of that unit publishes with it");

        DirectGlCaptureEntry.activeTextureRoute(GL_TEXTURE0);
        DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, CHECKER);
        assertEquals(0, register.key().activeTextureUnit(), "switching back publishes unit 0");
        assertEquals(CHECKER, register.boundTextureId(), "and unit 0's new binding");
        assertEquals(OTHER, converterBinding(2), "unit 2 keeps its own binding in the map");
    }

    @Test
    void sameNameRebindDefeatsTheGlsmCacheGate() throws Exception {
        // The GLSM cache comes to hold the checker name (a first routed bind),
        // then Lane 2's side drops the register back to the stale name - the
        // shape where a cache-gated forward executes nothing and the seed wins.
        DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, CHECKER);
        assertEquals(CHECKER, glsmBinding(0), "the first bind lands in the GLSM cache");
        register.setBoundTextureId(STALE);

        DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, CHECKER);
        assertEquals(CHECKER, converterBinding(0),
                "the rebind of the cached name still reaches the converter's map");
        assertEquals(CHECKER, register.boundTextureId(),
                "and publishes, instead of the excursion publishing the stale seed back");
    }

    @Test
    void routeUnbindPublishesZero() throws Exception {
        DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, CHECKER);
        DirectGlCaptureEntry.setCapability(GL_TEXTURE_2D, true);
        DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, 0);

        assertEquals(0, register.boundTextureId(), "the unbind publishes as 0");
        assertEquals(0, glsmBinding(0), "the GLSM unit is unbound");
        assertEquals(0, converterBinding(0), "the converter map holds no name for the unit");
    }

    // ------------------------------------------------------------ the draw

    @Test
    void checkerQuadSamplesTheRoutedName() throws Exception {
        assumeShaderCompiler();
        // The probe's form: enable texturing, bind the checker through the raw
        // route while the register still holds the mirror's older name, draw.
        DirectGlCaptureEntry.setCapability(GL_TEXTURE_2D, true);
        register.setBoundTextureId(STALE);
        DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, CHECKER);

        int drawsBefore = sink.inner.draws.size();
        submitCheckerQuad();

        assertEquals(droppedBefore, DirectGlExecutor.EXECUTOR.droppedDraws(),
                "the checker draw must not drop");
        assertEquals(drawsBefore + 1, sink.inner.draws.size(), "the draw reaches the sink");
        DirectGlExecutorTest.FakeSink.Draw draw = sink.inner.draws.get(sink.inner.draws.size() - 1);

        int ffpProgram = DirectGlExecutor.EXECUTOR.currentProgram();
        assertNotEquals(0, ffpProgram, "preDraw committed a fixed-function program");
        DirectGlRecords.Program rec = runtime().programStore.programs.get(ffpProgram);
        assertNotNull(rec, "the committed program has a record");
        assertTrue(rec.compiled.samplers().stream().anyMatch(s -> "u_Sampler0".equals(s.name())),
                "the fixed-function fragment program declares u_Sampler0");
        assertEquals(Integer.valueOf(1), sink.programSamplerCounts.get(draw.state().programHandle()),
                "the sink was told the program carries one sampler");

        long[] pushed = sink.samplerPushes.get(draw.state().programHandle());
        assertNotNull(pushed, "the draw pushed its sampler textures to the sink");
        assertEquals(1, pushed.length, "one sampler on the fixed-function program");
        assertEquals(CHECKER, pushed[0],
                "the sampler resolves to the routed checker name, not the stale seed");
    }

    @Test
    void uvQuadWithoutEnableSamplesNothing() throws Exception {
        assumeShaderCompiler();
        // Control: the same bind and the same UV quad, but texturing was never
        // enabled - the fragment key counts the unit untextured (enabled &&
        // bound, per Mesa), so the variant carries no sampler at all.
        register.setBoundTextureId(STALE);
        DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, CHECKER);

        int drawsBefore = sink.inner.draws.size();
        submitCheckerQuad();

        assertEquals(droppedBefore, DirectGlExecutor.EXECUTOR.droppedDraws(),
                "the untextured draw must not drop either");
        assertEquals(drawsBefore + 1, sink.inner.draws.size(), "the draw reaches the sink");
        DirectGlExecutorTest.FakeSink.Draw draw = sink.inner.draws.get(sink.inner.draws.size() - 1);
        assertNull(sink.samplerPushes.get(draw.state().programHandle()),
                "no sampler textures are pushed for the sampler-less variant");
        assertEquals(Integer.valueOf(0),
                sink.programSamplerCounts.getOrDefault(draw.state().programHandle(), 0),
                "the sink was told the program carries no sampler");
    }

    // ------------------------------------------------------------ draw driving

    /** The probe's quad, through the real recorder/streaming sequence. */
    private void submitCheckerQuad() throws Exception {
        float[][] pos = {{-0.5f, -0.5f}, {0.5f, -0.5f}, {0.5f, 0.5f}, {-0.5f, 0.5f}};
        float[][] uv = {{0f, 0f}, {1f, 0f}, {1f, 1f}, {0f, 1f}};
        ImmediateModeRecorder.begin(GL_QUADS);
        ImmediateModeRecorder.setColor(1f, 1f, 1f, 1f);
        for (int v = 0; v < 4; v++) {
            ImmediateModeRecorder.setTexCoord(uv[v][0], uv[v][1]);
            ImmediateModeRecorder.vertex(pos[v][0], pos[v][1], 0f);
        }
        DirectTessellator tessellator = ImmediateModeRecorder.end();
        assertNotNull(tessellator, "the submission produces a tessellator draw");

        orphan = new OrphanStreamingBuffer();
        orphan.upload(tessellator.getWriteBuffer().duplicate());

        int vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, orphan.getBufferId());
        // The exact call sequence VertexFormat.setupBufferState issues for
        // POSITION_TEXTURE_COLOR, through the GLSM statics (see class note).
        GLSMVertexInput.glVertexPointer(3, GL_FLOAT, STRIDE, 0L);
        GLSMVertexInput.glEnableClientState(GL_VERTEX_ARRAY);
        GLSMVertexInput.glTexCoordPointer(2, GL_FLOAT, STRIDE, 12L);
        GLSMVertexInput.glEnableClientState(GL_TEXTURE_COORD_ARRAY);
        GLSMVertexInput.glColorPointer(4, GL_UNSIGNED_BYTE, STRIDE, 20L);
        GLSMVertexInput.glEnableClientState(GL_COLOR_ARRAY);

        // Guest program 0: the fixed-function selection the drawer runs.
        ShaderManager.getInstance().preDraw(VertexFlags.COLOR_BIT | VertexFlags.TEXTURE_BIT);
        QuadConverter.drawQuadsAsTriangles(0, 4);
        GLSMVertexInput.glBindVertexArray(0);
    }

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

    // ------------------------------------------------------------ state reads

    private static int glsmBinding(int unit) {
        return GLStateManager.getTextures().getTextureUnitBindings(unit).getBinding();
    }

    private int converterBinding(int unit) throws Exception {
        Integer name = runtime().resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(unit, GL_TEXTURE_2D));
        return name == null ? 0 : name;
    }

    private static DirectGlRuntime runtime() throws Exception {
        Field runtimeField = DirectGlExecutor.class.getDeclaredField("runtime");
        runtimeField.setAccessible(true);
        return (DirectGlRuntime) runtimeField.get(DirectGlExecutor.EXECUTOR);
    }

    /**
     * The assembler's streaming sink handles outlive the sink that issued
     * them; the UV contract test's hand-back, verbatim in effect: zero both
     * ids so the next streamed draw starts from the fresh-executor state.
     */
    private static void resetStreamSinkIds() throws Exception {
        DirectGlRuntime runtime = runtime();
        Field vertex = DirectGlDrawAssembler.class.getDeclaredField("streamVertexSinkId");
        vertex.setAccessible(true);
        vertex.setLong(runtime.drawAssembler, 0L);
        Field index = DirectGlDrawAssembler.class.getDeclaredField("streamIndexSinkId");
        index.setAccessible(true);
        index.setLong(runtime.drawAssembler, 0L);
    }
}
