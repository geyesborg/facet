package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

/**
 * {@code SamplingSettings} kept its clear colour as a live alias at both
 * ends: {@code setClearColor} stored the directive seat's own
 * {@link Vector4f}, and {@code getClearColor} handed the field itself back
 * out. {@code Vector4f} is mutable, so a write through either reference
 * rewrote the colour the buffer declared for every later compile reading
 * these settings - while the copy constructor already deep-copied the
 * vector precisely so directive acceptance on one instance could not leak
 * into another. Both ends now copy; the declared components are unchanged.
 */
class PackShadowClearColorCopyContractTest {

    private static void assertColour(float x, float y, float z, float w, Vector4f actual) {
        assertEquals(x, actual.x, 0.0f);
        assertEquals(y, actual.y, 0.0f);
        assertEquals(z, actual.z, 0.0f);
        assertEquals(w, actual.w, 0.0f);
    }

    @Test
    void mutatingTheReturnedColourDoesNotRewriteTheDeclaredOne() {
        PackShadowDirectives.SamplingSettings settings = new PackShadowDirectives.SamplingSettings();
        settings.setClearColor(new Vector4f(0.25f, 0.5f, 0.75f, 1.0f));

        Vector4f read = settings.getClearColor();
        assertColour(0.25f, 0.5f, 0.75f, 1.0f, read);
        read.set(0.0f, 0.0f, 0.0f, 0.0f);

        assertColour(0.25f, 0.5f, 0.75f, 1.0f, settings.getClearColor());
    }

    @Test
    void mutatingTheHandedInColourAfterSettingDoesNotRewriteTheDeclaredOne() {
        PackShadowDirectives.SamplingSettings settings = new PackShadowDirectives.SamplingSettings();
        Vector4f declared = new Vector4f(1.0f, 0.0f, 0.0f, 1.0f);
        settings.setClearColor(declared);

        declared.set(0.0f, 1.0f, 0.0f, 1.0f);

        assertColour(1.0f, 0.0f, 0.0f, 1.0f, settings.getClearColor());
    }

    @Test
    void successiveReadsAreDistinctCopiesOfTheSameColour() {
        PackShadowDirectives.DepthSamplingSettings settings =
                new PackShadowDirectives.DepthSamplingSettings();

        // The pre-directive default is white, and each read is its own copy.
        Vector4f first = settings.getClearColor();
        Vector4f second = settings.getClearColor();
        assertNotSame(first, second);
        assertColour(1.0f, 1.0f, 1.0f, 1.0f, first);
        assertColour(1.0f, 1.0f, 1.0f, 1.0f, second);

        // A later declaration still replaces the colour whole.
        settings.setClearColor(new Vector4f(0.0f, 0.0f, 0.0f, 1.0f));
        assertColour(0.0f, 0.0f, 0.0f, 1.0f, settings.getClearColor());
        assertColour(1.0f, 1.0f, 1.0f, 1.0f, first);
    }
}
