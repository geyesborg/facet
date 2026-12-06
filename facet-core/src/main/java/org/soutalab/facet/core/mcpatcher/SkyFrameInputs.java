package org.soutalab.facet.core.mcpatcher;

/**
 * Per-frame immutable snapshot of world and camera state passed into
 * {@link SkyEvaluator} (issue #429 §7 / D5).
 *
 * <p>Keeping all inputs explicit avoids reading mutable global render state
 * during sky evaluation. Note the intentional quantization split:
 * {@code dayTicks} is an integer tick (for OptiFine G5 fade and night gate),
 * {@code worldTime} is continuous ({@code worldTime + partialTicks}, for
 * MCPatcher cosine fade and G5 day/speed calculations), and
 * {@code celestialAngle} includes partial ticks (for smooth rotation).</p>
 *
 * @param dimension       current world dimension ID
 * @param dayTicks        integer time-of-day ticks in {@code [0, 23999]} (no partial ticks)
 * @param worldTime       continuous world time ({@code world.getWorldTime() + partialTicks})
 * @param celestialAngle  celestial angle in {@code [0, 1)} (with partial ticks)
 * @param rainStrength    interpolated rain strength in {@code [0, 1]}
 * @param thunderStrength interpolated thunder strength in {@code [0, 1]}
 * @param cameraBiome     normalized biome name at render view entity, or {@code null} if unavailable
 * @param cameraY         block Y coordinate of render view entity, or {@code null} when no view entity exists
 */
public record SkyFrameInputs(
        int dimension,
        int dayTicks,
        double worldTime,
        float celestialAngle,
        float rainStrength,
        float thunderStrength,
        String cameraBiome,
        Integer cameraY) {

    public SkyFrameInputs {
        cameraBiome = SkyLayer.normalizeBiomeName(cameraBiome);
    }
}
