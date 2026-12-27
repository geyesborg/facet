package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The backend half of the {@link FontBatch} sink contract (Stage 5 stage 4 entry pack, section 3-7;
 * the R-52 fix lineage).
 * <p>
 * Execution tests exercise the real {@link Lane2ImmediateRecorder} and {@link FontBatch} classes:
 * <ul>
 *   <li>{@code facet$submitFontRun(FontBatch.Run)} returns {@code false} and increments
 *   {@code fontRunRefusals} when {@code submitImmediateBatch} refuses a run or throws.</li>
 *   <li>Every borrowed piece of state (unit 0 bound texture on both {@code immediateState} and
 *   {@link NativeTextureBindings}, {@code texture2dEnabled}, active texture unit, alpha test
 *   enable/reference, projection and model-view matrices, {@code matricesDirty},
 *   {@code fontRunSubmitting}) is saved before the submission and restored in {@code finally} on
 *   both refusal and thrown exits.</li>
 *   <li>{@code facet$fontRetentionSummary()} surfaces the live {@code fontRunRefusals} count.</li>
 *   <li>{@link Lane2ImmediateRecorder}'s constructor registers a {@link FontBatch.RunSink} on
 *   {@code fontBatch} that delegates directly into {@code facet$submitFontRun}.</li>
 *   <li>{@code facet$batchEligible(ImmediateGroup, VulkanDynamicMesh, PreparedImmediate)} admits
 *   record-twin quad groups regardless of {@code closedInUiBracket} / {@code fromFontRun}
 *   (stage 6 twin population).</li>
 * </ul>
 * Two minimal structural exceptions remain for device-bound
 * internals that CPU tests cannot intercept without modifying production code:
 * <ol>
 *   <li>Pre-submit state installation order inside {@code facet$submitFontRun} and the group-close
 *   {@code group.fromFontRun = this.fontRunSubmitting} stamp ({@code Lane2ImmediateRecorder} is
 *   {@code final}, so an accepted device submission cannot be intercepted mid-call).</li>
 *   <li>Ordered-capture classification ({@code group.closedInUiBracket || group.fromFontRun}) and
 *   drain fallback accounting ({@code batchFallbackGroups++}, {@code return false}, never touching
 *   {@code fontRunRefusals}) inside device-bound {@code facet$tryCaptureBatchGroup}.</li>
 * </ol>
 */
class FontRunSinkContractTest {

    private int savedUnit0Texture;
    private int savedActiveUnit;

    @BeforeEach
    void saveNativeTextureLedger() {
        NativeTextureBindings ledger = NativeTextureBindings.current();
        this.savedActiveUnit = ledger.activeUnit();
        ledger.activeUnit(0);
        this.savedUnit0Texture = ledger.boundTexture(GL11.GL_TEXTURE_2D);
        ledger.activeUnit(this.savedActiveUnit);
    }

    @AfterEach
    void restoreNativeTextureLedger() {
        NativeTextureBindings ledger = NativeTextureBindings.current();
        ledger.activeUnit(0);
        ledger.noteBoundTexture(GL11.GL_TEXTURE_2D, this.savedUnit0Texture);
        ledger.activeUnit(this.savedActiveUnit);
    }

