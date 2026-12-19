package org.soutalab.facet.forge.mixin;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #2425: the {@code renderEntities} body anchors in {@code RenderGlobalAnchorMixin}
 * must stay {@code require = 0}.
 * <p>
 * In RLCraft 2.9.3 a co-resident transform on {@code RenderGlobal} (RenderLib's or
 * ParticleCulling's mixin) removes or reshapes the entity loop's FIELD anchor
 * ({@code field_72755_R}, ordinal 0). At the Mixin default {@code require = 1} the failed
 * injection check killed the whole {@code RenderGlobal} class at startup and the pack
 * never reached a world. With {@code require = 0} the injector is skipped instead:
 * vanilla's own entity loop, which follows the anchor point, still renders entities for
 * that pack, and the class loads. This is the same tolerance every other body anchor in
 * the class already carries (the tile-entity seat and all of the renderSky brackets).
 * <p>
 * Structural-pin label (AGENTS.md): these are source-shape checks, allowed because the
 * annotation's {@code require} value itself is the contract - there is no device-free
 * execution path that applies a mixin against a foreign-transformed {@code RenderGlobal}.
 */
class RenderGlobalAnchorRequireContractTest {

    /** One single-line @Inject annotation; both renderEntities seats in the class use this form. */
    private static final Pattern INJECT_ANNOTATION = Pattern.compile("(?m)^\\s*@Inject\\((.*)\\)\\s*$");

    @Test
    void renderEntitiesInjectorsInRenderGlobalAnchorMixinAreRequireZero() throws Exception {
        String text = Files.readString(anchorMixinSource()).replace("\r\n", "\n");
        Matcher injects = INJECT_ANNOTATION.matcher(text);
        int renderEntitiesSeats = 0;
        while (injects.find()) {
            String annotation = injects.group(1);
            if (!annotation.contains("\"renderEntities\"")) {
                continue;
            }
            renderEntitiesSeats++;
            assertTrue(annotation.contains("require = 0"),
                    "a renderEntities injector in RenderGlobalAnchorMixin lost require = 0: "
                            + "at the default require = 1 a foreign transform that moves its "
                            + "anchor kills RenderGlobal at startup (issue #2425). Annotation: "
                            + annotation);
        }
        assertTrue(renderEntitiesSeats >= 2,
                "expected both renderEntities seats (entity loop and tile-entity seat) in "
                        + "RenderGlobalAnchorMixin, found " + renderEntitiesSeats);
    }

    @Test
    void theFieldAnchorEntityLoopSeatIsStillPresent() throws Exception {
        String text = Files.readString(anchorMixinSource()).replace("\r\n", "\n");
        assertTrue(text.contains("field_72755_R"),
                "the entity loop's FIELD anchor on field_72755_R is gone: require = 0 is the "
                        + "tolerance for a moved anchor (issue #2425), not a reason to delete "
                        + "the seat - packs without the conflicting transform still need it");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path anchorMixinSource() {
        String relative = "org/soutalab/facet/forge/mixin/core/terrain/RenderGlobalAnchorMixin.java";
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relative),
                Paths.get("src/main/java").resolve(relative),
                Paths.get("../forge122/src/main/java").resolve(relative),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return candidates[0];
    }
}
