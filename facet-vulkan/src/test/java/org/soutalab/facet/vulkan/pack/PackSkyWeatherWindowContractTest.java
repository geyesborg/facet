package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.core.shader.PackSkyWeatherDirectives;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the Lane 2 windows' sky/weather directive gates (issue #441):
 * each of the pack's display directives disables exactly the captured inputs
 * of its own feature - the sky window's sub-stage parts for sun / moon /
 * stars / the sky disc, the tail window's WEATHER inputs for weather - and
 * the undeclared defaults disable nothing, so a pack that declares none of
 * them draws the vanilla sky and weather unchanged. The window-side
 * consumption (a disabled input is consumed as skipped under
 * {@code DISABLED_BY_DIRECTIVE}, never drawn, never left unconsumed) is
 * pinned by source reading in the house style, beside the behavioural
 * predicate matrix.
 */
class PackSkyWeatherWindowContractTest {

    private static Lane2CaptureLedger.Input sky(Lane2CaptureLedger.SkySubStage subStage) {
        return new Lane2CaptureLedger.Input(1L, Lane2CaptureLedger.InputKind.SKY,
                false, true, 0, 0, 0, 0, true, subStage, false);
    }

    private static Lane2CaptureLedger.Input tail(Lane2CaptureLedger.InputKind kind) {
        return new Lane2CaptureLedger.Input(1L, kind, true, true,
                0, 0, 0, 0, true, Lane2CaptureLedger.SkySubStage.NONE, false);
    }

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Paths.get("..").resolve(repoRelative));
    }

    private static final PackSkyWeatherDirectives NO_SUN =
            new PackSkyWeatherDirectives(false, true, true, true, true);

    @Test
    void sunDirectiveDisablesOnlyTheSunQuad() {
        assertTrue(PackLane2Windows.skyInputDisabled(NO_SUN,
                sky(Lane2CaptureLedger.SkySubStage.SUN)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_SUN,
                sky(Lane2CaptureLedger.SkySubStage.MOON)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_SUN,
                sky(Lane2CaptureLedger.SkySubStage.STARS)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_SUN,
                sky(Lane2CaptureLedger.SkySubStage.NONE)));
    }

    private static final PackSkyWeatherDirectives NO_MOON =
            new PackSkyWeatherDirectives(true, false, true, true, true);

    @Test
    void moonDirectiveDisablesOnlyTheMoonQuad() {
        assertTrue(PackLane2Windows.skyInputDisabled(NO_MOON,
                sky(Lane2CaptureLedger.SkySubStage.MOON)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_MOON,
                sky(Lane2CaptureLedger.SkySubStage.SUN)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_MOON,
                sky(Lane2CaptureLedger.SkySubStage.STARS)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_MOON,
                sky(Lane2CaptureLedger.SkySubStage.NONE)));
    }

    private static final PackSkyWeatherDirectives NO_STARS =
            new PackSkyWeatherDirectives(true, true, false, true, true);

    @Test
    void starsDirectiveDisablesOnlyTheStarField() {
        assertTrue(PackLane2Windows.skyInputDisabled(NO_STARS,
                sky(Lane2CaptureLedger.SkySubStage.STARS)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_STARS,
                sky(Lane2CaptureLedger.SkySubStage.SUN)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_STARS,
                sky(Lane2CaptureLedger.SkySubStage.MOON)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_STARS,
                sky(Lane2CaptureLedger.SkySubStage.NONE)));
    }

    private static final PackSkyWeatherDirectives NO_SKY_DISC =
            new PackSkyWeatherDirectives(true, true, true, false, true);

    @Test
    void skyDiscDirectiveDisablesTheDiscPartsOnly() {
        // The disc itself: the dome and horizon plane (NONE), the sunset
        // glow fan and the below-horizon void.
        assertTrue(PackLane2Windows.skyInputDisabled(NO_SKY_DISC,
                sky(Lane2CaptureLedger.SkySubStage.NONE)));
        assertTrue(PackLane2Windows.skyInputDisabled(NO_SKY_DISC,
                sky(Lane2CaptureLedger.SkySubStage.SUNSET)));
        assertTrue(PackLane2Windows.skyInputDisabled(NO_SKY_DISC,
                sky(Lane2CaptureLedger.SkySubStage.VOID)));
        // The bodies on the disc keep their own toggles.
        assertFalse(PackLane2Windows.skyInputDisabled(NO_SKY_DISC,
                sky(Lane2CaptureLedger.SkySubStage.SUN)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_SKY_DISC,
                sky(Lane2CaptureLedger.SkySubStage.MOON)));
        assertFalse(PackLane2Windows.skyInputDisabled(NO_SKY_DISC,
                sky(Lane2CaptureLedger.SkySubStage.STARS)));
    }

    @Test
    void defaultsDisableNoSkyPart() {
        for (Lane2CaptureLedger.SkySubStage subStage
                : Lane2CaptureLedger.SkySubStage.values()) {
            assertFalse(PackLane2Windows.skyInputDisabled(
                    PackSkyWeatherDirectives.DEFAULTS, sky(subStage)),
                    "defaults must keep " + subStage);
        }
    }

    private static final PackSkyWeatherDirectives NO_WEATHER =
            new PackSkyWeatherDirectives(true, true, true, true, false);

    @Test
    void weatherDirectiveDisablesOnlyTheWeatherInputs() {
        assertTrue(PackLane2Windows.tailInputDisabled(NO_WEATHER,
                tail(Lane2CaptureLedger.InputKind.WEATHER)));
        // The rest of the tail is not the weather toggle's seat - the
        // particles least of all (the weather particles have no provenance
        // inside the shared particle draws; see the remainder test below).
        assertFalse(PackLane2Windows.tailInputDisabled(NO_WEATHER,
                tail(Lane2CaptureLedger.InputKind.PARTICLE)));
        assertFalse(PackLane2Windows.tailInputDisabled(NO_WEATHER,
                tail(Lane2CaptureLedger.InputKind.CLOUD)));
        assertFalse(PackLane2Windows.tailInputDisabled(NO_WEATHER,
                tail(Lane2CaptureLedger.InputKind.WATER)));
        assertFalse(PackLane2Windows.tailInputDisabled(NO_WEATHER,
                tail(Lane2CaptureLedger.InputKind.WORLD_BORDER)));
    }

    @Test
    void defaultsDisableNoTailKind() {
        for (Lane2CaptureLedger.InputKind kind : Lane2CaptureLedger.InputKind.values()) {
            assertFalse(PackLane2Windows.tailInputDisabled(
                    PackSkyWeatherDirectives.DEFAULTS, tail(kind)),
                    "defaults must keep " + kind);
        }
    }

    @Test
    void tailWindowConsumesDisabledWeatherUnderTheDirectiveReason() throws IOException {
        String windows = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/"
                + "PackLane2Windows.java");
        String tailWindow = windows.substring(
                windows.indexOf("public void drawMainTranslucentTail"),
                windows.indexOf("public void drawMainHand"));
        assertTrue(tailWindow.contains("tailInputDisabled(skyWeatherDirectives, input)"),
                "the tail window must consult the directive gate");
        assertTrue(tailWindow.contains("consumeSkippedMain"),
                "a disabled weather input must be consumed, not dropped");
        assertTrue(tailWindow.contains("DISABLED_BY_DIRECTIVE"),
                "a disabled weather input is skipped under the directive reason");
    }

    @Test
    void compilerConsumesAllSixSkyWeatherDirectivesIncludingWeatherParticles()
            throws IOException {
        String compiler = read("facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/"
                + "FacetPackCompiler.java");
        for (String getter : new String[]{"shouldRenderSun()", "shouldRenderMoon()",
                "shouldRenderStars()", "shouldRenderSkyDisc()", "shouldRenderWeather()",
                "shouldRenderWeatherParticles()"}) {
            assertTrue(compiler.contains(getter),
                    "the compiler must consume PackDirectives." + getter);
        }
        String mixin = read("forge122/src/main/java/org/soutalab/facet/forge/mixin/features/"
                + "weather/MixinEntityRendererWeatherParticles.java");
        assertTrue(mixin.contains("shouldSuppressWeatherParticles()"),
                "weatherParticles directive must gate addRainParticles via ShaderPackRuntime");
    }

    @Test
    void skyWindowConsumesDisabledInputsUnderTheDirectiveReason() throws IOException {
        String windows = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/"
                + "PackLane2Windows.java");
        String skyWindow = windows.substring(
                windows.indexOf("public void drawMainSky"),
                windows.indexOf("public void drawMainEntities"));
        assertTrue(skyWindow.contains("skyInputDisabled(skyWeatherDirectives, input)"),
                "the sky window must consult the directive gate");
        assertTrue(skyWindow.contains("consumeSkippedMain"),
                "a disabled sky input must be consumed, not dropped");
        assertTrue(skyWindow.contains("DISABLED_BY_DIRECTIVE"),
                "a disabled sky input is skipped under the directive reason");
    }

    @Test
    void executorBindsThePlanDirectivesIntoTheWindows() throws IOException {
        String executor = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/"
                + "PackFrameExecutor.java");
        assertTrue(executor.contains("pack.executionPlan().skyWeatherDirectives()"),
                "the executor must bind the plan's sky/weather directives");
    }

    // Item 6-kei (q-facet-v040-1113): the pack's sunPathRotation must reach
    // the captured celestial quads' replay transform, not only the
    // sun-direction uniforms, or the vanilla sun quad and the pack's glare
    // split into two suns.

    /** Column-major RotY(-90°) * RotX(celestial * 2π): the captured bracket, view = identity. */
    private static float[] capturedBracket(float celestialAngle) {
        double cel = celestialAngle * Math.PI * 2.0;
        float c = (float) Math.cos(cel);
        float s = (float) Math.sin(cel);
        // RotY(-90) rows: [0,0,-1; 0,1,0; 1,0,0]; times RotX(cel) rows
        // [1,0,0; 0,c,-s; 0,s,c] gives rows [0,-s,-c; 0,c,-s; 1,0,0].
        return new float[]{
                0, 0, 1, 0,
                -s, c, 0, 0,
                -c, -s, 0, 0,
                0, 0, 0, 1};
    }

    private static float[] directionOf(float[] m, float x, float y, float z) {
        return new float[]{
                m[0] * x + m[4] * y + m[8] * z,
                m[1] * x + m[5] * y + m[9] * z,
                m[2] * x + m[6] * y + m[10] * z};
    }

    /** The feeder's sunDirectionWorld: RotY(-90°) * RotZ(spr) * RotX(cel * 2π) * (0,1,0). */
    private static float[] expectedSunDirection(float celestialAngle, float sprDegrees) {
        double cel = celestialAngle * Math.PI * 2.0;
        double spr = Math.toRadians(sprDegrees);
        // RotX(cel)*(0,1,0) = (0,c,s); RotZ(spr) -> (-v*c, u*c, s);
        // RotY(-90): (x,y,z) -> (-z, y, x).
        return new float[]{
                (float) -Math.sin(cel),
                (float) (Math.cos(spr) * Math.cos(cel)),
                (float) (-Math.sin(spr) * Math.cos(cel))};
    }

    @Test
    void celestialQuadCentreLandsOnThePackSunDirection() {
        for (float celestial : new float[]{0.0f, 0.1f, 0.25f, 0.5f, 0.75f, 0.93f}) {
            for (float spr : new float[]{-40.0f, 25.0f, 90.0f}) {
                float[] captured = capturedBracket(celestial);
                float[] composed = PackLane2Windows.celestialSunPathModelView(
                        captured, celestial, spr, new float[16], new float[16]);
                float[] sun = directionOf(composed, 0, 1, 0);
                float[] expected = expectedSunDirection(celestial, spr);
                for (int i = 0; i < 3; i++) {
                    assertEquals(expected[i], sun[i], 1e-5f,
                            "sun centre direction at celestial=" + celestial
                                    + " sunPathRotation=" + spr);
                }
                // The moon quad sits opposite the sun in the same bracket.
                float[] moon = directionOf(composed, 0, -1, 0);
                for (int i = 0; i < 3; i++) {
                    assertEquals(-expected[i], moon[i], 1e-5f,
                            "moon centre direction at celestial=" + celestial
                                    + " sunPathRotation=" + spr);
                }
            }
        }
    }

    @Test
    void zeroSunPathRotationLeavesTheCapturedTransformUntouched() {
        float[] captured = capturedBracket(0.1f);
        assertSame(captured, PackLane2Windows.celestialSunPathModelView(
                captured, 0.1f, 0.0f, new float[16], new float[16]),
                "an undeclared sunPathRotation must not touch the captured matrix");
        assertEquals(0.0f, PackSkyWeatherDirectives.DEFAULTS.sunPathRotationDegrees(),
                "the undeclared directives carry no sun path rotation");
    }

    @Test
    void onlyBracketInputsTakeTheSunPathRotation() {
        assertTrue(PackLane2Windows.celestialBracketInput(
                sky(Lane2CaptureLedger.SkySubStage.SUN)));
        assertTrue(PackLane2Windows.celestialBracketInput(
                sky(Lane2CaptureLedger.SkySubStage.MOON)));
        assertTrue(PackLane2Windows.celestialBracketInput(
                sky(Lane2CaptureLedger.SkySubStage.STARS)));
        assertFalse(PackLane2Windows.celestialBracketInput(
                sky(Lane2CaptureLedger.SkySubStage.NONE)));
        assertFalse(PackLane2Windows.celestialBracketInput(
                sky(Lane2CaptureLedger.SkySubStage.SUNSET)));
        assertFalse(PackLane2Windows.celestialBracketInput(
                sky(Lane2CaptureLedger.SkySubStage.VOID)));
        assertFalse(PackLane2Windows.celestialBracketInput(
                tail(Lane2CaptureLedger.InputKind.CLOUD)));
    }

    @Test
    void compilerAndExecutorCarrySunPathRotationToTheWindows() throws IOException {
        String compiler = read("facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/"
                + "FacetPackCompiler.java");
        assertTrue(compiler.contains("directives.getSunPathRotation()"),
                "the compiler must carry sunPathRotation into the plan directives");
        String executor = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/"
                + "PackFrameExecutor.java");
        assertTrue(executor.contains("pack.frameState().celestialAngle"),
                "the executor must bind the frame's celestial angle");
        String windows = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/"
                + "PackLane2Windows.java");
        assertTrue(windows.contains("celestialBracketInput(input)"),
                "the patch must gate the rotation on the celestial bracket inputs");
        assertTrue(windows.contains("skyWeatherDirectives.sunPathRotationDegrees()"),
                "the patch must read the pack's sunPathRotation");
    }
}
