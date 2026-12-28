package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * RenderingPart reference resolution (#5997 slice 1f): a
 * {@code renders} or factory {@code to_create} entry string is a
 * RenderingPart reference, which CLS resolves under the
 * {@code imagemeta} folder, with a direct Render reference under
 * {@code image} as the documented exception. Facet only tried
 * {@code image}, so a pack's RenderingPart file was reported missing
 * and the element skipped. The {@code imagemeta} file now wins when
 * both folders hold the name, a broken {@code imagemeta} file warns
 * naming the reference instead of falling through to {@code image},
 * and a wrapper's {@code image} string stays a Render reference
 * under {@code image} only.
 */
class ClsScreenPartReferenceContractTest {
    @TempDir Path game;

    @Test
    void imagemetaDrawsAndDirectRenderFallbackStillDraws() throws IOException {
        // Bare and namespace/slash RenderingPart references under
        // imagemeta paint the outer bands; the middle band is a
        // direct Render reference that exists only under image. A
        // full-screen RenderingPart whose own should_render is false
        // must not paint over any band.
        write("resources/customloadingscreen/imagemeta/left.json", part("0xffff0000", "0"));
        write("resources/customloadingscreen/image/mid.json",
                band("0xff00ff00", "screen_width / 3"));
        write("resources/example/imagemeta/right.json",
                part("0xffffff00", "screen_width * 2 / 3"));
        write("resources/customloadingscreen/imagemeta/gated.json", """
                {"image":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                  "colour":"0xffff00ff",
                  "position":{"width":"screen_width","height":"screen_height"}},
                 "should_render":"0"}
                """);
        root("""
                {"renders":["left", "mid", "example/right", "gated"]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "referenced parts render");
        assertEquals(0xffff0000, frame.getRGB(16, 50), "bare imagemeta reference draws");
        assertEquals(0xff00ff00, frame.getRGB(50, 50),
                "direct Render reference under image still draws");
        assertEquals(0xffffff00, frame.getRGB(83, 50),
                "namespace/slash imagemeta reference draws");
    }

    @Test
    void imagemetaWinsOverSameNamedImageAndBrokenPartDoesNotFallThrough()
            throws IOException {
        // Both folders hold "dual": the RenderingPart under
        // imagemeta is the element, not the Render under image.
        // "broken" is malformed under imagemeta with a valid Render
        // under image: the warning names the reference and the valid
        // Render does not silently take its place. A wrapper image
        // string naming a part that exists only under imagemeta is a
        // Render reference, so it stays missing.
        write("resources/customloadingscreen/imagemeta/dual.json", part("0xffff0000", "0"));
        write("resources/customloadingscreen/image/dual.json", """
                {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                 "colour":"0xff0000ff",
                 "position":{"width":"screen_width","height":"screen_height"}}
                """);
        write("resources/customloadingscreen/imagemeta/broken.json", "{");
        write("resources/customloadingscreen/image/broken.json", """
                {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                 "colour":"0xff00ff00",
                 "position":{"x":"screen_width / 3","width":"screen_width / 3",
                             "height":"screen_height"}}
                """);
        write("resources/customloadingscreen/imagemeta/onlypart.json",
                part("0xffffff00", "screen_width * 2 / 3"));
        root("""
                {"renders":["dual", "broken", {"image":"onlypart"}]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused elements");
            assertEquals(0xffff0000, frame.getRGB(16, 50),
                    "imagemeta part wins over the same-named image Render");
            assertEquals(0xff000000, frame.getRGB(50, 50),
                    "broken imagemeta part does not fall through to image");
            assertEquals(0xff000000, frame.getRGB(83, 50),
                    "wrapper image string does not resolve under imagemeta");
        });
        assertTrue(output.contains("render reference broken ignored"), output);
        assertTrue(output.contains("missing render onlypart"), output);
    }

    @Test
    void factoryPartReferenceChainsAndRefusalsNameTheReference() throws IOException {
        // A factory to_create entry string is a RenderingPart
        // reference too, and a part file may chain to another part
        // reference. A missing part and a self-referencing part warn
        // naming the reference and the rest still loads.
        write("resources/customloadingscreen/imagemeta/chain.json",
                "\"customloadingscreen:inner\"");
        write("resources/customloadingscreen/imagemeta/inner.json", part("0xff00ff00", "0"));
        write("resources/customloadingscreen/imagemeta/loop.json", "\"loop\"");
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff0000ff",
                   "position":{"width":"screen_width","height":"screen_height"}},
                  "nope",
                  "loop"
                ],"factories":[
                  {"parent":"builtin/change","change":"1","to_create":["chain"]}
                ]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused elements");
            assertEquals(0xff00ff00, frame.getRGB(16, 50),
                    "factory part reference chain draws");
            assertEquals(0xff0000ff, frame.getRGB(83, 50), "inline render still draws");
        });
        assertTrue(output.contains("missing render nope"), output);
        assertTrue(output.contains("render reference cycle or chain too deep: loop"), output);
    }

    private String part(String colour, String x) {
        return """
                {"image":%s,"should_render":"1"}
                """.formatted(band(colour, x));
    }

    private String band(String colour, String x) {
        return """
                {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                 "colour":"%s",
                 "position":{"x":"%s","width":"screen_width / 3","height":"screen_height"}}
                """.formatted(colour, x);
    }

    private interface Body {
        void run() throws IOException;
    }

    private String capture(Body body) throws IOException {
        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        try {
            System.setOut(new java.io.PrintStream(buffer, true, java.nio.charset.StandardCharsets.UTF_8));
            body.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private void pixel() throws IOException {
        BufferedImage source = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 0xffffffff);
        Path pixel = game.resolve("resources/customloadingscreen/pixel.png");
        Files.createDirectories(pixel.getParent());
        ImageIO.write(source, "png", pixel.toFile());
    }

    private void root(String json) throws IOException {
        write("config/customloadingscreen.cfg", "S:screen_config=config/example");
        write("config/customloadingscreen/example.json", json);
    }

    private Path write(String path, String content) throws IOException {
        Path file = game.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    private ClsSplash load() {
        return ClsSplash.load(game, "en_us", (namespace, path) -> null);
    }

    private BufferedImage frame(ClsSplash splash, double seconds) {
        assertNotNull(splash, "splash loads");
        return splash.render(100, 100, 1, false, new ClsSplash.Progress("Loading", "example", .5, seconds));
    }
}
