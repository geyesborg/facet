package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan.RenderTargetSpec;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6819: the attachment sampler's nearest decision reads the plan's
 * nullable target lookup and preserves the exact missing/present, explicit
 * nearest, shadow-map and hardware-filtering semantics.
 */
class PackAttachmentSamplerNearestContractTest {

    private static RenderTargetSpec spec(RenderTargetSpec.Kind kind,
                                         boolean nearestFilter,
                                         boolean hardwareFiltering) {
        return new RenderTargetSpec("target", kind, 37, 1.0f, false,
                new float[4], true, false, 1.0f, 0, 0, false,
                nearestFilter, hardwareFiltering);
    }

    @Test
    void missingTargetIsNeverNearest() {
        assertFalse(PackFrameExecutor.samplerNearestFilter(null, false));
        assertFalse(PackFrameExecutor.samplerNearestFilter(null, true));
    }

    @Test
    void explicitNearestWinsForAnyPresentTarget() {
        for (RenderTargetSpec.Kind kind : RenderTargetSpec.Kind.values()) {
            for (boolean hardwareFiltering : new boolean[]{false, true}) {
                RenderTargetSpec spec = spec(kind, true, hardwareFiltering);
                assertTrue(PackFrameExecutor.samplerNearestFilter(spec, false),
                        kind + " hw=" + hardwareFiltering + " nearest=false shadowSampler");
                assertTrue(PackFrameExecutor.samplerNearestFilter(spec, true),
                        kind + " hw=" + hardwareFiltering + " nearest=true shadowSampler");
            }
        }
    }

    @Test
    void shadowMapTakesNearestOnlyWhenShadowSampledAndNotHardwareFiltered() {
        RenderTargetSpec retained = spec(RenderTargetSpec.Kind.SHADOW_MAP, false, false);
        assertTrue(PackFrameExecutor.samplerNearestFilter(retained, true),
                "shadow map without hardware filtering takes nearest under a shadow sampler");
        assertFalse(PackFrameExecutor.samplerNearestFilter(retained, false),
                "a non-shadow sampler ignores the shadow-map nearest fallback");

        RenderTargetSpec hardware = spec(RenderTargetSpec.Kind.SHADOW_MAP, false, true);
        assertFalse(PackFrameExecutor.samplerNearestFilter(hardware, true),
                "hardware filtering comparison stays linear under a shadow sampler");
        assertFalse(PackFrameExecutor.samplerNearestFilter(hardware, false));
    }

    @Test
    void nonShadowMapTakesNearestOnlyWhenDeclared() {
        for (RenderTargetSpec.Kind kind : RenderTargetSpec.Kind.values()) {
            if (kind == RenderTargetSpec.Kind.SHADOW_MAP) {
                continue;
            }
            RenderTargetSpec spec = spec(kind, false, false);
            assertFalse(PackFrameExecutor.samplerNearestFilter(spec, true),
                    kind + " has no shadow-map nearest fallback");
        }
    }
}
