package org.soutalab.facet.forge.mixin;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6857: the {@code renderEntities} injector and the shadow supply entity
 * sweep in {@code RenderGlobalAnchorMixin} must not allocate a
 * {@code BlockPos.MutableBlockPos} on every call.
 * <p>
 * Both methods run per pass on the render thread. Their positions are pure
 * scratch: each read is the {@code setPos} immediately inside the
 * {@code isBlockLoaded} call and nothing retains the cursor after the read, so
 * two render-thread-confined mixin instance fields (one per seat, kept
 * separate so the sweep's lambdas cannot alias the loop's cursor) replace the
 * per-call allocations. The fields are non-static: each {@code RenderGlobal}
 * instance owns its cursors, matching the render-thread confinement.
 * <p>
 * Structural pin (AGENTS.md): these are source-shape checks, allowed because
 * the injector and the sweep only run against a live {@code RenderGlobal}; the
 * field reuse and the absence of per-call allocation are the contract, and the
 * shadow sweep's own tests exercise its driver behavior.
 */
class RenderGlobalAnchorBlockPosReuseContractTest {

    private static final String ENTITY_FIELD_DECLARATION =
            "private final BlockPos.MutableBlockPos facet$entityBlockPos = new BlockPos.MutableBlockPos();";
    private static final String SWEEP_FIELD_DECLARATION =
            "private final BlockPos.MutableBlockPos facet$shadowSupplyBlockPos = new BlockPos.MutableBlockPos();";

    private static final Pattern ENTITY_POS_USE =
            Pattern.compile("isBlockLoaded\\(facet\\$entityBlockPos\\.setPos\\(entity\\)\\)");
    private static final Pattern SWEEP_POS_USE =
            Pattern.compile("isBlockLoaded\\(facet\\$shadowSupplyBlockPos\\.setPos\\(entity\\)\\)");

    @Test
    void scratchCursorsAreRenderThreadConfinedInstanceFields() throws Exception {
        String text = source();
        assertTrue(text.contains(ENTITY_FIELD_DECLARATION),
                "the entity loop cursor must be a private final instance field, not a per-call allocation: "
                        + ENTITY_FIELD_DECLARATION);
        assertTrue(text.contains(SWEEP_FIELD_DECLARATION),
                "the shadow supply sweep cursor must be a private final instance field, not a per-call allocation: "
                        + SWEEP_FIELD_DECLARATION);
        assertFalse(text.contains("static final BlockPos.MutableBlockPos"),
                "the cursors are render-thread-confined per RenderGlobal instance, not static shared state");
        assertEquals(2, count(text, "new BlockPos.MutableBlockPos()"),
                "the only MutableBlockPos allocations in RenderGlobalAnchorMixin are the two field initializers");
    }

    @Test
    void renderEntitiesUsesItsOwnCursorWithoutAllocating() throws Exception {
        String body = methodBody(source(), "private void renderEntities(Entity renderViewEntity");
        assertFalse(body.contains("new BlockPos.MutableBlockPos"),
                "renderEntities allocates a MutableBlockPos again instead of reusing facet$entityBlockPos");
        assertFalse(body.contains("facet$shadowSupplyBlockPos"),
                "renderEntities must not touch the shadow sweep's cursor");
        assertEquals(1, countMatches(ENTITY_POS_USE, body),
                "renderEntities must read facet$entityBlockPos only as the setPos immediately inside isBlockLoaded");
        assertEquals(1, count(body, "facet$entityBlockPos"),
                "facet$entityBlockPos is retained or read outside its single setPos-and-read verdict");
    }

    @Test
    void shadowSupplySweepUsesItsOwnCursorWithoutAllocating() throws Exception {
        String body = methodBody(source(), "private void facet$shadowSupplyEntitySweep(");
        assertFalse(body.contains("new BlockPos.MutableBlockPos"),
                "the shadow supply sweep allocates a MutableBlockPos again instead of reusing "
                        + "facet$shadowSupplyBlockPos");
        assertFalse(body.contains("facet$entityBlockPos"),
                "the shadow supply sweep must not touch the entity loop's cursor");
        assertEquals(1, countMatches(SWEEP_POS_USE, body),
                "the sweep must read facet$shadowSupplyBlockPos only as the setPos immediately inside "
                        + "isBlockLoaded");
        assertEquals(1, count(body, "facet$shadowSupplyBlockPos"),
                "facet$shadowSupplyBlockPos is retained or read outside its single setPos-and-read verdict");
    }

    private static int count(String text, String needle) {
        int count = 0;
        int from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) {
            count++;
            from += needle.length();
        }
        return count;
    }

    private static int countMatches(Pattern pattern, String text) {
        int count = 0;
        java.util.regex.Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    /** The body of the method whose declaration starts at {@code declaration}, braces included. */
    private static String methodBody(String text, String declaration) {
        int declarationStart = text.indexOf(declaration);
        assertTrue(declarationStart >= 0, "method declaration not found: " + declaration);
        int open = text.indexOf('{', declarationStart);
        assertTrue(open >= 0, "method body not found: " + declaration);
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                i = skipQuoted(text, i, c);
            } else if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '/') {
                int newline = text.indexOf('\n', i);
                i = newline < 0 ? text.length() - 1 : newline;
            } else if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '*') {
                int close = text.indexOf("*/", i + 2);
                assertTrue(close > 0, "unterminated block comment in " + declaration);
                i = close + 1;
            } else if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return text.substring(open, i + 1);
            }
        }
        throw new AssertionError("unterminated method body: " + declaration);
    }

    private static int skipQuoted(String text, int start, char quote) {
        for (int i = start + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == quote) {
                return i;
            }
        }
        throw new AssertionError("unterminated literal in RenderGlobalAnchorMixin source");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static String source() throws Exception {
        String relative = "org/soutalab/facet/forge/mixin/core/terrain/RenderGlobalAnchorMixin.java";
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relative),
                Paths.get("src/main/java").resolve(relative),
                Paths.get("../forge122/src/main/java").resolve(relative),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        return Files.readString(candidates[0]);
    }
}
