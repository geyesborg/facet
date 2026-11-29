package org.soutalab.celtium.forge.mixin;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The coexistence shape of Facet's {@code @Overwrite} methods, pinned after the fp2 startup
 * death (compat leg 1, 2026-11-30). An {@code @Overwrite} does not only replace a method
 * body: it stamps the method with {@code @MixinMerged} carrying the overwriting mixin's
 * priority, and Mixin's prepare phase refuses every foreign body-anchor injection
 * (INVOKE/FIELD/NEW/JUMP/CONSTANT points, and RETURN wrapped in a Shift) whose mixin's
 * priority is not <em>strictly greater</em> than the merged one. The refusal is not a
 * skipped handler - it fails the whole mixin, and with it the target class, so the game
 * dies before the title screen. fp2's {@code MixinRenderGlobal} aimed a Shift/INVOKE
 * handler at {@code RenderGlobal.renderBlockLayer} with the default priority 1000, met
 * Facet's overwrite merged at the same 1000, and {@code RenderGlobal} never loaded.
 * <p>
 * The ruling (COMPAT-FP2-MIXIN-DESIGN-2026-11-30, sections 5 and 6) is asymmetric:
 * mixins that overwrite sit far below the default so default-priority mods pass the
 * gate, and the anchors a foreign handler legitimately aims at are kept as real calls
 * inside the overwritten bodies. These tests hold that shape in source form:
 * <ul>
 * <li>every mixin class carrying an {@code @Overwrite} declares the shared low
 * priority;</li>
 * <li>the total {@code @Overwrite} count matches the registered census - adding an
 * {@code @Overwrite} opens a new coexistence gate and requires a ledger row, so the
 * count may only move deliberately, together with that row;</li>
 * <li>{@code renderBlockLayer} keeps its real call to
 * {@code RenderHelper.disableStandardItemLighting()} - the vanilla body's first call,
 * the anchor fp2's pre-handler aims at, and a call this body genuinely makes. No
 * anchor is ever planted for its own sake; only real calls are preserved.</li>
 * </ul>
 */
class OverwritePriorityContractTest {

    /** The shared priority of every overwriting mixin: far below the default 1000 other mods carry. */
    private static final int OVERWRITE_PRIORITY = 100;

    /** The default mixin priority, which the gate compares strictly against. */
    private static final int DEFAULT_PRIORITY = 1000;

    /** The registered census of @Overwrite methods (design record section 3.1). */
    private static final int REGISTERED_OVERWRITES = 8;

    /** An @Overwrite used as an annotation: at a line start, not a javadoc mention inside {@code {@code ...}}. */
    private static final Pattern OVERWRITE_USE =
            Pattern.compile("(?m)^\\s*@(?:org\\.spongepowered\\.asm\\.mixin\\.)?Overwrite(?![\\w$])");

    /** The class-level @Mixin annotation, with its argument list when it has one. */
    private static final Pattern MIXIN_ANNOTATION =
            Pattern.compile("(?m)^@Mixin\\s*(?:\\(([^)]*)\\))?");

    private static final Pattern PRIORITY_ATTRIBUTE =
            Pattern.compile("priority\\s*=\\s*(\\d+)");

