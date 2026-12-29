package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

/**
 * Second-round seat 144: most include paths are already normalized,
 * yet {@code normalizeAbsolutePath} rebuilt every one segment by
 * segment into a fresh builder. The scan now returns an
 * already-normalized path itself and only starts building at the
 * first empty, "." or ".." segment, seeding the builder with the
 * validated prefix and continuing the same walk, so dot-segment
 * paths pay for one segment walk rather than a guard scan plus a
 * rebuild. Which path an include names is unchanged.
 */
class AbsolutePackPathAlreadyNormalizedContractTest {

    private static String norm(String path) {
        return AbsolutePackPath.fromAbsolutePath(path).getPathString();
    }

    @Test
    void alreadyNormalizedPathsPassThrough() {
        assertEquals("/", norm("/"));
        assertEquals("/shaders/world0/composite.fsh",
                norm("/shaders/world0/composite.fsh"));
        assertEquals("/lib/common.glsl", norm("/lib/common.glsl"));
        // Segments that merely contain dots are already normalized.
        assertEquals("/a/.../b..c/.hidden", norm("/a/.../b..c/.hidden"));
        assertEquals("/a/..a/a..", norm("/a/..a/a.."));
        // Backslash spellings fold first, then pass through.
        assertEquals("/shaders/lib/common.glsl",
                norm("\\shaders\\lib\\common.glsl"));
    }

    @Test
    void rewritingStartsAtTheFirstBadSegment() {
        // Empty, "." and ".." segments drop/pop exactly as before,
        // wherever in the path the first one sits.
        assertEquals("/a/b", norm("//a/./b/"));
        assertEquals("/a/c", norm("/a/b/../c"));
        assertEquals("/shaders/common.glsl",
                norm("/shaders/world0/lib/../../common.glsl"));
        assertEquals("/shaders/lib/common.glsl",
                norm("/shaders/lib/common.glsl/"));
        assertEquals("/", norm("/./."));
        assertEquals("/", norm("//"));
        // ".." past the root still clamps instead of escaping.
        assertEquals("/b", norm("/../../b"));
        assertEquals("/", norm("/../.."));
        assertEquals("/a", norm("/a/b/../../a"));
        assertEquals("/lib/common.glsl",
                norm("/shaders\\..\\lib\\common.glsl"));
    }

    @Test
    void relativePathsStillRefuseAndResolveKeepsItsPaths() {
        assertThrows(IllegalArgumentException.class, () -> norm("a/b"));
        assertThrows(IllegalArgumentException.class, () -> norm(""));
        AbsolutePackPath base = AbsolutePackPath.fromAbsolutePath("/shaders");
        assertEquals("/shaders/lib/common.glsl",
                base.resolve("lib/common.glsl").getPathString());
        assertEquals("/lib/common.glsl",
                base.resolve("../lib/common.glsl").getPathString());
        assertEquals("/other.glsl",
                base.resolve("/other.glsl").getPathString());
    }

    @Test
    void normalizedPathIsNotRebuilt() throws IOException {
        // Structural pin, labelled as such: returning the path itself
        // is not observable through the value, only through the scan
        // shape. The builder must start lazily at the first segment
        // that needs rewriting, not up front for every path.
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/shader/"
                        + "shaderpack/include/AbsolutePackPath.java"))
                .replace("\r\n", "\n");
        assertTrue(source.contains("StringBuilder normalized = null;"),
                "the builder must start only at a segment needing rewrite");
        assertTrue(source.contains("if (normalized == null) {\n\t\t\treturn path;"),
                "an already-normalized path must return itself");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative
                + " from " + Paths.get("").toAbsolutePath());
    }
}
