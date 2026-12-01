package org.soutalab.facet.shader.transform;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.model.ShaderType;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.model.Tri;
import org.soutalab.facet.shader.shaderpack.texture.TextureStage;
import org.soutalab.facet.shader.transform.parameter.ComputeParameters;
import org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters;
import org.soutalab.facet.shader.transform.parameter.Parameters;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The transform cache contract (BH13-3): the static cache in
 * {@link TransformPatcher} exists so a pack recompile reuses transformed
 * sources instead of re-running the GLSL transform for every program. A hit
 * returns the stored map instance itself, so identity pins the behaviour: a
 * second identical transform must come back as the SAME map, distinct
 * parameter sets must keep distinct entries (the separation the L-I / L-N
 * fixes rely on), and the stored key must not move when the caller later
 * mutates the parameter set it was built from - the key holds a
 * {@link Parameters#snapshot()} for exactly that reason.
 */
class TransformCacheContractTest {

    private static final String VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String FSH = """
            #version 120
            uniform sampler2D texture;
            varying vec2 texcoord;
            void main() {
                gl_FragColor = texture2D(texture, texcoord);
            }
            """;

    private static final String TERRAIN_VSH = """
            #version 120
            attribute vec2 mc_Entity;
            varying vec2 texcoord;
            varying vec4 color;
            void main() {
                texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
                color = gl_Color;
                float id = mc_Entity.x;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_FSH = """
            #version 120
            uniform sampler2D texture;
            varying vec2 texcoord;
            varying vec4 color;
            void main() {
                gl_FragData[0] = texture2D(texture, texcoord) * color;
            }
            """;

    private static final String CSH = """
            #version 120
            layout(local_size_x = 1, local_size_y = 1) in;
            uniform sampler2D colortex0;
            layout(rgba8) uniform image2D colorimg1;
            void main() {
                imageStore(colorimg1, ivec2(0, 0), texture2D(colortex0, vec2(0.5)));
            }
            """;

    @BeforeEach
    void clearCache() {
        TransformPatcher.clearCache();
    }

    @Test
    void attributesTransformHitsOnTheSecondIdenticalCall() {
        Map<PatchShaderType, String> first =
                TransformPatcher.patchAttributes(VSH, null, FSH, InputAvailability.ALL);
        assertNotNull(first);
        Map<PatchShaderType, String> second =
                TransformPatcher.patchAttributes(VSH, null, FSH, InputAvailability.ALL);
        assertSame(first, second,
                "an identical second transform must be served from the cache, not re-transformed");
    }

    @Test
    void distinctParameterSetsKeepDistinctEntries() {
        Map<PatchShaderType, String> allFirst =
                TransformPatcher.patchAttributes(VSH, null, FSH, InputAvailability.ALL);
        Map<PatchShaderType, String> noneFirst =
                TransformPatcher.patchAttributes(VSH, null, FSH, InputAvailability.NONE);
        assertNotNull(allFirst);
        assertNotNull(noneFirst);
        assertNotSame(allFirst, noneFirst,
                "different input availability is a different parameter set and must not share an entry");
        Map<PatchShaderType, String> allSecond =
                TransformPatcher.patchAttributes(VSH, null, FSH, InputAvailability.ALL);
        assertSame(allFirst, allSecond,
                "the ALL entry must survive the NONE entry being stored in between");
    }

    @Test
    void terrainStreamVariantsDoNotCollide() {
        Map<PatchShaderType, String> axis = TransformPatcher.patchFacetTerrain(
                TERRAIN_VSH, null, TERRAIN_FSH, null, FacetTerrainParameters.Stream.AXIS);
        Map<PatchShaderType, String> general = TransformPatcher.patchFacetTerrain(
                TERRAIN_VSH, null, TERRAIN_FSH, null, FacetTerrainParameters.Stream.GENERAL);
        assertNotNull(axis);
        assertNotNull(general);
        assertNotEquals(axis.get(PatchShaderType.VERTEX), general.get(PatchShaderType.VERTEX),
                "the two streams transform the vertex stage differently - a shared entry would"
                        + " silently serve the first stream's output for the second");
        assertSame(axis, TransformPatcher.patchFacetTerrain(
                TERRAIN_VSH, null, TERRAIN_FSH, null, FacetTerrainParameters.Stream.AXIS));
        assertSame(general, TransformPatcher.patchFacetTerrain(
                TERRAIN_VSH, null, TERRAIN_FSH, null, FacetTerrainParameters.Stream.GENERAL));
    }

    @Test
    void computeTransformHitsOnTheSecondIdenticalCall() {
        Map<PatchShaderType, String> first = TransformPatcher.transformCompute(CSH,
                new ComputeParameters(Patch.COMPUTE, TextureStage.COMPOSITE_AND_FINAL, null));
        assertNotNull(first);
        Map<PatchShaderType, String> second = TransformPatcher.transformCompute(CSH,
                new ComputeParameters(Patch.COMPUTE, TextureStage.COMPOSITE_AND_FINAL, null));
        assertSame(first, second,
                "an identical second compute transform must be served from the cache");
    }

    @Test
    void storedKeyDoesNotMoveWhenTheCallerMutatesItsTextureMap() {
        var key = new Tri<>("texture", TextureType.TEXTURE_2D, TextureStage.GBUFFERS_AND_SHADOW);
        var map = new Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String>();
        map.put(key, "texture");
        Map<PatchShaderType, String> first = TransformPatcher.patchFacetTerrain(
                TERRAIN_VSH, null, TERRAIN_FSH, map, FacetTerrainParameters.Stream.AXIS);
        assertNotNull(first);
        // The caller keeps filling its own map after the call. If the stored
        // key aliased this map, its hash would move and the entry would be
        // lost in the wrong bucket.
        map.put(new Tri<>("shadowtex0", TextureType.TEXTURE_2D, TextureStage.GBUFFERS_AND_SHADOW),
                "shadowtex0");
        var freshMap = new Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String>();
        freshMap.put(key, "texture");
        Map<PatchShaderType, String> second = TransformPatcher.patchFacetTerrain(
                TERRAIN_VSH, null, TERRAIN_FSH, freshMap, FacetTerrainParameters.Stream.AXIS);
        assertSame(first, second,
                "the stored key must be a snapshot: mutating the caller's map afterwards"
                        + " must not lose the entry");
    }

    @Test
    void snapshotFreezesEveryFieldEqualityReads() {
        var key = new Tri<>("texture", TextureType.TEXTURE_2D, TextureStage.GBUFFERS_AND_SHADOW);
        var map = new Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String>();
        map.put(key, "texture");
        FacetTerrainParameters original =
                new FacetTerrainParameters(Patch.FACET_TERRAIN, map, FacetTerrainParameters.Stream.GENERAL);
        Parameters snapshot = original.snapshot();

        // Mutate everything the caller still owns: the scratch type field and
        // the texture map's content.
        original.type = ShaderType.FRAGMENT;
        map.put(new Tri<>("shadowtex0", TextureType.TEXTURE_2D, TextureStage.GBUFFERS_AND_SHADOW),
                "shadowtex0");

        var freshMap = new Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String>();
        freshMap.put(key, "texture");
        Parameters fresh = new FacetTerrainParameters(
                Patch.FACET_TERRAIN, freshMap, FacetTerrainParameters.Stream.GENERAL).snapshot();
        assertEquals(fresh, snapshot,
                "the snapshot must still equal a snapshot of an identically built parameter set");
        assertEquals(fresh.hashCode(), snapshot.hashCode());
        assertNull(snapshot.type, "the snapshot keeps the type as it was at key construction");
        assertEquals(1, snapshot.getTextureMap().size(),
                "the snapshot's texture map is a copy, not the caller's live map");
        assertNotEquals(original, snapshot,
                "sanity: the mutation really did move the original away from the snapshot");
    }
}
