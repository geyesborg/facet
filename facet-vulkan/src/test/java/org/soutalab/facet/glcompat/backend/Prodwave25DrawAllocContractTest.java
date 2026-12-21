package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

/**
 * Production wave 25 (DS-PRODWAVE24 residual scan, bundle A + excursion scratch):
 * the per-draw allocation seats on the Lane 3 draw path stay in their reduced
 * forms - the declared-types table is cached on the program record keyed by the
 * compiled instance, the fed-location set is a bitmask, the render state key is
 * assembled directly in its documented bit layout, the excursion-exit matrices
 * reuse tracker scratch, and the indexed-draw branch resolves its vertex array
 * once.
 * <p>
 * Converted: the state-key packing and the declared-types cache
 * keying are executed against the production classes. Three assertions remain structural as
 * documented exceptions, because their contracts are allocation-shape negatives - "no HashSet
 * is allocated", "no builder is allocated", "no second lookup" - that no execution can observe
 * (a run allocates nothing either way until it does), and the excursion scratch pin is the same
 * family.
 */
final class Prodwave25DrawAllocContractTest {

    private static final String ASSEMBLER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java";
    private static final String RECORDS =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlRecords.java";
    private static final String TRACKER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java";

    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_DEPTH_TEST = 0x0B71;
    private static final int GL_CULL_FACE = 0x0B44;
    private static final int GL_SCISSOR_TEST = 0x0C11;
    private static final int GL_STENCIL_TEST = 0x0B90;
    private static final int GL_COLOR_LOGIC_OP = 0x0BF2;

    // -- executed: the state key's direct packing ------------------------------

    @Test
    void stateKeyPacksTheDocumentedBitLayoutExactly() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlStateTracker tracker = runtime.stateTracker;

        // A fresh tracker: every cap off, depth write on, colour writes all on, unit 0.
        RenderStateKey fresh = tracker.stateKey();
        assertEquals((1 << 2) | (0xF << 10), fresh.value(),
                "the fresh key is depth-write + full colour mask and nothing else");
        assertEquals(0, fresh.value() & 0xFFFC0000, "the spare bits stay zero");

        tracker.enabledCaps.add(GL_BLEND);
        tracker.enabledCaps.add(GL_DEPTH_TEST);
        tracker.enabledCaps.add(GL_STENCIL_TEST);
        tracker.enabledCaps.add(GL_SCISSOR_TEST);
        tracker.enabledCaps.add(GL_COLOR_LOGIC_OP);
        tracker.enabledCaps.add(GL_CULL_FACE);
        tracker.depthMask = false;
        tracker.colorMask[1] = false;
        tracker.colorMask[3] = false;
        tracker.cullFaceMode = 0x0404; // GL_FRONT
        tracker.polygonMode = 0x1B01; // GL_LINE
        runtime.resourceStore.activeTextureUnit = 9;

