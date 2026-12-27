/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable per-frame snapshot of {@link PackFrameEnvironment} for pack worker handoff.
 *
 * <p>Decouples worker recording from the main thread's singleton reusable environment
 * ({@code ShaderFrameStateFeeder.REUSABLE_ENV}) by freezing all 12 environment fields
 * (cameras, frustums, shadow distance, swapchain targets, weather state, lane2 windows, and
 * outside-plan textures) at the frame boundary.
 */
public final class PackFrameEnvironmentSnapshot implements PackFrameEnvironment {

    private final CameraPose mainCamera;
    private final FrustumPlanes mainFrustum;
    private final CameraPose shadowCamera;
    private final FrustumPlanes shadowFrustum;
    private final float shadowDistance;
    private final ActiveRenderTargets swapchainTargets;
    private final boolean swapchainTargetsFlipped;
    private final PackWeatherFeed.WeatherState weather;
    private final Lane2Windows lane2;
    private final ResolvedTexture atlas;
    private final ResolvedTexture lightmap;
    private final ResolvedTexture normals;
    private final ResolvedTexture specular;

    public PackFrameEnvironmentSnapshot(
            CameraPose mainCamera,
            FrustumPlanes mainFrustum,
            CameraPose shadowCamera,
            FrustumPlanes shadowFrustum,
            float shadowDistance,
            ActiveRenderTargets swapchainTargets,
            boolean swapchainTargetsFlipped,
            PackWeatherFeed.WeatherState weather,
            Lane2Windows lane2,
            ResolvedTexture atlas,
            ResolvedTexture lightmap,
            ResolvedTexture normals,
            ResolvedTexture specular) {
        this.mainCamera = mainCamera;
        this.mainFrustum = mainFrustum;
        this.shadowCamera = shadowCamera;
        this.shadowFrustum = shadowFrustum;
        this.shadowDistance = shadowDistance;
        this.swapchainTargets = swapchainTargets;
        this.swapchainTargetsFlipped = swapchainTargetsFlipped;
        this.weather = weather;
        this.lane2 = lane2 != null ? lane2 : Lane2Windows.NONE;
        this.atlas = atlas;
        this.lightmap = lightmap;
        this.normals = normals;
        this.specular = specular;
    }

    /** Captures an immutable snapshot from any live or reusable {@link PackFrameEnvironment}. */
    public static PackFrameEnvironmentSnapshot copyOf(PackFrameEnvironment source) {
        Objects.requireNonNull(source, "source");
        if (source instanceof PackFrameEnvironmentSnapshot already) {
            return already;
        }
        return new PackFrameEnvironmentSnapshot(
                source.mainCamera(),
                source.mainFrustum(),
                source.shadowCamera(),
                source.shadowFrustum(),
                source.shadowDistance(),
                source.swapchainTargets(),
                source.swapchainTargetsFlipped(),
                source.weather(),
                source.lane2(),
                source.textureOrNull("tex"),
                source.textureOrNull("lightmap"),
                source.textureOrNull("normals"),
                source.textureOrNull("specular"));
    }

    @Override
    public CameraPose mainCamera() {
        return mainCamera;
    }

    @Override
    public FrustumPlanes mainFrustum() {
        return mainFrustum;
    }

    @Override
    public CameraPose shadowCamera() {
        return shadowCamera;
    }

    @Override
    public FrustumPlanes shadowFrustum() {
        return shadowFrustum;
    }

    @Override
    public float shadowDistance() {
        return shadowDistance;
    }

    @Override
    public ActiveRenderTargets swapchainTargets() {
        return swapchainTargets;
    }

    @Override
    public boolean swapchainTargetsFlipped() {
        return swapchainTargetsFlipped;
    }

    @Override
    public PackWeatherFeed.WeatherState weather() {
        return weather;
    }

    @Override
    public Lane2Windows lane2() {
        return lane2;
    }

    @Override
    public Optional<ResolvedTexture> texture(String name) {
        return PackFrameEnvironment.resolveOutsidePlan(name, atlas, lightmap, normals, specular);
    }

    @Override
    public ResolvedTexture textureOrNull(String name) {
        return PackFrameEnvironment.resolveOutsidePlanOrNull(name, atlas, lightmap, normals, specular);
    }
}
