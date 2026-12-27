package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Perf seat 430 (#1822): {@code getRequiredVersion} copied every matched
 * keyword out of the shader with {@code Matcher.group()} and hashed it into
 * a map, per occurrence, on a scan that runs per stage twice per transform
 * (uint/flat-style keywords occur throughout a shader). The match is now
 * identified by its bounds in the source against the supported
 * requirements, highest first. These are the old rulings, unchanged: an
 * image keyword matches by prefix (iimage2D counts as iimage), every other
 * keyword matches the whole token only, unsupported keywords under the
 * active caps do not hoist, and the highest requirement present wins
 * regardless of order.
 */
class ShaderTransformerRequiredVersionScanContractTest {

    @AfterEach
    void restoreDefaultCaps() {
        PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13);
    }

    private static int required(String source, int declared) {
        return ShaderTransformer.getRequiredVersion(source, declared);
    }

    @Test
    void lowKeywordsHoistToTheirFloorOnly() {
        PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13);
        assertEquals(130, required("uint x; uvec2 a; uvec3 b; uvec4 c; flat float y;", 120));
        assertEquals(330, required("uint x; flat float y;", 330));
        assertEquals(120, required("int x; vec4 y;", 120));
    }

    @Test
    void imageKeywordsMatchByPrefixAndExactForms() {
        PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13);
        assertEquals(420, required("layout(rgba8) uniform iimage2D img;", 330));
        assertEquals(420, required("layout(rgba8) uniform uimage3D img;", 330));
        assertEquals(420, required("uniform iimage img;", 330));
        assertEquals(420, required("vec4 c = imageLoad(img, p);", 330));
        assertEquals(420, required("imageStore(img, p, c);", 330));
    }

    @Test
    void highestRequirementWinsRegardlessOfOrder() {
        PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13);
        assertEquals(430, required("uniform iimage2D a; layout(std430) buffer B { float v[]; };", 330));
        assertEquals(430, required("layout(std430) buffer B { float v[]; }; uniform iimage2D a;", 330));
        assertEquals(420, required("uint a; uint b; flat float c; uniform uimage2D d;", 120));
        // A long run of already-satisfied keywords must not hide a later raise.
        assertEquals(430, required("uint a; ".repeat(200) + "layout(std430) buffer B { float v[]; };", 330));
    }

    @Test
    void lookalikeTokensDoNotHoist() {
        PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13);
        assertEquals(120, required("uintx a; xuint b; flatness c; my_flat d;", 120));
        assertEquals(330, required("layout(std4300) buffer B { float v[]; };", 330));
        assertEquals(330, required("int my_std430;", 330));
    }

    @Test
    void declaredAtOrAboveTheCeilingIsUnchanged() {
        PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13);
        assertEquals(430, required("layout(std430) buffer B { float v[]; };", 430));
        assertEquals(450, required("layout(std430) buffer B { float v[]; }; uint x;", 450));
    }

    @Test
    void unsupportedKeywordsUnderTheActiveCapsDoNotHoist() {
        // No SSBO: std430 is not a supported requirement, image still is.
        PackCompilerCapabilities.setActive(new PackCompilerCapabilities(
                true, false, true, true, false, true, 450, 8, 8, 8, true, true));
        assertEquals(330, required("layout(std430) buffer B { float v[]; };", 330));
        assertEquals(420, required("uniform iimage2D img;", 330));

        // No image load/store: the image family drops out, std430 remains.
        PackCompilerCapabilities.setActive(new PackCompilerCapabilities(
                true, true, false, true, false, true, 450, 8, 8, 8, true, true));
        assertEquals(330, required("uniform iimage2D img; imageLoad(img, p);", 330));
        assertEquals(430, required("layout(std430) buffer B { float v[]; };", 330));

        // GLSL ceiling below 130: the 130 family drops out too.
        PackCompilerCapabilities.setActive(new PackCompilerCapabilities(
                false, false, false, false, false, false, 120, 8, 8, 8, true, true));
        assertEquals(110, required("uint x; flat float y; layout(std430) buffer B { float v[]; };", 110));
    }
}