        RenderStateKey key = tracker.stateKey();
        int expected = 1 | (1 << 1) | (0 << 2) | (1 << 3) | (1 << 4) | (1 << 5)
                | (RenderStateKey.CULL_FRONT << 6) | (RenderStateKey.POLYGON_LINE << 8)
                | (0b0101 << 10) | (9 << 14);
        assertEquals(expected, key.value(), "every field lands in its documented bit position");
        assertTrue(key.blendEnabled());
        assertTrue(key.depthTestEnabled());
        assertFalse(key.depthWriteEnabled());
        assertTrue(key.stencilTestEnabled());
        assertTrue(key.scissorTestEnabled());
        assertTrue(key.logicOpEnabled());
        assertEquals(RenderStateKey.CULL_FRONT, key.cullMode());
        assertEquals(RenderStateKey.POLYGON_LINE, key.polygonMode());
        assertEquals(0b0101, key.colorWriteMask());
        assertEquals(9, key.activeTextureUnit());
    }

    @Test
    void stateKeyAgreesWithTheBuilderAcrossTheStateSpace() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlStateTracker tracker = runtime.stateTracker;
        int[] cullFaces = {0x0405, 0x0404, 0x0408}; // BACK, FRONT, FRONT_AND_BACK
        int[] cullModes = {RenderStateKey.CULL_BACK, RenderStateKey.CULL_FRONT, RenderStateKey.CULL_FRONT_AND_BACK};
        int[] polygonGl = {0x1B02, 0x1B01, 0x1B00}; // FILL, LINE, POINT
        int[] polygonModes = {RenderStateKey.POLYGON_FILL, RenderStateKey.POLYGON_LINE, RenderStateKey.POLYGON_POINT};
        int[] caps = {GL_BLEND, GL_DEPTH_TEST, GL_STENCIL_TEST, GL_SCISSOR_TEST, GL_COLOR_LOGIC_OP};

        for (int round = 0; round < 24; round++) {
            tracker.enabledCaps.clear();
            for (int cap = 0; cap < caps.length; cap++) {
                if ((round >> cap & 1) != 0) {
                    tracker.enabledCaps.add(caps[cap]);
                }
            }
            boolean cullEnabled = (round & 8) != 0;
            if (cullEnabled) {
                tracker.enabledCaps.add(GL_CULL_FACE);
            }
            int ci = round % 3;
            tracker.cullFaceMode = cullFaces[ci];
            tracker.polygonMode = polygonGl[ci];
            tracker.depthMask = (round & 2) != 0;
            int mask = (round * 7 + 3) & 0xF;
            for (int i = 0; i < 4; i++) {
                tracker.colorMask[i] = (mask >> i & 1) != 0;
            }
            runtime.resourceStore.activeTextureUnit = round & 0xF;

            RenderStateKey expected = RenderStateKey.builder()
                    .blendEnabled(tracker.enabledCaps.contains(GL_BLEND))
                    .depthTestEnabled(tracker.enabledCaps.contains(GL_DEPTH_TEST))
                    .depthWriteEnabled(tracker.depthMask)
                    .stencilTestEnabled(tracker.enabledCaps.contains(GL_STENCIL_TEST))
                    .scissorTestEnabled(tracker.enabledCaps.contains(GL_SCISSOR_TEST))
                    .logicOpEnabled(tracker.enabledCaps.contains(GL_COLOR_LOGIC_OP))
                    .cullMode(cullEnabled ? cullModes[ci] : RenderStateKey.CULL_OFF)
                    .polygonMode(polygonModes[ci])
                    .colorWriteMask(mask)
                    .activeTextureUnit(round & 0xF)
                    .build();
            assertEquals(expected, tracker.stateKey(),
                    "round " + round + ": the direct packing is the builder's exact output, as its comment claims");
        }
    }

    @Test
    void stateKeyRejectsAnOutOfRangeTextureUnitLikeTheBuilderSetter() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlStateTracker tracker = runtime.stateTracker;
        runtime.resourceStore.activeTextureUnit = 16;
        assertThrows(IllegalArgumentException.class, tracker::stateKey,
                "the unit range check is the builder setter's own");
        runtime.resourceStore.activeTextureUnit = -1;
        assertThrows(IllegalArgumentException.class, tracker::stateKey);
        runtime.resourceStore.activeTextureUnit = 15;
        assertEquals(15, tracker.stateKey().activeTextureUnit(), "the boundary value is legal");
    }

    // -- executed: the declared-types cache keyed on the compiled instance ------

    @Test
    void declaredTypesCacheServesTheSameInstanceAndRecomputesAfterRelink() throws Exception {
        Method method = DirectGlDrawAssembler.class.getDeclaredMethod("declaredTypesOf", DirectGlRecords.Program.class);
        method.setAccessible(true);

        DirectGlRecords.Program program = new DirectGlRecords.Program();
        assertEquals(Map.of(), method.invoke(null, new Object[] {null}),
                "no program is an empty table");
        assertEquals(Map.of(), method.invoke(null, program),
                "a program with nothing compiled is an empty table");

        program.compiled = compiledWith(
                new ModGlslTranslator.Attribute("in_pos", "vec3", 0),
                new ModGlslTranslator.Attribute("in_uv", "vec2", 1));
        Object first = method.invoke(null, program);
        assertEquals(Map.of(0, "vec3", 1, "vec2"), first,
                "the table is built once per compilation from the compiled program's attributes");
        assertSame(program.compiled, program.declaredTypesCompiled,
                "the cache is keyed on the compiled instance");
        assertSame(first, method.invoke(null, program),
                "a second query while the compiled program is unchanged reuses the same table instance");

        program.compiled = compiledWith(new ModGlslTranslator.Attribute("in_pos", "vec4", 0));
        Object rebuilt = method.invoke(null, program);
        assertNotSame(first, rebuilt, "a relink replaces the compiled instance and the cache recomputes");
        assertEquals(Map.of(0, "vec4"), rebuilt);
    }

    // -- executed: the generic-column merge memoised on (list, compiled) identity --

    @Test
    void genericColumnsCacheServesTheSameInstanceAndRecomputesOnKeyChange() throws Exception {
        Method method = DirectGlDrawAssembler.class.getDeclaredMethod("withGenericColumns",
                java.util.List.class, DirectGlRecords.Program.class);
        method.setAccessible(true);
        DirectGlDrawAssembler assembler = new DirectGlDrawAssembler(new DirectGlRuntime());

        DirectGlRecords.Program program = new DirectGlRecords.Program();
        java.util.List<Object> attribs = new java.util.ArrayList<>();
        assertSame(attribs, method.invoke(assembler, attribs, program),
                "a program with nothing compiled returns the input list unchanged");

        program.compiled = compiledWith(
                new ModGlslTranslator.Attribute("in_pos", "vec3", 0),
                new ModGlslTranslator.Attribute("in_uv", "vec2", 1));
        Object first = method.invoke(assembler, attribs, program);
        assertEquals(2, ((java.util.List<?>) first).size(),
                "both unfed declared inputs gain a generic column");
        assertNotSame(attribs, first, "the generic shape builds a merged list");

        assembler.genericAttribs[0][0] = 0.25f;
        assertSame(first, method.invoke(assembler, attribs, program),
                "generic values are read live at repack, so mutating them keeps the cached list");

        java.util.List<Object> otherAttribs = new java.util.ArrayList<>();
        Object rebuilt = method.invoke(assembler, otherAttribs, program);
        assertNotSame(first, rebuilt, "a different resolved list identity recomputes");
        assertEquals(first, rebuilt, "the recomputed merge has the same contents");

        program.compiled = compiledWith(new ModGlslTranslator.Attribute("in_pos", "vec4", 0));
        Object relinked = method.invoke(assembler, otherAttribs, program);
        assertNotSame(rebuilt, relinked, "a relink replaces the compiled instance and recomputes");
        assertEquals(1, ((java.util.List<?>) relinked).size());

        program.compiled = compiledWith(new ModGlslTranslator.Attribute("in_m", "mat4", 0));
        assertSame(otherAttribs, method.invoke(assembler, otherAttribs, program),
                "a shape with nothing to merge returns the input list itself");
        assertSame(otherAttribs, method.invoke(assembler, otherAttribs, program),
                "the no-merge answer is memoised too");
    }

    private static DirectGlShaderCompiler.CompiledProgram compiledWith(ModGlslTranslator.Attribute... attributes) {
        return new DirectGlShaderCompiler.CompiledProgram(null, List.of(attributes), List.of(), 0, List.of(), 0,
                List.of(), null, false, null);
    }

    // -- structural exceptions --------------------------

    @Test
    void theProgramRecordCarriesTheCacheSeatsAndTheAssemblerQueriesThem() throws IOException {
        // Structural: the seats' existence and the cache-key comparison in the assembler are a
        // shape contract; their behaviour is executed above, but the wiring - the assembler hot
        // path reading through this method - has no CPU-visible outcome beyond what the shape pins.
        String records = Files.readString(findRepoFile(RECORDS)).replace("\r\n", "\n");
        assertTrue(records.contains("DirectGlShaderCompiler.CompiledProgram declaredTypesCompiled;"),
                "the program record carries the compiled-instance key for the declared-types cache");
        String assembler = Files.readString(findRepoFile(ASSEMBLER)).replace("\r\n", "\n");
        assertTrue(assembler.contains("program.declaredTypesCompiled == program.compiled"),
                "declaredTypesOf reuses the cache while the compiled program is unchanged");
    }

    @Test
    void allocationShapeNegativesStayInTheirReducedForms() throws IOException {
        // Structural: "no HashSet is allocated", "no builder is allocated", "no second lookup" and
        // "the matrices reuse scratch" are allocation-shape negatives no execution can observe.
        String assembler = Files.readString(findRepoFile(ASSEMBLER)).replace("\r\n", "\n");
        int start = assembler.indexOf("private java.util.List<ResolvedAttrib> withGenericColumns");
        int end = assembler.indexOf("declaredTypesOf(DirectGlRecords.Program program)", start);
        String body = assembler.substring(start, end);
        assertTrue(body.contains("int fedMask = 0;"), "the fed set is a bitmask");
        assertFalse(body.contains("new java.util.HashSet"), "no per-draw HashSet for the fed set");

        String tracker = Files.readString(findRepoFile(TRACKER)).replace("\r\n", "\n");
        int tstart = tracker.indexOf("RenderStateKey stateKey()");
        int tend = tracker.indexOf("void invalidatePushedExtendedState()", tstart);
        String tbody = tracker.substring(tstart, tend);
        assertFalse(tbody.contains("RenderStateKey.builder()"), "stateKey no longer allocates a builder");
        assertTrue(tbody.contains("return new RenderStateKey(value);"),
                "stateKey packs the documented bit layout directly");
        assertTrue(tracker.contains("private final float[] excursionModelView = new float[16];"),
                "the excursion model-view matrix reuses tracker scratch");
        assertTrue(tracker.contains("private final float[] excursionProjection = new float[16];"),
                "the excursion projection matrix reuses tracker scratch");

        assertTrue(assembler.contains("DirectGlRecords.VertexArray vao = currentVertexArray();\n"
                        + "                if (!this.shell.resourceStore.ensureBufferInSink(vao.elementBuffer))"),
                "the element-buffer branch hoists the vertex array lookup");
        assertFalse(assembler.contains("buffers.get(currentVertexArray().elementBuffer)"),
                "no second currentVertexArray() lookup for the element buffer record");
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