    private record Harness(
            FrameCoordinator frame,
            Lane2ImmediateRecorder funnel) {
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object getField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static Harness newHarness() {
        try {
            VulkanContext context = TestInstances.allocate(VulkanContext.class);
            BackendDiagnostics reports = new BackendDiagnostics();
            FrameCoordinator frame = new FrameCoordinator(context, reports);
            Lane2ImmediateRecorder funnel = new Lane2ImmediateRecorder(context, frame, reports);
            PresentSwapchain present = new PresentSwapchain(frame, funnel);
            frame.funnel = funnel;
            frame.presentSwapchain = present;
            funnel.presentSwapchain = present;
            return new Harness(frame, funnel);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static FontBatch.Run newRun(int texture, boolean alphaTest, float alphaRef,
                                        float[] projection, float[] modelView) throws ReflectiveOperationException {
        FontBatch.Run run = TestInstances.allocate(FontBatch.Run.class);
        setField(run, "stride", 24);
        setField(run, "formatId", 1);
        setField(run, "vertexCount", 4);
        setField(run, "drawMode", GL11.GL_QUADS);
        setField(run, "texture", texture);
        setField(run, "alphaTest", alphaTest);
        setField(run, "alphaFunc", GL11.GL_LESS);
        setField(run, "alphaRef", alphaRef);
        setField(run, "projection", projection);
        setField(run, "modelView", modelView);
        setField(run, "targetIdentity", 0x1234L);
        setField(run, "how", "boundary");
        return run;
    }

    private static float[] matrixWithTag(float tag) {
        float[] m = new float[16];
        for (int i = 0; i < 16; i++) {
            m[i] = tag + i;
        }
        return m;
    }

    private static void installSentinelState(Lane2ImmediateRecorder funnel,
                                             float[] savedProj, float[] savedMv) {
        funnel.immediateState.activeTextureUnit(0);
        funnel.immediateState.bindTexture(77);
        funnel.immediateState.texture2dEnabled(false);
        NativeTextureBindings.current().activeUnit(0);
        NativeTextureBindings.current().noteBoundTexture(GL11.GL_TEXTURE_2D, 77);
        funnel.immediateState.activeTextureUnit(1);
        funnel.immediateState.alphaTestEnabled(true);
        funnel.immediateState.alphaFunc(GL11.GL_GREATER, 0.42f);
        NativeTextureBindings.current().noteBoundTexture(GL11.GL_TEXTURE_2D, 88);
        System.arraycopy(savedProj, 0, funnel.glProjection, 0, 16);
        System.arraycopy(savedMv, 0, funnel.glModelView, 0, 16);
        funnel.matricesDirty = true;
        funnel.fontRunSubmitting = false;
    }

    private static void assertSentinelStateRestored(Lane2ImmediateRecorder funnel,
                                                    float[] savedProj, float[] savedMv) {
        assertEquals(1, funnel.immediateState.activeTextureUnit(),
                "active texture unit must be restored");
        assertEquals(GL11.GL_GREATER, funnel.immediateState.alphaFunc());
        assertEquals(88, NativeTextureBindings.current().lastBoundTexture());
        assertEquals(77, funnel.immediateState.boundTextureName(),
                "unit 0 bound texture on immediateState must be restored");
        NativeTextureBindings.current().activeUnit(0);
        assertEquals(77, NativeTextureBindings.current().boundTexture(GL11.GL_TEXTURE_2D),
                "unit 0 bound texture on NativeTextureBindings must be restored");
        assertFalse(funnel.immediateState.texture2dEnabled(),
                "texture2dEnabled must be restored");
        assertTrue(funnel.immediateState.alphaTestEnabled(),
                "alphaTestEnabled must be restored");
        assertEquals(0.42f, funnel.immediateState.alphaFuncReference(),
                "alphaFuncReference must be restored");
        assertArrayEquals(savedProj, funnel.glProjection,
                "glProjection must be restored");
        assertArrayEquals(savedMv, funnel.glModelView,
                "glModelView must be restored");
        assertTrue(funnel.matricesDirty,
                "matricesDirty must be restored");
        assertFalse(funnel.fontRunSubmitting,
                "fontRunSubmitting provenance flag must be restored");
    }

    // ---- Execution tests ----------------------------------------------------

    @Test
    @DisplayName("section 3-7: a refused run returns false, increments fontRunRefusals, and restores all borrowed state")
    void refusalReturnsFalseIsCountedAndRestoresState() throws ReflectiveOperationException {
        Harness h = newHarness();
        // gpuStalled causes submitImmediateBatch -> submitGeometryBatch to refuse cleanly and return false.
        h.frame.gpuStalled = true;
        float[] savedProj = matrixWithTag(10f);
        float[] savedMv = matrixWithTag(30f);
        installSentinelState(h.funnel, savedProj, savedMv);

        FontBatch.Run run = newRun(99, false, 0.1f, matrixWithTag(100f), matrixWithTag(200f));
        boolean accepted = h.funnel.facet$submitFontRun(run);

        assertFalse(accepted, "a refused run must return false so FontBatch retains it");
        assertEquals(1L, h.funnel.fontRunRefusals, "a refused run is counted in fontRunRefusals");
        assertEquals(1L, h.funnel.offerRefusals, "the refusal came through submitImmediateBatch");
        assertSentinelStateRestored(h.funnel, savedProj, savedMv);
    }

    @Test
    @DisplayName("section 3-7: a thrown submission returns false, increments fontRunRefusals, and restores mutated state in finally")
    void thrownSubmissionReturnsFalseIsCountedAndRestoresState() throws ReflectiveOperationException {
        Harness h = newHarness();
        float[] savedProj = matrixWithTag(10f);
        float[] savedMv = matrixWithTag(30f);
        installSentinelState(h.funnel, savedProj, savedMv);

        // projection is valid so try mutates immediateState, NativeTextureBindings, and glProjection
        // before System.arraycopy(run.modelView, ...) throws NullPointerException inside try.
        FontBatch.Run throwingRun = newRun(99, false, 0.1f, matrixWithTag(100f), null);
        boolean accepted = h.funnel.facet$submitFontRun(throwingRun);

        assertFalse(accepted, "a thrown submission must answer false so FontBatch retains the run");
        assertEquals(1L, h.funnel.fontRunRefusals, "a thrown submission is counted in fontRunRefusals");
        assertTrue(h.funnel.immediateLastRefusal != null
                        && h.funnel.immediateLastRefusal.startsWith("the coalesced font run could not be submitted:"),
                "the caught error is recorded on immediateLastRefusal: " + h.funnel.immediateLastRefusal);
        assertSentinelStateRestored(h.funnel, savedProj, savedMv);
    }

    @Test
    @DisplayName("T5: fontRunRefusals reaches facet$fontRetentionSummary() with live values")
    void refusalsReachTheRetentionCensus() throws ReflectiveOperationException {
        Harness h = newHarness();
        h.frame.gpuStalled = true;
        assertTrue(h.funnel.facet$fontRetentionSummary().endsWith(" fontRunRefusals=0"),
                "initial retention summary reports 0 refusals: " + h.funnel.facet$fontRetentionSummary());

        FontBatch.Run run = newRun(99, false, 0.1f, matrixWithTag(100f), matrixWithTag(200f));
        assertFalse(h.funnel.facet$submitFontRun(run));

        assertTrue(h.funnel.facet$fontRetentionSummary().endsWith(" fontRunRefusals=1"),
                "retention summary prints the live fontRunRefusals count: "
                        + h.funnel.facet$fontRetentionSummary());
    }

    @Test
    @DisplayName("the registered FontBatch.RunSink delegates directly to Lane2ImmediateRecorder.facet$submitFontRun")
    void fontBatchSinkDelegatesToTheBackendSink() throws ReflectiveOperationException {
        Harness h = newHarness();
        h.frame.gpuStalled = true;
        FontBatch.RunSink sink = (FontBatch.RunSink) getField(h.funnel.fontBatch, "sink");
        assertNotNull(sink, "Lane2ImmediateRecorder registers a RunSink on fontBatch");

        float[] savedProj = matrixWithTag(10f);
        float[] savedMv = matrixWithTag(30f);
        installSentinelState(h.funnel, savedProj, savedMv);

        FontBatch.Run run = newRun(88, false, 0.25f, matrixWithTag(100f), matrixWithTag(200f));
        assertFalse(sink.submit(run), "registered RunSink forwards the refusal verdict from facet$submitFontRun");
        assertEquals(1L, h.funnel.fontRunRefusals,
                "invoking the registered RunSink increments Lane2ImmediateRecorder.fontRunRefusals");
        assertSentinelStateRestored(h.funnel, savedProj, savedMv);
    }

    @Test
    @DisplayName("stage 6: facet$batchEligible admits record-twin quad groups without gating on fromFontRun or closedInUiBracket")
    void batchEligibilityAdmitsTwinPopulationWithoutStampGate() throws ReflectiveOperationException {
        Harness h = newHarness();
        h.funnel.drawRecords = TestInstances.allocate(InstanceDataStore.class);

        VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
        setField(mesh, "sharedQuadIndexing", true);
        setField(mesh, "vertexCount", 4);
        setField(mesh, "layout", VulkanDynamicMesh.Layout.positionTexLightColor());
        VulkanHostBuffer vertices = TestInstances.allocate(VulkanHostBuffer.class);
        setField(vertices, "mapped", 4096L);
        setField(mesh, "vertices", vertices);

        PreparedImmediate prepared = TestInstances.allocate(PreparedImmediate.class);
        setField(prepared, "pipeline", TestInstances.allocate(VulkanImmediateTextureRecordsPipeline.class));

        ImmediateGroup unstamped = TestInstances.allocate(ImmediateGroup.class);
        unstamped.closedInUiBracket = false;
        unstamped.fromFontRun = false;
        assertTrue(h.funnel.facet$batchEligible(unstamped, mesh, prepared),
                "stage 6 eligibility admits an unstamped record-twin quad group");

        ImmediateGroup fontGroup = TestInstances.allocate(ImmediateGroup.class);
        fontGroup.closedInUiBracket = false;
        fontGroup.fromFontRun = true;
        assertTrue(h.funnel.facet$batchEligible(fontGroup, mesh, prepared),
                "font-stamped record-twin quad groups remain batch-eligible");
    }

    // ---- Documented structural exceptions ----------

    /**
     * Structural exception: {@link Lane2ImmediateRecorder} is
     * {@code final} and an accepted {@code submitImmediateBatch} requires a live {@code VkDevice},
     * so pre-submit state installation order and the group-close {@code fromFontRun} provenance
     * stamp cannot be intercepted mid-call on CPU. Save/restore symmetry on refusal and throw is
     * executed directly above.
     */
    @Test
    @DisplayName("section 3-7 (structural exception): run state is installed ahead of submitImmediateBatch and groups stamp fromFontRun")
    void runStateIsInstalledBeforeTheSubmissionAndGroupsCarryTheFontStamp() throws IOException {
        String source = backendSource();
        String body = tryRegion(sinkRegion(source));
        int submit = body.indexOf("boolean accepted = submitImmediateBatch(");
        int unitZero = body.indexOf("this.immediateState.activeTextureUnit(0);");
        int bind = body.indexOf("this.immediateState.bindTexture(run.texture);");
        assertTrue(unitZero >= 0 && bind > unitZero && submit > bind,
                "the run's texture is bound on unit 0 before submitting");
        int directBind = body.indexOf("org.lwjgl.opengl.GL11.GL_TEXTURE_2D, run.texture);");
        assertTrue(directBind >= 0 && submit > directBind,
                "the run's texture is also bound through the direct-GL route");
        int alphaOn = body.indexOf("this.immediateState.alphaTestEnabled(run.alphaTest);");
        int alphaRef = body.indexOf("this.immediateState.alphaFunc(run.alphaFunc, run.alphaRef);");
        assertTrue(alphaOn >= 0 && alphaRef >= 0 && submit > alphaOn && submit > alphaRef,
                "the run's alpha test and reference are installed before submitting");
        int projection = body.indexOf("System.arraycopy(run.projection, 0, this.glProjection, 0, 16);");
        int modelView = body.indexOf("System.arraycopy(run.modelView, 0, this.glModelView, 0, 16);");
        assertTrue(projection >= 0 && modelView >= 0 && submit > projection && submit > modelView,
                "the run is submitted under the matrices it was appended under");
        int dirty = body.indexOf("this.matricesDirty = false;");
        assertTrue(dirty >= 0 && submit > dirty,
                "the dirty flag is cleared for the submission");
        int flag = body.indexOf("this.fontRunSubmitting = true;");
        assertTrue(flag >= 0 && submit > flag,
                "the provenance flag stands for the whole submission");
        assertTrue(source.contains("group.fromFontRun = this.fontRunSubmitting;"),
                "the group close stamps the group from the sink-in-flight flag");
    }

    /**
     * Structural exception: {@code facet$tryCaptureBatchGroup}
     * stages vertices into a live GPU frame linear ring and cannot be executed without a
     * {@code VkDevice}. Pins ordered capture for {@code fromFontRun} groups and fallback counting
     * without touching {@code fontRunRefusals}.
     */
    @Test
    @DisplayName("stage 4/6 (structural exception): font groups capture ordered and capture failure falls back without touching fontRunRefusals")
    void captureOrderAndFallbackWithoutTouchingRefusalCensus() throws IOException {
        String capture = captureRegion(backendSource());
        assertTrue(capture.contains("(group.closedInUiBracket || group.fromFontRun)"),
                "a font-stamped group is captured ordered, as a UI-bracket group is");
        assertTrue(capture.contains(
                        "boolean captured = facet$captureBatchQuads(pipelineKey, stateKey, textureSlot, textureInRecord,"),
                "the group is offered to the batcher at the drain");
        int noRecord = capture.lastIndexOf("if (recordIndex < 0) {");
        assertTrue(noRecord >= 0 && capture.substring(noRecord, noRecord + 200)
                        .contains("this.batchFallbackGroups++;"),
                "a group with no record slot is counted as a fallback");
        int notCaptured = capture.indexOf("if (!captured) {");
        assertTrue(notCaptured >= 0, "the capture verdict is branched on");
        String fallback = capture.substring(notCaptured, notCaptured + 500);
        assertTrue(fallback.contains("this.batchFallbackGroups++;") && fallback.contains("return false;"),
                "an uncaptured group is counted and returned, so the caller draws it per-group - text is never dropped");
        assertFalse(capture.contains("fontRunRefusals"),
                "the drain fallback never touches the font-run refusal census");
    }

    private static String backendSource() throws IOException {
        return readSource(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
    }

    private static String sinkRegion(String source) {
        int start = source.indexOf("boolean facet$submitFontRun(FontBatch.Run run) {");
        int end = source.indexOf("void facet$fontMatrixBoundary()", start);
        assertTrue(start >= 0 && end > start, "the sink region is located");
        return source.substring(start, end);
    }

    private static String tryRegion(String sink) {
        int start = sink.indexOf("try {");
        int end = sink.indexOf("} catch (RuntimeException | LinkageError error) {", start);
        assertTrue(start >= 0 && end > start, "the sink's try region is located");
        return sink.substring(start, end);
    }

    private static String captureRegion(String source) {
        int start = source.indexOf("boolean facet$tryCaptureBatchGroup(ImmediateGroup group");
        int end = source.indexOf("int facet$internBatchState(ImmediateGroup group) {", start);
        assertTrue(start >= 0 && end > start, "the capture region is located");
        return source.substring(start, end);
    }

    private static String readSource(String repoRelative) throws IOException {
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
