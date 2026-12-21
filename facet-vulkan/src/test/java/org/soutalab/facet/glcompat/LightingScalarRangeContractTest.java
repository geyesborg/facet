package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Lighting scalar range contract: GL defines GL_SPOT_EXPONENT and
 * GL_SHININESS in [0, 128], GL_SPOT_CUTOFF in [0, 90] or exactly 180,
 * and the attenuation factors as non-negative; out-of-range values are
 * GL_INVALID_VALUE and leave state unchanged. The GLSM seats stored any
 * float, so NaN/Infinity/out-of-range scalars were uploaded to the FFP
 * lighting uniforms (CompatUniformManager) and poisoned the lighting
 * math instead of being refused at the seat.
 */
final class LightingScalarRangeContractTest {

    @Test
    void spotExponentAndCutoffRangesAreEnforced() {
        var light = GLStateManager.ctx().lightDataStates[0];
        float exponent = light.spotExponent;
        float cutoff = light.spotCutoff;
        float cosCutoff = light.spotCosCutoff;
        try {
            light.setSpotExponent(64.0f);
            assertEquals(64.0f, light.spotExponent, 1e-6f);
            light.setSpotExponent(129.0f);
            light.setSpotExponent(-1.0f);
            light.setSpotExponent(Float.NaN);
            light.setSpotExponent(Float.POSITIVE_INFINITY);
            assertEquals(64.0f, light.spotExponent, 1e-6f, "invalid exponent leaves state");

            light.setSpotCutoff(45.0f);
            assertEquals(45.0f, light.spotCutoff, 1e-6f);
            light.setSpotCutoff(180.0f);
            assertEquals(180.0f, light.spotCutoff, 1e-6f, "180 is the defined no-spot value");
            light.setSpotCutoff(90.0f);
            light.setSpotCutoff(91.0f);
            light.setSpotCutoff(179.0f);
            light.setSpotCutoff(-1.0f);
            light.setSpotCutoff(Float.NaN);
            assertEquals(90.0f, light.spotCutoff, 1e-6f, "invalid cutoff leaves state");
        } finally {
            light.spotExponent = exponent;
            light.spotCutoff = cutoff;
            light.spotCosCutoff = cosCutoff;
        }
    }

    @Test
    void attenuationMustBeFiniteAndNonNegative() {
        var light = GLStateManager.ctx().lightDataStates[0];
        float constant = light.constantAttenuation;
        float linear = light.linearAttenuation;
        float quadratic = light.quadraticAttenuation;
        try {
            light.setConstantAttenuation(2.0f);
            light.setLinearAttenuation(0.5f);
            light.setQuadraticAttenuation(0.25f);
            light.setConstantAttenuation(-1.0f);
            light.setLinearAttenuation(Float.NaN);
            light.setQuadraticAttenuation(Float.POSITIVE_INFINITY);
            assertEquals(2.0f, light.constantAttenuation, 1e-6f);
            assertEquals(0.5f, light.linearAttenuation, 1e-6f);
            assertEquals(0.25f, light.quadraticAttenuation, 1e-6f);
            light.setConstantAttenuation(0.0f);
            assertEquals(0.0f, light.constantAttenuation, 1e-6f, "zero attenuation stays valid");
        } finally {
            light.constantAttenuation = constant;
            light.linearAttenuation = linear;
            light.quadraticAttenuation = quadratic;
        }
    }

    @Test
    void shininessRangeIsEnforced() {
        var material = GLStateManager.ctx().frontMaterial;
        float shininess = material.shininess;
        try {
            material.setShininess(128.0f);
            assertEquals(128.0f, material.shininess, 1e-6f);
            material.setShininess(129.0f);
            material.setShininess(-1.0f);
            material.setShininess(Float.NaN);
            material.setShininess(Float.POSITIVE_INFINITY);
            assertEquals(128.0f, material.shininess, 1e-6f, "invalid shininess leaves state");
            material.setShininess(0.0f);
            assertEquals(0.0f, material.shininess, 1e-6f);
        } finally {
            material.shininess = shininess;
        }
    }
}
