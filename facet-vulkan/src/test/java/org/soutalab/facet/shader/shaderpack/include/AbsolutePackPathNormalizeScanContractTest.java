package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 144 under #1822: {@code normalizeAbsolutePath} split the
 * path with {@code split(Pattern.quote("/"))}, compiling that regex
 * and allocating the segment array plus every segment string on each
 * include resolution. The scan now walks the segments in place and
 * appends kept segments from their bounds, so which path an include
 * names is unchanged.
 */
class AbsolutePackPathNormalizeScanContractTest {

    private static String norm(String path) {
        return AbsolutePackPath.fromAbsolutePath(path).getPathString();
    }

    @Test
    void plainAndRedundantSegmentsNormaliseAsBefore() {
        assertEquals("/", norm("/"));
        assertEquals("/", norm("//"));
        assertEquals("/shaders/lib/common.glsl",
                norm("/shaders/lib/common.glsl"));
        // Empty and "." segments drop, trailing slash included.
        assertEquals("/a/b", norm("//a/./b/"));
        assertEquals("/", norm("/./."));
        // Segments that merely contain dots are kept whole.
        assertEquals("/a/.../b..c/.hidden", norm("/a/.../b..c/.hidden"));
    }

    @Test
    void dotDotPopsAndClampsAtTheRoot() {
        assertEquals("/a/c", norm("/a/b/../c"));
        assertEquals("/", norm("/a/.."));
        // ".." past the root clamps instead of escaping the pack.
        assertEquals("/b", norm("/../../b"));
        assertEquals("/", norm("/../.."));
        assertEquals("/a", norm("/a/b/../../a"));
    }

    @Test
    void backslashesFoldAndRelativePathsStillRefuse() {
        assertEquals("/shaders/lib/common.glsl",
                norm("\\shaders\\lib\\common.glsl"));
        assertEquals("/lib/common.glsl",
                norm("/shaders\\..\\lib\\common.glsl"));
        assertThrows(IllegalArgumentException.class, () -> norm("a/b"));
        assertThrows(IllegalArgumentException.class, () -> norm(""));
    }

    @Test
    void resolveAndParentKeepTheirPaths() {
        AbsolutePackPath base = AbsolutePackPath.fromAbsolutePath("/shaders");
        assertEquals("/shaders/lib/common.glsl",
                base.resolve("lib/common.glsl").getPathString());
        assertEquals("/lib/common.glsl",
                base.resolve("../lib/common.glsl").getPathString());
        assertEquals("/lib/common.glsl",
                base.resolve("..\\lib\\common.glsl").getPathString());
        assertEquals("/other.glsl",
                base.resolve("/other.glsl").getPathString());
        assertEquals("/shaders", AbsolutePackPath
                .fromAbsolutePath("/shaders/lib").parent()
                .orElseThrow().getPathString());
        assertTrue(AbsolutePackPath.fromAbsolutePath("/").parent().isEmpty());
    }
}
