package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Hunt H3-09: the pack-level comment directives ({@code /* SHADOWRES:2048 *}{@code /}
 * and kin) were registered with the directive holder but never fed - the
 * holder's comment registrations were TODO stubs and the program set only
 * ever scanned const directives, so a pack's SHADOWRES / SHADOWFOV /
 * SHADOWHPL / GAUX4FORMAT declarations silently kept their defaults. These
 * pins hold the wiring: registration through the real directive holders, the
 * scan's last-occurrence rule, and the malformed-value drop.
 */
class CommentDirectiveWiringTest {

    private static ShaderProperties emptyProperties(Path tempDir) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties("", new ShaderPackOptions(graph, Map.of()),
                List.of(), () -> false);
    }

    @Test
    void shadowCommentDirectivesReachTheShadowDirectives(@TempDir Path tempDir) {
        PackShadowDirectives shadow = new PackShadowDirectives(emptyProperties(tempDir));
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        shadow.acceptDirectives(holder);

        holder.processCommentDirectives("""
                #version 450
                /* SHADOWRES:2048 */
                /* SHADOWFOV:90.0 */
                /* SHADOWHPL:128.0 */
                void main() {}
                """);

        assertEquals(2048, shadow.getResolution());
        assertEquals(90.0f, shadow.getFov());
        assertEquals(128.0f, shadow.getDistance());
    }

    @Test
    void absentCommentDirectivesKeepTheDirectiveDefaults(@TempDir Path tempDir) {
        PackShadowDirectives shadow = new PackShadowDirectives(emptyProperties(tempDir));
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        shadow.acceptDirectives(holder);

        holder.processCommentDirectives("void main() {}\n");

        assertEquals(1024, shadow.getResolution());
        assertNull(shadow.getFov());
        assertEquals(160.0f, shadow.getDistance());
    }

    @Test
    void lastOccurrenceOfACommentDirectiveWins() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicInteger seen = new AtomicInteger(-1);
        holder.acceptCommentIntDirective("SHADOWRES", seen::set);

        holder.processCommentDirectives("/* SHADOWRES:1024 */\n/* SHADOWRES:4096 */\n");

        assertEquals(4096, seen.get());
    }

    @Test
    void commentStringDirectivesAreDeliveredVerbatim() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<String> seen = new AtomicReference<>();
        holder.acceptCommentStringDirective("GAUX4FORMAT", seen::set);

        holder.processCommentDirectives("/* GAUX4FORMAT:RGBA32F */");

        assertEquals("RGBA32F", seen.get());
    }

    @Test
    void malformedCommentValuesAreDroppedNotThrown(@TempDir Path tempDir) {
        PackShadowDirectives shadow = new PackShadowDirectives(emptyProperties(tempDir));
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        shadow.acceptDirectives(holder);

        holder.processCommentDirectives("/* SHADOWRES:two-thousand */");

        assertEquals(1024, shadow.getResolution());
    }

    @Test
    void repeatedMalformedCommentValuesWarnOncePerKey(@TempDir Path tempDir) {
        // ProgramSet feeds every program source through one holder, so a
        // malformed SHADOWRES repeated by ~100 programs logged an error
        // with a stack trace per program. The rejection warning is bounded
        // to once per key per holder, like the const scalar rejections;
        // the value still drops every time and a later valid value lands.
        PackShadowDirectives shadow = new PackShadowDirectives(emptyProperties(tempDir));
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        shadow.acceptDirectives(holder);

        for (int i = 0; i < 5; i++) {
            holder.processCommentDirectives("/* SHADOWRES:two-thousand */");
        }
        assertEquals(1024, shadow.getResolution());
        assertFalse(holder.commentRejectionWarnOnce("SHADOWRES"),
                "the repeated rejection already spent its one warning");
        assertTrue(holder.commentRejectionWarnOnce("SHADOWFOV"),
                "a different key still gets its own first warning");

        holder.processCommentDirectives("/* SHADOWRES:2048 */");
        assertEquals(2048, shadow.getResolution(),
                "a valid value after the malformed ones still lands");
    }

    @Test
    void aKeyOutsideACommentIsNotADirective(@TempDir Path tempDir) {
        PackShadowDirectives shadow = new PackShadowDirectives(emptyProperties(tempDir));
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        shadow.acceptDirectives(holder);

        // The bare key:value text without the comment markers must not parse:
        // only a /* ... */ occurrence is a directive.
        holder.processCommentDirectives("SHADOWRES:2048");

        assertEquals(1024, shadow.getResolution());
    }
}
