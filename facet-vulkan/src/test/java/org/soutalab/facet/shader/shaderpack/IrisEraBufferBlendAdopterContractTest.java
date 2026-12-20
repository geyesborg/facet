package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.BufferBlendInformation;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

class IrisEraBufferBlendAdopterContractTest {
    private static final List<StringPair> LEGACY = List.of(new StringPair("MC_VERSION", "11202"));
    private static final String NEWER_BUFFER = """
        #if MC_VERSION >= 11800
        blend.composite.colortex4 = off
        #endif
        """;

    @TempDir
    Path pack;

    @Test
    void versionAlreadyAtThresholdSkipsCompatibilityEvaluation() {
        IrisEraBufferBlendAdopter adopter = IrisEraBufferBlendAdopter.create(() -> fail("Unexpected capability lookup"));
        assertTrue(adopter.adopt(NEWER_BUFFER, null, List.of(new StringPair("MC_VERSION", "11800")), Map.of()).isEmpty());
    }

    @Test
    void noVersionReferenceSkipsCompatibilityEvaluation() {
        IrisEraBufferBlendAdopter adopter = IrisEraBufferBlendAdopter.create(() -> fail("Unexpected capability lookup"));
        assertTrue(adopter.adopt("blend.composite.colortex4 = off", null, LEGACY, Map.of()).isEmpty());
    }

    @Test
    void programWideSettingsAloneDoNotTriggerCapabilityLookup() {
        IrisEraBufferBlendAdopter adopter = IrisEraBufferBlendAdopter.create(() -> fail("Unexpected capability lookup"));
        assertTrue(adopter.adopt("""
            #if MC_VERSION < 11800
            blend.composite.colortex4 = off
            #else
            blend.composite = off
            #endif
            """, options(), LEGACY, Map.of()).isEmpty());
    }

    @Test
    void unsupportedRendererSkipsParsingEvenWhenAnAttachmentKeyExists() {
        AtomicInteger queries = new AtomicInteger();
        IrisEraBufferBlendAdopter adopter = IrisEraBufferBlendAdopter.create(() -> {
            queries.incrementAndGet();
            return false;
        });

        assertTrue(adopter.adopt(NEWER_BUFFER.replace("colortex4", "unknownTarget"), options(), LEGACY, Map.of()).isEmpty());
        assertEquals(1, queries.get());
    }

    @Test
    void keepsFileOrderAndRegularConfigurationWinsByProgramAndResolvedIndex() {
        List<BufferBlendDirective> result = IrisEraBufferBlendAdopter.create(() -> true).adopt("""
            #if MC_VERSION == 11800
            blend.composite.gaux1 = off
            blend.final.colortex7 = off
            blend.composite = off
            blend.composite.colortex6 = invalid ZERO ONE ZERO
            blend.composite.colortex2 = off
            #endif
            """, options(), LEGACY, Map.of("composite", List.of(new BufferBlendInformation(4, null)),
                                           "other", List.of(new BufferBlendInformation(7, null))));

        assertEquals(List.of("blend.final.colortex7", "blend.composite.colortex2"),
            result.stream().map(BufferBlendDirective::key).toList());
        assertNull(result.get(0).information().getBlendMode());
    }

    @Test
    void invalidTargetDropsWhenRendererSupportsAttachmentBlending() {
        assertTrue(IrisEraBufferBlendAdopter.create(() -> true).adopt(
                NEWER_BUFFER.replace("colortex4", "colortexInvalid"), options(), LEGACY, Map.of()).isEmpty(),
            "an unresolvable blend target drops that directive instead of aborting pack load (#2224)");
    }

    @Test
    void malformedEscapeKeepsCandidatesReadBeforeTheBadLine() {
        List<BufferBlendDirective> result = IrisEraBufferBlendAdopter.create(() -> true).adopt("""
            #if MC_VERSION >= 11800
            blend.composite.colortex4 = off
            #endif
            customTexture.lut = textures\\users\\lut.png
            blend.final.colortex7 = off
            """, options(), LEGACY, Map.of());

        assertEquals(List.of("blend.composite.colortex4"),
            result.stream().map(BufferBlendDirective::key).toList(),
            "a malformed \\u escape degrades to the entries before it instead of aborting pack load (#2536)");
    }

    private ShaderPackOptions options() {
        return new ShaderPackOptions(new IncludeGraph(pack, ImmutableList.of()), Map.of());
    }
}