    @Test
    void everyOverwriteSitsInAMixinDeclaredAtTheSharedLowPriority() throws Exception {
        List<Path> holders = new ArrayList<>();
        for (Path source : mixinSources()) {
            String text = read(source);
            if (!OVERWRITE_USE.matcher(text).find()) {
                continue;
            }
            holders.add(source);
            Matcher mixin = MIXIN_ANNOTATION.matcher(text);
            assertTrue(mixin.find(),
                    source.getFileName() + " carries an @Overwrite but no class-level @Mixin");
            String arguments = mixin.group(1);
            assertTrue(arguments != null,
                    source.getFileName() + " carries an @Overwrite but its @Mixin declares no "
                            + "priority: at the default " + DEFAULT_PRIORITY + " a foreign "
                            + "body-anchor injection into the overwritten method fails prepare "
                            + "unless the injector is strictly above it, and the target class "
                            + "dies with the mixin (the fp2 shape)");
            Matcher priority = PRIORITY_ATTRIBUTE.matcher(arguments);
            assertTrue(priority.find(),
                    source.getFileName() + " carries an @Overwrite but its @Mixin declares no "
                            + "priority: at the default " + DEFAULT_PRIORITY + " a foreign "
                            + "body-anchor injection into the overwritten method fails prepare "
                            + "unless the injector is strictly above it, and the target class "
                            + "dies with the mixin (the fp2 shape)");
            assertEquals(OVERWRITE_PRIORITY, Integer.parseInt(priority.group(1)),
                    source.getFileName() + " must declare the shared overwriting priority "
                            + OVERWRITE_PRIORITY + ", far below the default " + DEFAULT_PRIORITY
                            + " other mods carry, so their injections pass the merged-priority "
                            + "gate strictly");
        }
        assertTrue(holders.size() >= 3,
                "the scan found only " + holders.size() + " @Overwrite holders; discovery is "
                        + "broken, not the tree empty");
    }

    @Test
    void overwriteCountMatchesTheRegisteredCensus() throws Exception {
        int total = 0;
        for (Path source : mixinSources()) {
            Matcher uses = OVERWRITE_USE.matcher(read(source));
            while (uses.find()) {
                total++;
            }
        }
        assertEquals(REGISTERED_OVERWRITES, total,
                "the @Overwrite census moved. An @Overwrite is a new coexistence gate "
                        + "(foreign body-anchor injections into the method must out-priority it "
                        + "or the target class fails to load), so adding or removing one "
                        + "requires a ledger row recording the method, the foreign injections "
                        + "to expect, and whether its anchors are preserved - update the "
                        + "census here together with that row");
    }

    @Test
    void renderBlockLayerKeepsTheVanillaAnchorCall() throws Exception {
        String body = methodBody(read(mixinRoot().resolve(
                        Paths.get("core", "terrain", "RenderGlobalMixin.java"))),
                "public int renderBlockLayer(BlockRenderLayer blockLayerIn, double partialTicks,"
                        + " int pass, Entity entityIn) {");
        assertTrue(body.contains("RenderHelper.disableStandardItemLighting();"),
                "renderBlockLayer must keep its real call to "
                        + "RenderHelper.disableStandardItemLighting(): it is the vanilla "
                        + "body's first call and the anchor foreign pre-handlers (fp2's, "
                        + "measured) aim at with a Shift/INVOKE point. Inside this body it "
                        + "sits immediately before the layer draw, the position of the same "
                        + "meaning as vanilla's head - dropping the call would leave the "
                        + "gate open onto a missing anchor and fail those mixins at "
                        + "prepare instead");
    }

    /** Every mixin source under the mixin package, in path order. */
    private static List<Path> mixinSources() throws Exception {
        List<Path> sources = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(mixinRoot())) {
            walk.filter(path -> path.toString().endsWith(".java")).sorted().forEach(sources::add);
        }
        assertTrue(sources.size() >= 50,
                "the scan found only " + sources.size() + " mixin sources; discovery is "
                        + "broken, not the tree empty");
        return sources;
    }

    private static String read(Path source) throws Exception {
        return Files.readString(source).replace("\r\n", "\n");
    }

    /** One method's body, from its declaration to its closing brace at mixin-member indent. */
    private static String methodBody(String source, String declaration) {
        int start = source.indexOf(declaration);
        assertTrue(start >= 0, declaration + " is declared");
        int end = source.indexOf("\n    }\n", start);
        assertTrue(end > start, declaration + " closes");
        return source.substring(start, end);
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path mixinRoot() {
        String packagePath = "org/soutalab/celtium/forge/mixin";
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(packagePath),
                Paths.get("src/main/java").resolve(packagePath),
                Paths.get("../forge122/src/main/java").resolve(packagePath),
        };
        for (Path candidate : candidates) {
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        return candidates[0];
    }
}
