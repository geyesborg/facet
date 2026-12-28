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
 * Text {@code scale} (#5997 slice 2a): a {@code builtin/text}
 * render's documented {@code scale} (default 1) was silently
 * ignored, so scaled text drew at the unscaled size and its offset
 * anchor used the unscaled width and height. The scale is now an
 * expression like the other numeric fields, the glyphs draw scaled
 * about the element position, and the offset anchor uses the scaled
 * size. A non-positive or non-finite scale refuses just that
 * element with the capped warning, leaving later elements and the
 * graphics transform untouched; {@code scale} on an image render is
 * not a documented field and stays ignored there.
 */
class ClsScreenTextScaleContractTest {
    @TempDir Path game;

    @Test
    void scaleDrawsGlyphsAtTheScaledSize() throws IOException {
        // The font sheet is fully opaque, so "HH" at scale 1 is a
        // 17x8 box (two 8px glyphs, 9px advance) at the position.
        // Scale 2 doubles both dimensions from the same origin,
        // whether written as an expression or a plain number, and
        // scale 0.5 halves the height.
        font();
        int[] plain = box(render(text("\"position\":{\"x\":\"10\",\"y\":\"10\"}")));
        assertArrayEquals(new int[] {10, 10, 26, 17}, plain, "unscaled text box");
        int[] doubled = box(render(text(
                "\"scale\":\"1 + 1\",\"position\":{\"x\":\"10\",\"y\":\"10\"}")));
        assertArrayEquals(new int[] {10, 10, 43, 25}, doubled,
                "expression scale 2 doubles the box from the same origin");
        int[] numeric = box(render(text(
                "\"scale\":2,\"position\":{\"x\":\"10\",\"y\":\"10\"}")));
        assertArrayEquals(doubled, numeric, "numeric scale 2 matches expression scale");
        int[] halved = box(render(text(
                "\"scale\":\"0.5\",\"position\":{\"x\":\"10\",\"y\":\"10\"}")));
        assertEquals(10, halved[0], "halved text keeps the origin");
        assertEquals(4, halved[3] - halved[1] + 1, "scale 0.5 halves the height");
        assertTrue(halved[2] - halved[0] < plain[2] - plain[0],
                "scale 0.5 narrows the box");
    }

    @Test
    void offsetAnchorUsesTheScaledSize() throws IOException {
        // Centered scaled text: the offset anchor subtracts half the
        // scaled width (36) and height (16), so the box centers on
        // the screen instead of sitting down and to the right.
        font();
        int[] centered = box(render(text(
                "\"scale\":\"2\",\"position_type\":\"CENTER\"")));
        assertArrayEquals(new int[] {32, 42, 65, 57}, centered,
                "center anchor accounts for the scaled size");
        // A factory element is the same Element route: its scaled
        // text draws at the scaled size too.
        root("""
                {"renders":[],"factories":[
                  {"parent":"builtin/change","change":"1",
                   "to_create":{"parent":"builtin/text","text":"'HH'",
                     "image":"customloadingscreen:font.png","colour":"0xffffffff",
                     "shadow":"0","scale":"3","position":{"x":"10","y":"10"}}}]}
                """);
        int[] factory = box(frame(load(), 1));
        assertArrayEquals(new int[] {10, 10, 60, 33}, factory,
                "factory text scale 3 triples the box");
    }

    @Test
    void invalidScaleRefusesOnlyThatElement() throws IOException {
        // Zero, negative and non-finite scales warn and skip just
        // that element; the image band and the following unscaled
        // text still draw, at the unscaled size, proving the
        // transform was not left scaled. An image render carrying a
        // scale field still draws: scale is a text field.
        font();
        pixel();
        root("""
                {"renders":[
                  {"parent":"builtin/text","text":"'HH'",
                   "image":"customloadingscreen:font.png","colour":"0xffffffff",
                   "shadow":"0","scale":"0","position":{"x":"10","y":"10"}},
                  {"parent":"builtin/text","text":"'HH'",
                   "image":"customloadingscreen:font.png","colour":"0xffffffff",
                   "shadow":"0","scale":"-2","position":{"x":"10","y":"30"}},
                  {"parent":"builtin/text","text":"'HH'",
                   "image":"customloadingscreen:font.png","colour":"0xffffffff",
                   "shadow":"0","scale":"1e308 * 10","position":{"x":"10","y":"50"}},
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff00ff00","scale":"0",
                   "position":{"y":"80","width":"screen_width","height":"10"}},
                  {"parent":"builtin/text","text":"'HH'",
                   "image":"customloadingscreen:font.png","colour":"0xffffffff",
                   "shadow":"0","position":{"x":"10","y":"60"}}
                ]}
                """);
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused elements");
            assertEquals(0xff000000, frame.getRGB(15, 14), "zero scale draws nothing");
            assertEquals(0xff000000, frame.getRGB(15, 34), "negative scale draws nothing");
            assertEquals(0xff000000, frame.getRGB(15, 54), "non-finite scale draws nothing");
            assertEquals(0xff00ff00, frame.getRGB(50, 85),
                    "image render ignores the text scale field");
            assertEquals(0xffffffff, frame.getRGB(15, 64),
                    "following unscaled text still draws");
            assertEquals(0xff000000, frame.getRGB(40, 64),
                    "following text is not left scaled");
        });
        assertTrue(output.contains("text scale must be a positive number"), output);
        assertTrue(output.contains("expected a finite number"), output);
    }

    private String text(String extra) {
        return """
                {"renders":[{"parent":"builtin/text","text":"'HH'",
                  "image":"customloadingscreen:font.png","colour":"0xffffffff",
                  "shadow":"0",%s}]}
                """.formatted(extra);
    }

    private BufferedImage render(String config) throws IOException {
        root(config);
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "screen renders");
        return frame;
    }

    /** Inclusive bounding box of the non-black pixels, or null. */
    private int[] box(BufferedImage frame) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = -1, maxY = -1;
        for (int y = 0; y < frame.getHeight(); y++) {
            for (int x = 0; x < frame.getWidth(); x++) {
                if (frame.getRGB(x, y) != 0xff000000) {
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        assertTrue(maxX >= 0, "something drew");
        return new int[] {minX, minY, maxX, maxY};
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

    private void font() throws IOException {
        BufferedImage sheet = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 128; y++) {
            for (int x = 0; x < 128; x++) sheet.setRGB(x, y, 0xffffffff);
        }
        Path font = game.resolve("resources/customloadingscreen/font.png");
        Files.createDirectories(font.getParent());
        ImageIO.write(sheet, "png", font.toFile());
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
