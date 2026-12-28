package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

class CemG5ContractTest {

    private static final float EPS = 1e-5f;

    @Test
    void operatorPrecedenceAndAssociativityPins() {
        CemRenderContext ctx = CemRenderContext.builder()
                .limbSwing(3.0f)
                .limbSpeed(4.0f)
                .build();
        CemState emptyState = new CemState(0, new float[0], new CemSmoother());

        // -a*b == (-a)*b
        CemExpr negMul = CemExprParser.parseFloat("-limb_swing * limb_speed", null);
        assertEquals(-12.0f, negMul.evalFloat(emptyState, ctx), EPS);

        // 1+2*3 == 7
        CemExpr addMul = CemExprParser.parseFloat("1 + 2 * 3", null);
        assertEquals(7.0f, addMul.evalFloat(emptyState, ctx), EPS);

        // Left-associativity: 10 - 3 - 2 == 5
        CemExpr subAssoc = CemExprParser.parseFloat("10 - 3 - 2", null);
        assertEquals(5.0f, subAssoc.evalFloat(emptyState, ctx), EPS);

        // Unary '+' ignored, double unary '-' works
        CemExpr unaryPlus = CemExprParser.parseFloat("+5 + --2", null);
        assertEquals(7.0f, unaryPlus.evalFloat(emptyState, ctx), EPS);

        // Comparison binds tighter than &&, which binds tighter than ||
        CemExpr logic = CemExprParser.parseBool("1 > 2 || 2 < 3 && 4 == 4", null);
        assertTrue(logic.evalBool(emptyState, ctx));
        CemExpr logicFalse = CemExprParser.parseBool("1 < 2 && 3 == 4", null);
        assertFalse(logicFalse.evalBool(emptyState, ctx));

        // G5 number grammar rejects scientific notation and leading dot
        assertThrows(CemParseException.class, () -> CemExprParser.parseFloat("1e5", null));
        assertThrows(CemParseException.class, () -> CemExprParser.parseFloat(".5", null));
    }

    @Test
    void shortCircuitIfAndLogicDoNotConsumeUnusedRandom() {
        double[] seq = { 0.25, 0.75, 0.5 };
        AtomicInteger calls = new AtomicInteger();
        CemRenderContext ctx = CemRenderContext.builder()
                .isChild(true)
                .randomSource(() -> seq[calls.getAndIncrement()])
                .build();
        CemState state = new CemState(0, new float[0], new CemSmoother());

        // First branch taken -> second branch and else branch random() MUST NOT run
        CemExpr ifExpr = CemExprParser.parseFloat(
                "if(is_child, random(), is_alive, random(), random())", null);
        assertEquals(0.25f, ifExpr.evalFloat(state, ctx), EPS);
        assertEquals(1, calls.get());

        // Short-circuit &&: left is false -> right random() MUST NOT run
        CemExpr andExpr = CemExprParser.parseBool("false && (random() > 0)", null);
        assertFalse(andExpr.evalBool(state, ctx));
        assertEquals(1, calls.get());

        // Short-circuit ||: left is true -> right random() MUST NOT run
        CemExpr orExpr = CemExprParser.parseBool("true || (random() > 0)", null);
        assertTrue(orExpr.evalBool(state, ctx));
        assertEquals(1, calls.get());

        // min(random(), random()) evaluates both left-to-right (no caching)
        CemExpr minRand = CemExprParser.parseFloat("min(random(), random())", null);
        assertEquals(0.5f, minRand.evalFloat(state, ctx), EPS);
        assertEquals(3, calls.get());

        // Seeded random(seed) is documented OptiFine vocabulary and
        // parses; its determinism contract is in CemRandomSeedContractTest.
    }

    @Test
    void timeIsDayTimeModulo24000PlusPartialTicks() {
        CemRenderContext ctx = CemRenderContext.builder()
                .totalWorldTime(48005L)
                .partialTicks(0.75f)
                .build();
        CemState state = new CemState(0, new float[0], new CemSmoother());

        CemExpr timeExpr = CemExprParser.parseFloat("time", null);
        assertEquals(5.75f, timeExpr.evalFloat(state, ctx), EPS);

        // New OptiFine / EMF time variables are rejected in G5
        assertThrows(CemParseException.class, () -> CemExprParser.parseFloat("day_time", null));
        assertThrows(CemParseException.class, () -> CemExprParser.parseFloat("day_count", null));
        assertThrows(CemParseException.class, () -> CemExprParser.parseFloat("frame_time", null));
    }

