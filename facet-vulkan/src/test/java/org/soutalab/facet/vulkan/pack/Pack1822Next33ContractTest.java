package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next33 bundle: the remaining conditional census
 * seats on main {@code b0313f0fa} (after PR #1999-#2003 landed), each
 * premise-checked for retention before conversion.
 *
 * <p>Converted (retention premise: the value is consumed synchronously
 * and retained nowhere):
 * <ul>
 *   <li>{@code PackFrameEnvironment.ShadowBlockEntity} is a mutable
 *       carrier re-armed through {@code set} (the
 *       {@code LightGridBuilder.PointLight} shape, value equality kept).
 *       The executor's shadow gather fills the reused
 *       {@code shadowGatherScratch} slots in place and trims the tail, so
 *       a telemetry gather no longer allocates one record per gathered
 *       block entity. The gather's only consumer,
 *       {@code PackLane2Windows.drawShadow}, reads the list's size
 *       synchronously on the same call; the no-op
 *       {@code Lane2Windows.NONE} ignores the list. The public
 *       constructor still allocates standalone instances for tests and
 *       oracles.</li>
 * </ul>
 *
 * <p>Deliberately NOT converted (retention premise fails), pinned below:
 * <ul>
 *   <li>The two {@code origColors.toArray(new RenderTargetView[0])}
 *       copies in {@code optimizeFullscreenColorTargets} /
 *       {@code optimizeSwapchainColorTargets}: the array becomes the
 *       backing store of the returned targets' immutable colour list
 *       ({@code ActiveRenderTargets.immutableColorList} keeps it as-is),
 *       so it is retained by the returned value and cannot be a reused
 *       scratch.</li>
 *   <li>{@code Lane1TerrainFrontend.prepareFrame}'s per-frame
 *       {@code new CameraPose(...)} and {@code FrustumPlanes.of(...)}:
 *       both are stored by {@code TerrainWorld.setMainView} and read on
 *       later frames ({@code mainPose()}), so they are retained.</li>
 * </ul>
 *
 * <p>The carrier behaviour is exercised directly (device-free pure
 * code). The executor/frontend seats are device-bound, so for them the
 * contract is the allocation shape itself and the pins are structural,
 * in the style of {@code Pack1822Next32ContractTest}: the shape itself
 * is the contract for these device-bound seats, as the repository's
 * AGENTS.md permits when stated so.
 */
class Pack1822Next33ContractTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";
    private static final String EXECUTOR = ROOT + "pack/PackFrameExecutor.java";
    private static final String FRONTEND = ROOT + "terrain/lane1/Lane1TerrainFrontend.java";
    private static final String WORLD = ROOT + "terrain/lane1/TerrainWorld.java";

    private static String read(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(path);
        }
        return Files.readString(p);
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "method not found: " + signature);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(brace, i + 1);
                }
            }
        }
        throw new AssertionError("unbalanced method body: " + signature);
    }

    @Test
    @DisplayName("ShadowBlockEntity carrier: set re-arms in place, accessors follow")
    void carrierRearmsInPlace() {
        PackFrameEnvironment.ShadowBlockEntity e =
                new PackFrameEnvironment.ShadowBlockEntity(1, 64, -3, 17);
        assertEquals(1, e.blockX());
        assertEquals(64, e.blockY());
        assertEquals(-3, e.blockZ());
        assertEquals(17, e.blockEntityTypeId());
        e.set(9, 70, 12, 4);
        assertEquals(9, e.blockX());
        assertEquals(70, e.blockY());
        assertEquals(12, e.blockZ());
        assertEquals(4, e.blockEntityTypeId());
    }

    @Test
    @DisplayName("ShadowBlockEntity carrier: value equality and hashCode are kept")
    void carrierKeepsValueEquality() {
        PackFrameEnvironment.ShadowBlockEntity a =
                new PackFrameEnvironment.ShadowBlockEntity(2, 65, 8, 3);
        PackFrameEnvironment.ShadowBlockEntity b =
                new PackFrameEnvironment.ShadowBlockEntity(2, 65, 8, 3);
        assertNotSame(a, b);
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        b.set(2, 65, 8, 4);
        assertFalse(a.equals(b));
        assertTrue(a.toString().contains("blockEntityTypeId=3"));
    }

    @Test
    @DisplayName("drawShadowWindow re-arms scratch slots instead of allocating per entity")
    void gatherReusesScratchSlots() throws IOException {
        String body = methodBody(read(EXECUTOR), "private void drawShadowWindow(");
        assertTrue(body.contains("entities.get(shadowGatherFill).set(x, y, z, typeId)"),
                "gather must re-arm an existing scratch slot when one is available");
        assertTrue(body.contains("while (entities.size() > shadowGatherFill)"),
                "gather must trim slots past this gather's count before handing the list over");
        assertFalse(body.contains("entities.clear()"),
                "the scratch list itself is reused across gathers, not cleared and refilled");
    }

    @Test
    @DisplayName("retained seats stay: toArray copies and the per-frame CameraPose")
    void retainedSeatsArePinned() throws IOException {
        String executor = read(EXECUTOR);
        assertEquals(2, executor.split("origColors\\.toArray\\(new ActiveRenderTargets\\.RenderTargetView\\[0\\]\\)", -1).length - 1,
                "both optimize*ColorTargets toArray copies are retained (backing store of the returned list)");
        String frontend = read(FRONTEND);
        assertTrue(frontend.contains("new CameraPose(camX, camY, camZ, 0.0f, 0.0f)"),
                "the CameraPose allocation stays: TerrainWorld retains the pose");
        String world = read(WORLD);
        assertTrue(methodBody(world, "public synchronized void setMainView(").contains("this.mainPose = pose"),
                "premise for the retained CameraPose: setMainView stores the pose");
    }
}
