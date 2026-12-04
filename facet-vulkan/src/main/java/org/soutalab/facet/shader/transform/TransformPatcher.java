/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 * Adapted natively for Facet Vulkan 1.3 (GLSM-free, Celeritas-free, DH-free).
 */
package org.soutalab.facet.shader.transform;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.model.Tri;
import org.soutalab.facet.shader.shaderpack.texture.TextureStage;
import org.soutalab.facet.shader.transform.parameter.AttributeParameters;
import org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters;
import org.soutalab.facet.shader.transform.parameter.ComputeParameters;
import org.soutalab.facet.shader.transform.parameter.Parameters;
import org.soutalab.facet.shader.transform.parameter.TextureStageParameters;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class TransformPatcher {

    private static final int MAX_CACHE_ENTRIES = 400;
    private static final Map<CacheKey, Map<PatchShaderType, String>> cache =
            new LinkedHashMap<>(MAX_CACHE_ENTRIES + 1, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<CacheKey, Map<PatchShaderType, String>> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            };

    private static final class CacheKey {
        // A snapshot, never the caller's instance (BH13-3): the transformer
        // rewrites Parameters.type per stage while it works on the caller's
        // object and the texture map stays caller-owned, so a key holding the
        // live instance would hash and compare through state that can move
        // after the key is stored. The snapshot freezes every field equality
        // reads, with the parameter set's own class and fields - key
        // separation is exactly the parameter sets' own equality.
        final Parameters parameters;
        // The capabilities of the compile that produced the entry (BH20-C1: the
        // transform output depends on them - version negotiation and keyword
        // hoisting read the active caps - so an entry computed under one set of
        // caps must never serve a compile running under another).
        final PackCompilerCapabilities capabilities;
        final String vertex;
        final String geometry;
        final String tessControl;
        final String tessEval;
        final String fragment;
        final String compute;

        CacheKey(Parameters parameters, String vertex, String geometry, String tessControl, String tessEval, String fragment) {
            this.parameters = parameters.snapshot();
            this.capabilities = PackCompilerCapabilities.active();
            this.vertex = vertex;
            this.geometry = geometry;
            this.tessControl = tessControl;
            this.tessEval = tessEval;
            this.fragment = fragment;
            this.compute = null;
        }

        CacheKey(Parameters parameters, String compute) {
            this.parameters = parameters.snapshot();
            this.capabilities = PackCompilerCapabilities.active();
            this.vertex = null;
            this.geometry = null;
            this.tessControl = null;
            this.tessEval = null;
            this.fragment = null;
            this.compute = compute;
        }

        @Override
        public int hashCode() {
            return Objects.hash(parameters, capabilities, vertex, geometry, tessControl, tessEval, fragment, compute);
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof CacheKey other)) return false;
            return Objects.equals(parameters, other.parameters)
                    && Objects.equals(capabilities, other.capabilities)
                    && Objects.equals(vertex, other.vertex)
                    && Objects.equals(geometry, other.geometry)
                    && Objects.equals(tessControl, other.tessControl)
                    && Objects.equals(tessEval, other.tessEval)
                    && Objects.equals(fragment, other.fragment)
                    && Objects.equals(compute, other.compute);
        }
    }

    private static Map<PatchShaderType, String> transform(
            String vertex, String geometry, String tessControl, String tessEval, String fragment, Parameters parameters) {
        if (vertex == null && geometry == null && tessControl == null && tessEval == null && fragment == null) {
            return null;
        }

        CacheKey key = new CacheKey(parameters, vertex, geometry, tessControl, tessEval, fragment);
        synchronized (cache) {
            Map<PatchShaderType, String> cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
        }

        Map<PatchShaderType, String> transformed = ShaderTransformer.transform(
                vertex, geometry, tessControl, tessEval, fragment, parameters);
        return cacheResult(key, transformed);
    }

    static Map<PatchShaderType, String> transformCompute(String compute, Parameters parameters) {
        if (compute == null) {
            return null;
        }
        CacheKey key = new CacheKey(parameters, compute);
        synchronized (cache) {
            Map<PatchShaderType, String> cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
        }
        Map<PatchShaderType, String> transformed = ShaderTransformer.transformCompute(compute, parameters);
        return cacheResult(key, transformed);
    }

    private static Map<PatchShaderType, String> cacheResult(CacheKey key, Map<PatchShaderType, String> transformed) {
        if (transformed == null) {
            return null;
        }
        EnumMap<PatchShaderType, String> copy = new EnumMap<>(PatchShaderType.class);
        copy.putAll(transformed);
        Map<PatchShaderType, String> immutable = Collections.unmodifiableMap(copy);
        synchronized (cache) {
            Map<PatchShaderType, String> existing = cache.get(key);
            if (existing != null) {
                return existing;
            }
            cache.put(key, immutable);
            return immutable;
        }
    }

    public static Map<PatchShaderType, String> patchAttributes(
            String vertex, String geometry, String tessControl, String tessEval, String fragment, InputAvailability inputs) {
        return transform(vertex, geometry, tessControl, tessEval, fragment,
                new AttributeParameters(Patch.ATTRIBUTES, geometry != null,
                        tessControl != null || tessEval != null, inputs, ShaderInstancing.NONE));
    }

    public static Map<PatchShaderType, String> patchAttributes(
            String vertex, String geometry, String fragment, InputAvailability inputs) {
        return patchAttributes(vertex, geometry, null, null, fragment, inputs);
    }

    /**
     * The attributes patch with the pack's texture map (hunt H3-05 evidence 1):
     * catalog programs (entities / hand / shadow / sky / weather / dh) patch
     * through here, and without the map their stage's custom-texture sampler
     * renames never fire.
     */
    public static Map<PatchShaderType, String> patchAttributes(
            String vertex, String geometry, String fragment, InputAvailability inputs,
            Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return patchAttributes(vertex, geometry, fragment, inputs, textureMap, true);
    }

    /**
     * The texture-map form with the clip-plane emulation switch
     * ({@link AttributeParameters#clipPlaneEmulation}). The pack compiler
     * passes its device's {@code shaderClipDistance} support: on a device
     * that serves clip distances the injection stays - its unconditional
     * zero writes are the R-358 seat (Vulkan section 27.1 leaves unwritten
     * distances undefined, and Intel ANV clips on them) - while on a device
     * without the feature the injected block's static use is the one thing
     * that declares eight clip distances and makes the program
     * undeployable there, and nothing is lost by leaving it out: the pack
     * route never feeds the clip-plane uniforms, so the writes could only
     * ever have been the zero defaults (FIX-ANDROID-LAYER8-2026-12-03).
     */
    public static Map<PatchShaderType, String> patchAttributes(
            String vertex, String geometry, String fragment, InputAvailability inputs,
            Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap,
            boolean clipPlaneEmulation) {
        return transform(vertex, geometry, null, null, fragment,
                new AttributeParameters(Patch.ATTRIBUTES, geometry != null,
                        false, inputs, ShaderInstancing.NONE, false, textureMap,
                        clipPlaneEmulation));
    }

    /**
     * The attributes patch with an explicit instancing contract (the weather feed contract's
     * {@code ShaderInstancing.WEATHER} variant). The pack compiler's registered default
     * {@code gbuffers_weather} stays on {@link #patchAttributes} (instancing NONE - the
     * vanilla rain/snow path through Lane 2); this entry exists so the instanced variant is
     * reachable and testable for the producer that binds the 80-byte instance record.
     */
    public static Map<PatchShaderType, String> patchAttributesInstanced(
            String vertex, String geometry, String fragment, InputAvailability inputs,
            ShaderInstancing instancing) {
        return transform(vertex, geometry, null, null, fragment,
                new AttributeParameters(Patch.ATTRIBUTES, geometry != null, false, inputs, instancing));
    }

    public static Map<PatchShaderType, String> patchFacetTerrain(
            String vertex, String geometry, String fragment) {
        return transform(vertex, geometry, null, null, fragment,
                new FacetTerrainParameters(Patch.FACET_TERRAIN));
    }

    public static Map<PatchShaderType, String> patchFacetTerrain(
            String vertex, String geometry, String fragment,
            Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return transform(vertex, geometry, null, null, fragment,
                new FacetTerrainParameters(Patch.FACET_TERRAIN, textureMap));
    }

    /**
     * As {@link #patchFacetTerrain(String, String, String, Object2ObjectMap)}, for one
     * quad stream (Method A, diagnosis T0-2): the vertex stage is transformed against the
     * stream's fetch variant; the fragment and geometry stages do not depend on the
     * stream and come out identical for both.
     */
    public static Map<PatchShaderType, String> patchFacetTerrain(
            String vertex, String geometry, String fragment,
            Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap,
            FacetTerrainParameters.Stream stream) {
        return patchFacetTerrain(vertex, geometry, fragment, textureMap, stream, false);
    }

    /**
     * As {@link #patchFacetTerrain(String, String, String, Object2ObjectMap,
     * FacetTerrainParameters.Stream)}, with the pack directives' separate-AO form: the
     * fetch header then carries the AO factor in {@code facet_Color}'s alpha instead of
     * baking it into the rgb product.
     */
    public static Map<PatchShaderType, String> patchFacetTerrain(
            String vertex, String geometry, String fragment,
            Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap,
            FacetTerrainParameters.Stream stream,
            boolean separateAo) {
        return patchFacetTerrain(vertex, geometry, fragment, textureMap, stream, separateAo, false);
    }

    /**
     * As {@link #patchFacetTerrain(String, String, String, Object2ObjectMap,
     * FacetTerrainParameters.Stream, boolean)}, carrying whether this compilation targets a
     * shadow pass so {@link FacetTerrainFetch} can prune dead light/AO fetches (S-3).
     */
    public static Map<PatchShaderType, String> patchFacetTerrain(
            String vertex, String geometry, String fragment,
            Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap,
            FacetTerrainParameters.Stream stream,
            boolean separateAo,
            boolean shadowPass) {
        return transform(vertex, geometry, null, null, fragment,
                new FacetTerrainParameters(Patch.FACET_TERRAIN, textureMap, stream, separateAo, shadowPass));
    }

    public static Map<PatchShaderType, String> patchComposite(String vertex, String geometry, String fragment) {
        return patchComposite(vertex, geometry, null, null, fragment, TextureStage.COMPOSITE_AND_FINAL, null);
    }

    public static Map<PatchShaderType, String> patchComposite(
            String vertex, String geometry, String fragment,
            TextureStage stage, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return patchComposite(vertex, geometry, null, null, fragment, stage, textureMap);
    }

    public static Map<PatchShaderType, String> patchComposite(
            String vertex, String geometry, String tessControl, String tessEval, String fragment,
            TextureStage stage, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return transform(vertex, geometry, tessControl, tessEval, fragment,
                new TextureStageParameters(Patch.COMPOSITE, stage, textureMap));
    }

    public static String patchCompute(
            String name, String compute, TextureStage stage,
            Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        Map<PatchShaderType, String> result = transformCompute(
                compute, new ComputeParameters(Patch.COMPUTE, stage, textureMap));
        return result != null ? result.get(PatchShaderType.COMPUTE) : null;
    }

    public static void clearCache() {
        synchronized (cache) {
            cache.clear();
        }
        ShaderTransformer.clearSessionState();
        ShaderLogger.LOGGER.debug("[ShaderTransformCache] cleared");
    }
}
