package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClsSplashContractTest {
    @TempDir Path game;

    @Test
    void evaluatesPackExpressionsAndShortCircuits() {
        var functions = Map.of("twice", Map.of(1, new ClsExpression.Function(List.of("n"), ClsExpression.compile("n * 2"))));
        ClsExpression expression = ClsExpression.compile(
                "status == 'Loading' & 10 > 0 ? 'step ' + twice(3) + '-' + (0xFF_00 | 1) : 1 / 0");
        assertEquals("step 6-65281", expression.evaluate(Map.of("status", "Loading"), functions, this::builtin));
        assertEquals(31L, evaluate("(1 + 3).max(30) + 1"));
        assertEquals(true, evaluate("true || 1 / 0"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("1.0 / 0"));
    }

    @Test
    void flatChainsDoNotCountAsNesting() {
        // A flat left-associative chain is not nesting, however many terms.
        assertEquals(33L, evaluate("1+".repeat(32) + "1"));
        assertEquals(100L, evaluate("1+".repeat(99) + "1"));
        assertEquals(10L, evaluate("20-5-3-2"));
        assertEquals(10L, evaluate("100/5/2"));
        // Mixed precedence still groups by rank, and each rank flattens.
        assertEquals(14L, evaluate("2+3*4"));
        assertEquals(26L, evaluate("2*3+4*5"));
        assertEquals(100L, evaluate("1+2*3+".repeat(10) + "30"));
        // Short-circuit chains skip every operand past the deciding one.
        assertEquals(false, evaluate("true && false && 1 / 0 == 0"));
        assertEquals(true, evaluate("false || true || 1 / 0 == 0"));
        assertEquals(true, evaluate("1 < 2 && 2 < 3 && 3 < 4"));
        assertEquals(false, evaluate("1 > 2 || 2 > 3 || 3 > 4"));
    }

    @Test
    void enforcesDepthAndStepBudgetsIndependently() {
        assertEquals(32L, evaluate("1+".repeat(31) + "1"));
        assertThrows(IllegalArgumentException.class, () -> ClsExpression.compile("(".repeat(33) + "1" + ")".repeat(33)));
        assertThrows(IllegalArgumentException.class, () -> ClsExpression.compile("-".repeat(33) + "1"));
        var functions = Map.of("twice", Map.of(1,
                new ClsExpression.Function(List.of("n"), ClsExpression.compile("n <= 0 ? 1 : twice(n-1) + twice(n-1)"))));
        assertEquals(8L, ClsExpression.compile("twice(3)").evaluate(Map.of(), functions, this::builtin));
        var failure = assertThrows(IllegalArgumentException.class,
                () -> ClsExpression.compile("twice(15)").evaluate(Map.of(), functions, this::builtin));
        assertTrue(failure.getMessage().contains("step limit"));
    }

    @Test
    void parsesForgeConfigAndResolvesRandomChoice() throws IOException {
        write("config/customloadingscreen.cfg", """
                general {
                    I:fps_limit=12
                    B:use_custom=true
                    S:screen_config=builtin/random
                    S:random_configs <
                        sample/white
                    >
                }
                """);
        ClsSplash splash = load();
        assertNotNull(splash);
        assertEquals(1_000_000_000L / 12, splash.intervalNanos());
        assertEquals(0xffffffff, frame(splash).getRGB(0, 0));
    }

    @Test
    void rendersInlineAndExternalDefinitionsInOrderAndSkipsBadElements() throws IOException {
        root("""
                {"renders":[
                  {"image":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                            "position":{"width":"screen_width","height":"screen_height"}}},
                  {"parent":"builtin/panorama"},
                  {"parent":"builtin/image","image":"missing.png"},
                  "sample/overlay",
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png","position":{"x":"1/0"}}
                ],"variables":{"left":"screen_width/2","paint":"power(0x80)"},
                  "functions":{"power(int a)":"a << 24"}}
                """);
        write("resources/customloadingscreen/image/sample/overlay.json", """
                {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                 "colour":"paint | 0x0000ff","position":{"x":"left","width":"left","height":"screen_height"},
                 "texture":{"x":0.5,"width":0.5}}
                """);
        Path asset = game.resolve("resources/customloadingscreen/pixel.png");
        BufferedImage source = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 0xffff0000);
        source.setRGB(1, 0, 0xffffffff);
        ImageIO.write(source, "png", asset.toFile());
        BufferedImage frame = frame(load());
        assertEquals(0xffff0000, frame.getRGB(0, 0));
        assertEquals(0xff7f7fff, frame.getRGB(99, 0));
    }

    @Test
    void resolvesEarlyAssetsInPriorityOrder() throws IOException {
        write("options.txt", "resourcePacks:[\"file/low\",\"file/high.zip\",\"file/../escape\",\"other/pack\"]\n");
        Path config = write("config/customloadingscreen/image/test.json", "config");
        Path resources = write("resources/customloadingscreen/image/test.json", "resources");
        Path low = write("resourcepacks/low/assets/customloadingscreen/image/test.json", "directory");
        Path high = game.resolve("resourcepacks/high.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(high))) {
            zip.putNextEntry(new ZipEntry("assets/customloadingscreen/image/test.json"));
            zip.write("zip".getBytes(StandardCharsets.UTF_8));
        }
        ClsAssets assets = new ClsAssets(game, (namespace, path) -> new ByteArrayInputStream("default".getBytes()));
        assertEquals("config", assets.text(ClsAssets.NAMESPACE, "image/test.json"));
        Files.delete(config);
        assertEquals("resources", assets.text(ClsAssets.NAMESPACE, "image/test.json"));
        Files.delete(resources);
        assertEquals("zip", assets.text(ClsAssets.NAMESPACE, "image/test.json"));
        Files.delete(high);
        assertEquals("directory", assets.text(ClsAssets.NAMESPACE, "image/test.json"));
        Files.delete(low);
        assertEquals("default", assets.text(ClsAssets.NAMESPACE, "image/test.json"));
        assertThrows(IOException.class, () -> assets.text(ClsAssets.NAMESPACE, "../test.json"));
    }

    @Test
    void uppercaseNamespaceResolvesLikeLowercase() throws IOException {
        // 1.12.2 ResourceLocation lowercases the namespace, so packs may write
        // CustomLoadingScreen:... or MINECRAFT:... for the lowercase assets.
        write("resources/customloadingscreen/image/test.json", "screen");
        Path asset = game.resolve("resources/customloadingscreen/pixel.png");
        BufferedImage source = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 0xffff0000);
        ImageIO.write(source, "png", asset.toFile());
        ClsAssets assets = new ClsAssets(game, (namespace, path) -> null);
        assertEquals("screen", assets.text("CustomLoadingScreen", "image/test.json"));
        assertEquals("screen", assets.text("CUSTOMLOADINGSCREEN", "image/test.json"));
        assertNotNull(assets.image("CustomLoadingScreen:pixel.png"));
        // The path stays case-sensitive, and a namespace with characters no
        // lowercasing can save is still refused.
        assertNull(assets.text("CustomLoadingScreen", "image/Test.json"));
        assertThrows(IOException.class, () -> assets.text("bad namespace!", "image/test.json"));
        assertThrows(IOException.class, () -> assets.image("bad namespace!:pixel.png"));
    }

    @Test
    void fallsBackForAbsentDisabledBrokenAndEmptyRoots() throws IOException {
        assertNull(load());
        write("config/customloadingscreen.cfg", "B:use_custom=false");
        assertNull(load());
        root("{renders:[]}");
        assertNull(load());
        root("{\"renders\":[]}");
        assertNull(load());
        root("{\"renders\":[{\"parent\":\"builtin/panorama\"}]}");
        assertNull(load());
        root("{\"renders\":[{\"parent\":\"builtin/text\",\"text\":\"3 / 0\"}]}");
        ClsSplash splash = load();
        assertNull(frame(splash));
        assertFalse(splash.enabled());
    }

    @Test
    void disablesAfterThirdFrameException() throws IOException {
        root("{\"renders\":[{\"parent\":\"builtin/text\",\"text\":\"status\"}]}");
        ClsSplash splash = load();
        for (int i = 0; i < 3; i++) {
            assertTrue(splash.enabled());
            assertNull(splash.attempt(() -> { throw new IllegalStateException("fixture"); }));
        }
        assertFalse(splash.enabled());
        assertNull(splash.attempt(() -> fail("disabled draw must never execute")));
    }

    @Test
    void changeFactoryRetainsAtMost64Snapshots() throws IOException {
        root("""
                {"factories":[{"parent":"builtin/change","change":"status",
                "kept_variables":{"saved":"status"},
                "to_create":{"image":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                "colour":"saved == 'old' ? 0xffff0000 : 0xff00ff00",
                "position":{"x":"factory_count-factory_index","width":1,"height":1}}}}]}
                """);
        BufferedImage white = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        white.setRGB(0, 0, 0xffffffff);
        ImageIO.write(white, "png", game.resolve("config/customloadingscreen/pixel.png").toFile());
        ClsSplash splash = load();
        BufferedImage frame = splash.render(100, 100, 1, false, progress("old"));
        assertEquals(0xffff0000, frame.getRGB(1, 0));
        for (int i = 0; i < 64; i++) frame = splash.render(100, 100, 1, false, progress("new " + i));
        assertEquals(0xff00ff00, frame.getRGB(64, 0));
        assertEquals(0xff000000, frame.getRGB(65, 0));
    }

    private Object evaluate(String source) {
        return ClsExpression.compile(source).evaluate(Map.of(), Map.of(), this::builtin);
    }

    @Test
    void warnsOnUnsupportedFactoryParentElementCapsAndIsReloading() throws Exception {
        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        String output;
        try {
            System.setOut(new java.io.PrintStream(buffer, true, java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder renders = new StringBuilder("[");
            for (int i = 0; i < 65; i++) {
                if (i > 0) renders.append(',');
                renders.append("{\"parent\":\"builtin/text\",\"text\":\"'is_reloading'\",\"should_render\":\"is_reloading || !is_reloading\"}");
            }
            renders.append(']');
            StringBuilder factories = new StringBuilder("[");
            factories.append("{\"parent\":\"builtin/other\"}");
            for (int i = 1; i < 65; i++) {
                factories.append(",{\"parent\":\"builtin/change\",\"change\":\"1\",\"to_create\":{\"parent\":\"builtin/text\",\"text\":\"'x'\"}}");
            }
            factories.append(']');
            root("{\"renders\":" + renders + ",\"factories\":" + factories + "}");
            assertNotNull(load());
        } finally {
            System.setOut(original);
            output = buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
        }
        assertTrue(output.contains("unsupported factory parent: builtin/other"), output);
        assertTrue(output.contains("render list exceeds cap of 64"), output);
        assertTrue(output.contains("factory list exceeds cap of 64"), output);
        long isReloadingWarnings = output.lines()
                .filter(line -> line.contains("is_reloading is always false on startup splash"))
                .count();
        assertEquals(1L, isReloadingWarnings, output);
    }

    @Test
    void doesNotWarnWhenIsReloadingOnlyAppearsInsideQuotedLiteral() throws Exception {
        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        String output;
        try {
            System.setOut(new java.io.PrintStream(buffer, true, java.nio.charset.StandardCharsets.UTF_8));
            root("{\"renders\":[{\"parent\":\"builtin/text\",\"text\":\"'is_reloading'\"}]}");
            assertNotNull(load());
        } finally {
            System.setOut(original);
            output = buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
        }
        assertFalse(output.contains("is_reloading is always false"), output);
    }

    @Test
    void oversizedOptionalTipsAndLanguageFilesDegradeInsteadOfDisablingSplash() throws Exception {
        root("{\"renders\":[{\"parent\":\"builtin/text\",\"text\":\"'ok'\"}]}");
        String oversized = "x".repeat(256 * 1024 + 1);
        write("config/customloadingscreen_tips.txt", oversized);
        write("resources/customloadingscreen/lang/fr_fr.lang", oversized);
        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        String output;
        try {
            System.setOut(new java.io.PrintStream(buffer, true, java.nio.charset.StandardCharsets.UTF_8));
            ClsSplash splash = ClsSplash.load(game, "fr_fr", (namespace, path) -> null);
            assertNotNull(splash);
            assertTrue(splash.enabled());
        } finally {
            System.setOut(original);
            output = buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
        }
        assertTrue(output.contains("customloadingscreen_tips.txt"), output);
        assertTrue(output.contains("fr_fr.lang"), output);
    }

    private Object builtin(String name, List<Object> args) {
        assertEquals("max", name);
        return Math.max(((Long) args.get(0)), ((Long) args.get(1)));
    }

    private Path write(String path, String content) throws IOException {
        Path file = game.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    private void root(String json) throws IOException {
        write("config/customloadingscreen.cfg", "S:screen_config=config/example");
        write("config/customloadingscreen/example.json", json);
    }

    private ClsSplash load() {
        return ClsSplash.load(game, "en_us", (namespace, path) -> null);
    }

    @Test
    void sameNameFunctionsOfDifferentArityBothDispatch() throws IOException {
        // Each colour channel is one call: shade/1 paints red, shade/2 green and blue's low
        // byte, and the user min/1 (shadowing the builtin name) gates blue. Keying functions
        // by name alone kept only shade/2, so shade(0x11) failed wrong-arity and the whole
        // variable (and element) was dropped. The later shade/1 declaration replaces the
        // earlier one, as same-name redefinition always has.
        root("""
                {"renders":[
                  {"image":{"parent":"builtin/image","image":"customloadingscreen:pixel.png","colour":"0xff000000 | paint",
                            "position":{"width":"screen_width","height":"screen_height"}}}
                ],"variables":{"paint":"shade(0x11) | shade(0x22, 0x33) | (min(5) == 105 ? 0x0000ff : 0)"},
                  "functions":{"shade(int a)":"a","shade(int a, int b)":"a << 8 | b","shade(int c)":"c << 16",
                               "min(int a)":"a + 100"}}
                """);
        BufferedImage source = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 0xffffffff);
        Path pixel = game.resolve("resources/customloadingscreen/pixel.png");
        Files.createDirectories(pixel.getParent());
        ImageIO.write(source, "png", pixel.toFile());
        assertEquals(0xff1122ff, frame(load()).getRGB(0, 0), "both shade overloads and user min/1 dispatch");
    }

    @Test
    void aCallWithNoMatchingOverloadFailsInsteadOfFallingThroughToTheBuiltin() {
        var functions = Map.of("min", Map.of(1,
                new ClsExpression.Function(List.of("a"), ClsExpression.compile("a + 100"))));
        assertEquals(105L, ClsExpression.compile("min(5)").evaluate(Map.of(), functions, this::builtin));
        var failure = assertThrows(IllegalArgumentException.class,
                () -> ClsExpression.compile("min(1, 2)").evaluate(Map.of(), functions, this::builtin));
        assertTrue(failure.getMessage().contains("wrong arity"));
    }

    @Test
    void forgeProgressBarFunctionsReadEachBarAndAnswerOutOfRangeIndexes() throws IOException {
        // Each colour channel is one check, so a wrong or missing function shows as a missing channel
        // (an unknown function makes the whole variable fail, leaving the element out).
        root("""
                {"renders":[
                  {"image":{"parent":"builtin/image","image":"customloadingscreen:pixel.png","colour":"0xff000000 | paint",
                            "position":{"width":"screen_width","height":"screen_height"}}}
                ],"variables":{"paint":"(forge_progress_bar_count() == 2 && forge_progress_bar_title(0) == 'Mod Loading' ? 0xff0000 : 0) | (forge_progress_bar_message(1) == 'Second' && forge_progress_bar_title(2) == 'Invalid Index' && forge_progress_bar_message(-1) == 'Invalid Index' ? 0x00ff00 : 0) | (forge_progress_bar_percent(1) == 0.25 && forge_progress_bar_percent(0) == 0.5 && forge_progress_bar_percent(2) == 0 ? 0x0000ff : 0)"}}
                """);
        BufferedImage source = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 0xffffffff);
        Path pixel = game.resolve("resources/customloadingscreen/pixel.png");
        Files.createDirectories(pixel.getParent());
        ImageIO.write(source, "png", pixel.toFile());
        ClsSplash.ProgressBars bars = new ClsSplash.ProgressBars();
        bars.add("Mod Loading", "First", 1, 2);
        bars.add("Inner", "Second", 1, 4);
        BufferedImage with = load().render(100, 100, 1, false, bars.snapshot(1.0));
        assertEquals(0xffffffff, with.getRGB(0, 0), "all three checks hold with two bars");
        // No bars reported: count is 0 and every index is out of range, so all three checks fail.
        BufferedImage without = load().render(100, 100, 1, false, progress("Loading"));
        assertEquals(0xff000000, without.getRGB(0, 0), "no bars: no check holds");
    }

    @Test
    void aMalformedFieldTypeSkipsThatElementInsteadOfDisablingTheSplash() throws IOException {
        // getAsString throws UnsupportedOperationException on an object, which no catch listed, so
        // one such element disabled the whole splash instead of being skipped like other bad ones.
        root("""
                {"renders":[
                  {"parent":{}},
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png","position_type":{}},
                  {"parent":"builtin/image","image":{}},
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png","offset_pos":null},
                  {"parent":["builtin/image","x"],"image":"customloadingscreen:pixel.png"},
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png","colour":"0xffff0000",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"factories":[{"parent":{}}]}
                """);
        BufferedImage source = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 0xffffffff);
        Path pixel = game.resolve("resources/customloadingscreen/pixel.png");
        Files.createDirectories(pixel.getParent());
        ImageIO.write(source, "png", pixel.toFile());
        ClsSplash splash = load();
        assertTrue(splash != null && splash.enabled(), "the splash survives its malformed elements");
        assertEquals(0xffff0000, frame(splash).getRGB(0, 0), "the one valid element still renders");
    }

    private BufferedImage frame(ClsSplash splash) {
        return splash.render(100, 100, 1, false, progress("Loading"));
    }

    private static ClsSplash.Progress progress(String status) {
        return new ClsSplash.Progress(status, "example", .5, 1);
    }
}