    @Test
    void jsonRotateIsDegreesWhileAnimationRxIsRadiansDirect() {
        String jem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "h",
                      "rotate": [90, 0, 0],
                      "animations": [
                        { "this.rx": "1" }
                      ]
                    }
                  ]
                }
                """;
        CemProgram program = CemModelParser.parse("test", jem);
        CemPart part = program.models().get(0).customPart();
        // JSON rotate [90, 0, 0] -> pi/2 radians
        assertEquals((float) (Math.PI / 2.0), part.rotateX(), EPS);

        CemState state = program.createState();
        assertEquals((float) (Math.PI / 2.0), state.get(part.index(), CemVariableType.RX), EPS);

        // After animation, rx is 1.0 radian directly (NOT converted from degrees)
        program.updateAll(state, CemRenderContext.defaults());
        assertEquals(1.0f, state.get(part.index(), CemVariableType.RX), EPS);
    }

    @Test
    void numericAnimationValuesInExponentFormParseAsPlainNumbers() {
        // A JSON number that Double.toString writes in exponent form used to be fed to the
        // expression tokenizer as "1.0E-4", which it rejects, failing the whole file. The
        // string spelling "1e5" stays rejected.
        String jem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "h",
                      "animations": [
                        { "this.tx": 0.0001, "this.ty": 10000000, "this.tz": -0.0001, "this.rx": 0.5 }
                      ]
                    }
                  ]
                }
                """;
        CemProgram program = CemModelParser.parse("test", jem);
        CemPart part = program.models().get(0).customPart();
        CemState state = program.createState();
        program.updateAll(state, CemRenderContext.defaults());
        assertEquals(0.0001f, state.get(part.index(), CemVariableType.TX), 1e-9f);
        assertEquals(10000000f, state.get(part.index(), CemVariableType.TY), 1f);
        assertEquals(-0.0001f, state.get(part.index(), CemVariableType.TZ), 1e-9f);
        assertEquals(0.5f, state.get(part.index(), CemVariableType.RX), EPS);

        String stringForm = jem.replace("\"this.tx\": 0.0001", "\"this.tx\": \"1e5\"");
        assertThrows(CemParseException.class, () -> CemModelParser.parse("string_exp", stringForm));
    }

    @Test
    void evaluationOrderReadAfterWriteVsReverseOrder() {
        String forwardJem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "a",
                      "animations": [
                        {
                          "a.tx": "1",
                          "b.tx": "a.tx"
                        }
                      ]
                    },
                    {
                      "part": "body",
                      "id": "b"
                    }
                  ]
                }
                """;
        CemProgram forward = CemModelParser.parse("fwd", forwardJem);
        CemState fwdState = forward.createState();
        forward.updateAll(fwdState, CemRenderContext.defaults());
        int aIdx = forward.findPartIndexById("a");
        int bIdx = forward.findPartIndexById("b");
        assertEquals(1.0f, fwdState.get(aIdx, CemVariableType.TX), EPS);
        assertEquals(1.0f, fwdState.get(bIdx, CemVariableType.TX), EPS);

        String reverseJem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "a",
                      "animations": [
                        {
                          "b.tx": "a.tx",
                          "a.tx": "1"
                        }
                      ]
                    },
                    {
                      "part": "body",
                      "id": "b"
                    }
                  ]
                }
                """;
        CemProgram reverse = CemModelParser.parse("rev", reverseJem);
        CemState revState = reverse.createState();
        int raIdx = reverse.findPartIndexById("a");
        int rbIdx = reverse.findPartIndexById("b");

        // Pass 1: b.tx reads a.tx's previous value (0) before a.tx is set to 1
        reverse.updateAll(revState, CemRenderContext.defaults());
        assertEquals(0.0f, revState.get(rbIdx, CemVariableType.TX), EPS);
        assertEquals(1.0f, revState.get(raIdx, CemVariableType.TX), EPS);

        // Pass 2: b.tx now reads a.tx's value from pass 1 (1)
        reverse.updateAll(revState, CemRenderContext.defaults());
        assertEquals(1.0f, revState.get(rbIdx, CemVariableType.TX), EPS);
    }

    @Test
    void unknownVariableOrEmfVocabularyRejectsWholeJem() {
        String badVarJem = """
                {
                  "models": [
                    { "part": "head", "id": "ok", "animations": [{ "this.tx": "1" }] },
                    { "part": "body", "id": "bad", "animations": [{ "this.zz": "1" }] }
                  ]
                }
                """;
        assertThrows(CemParseException.class, () -> CemModelParser.parse("bad", badVarJem));

        String emfVarJem = """
                {
                  "models": [
                    { "part": "head", "animations": [{ "var.counter": "1" }] }
                  ]
                }
                """;
        assertThrows(CemParseException.class, () -> CemModelParser.parse("emf_var", emfVarJem));

        String visibleJem = """
                {
                  "models": [
                    { "part": "head", "animations": [{ "this.visible": "0" }] }
                  ]
                }
                """;
        assertThrows(CemParseException.class, () -> CemModelParser.parse("vis", visibleJem));

        // Non-G5 functions rejected at load time (lerp is OptiFine's own
        // function, added in the 1.19.2 era; ifb is an EMF addition)
        assertThrows(CemParseException.class, () -> CemExprParser.parseBool("ifb(true, true, false)", null));
        assertThrows(CemParseException.class, () -> CemExprParser.parseFloat("vec2(1, 2)", null));

        // Pack scanner rejects bad .jem whole and ignores mcpatcher/cem
        String goodJem = """
                { "models": [ { "part": "head", "id": "h" } ] }
                """;
        PackResourceSource pack = PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/cem/good.jem", goodJem.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/optifine/cem/bad.jem", badVarJem.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/mcpatcher/cem/ignored.jem", goodJem.getBytes(StandardCharsets.UTF_8)
        ));
        CemPackScanner.Result res = CemPackScanner.scan(pack);
        assertEquals(Set.of("good"), res.programs().keySet());
        assertNull(res.programs().get("bad"));
        assertNull(res.programs().get("ignored"));
        assertEquals(1, res.skipped().size());
        assertTrue(res.skipped().get(0).path().endsWith("bad.jem"));
    }

    @Test
    void subfolderJemIsRecordedSkippedNotSilentlyDropped() {
        String goodJem = """
                { "models": [ { "part": "head", "id": "h" } ] }
                """;
        PackResourceSource pack = PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/cem/good.jem", goodJem.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/optifine/cem/sub/nested.jem", goodJem.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/optifine/cem/.jem", goodJem.getBytes(StandardCharsets.UTF_8)
        ));
        CemPackScanner.Result res = CemPackScanner.scan(pack);
        assertEquals(Set.of("good"), res.programs().keySet());
        assertEquals(2, res.skipped().size());
        assertTrue(res.skipped().stream().anyMatch(s ->
                s.path().endsWith("sub/nested.jem") && s.reason().contains("not directly under")));
        assertTrue(res.skipped().stream().anyMatch(s -> s.path().endsWith("cem/.jem")));
    }

    @Test
    void uppercaseJemExtensionLoadsAndLowercaseTwinWins() {
        String goodJem = """
                { "models": [ { "part": "head", "id": "h" } ] }
                """;
        String badJem = """
                { "models": [ { "part": "head", "id": "h",
                    "animations": [ { "this.zz": "1" } ] } ] }
                """;
        PackResourceSource pack = PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/cem/cow.JEM", goodJem.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/optifine/cem/pig.jem", goodJem.getBytes(StandardCharsets.UTF_8),
                // Both spellings ship: lowercase wins, so the invalid
                // lowercase sheep.jem is the model that gets skipped and
                // the valid sheep.JEM twin does not load behind it.
                "assets/minecraft/optifine/cem/sheep.jem", badJem.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/optifine/cem/sheep.JEM", goodJem.getBytes(StandardCharsets.UTF_8),
                // Stem stays exact: Cow is its own model name, not folded.
                "assets/minecraft/optifine/cem/Cow.Jem", goodJem.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/optifine/cem/wolf2.JEM", goodJem.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/optifine/cem/sub/nested.JEM", goodJem.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/mcpatcher/cem/ignored.JEM", goodJem.getBytes(StandardCharsets.UTF_8)
        ));
        CemPackScanner.Result res = CemPackScanner.scan(pack);
        assertEquals(Set.of("cow", "pig", "Cow"), res.programs().keySet());
        assertEquals(3, res.skipped().size());
        assertTrue(res.skipped().stream().anyMatch(s -> s.path().endsWith("cem/sheep.jem")));
        assertTrue(res.skipped().stream().anyMatch(s ->
                s.path().endsWith("cem/wolf2.JEM") && s.reason().contains("numbered CEM variant")));
        assertTrue(res.skipped().stream().anyMatch(s ->
                s.path().endsWith("sub/nested.JEM") && s.reason().contains("not directly under")));
    }

    @Test
    void transformCompositionParentRotateZ90Scale2ChildTranslate100() {
        String jem = """
                {
                  "models": [
                    {
                      "part": "body",
                      "id": "parent",
                      "translate": [0, 0, 0],
                      "rotate": [0, 0, 90],
                      "scale": 2.0,
                      "submodels": [
                        {
                          "id": "child",
                          "translate": [1, 0, 0]
                        }
                      ]
                    }
                  ]
                }
                """;
        CemProgram program = CemModelParser.parse("xform", jem);
        CemState state = program.createState();
        int parentIdx = program.findPartIndexById("parent");
        int childIdx = program.findPartIndexById("child");

        float[] p = program.worldMatrix(childIdx, state, 1.0f).transformPoint(0, 0, 0);
        assertEquals(0.0f, p[0], EPS);
        assertEquals(2.0f, p[1], EPS);
        assertEquals(0.0f, p[2], EPS);

        // Parent offset (ox=10) sits outside parent rotation & scale and is not multiplied by renderScale
        state.set(parentIdx, CemVariableType.OX, 10.0f);
        float[] pOffset = program.worldMatrix(childIdx, state, 1.0f).transformPoint(0, 0, 0);
        assertEquals(10.0f, pOffset[0], EPS);
        assertEquals(2.0f, pOffset[1], EPS);
        assertEquals(0.0f, pOffset[2], EPS);
    }

    @Test
    void invertAxisFlipsTranslateRotateAndBoxCoordinates() {
        String jem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "inv",
                      "invertAxis": "xy",
                      "translate": [2, 3, 4],
                      "rotate": [90, 45, 30],
                      "boxes": [
                        { "coordinates": [1, 2, 3, 4, 5, 6], "textureOffset": [0, 0] }
                      ]
                    }
                  ]
                }
                """;
        CemProgram program = CemModelParser.parse("inv", jem);
        CemPart part = program.models().get(0).customPart();
        assertEquals(-2.0f, part.translateX(), EPS);
        assertEquals(-3.0f, part.translateY(), EPS);
        assertEquals(4.0f, part.translateZ(), EPS);
        assertEquals((float) Math.toRadians(-90), part.rotateX(), EPS);
        assertEquals((float) Math.toRadians(-45), part.rotateY(), EPS);
        assertEquals((float) Math.toRadians(30), part.rotateZ(), EPS);

        CemBox box = part.boxes().get(0);
        // -x - w = -1 - 4 = -5, -y - h = -2 - 5 = -7, z unchanged = 3
        assertEquals(-5.0f, box.x(), EPS);
        assertEquals(-7.0f, box.y(), EPS);
        assertEquals(3.0f, box.z(), EPS);
    }

    @Test
    void attachReplacementAndAppendSemanticsOnProgramModel() {
        // Two attach=false entries on same part: second replaces first custom child, keeping vanilla child
        String replaceJem = """
                {
                  "models": [
                    { "part": "head", "id": "red", "attach": false },
                    { "part": "head", "id": "blue", "attach": false }
                  ]
                }
                """;
        CemProgram replaceProg = CemModelParser.parse("rep", replaceJem);
        var composedRep = replaceProg.compose(List.of(
                new CemProgram.VanillaPartSpec("head", List.of("vanilla_hat"))));
        CemProgram.ComposedVanillaPart headRep = composedRep.get("head");
        assertTrue(headRep.vanillaGeometryCleared());
        assertEquals(2, headRep.children().size());
        assertEquals("vanilla_hat", headRep.children().get(0).vanillaChildName());
        assertEquals("blue", headRep.children().get(1).customEntry().customPart().id());

        // attach=false then attach=true: both custom children remain in insertion order
        String mixedJem = """
                {
                  "models": [
                    { "part": "head", "id": "red", "attach": false },
                    { "part": "head", "id": "blue", "attach": true }
                  ]
                }
                """;
        CemProgram mixedProg = CemModelParser.parse("mix", mixedJem);
        var composedMix = mixedProg.compose(List.of(
                new CemProgram.VanillaPartSpec("head", List.of("vanilla_hat"))));
        CemProgram.ComposedVanillaPart headMix = composedMix.get("head");
        assertTrue(headMix.vanillaGeometryCleared());
        assertEquals(3, headMix.children().size());
        assertEquals("vanilla_hat", headMix.children().get(0).vanillaChildName());
        assertEquals("red", headMix.children().get(1).customEntry().customPart().id());
        assertEquals("blue", headMix.children().get(2).customEntry().customPart().id());

        // attach=true alone preserves vanilla geometry
        String attachOnlyJem = """
                {
                  "models": [
                    { "part": "head", "id": "extra", "attach": true }
                  ]
                }
                """;
        CemProgram attachProg = CemModelParser.parse("att", attachOnlyJem);
        var composedAtt = attachProg.compose(List.of(
                new CemProgram.VanillaPartSpec("head", List.of())));
        assertFalse(composedAtt.get("head").vanillaGeometryCleared());
        assertEquals(1, composedAtt.get("head").children().size());
    }

    @Test
    void smoothEnforcesLiteralIntegerIdAndBoundedTable() {
        // Non-literal or non-integer smooth IDs are rejected at load time
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat("smooth(limb_swing, 1)", null));
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat("smooth(1.5, 1)", null));

        // Valid literal integer ID advances smoothly with injected clock
        String jem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "s",
                      "animations": [
                        { "this.tx": "smooth(7, limb_swing, 1, 1)" }
                      ]
                    }
                  ]
                }
                """;
        CemProgram program = CemModelParser.parse("sm", jem);
        assertEquals(Set.of(7), program.smoothIds());
        CemState state = program.createState();
        int idx = program.findPartIndexById("s");

        // First call at t=0 initializes to target=0
        program.updateAll(state, CemRenderContext.builder().limbSwing(0.0f).nowSeconds(0.0).build());
        assertEquals(0.0f, state.get(idx, CemVariableType.TX), EPS);

        // At t=1.0 with target=10, fade=1 the dt clamps to the 0.5 s ceiling:
        // alpha = 0.5 / (0.5 + 1) = 1/3 -> value = 10/3 (dt-cap contract in
        // CemSmoothDtCapContractTest).
        program.updateAll(state, CemRenderContext.builder().limbSwing(10.0f).nowSeconds(1.0).build());
        assertEquals(10.0f / 3.0f, state.get(idx, CemVariableType.TX), EPS);

        // Exceeding MAX_SMOOTH_ENTRIES distinct IDs rejects .jem at load time
        StringBuilder arr = new StringBuilder("{\"models\":[{\"part\":\"head\",\"animations\":[");
        for (int i = 0; i <= CemLimits.MAX_SMOOTH_ENTRIES; i++) {
            if (i > 0) arr.append(',');
            arr.append("{\"this.tx\":\"smooth(").append(i).append(", 1)\"}");
        }
        arr.append("]}]}");
        assertThrows(CemParseException.class, () -> CemModelParser.parse("too_many_smooth", arr.toString()));
    }

    @Test
    void baseIdAndExternalJpmMergePrecedenceAndIdNotCopied() {
        String jpm = """
                {
                  "id": "jpm_id_ignored",
                  "translate": [10, 20, 30],
                  "scale": 3.0,
                  "boxes": [
                    { "coordinates": [0, 0, 0, 2, 2, 2], "textureOffset": [0, 0] }
                  ]
                }
                """;
        String jem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "base_part",
                      "model": "./hat",
                      "scale": 2.0
                    },
                    {
                      "part": "body",
                      "baseId": "base_part",
                      "translate": [1, 2, 3]
                    }
                  ]
                }
                """;
        CemModelParser.ResourceLoader loader = path ->
                "assets/minecraft/optifine/cem/hat.jpm".equals(path)
                        ? jpm.getBytes(StandardCharsets.UTF_8)
                        : null;

        CemProgram program = CemModelParser.parse(
                "merge", "assets/minecraft/optifine/cem/merge.jem", jem, loader, null);
        CemPart first = program.models().get(0).customPart();
        CemPart second = program.models().get(1).customPart();

        // First entry: inline id & scale win over .jpm; translate & boxes inherited from .jpm
        assertEquals("base_part", first.id());
        assertEquals(2.0f, first.scale(), EPS);
        assertEquals(10.0f, first.translateX(), EPS);
        assertEquals(1, first.boxes().size());

        // Second entry: id NOT copied from baseId or .jpm; inline translate wins; scale from baseId; boxes from .jpm
        assertNull(second.id());
        assertEquals(1.0f, second.translateX(), EPS);
        assertEquals(2.0f, second.scale(), EPS);
        assertEquals(1, second.boxes().size());

        // Path resolution checks
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath("assets/minecraft/optifine/cem/cow.jem", "./hat"));
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath("assets/minecraft/optifine/cem/cow.jem", "hat"));
        assertEquals("assets/minecraft/optifine/shared/hat.jpm",
                CemModelParser.resolveJpmPath("assets/minecraft/optifine/cem/cow.jem", "~/shared/hat"));
        assertThrows(CemParseException.class,
                () -> CemModelParser.resolveJpmPath("assets/minecraft/optifine/cem/cow.jem", "../escape"));
    }

    @Test
    void hierarchicalPartResolutionAndG5MathFunctions() {
        String jem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "custom_head",
                      "submodels": [
                        {
                          "id": "outer",
                          "submodels": [
                            { "id": "tip" }
                          ]
                        }
                      ],
                      "animations": [
                        { ":tip.tx": "clamp(torad(180), 0, 3)" },
                        { "head:tip.ty": "fmod(7, 3) + frac(2.25)" },
                        { "this:outer:tip.tz": "if(between(5, 1, 10) && equals(1.0, 1.05, 0.1) && in(2, 1, 2, 3), 42, 0)" }
                      ]
                    }
                  ]
                }
                """;
        CemProgram program = CemModelParser.parse("hier", jem);
        CemState state = program.createState();
        program.updateAll(state, CemRenderContext.defaults());
        int tipIdx = program.findPartIndexById("tip");
        assertNotNull(program.parts().get(tipIdx));
        assertEquals(3.0f, state.get(tipIdx, CemVariableType.TX), EPS);
        assertEquals(1.25f, state.get(tipIdx, CemVariableType.TY), EPS);
        assertEquals(42.0f, state.get(tipIdx, CemVariableType.TZ), EPS);
    }

    // ---- inert / unsupported program classification (warn-only surfacing) ----

    private static final Set<String> HEAD_BODY = Set.of("head", "body");

    @Test
    void animationOnlyProgramsAreNotReported() {
        String jem = """
                {
                  "models": [
                    { "part": "head", "id": "h", "attach": true,
                      "animations": [ { "this.ry": "head_yaw * 0.017" }, { "this.ty": "1" } ] },
                    { "part": "body", "id": "b", "rotate": [10, 0, 0], "translate": [0, 1, 0],
                      "animations": [ { "this.rx": "limb_swing" } ] }
                  ]
                }
                """;
        CemProgram program = CemModelParser.parse("anim_only", jem);
        assertEquals(List.of(), program.unsupportedFeatures());
        assertEquals(List.of(), program.inertReasons(HEAD_BODY), "attach and animations alone never warn");
    }

    @Test
    void customGeometryOnItsOwnSheetIsReportedIncludingInASubmodel() {
        String direct = """
                { "models": [ { "part": "head", "id": "hat", "texture": "own",
                    "boxes": [ { "coordinates": [0, 0, 0, 2, 2, 2], "textureOffset": [0, 0] } ] } ] }
                """;
        List<String> reasons = CemModelParser.parse("direct", direct).unsupportedFeatures();
        assertEquals(2, reasons.size(), "the geometry and its sheet");
        assertTrue(reasons.get(0).startsWith("custom geometry is never drawn"), reasons.get(0));
        assertTrue(reasons.get(0).contains("hat"), reasons.get(0));

        String nested = """
                { "models": [ { "part": "body", "id": "root",
                    "submodels": [ { "id": "deep", "texture": "own",
                        "boxes": [ { "coordinates": [0, 0, 0, 1, 1, 1], "textureOffset": [0, 0] } ] } ] } ] }
                """;
        List<String> nestedReasons = CemModelParser.parse("nested", nested).unsupportedFeatures();
        assertEquals(2, nestedReasons.size());
        assertTrue(nestedReasons.get(0).contains("deep"), nestedReasons.get(0));
        assertFalse(nestedReasons.get(0).contains("root"), "an empty parent is not geometry");
    }

    @Test
    void scaleIsReportedFromAPartOrFromAnAnimationTarget() {
        String partScale = """
                { "models": [ { "part": "head", "id": "big", "scale": 2.0 } ] }
                """;
        List<String> a = CemModelParser.parse("part_scale", partScale).unsupportedFeatures();
        assertEquals(1, a.size());
        assertTrue(a.get(0).startsWith("scale is never applied"), a.get(0));

        String animScale = """
                { "models": [ { "part": "head", "id": "h", "animations": [ { "this.sx": "1.5" } ] } ] }
                """;
        List<String> b = CemModelParser.parse("anim_scale", animScale).unsupportedFeatures();
        assertEquals(1, b.size());
        assertTrue(b.get(0).contains("h.sx"), b.get(0));

        String unit = """
                { "models": [ { "part": "head", "id": "h", "scale": 1.0 } ] }
                """;
        assertEquals(List.of(), CemModelParser.parse("unit_scale", unit).unsupportedFeatures(),
                "scale 1 is the default and not reported");
    }

    @Test
    void inertReasonsNameAMissingAdapterAndMissingVanillaParts() {
        String jem = """
                { "models": [ { "part": "head", "id": "h" }, { "part": "tail", "id": "t" },
                              { "part": "tail", "id": "t2" } ] }
                """;
        CemProgram program = CemModelParser.parse("kind", jem);
        List<String> noAdapter = program.inertReasons(null);
        assertEquals(1, noAdapter.size());
        assertTrue(noAdapter.get(0).startsWith("no adapter for this model kind"), noAdapter.get(0));

        List<String> missing = program.inertReasons(HEAD_BODY);
        assertEquals(1, missing.size());
        assertEquals("vanilla part(s) not in the adapter table: tail", missing.get(0),
                "a part used twice is listed once, and known parts are not listed");
        assertEquals(List.of(), program.inertReasons(Set.of("head", "tail")));
    }

    @Test
    void entityStateParamsEvaluateFromContextValues() {
        // The 6 params fed from entity state by CemRenderRuntime (issue #2154):
        // expressions must see the context values, not builder defaults.
        CemRenderContext ctx = CemRenderContext.builder()
                .idleTime(40.0f)
                .moveForward(0.5f)
                .moveStrafing(-0.25f)
                .isInLava(true)
                .isRidden(true)
                .isWet(true)
                .build();
        CemState state = new CemState(0, new float[0], new CemSmoother());
        assertEquals(40.25f, CemExprParser.parseFloat(
                "idle_time + move_forward + move_strafing", null).evalFloat(state, ctx), EPS);
        assertTrue(CemExprParser.parseBool(
                "is_in_lava && is_ridden && is_wet", null).evalBool(state, ctx));
        CemRenderContext defaults = CemRenderContext.defaults();
        assertEquals(0.0f, CemExprParser.parseFloat(
                "idle_time + move_forward + move_strafing", null).evalFloat(state, defaults), EPS);
        assertFalse(CemExprParser.parseBool(
                "is_in_lava || is_ridden || is_wet", null).evalBool(state, defaults));
    }

    @Test
    void flatOperatorChainIsNotNestingButParenthesesStillAre() {
        CemRenderContext ctx = CemRenderContext.defaults();
        CemState state = new CemState(0, new float[0], new CemSmoother());

        // 100-term flat sum: ~199 AST nodes, inside the 512-node budget.
        // Binary-operator recursion must not charge nesting depth, or this
        // rejected the whole .jem at 64 terms.
        StringBuilder flat = new StringBuilder("1");
        for (int i = 1; i < 100; i++) {
            flat.append("+1");
        }
        assertEquals(100.0f, CemExprParser.parseFloat(flat.toString(), null)
                .evalFloat(state, ctx), EPS);

        // Mixed-precedence flat chain likewise parses and evaluates.
        StringBuilder mixed = new StringBuilder("1");
        for (int i = 1; i < 40; i++) {
            mixed.append("+2*3");
        }
        assertEquals(235.0f, CemExprParser.parseFloat(mixed.toString(), null)
                .evalFloat(state, ctx), EPS);

        // Genuine nesting still rejects past MAX_EXPR_DEPTH.
        StringBuilder nested = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            nested.append('(');
        }
        nested.append('1');
        for (int i = 0; i < 100; i++) {
            nested.append(')');
        }
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat(nested.toString(), null));
    }
}
