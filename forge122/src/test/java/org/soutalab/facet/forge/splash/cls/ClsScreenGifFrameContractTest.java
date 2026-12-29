package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Animated image {@code frame}/{@code loop} (#5997 slice 3b): a
 * {@code builtin/image} whose image is a GIF decodes every frame
 * under the existing decoded-pixel budget (frame count capped
 * like the slideshow's slides), {@code frame} (default
 * {@code time}) selects the frame with a scoped
 * {@code frame_count} like the slideshow slice, and {@code loop}
 * (default true) wraps the index both ways instead of clamping
 * to the first/last frame. Before this slice only frame 0 was
 * decoded, so a GIF was a still and both fields were silently
 * ignored. A still image is unchanged: one frame, and
 * {@code frame}/{@code loop} are never evaluated for it.
 * {@code builtin/panorama} and {@code instructions} stay for
 * later slices.
 */
class ClsScreenGifFrameContractTest {
    @TempDir Path game;

    @Test
    void frameSelectsTheAnimationFrameAndLoopWrapsByDefault() throws IOException {
        gif("anim.gif", 0xffff0000, 0xff00ff00, 0xff0000ff);
        assertEquals(0xffff0000, centre(show("\"frame\":\"0\"")), "frame 0 is the first frame");
        assertEquals(0xff00ff00, centre(show("\"frame\":\"1\"")), "frame 1 is the second frame");
        assertEquals(0xff0000ff, centre(show("\"frame\":\"1 + 1\"")),
                "frame is an expression, so 1 + 1 is the third frame");
        assertEquals(0xff00ff00, centre(show("\"frame\":\"1.9\"")),
                "a fractional frame floors to its frame");
        assertEquals(0xff00ff00, centre(show("\"frame\":\"4\"")),
                "loop defaults on, so a frame past the end wraps");
        assertEquals(0xff0000ff, centre(show("\"frame\":\"-1\"")),
                "looping wraps a negative frame to the last frame");
        assertEquals(0xff0000ff, centre(show("\"frame\":\"2147483648\"")),
                "a finite frame past 2^31 wraps by its true remainder, not Integer.MAX_VALUE");
        assertEquals(0xff0000ff, centre(show("\"frame\":\"frame_count - 1\"")),
                "frame_count is the decoded frame count inside frame");
        // No frame field defaults to time: at 1.2 seconds the
        // second frame shows, and it keeps cycling.
        root(show(""));
        assertEquals(0xffff0000, frame(load(), 0).getRGB(50, 50),
                "default frame at time 0 is the first frame");
        assertEquals(0xff00ff00, frame(load(), 1.2).getRGB(50, 50),
                "default frame follows time to the second frame");
        assertEquals(0xffff0000, frame(load(), 3.2).getRGB(50, 50),
                "default frame wraps after one full cycle of time");
    }

    @Test
    void loopFalseClampsToTheFirstAndLastFrame() throws IOException {
        gif("anim.gif", 0xffff0000, 0xff00ff00, 0xff0000ff);
        assertEquals(0xff0000ff, centre(show("\"frame\":\"99\",\"loop\":\"false\"")),
                "without loop a frame past the end holds the last frame");
        assertEquals(0xffff0000, centre(show("\"frame\":\"-5\",\"loop\":\"false\"")),
                "without loop a negative frame is the first frame");
        assertEquals(0xff00ff00, centre(show("\"frame\":\"1\",\"loop\":\"false\"")),
                "an in-range frame is unaffected by loop");
        assertEquals(0xff0000ff, centre(show("\"frame\":\"99\",\"loop\":\"frame_count < 3\"")),
                "loop is an expression and sees the scoped frame_count");
        root(show("\"loop\":\"false\""));
        assertEquals(0xff0000ff, frame(load(), 9).getRGB(50, 50),
                "default frame without loop holds the last frame instead of cycling");
    }

    @Test
    void stillImageIgnoresFrameAndLoopEntirely() throws IOException {
        colour("pixel.png", 0xff00ff00);
        root("""
                {"renders":[{"parent":"builtin/image",
                  "image":"customloadingscreen:pixel.png",
                  "frame":"unknown_variable + 1","loop":"unknown_variable",
                  "position":{"width":"screen_width","height":"screen_height"}}]}
                """);
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders");
            assertEquals(0xff00ff00, frame.getRGB(50, 50),
                    "a still image draws its one frame whatever frame/loop say");
        });
        assertFalse(output.contains("unknown variable"), output);
    }

    @Test
    void frameCountIsScopedAndNonFiniteFrameRefusesJustThatElement() throws IOException {
        gif("anim.gif", 0xffff0000, 0xff00ff00, 0xff0000ff);
        colour("pixel.png", 0xffffffff);
        root("""
                {"variables":{"frame_count":"1"},
                 "renders":[{"parent":"builtin/image",
                   "image":"customloadingscreen:anim.gif","frame":"frame_count - 1",
                   "position":{"width":"screen_width","height":"screen_height"}}]}
                """);
        assertEquals(0xff0000ff, frame(load(), 1).getRGB(50, 50),
                "scoped frame_count shadows the user variable inside frame");
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:anim.gif",
                   "frame":"1e308 * 10",
                   "position":{"width":"screen_width","height":"screen_height"}},
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff00ff00",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ]}
                """);
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused element");
            assertEquals(0xff00ff00, frame.getRGB(50, 50),
                    "the following element still draws");
        });
        assertTrue(output.contains("expected a finite number"), output);
    }

    @Test
    void missingImageAndFrameBudgetWarnByNameAndSkipJustThatElement() throws IOException {
        colour("pixel.png", 0xffffffff);
        gif("many.gif", new int[1001]);
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:nope.gif",
                   "frame":"0","position":{"width":"screen_width","height":"screen_height"}},
                  {"parent":"builtin/image","image":"customloadingscreen:many.gif",
                   "frame":"0","position":{"width":"screen_width","height":"screen_height"}},
                  {"parent":"builtin/panorama","image":"customloadingscreen:pixel.png",
                   "position":{"width":"screen_width","height":"screen_height"}},
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff00ff00",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ]}
                """);
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused elements");
            assertEquals(0xff00ff00, frame.getRGB(50, 50),
                    "the valid element after them still draws");
        });
        assertTrue(output.contains("missing image customloadingscreen:nope.gif"), output);
        assertTrue(output.contains("image frame budget"), output);
        assertTrue(output.contains("unsupported render parent: builtin/panorama"), output);
    }

    @Test
    void everyEntryRouteDrawsTheAnimation() throws IOException {
        gif("anim.gif", 0xffff0000, 0xff00ff00, 0xff0000ff);
        write("resources/customloadingscreen/imagemeta/anim.json",
                "{\"parent\":\"builtin/image\","
                        + "\"image\":\"customloadingscreen:anim.gif\",\"frame\":\"0\","
                        + "\"loop\":\"false\","
                        + "\"position\":{\"width\":\"screen_width\","
                        + "\"height\":\"screen_height\"}}");
        root("""
                {"renders":[{"should_render":"true","image":
                  {"parent":"builtin/image","image":"customloadingscreen:anim.gif",
                   "frame":"1","position":{"width":"screen_width","height":"screen_height"}}}]}
                """);
        assertEquals(0xff00ff00, frame(load(), 1).getRGB(50, 50),
                "wrapper inline animated image draws");
        root("""
                {"renders":[],"factories":[
                  {"parent":"builtin/change","change":"1",
                   "to_create":{"parent":"builtin/image",
                     "image":"customloadingscreen:anim.gif","frame":"2",
                     "position":{"width":"screen_width","height":"screen_height"}}}]}
                """);
        assertEquals(0xff0000ff, frame(load(), 1).getRGB(50, 50),
                "factory animated image draws");
        root("""
                {"renders":[{"parent":"anim","frame":"99"}]}
                """);
        assertEquals(0xff0000ff, frame(load(), 1).getRGB(50, 50),
                "parent reference inherits loop false, child frame wins and clamps");
    }

    private int centre(String config) throws IOException {
        root(config);
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "screen renders");
        return frame.getRGB(50, 50);
    }

    private String show(String extra) {
        return """
                {"renders":[{"parent":"builtin/image",
                  "image":"customloadingscreen:anim.gif",%s
                  "position":{"width":"screen_width","height":"screen_height"}}]}
                """.formatted(extra.isEmpty() ? "" : extra + ",");
    }

    private void gif(String name, int... colours) throws IOException {
        Path file = game.resolve("resources/customloadingscreen/" + name);
        Files.createDirectories(file.getParent());
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (var out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            for (int rgb : colours) {
                BufferedImage source = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
                for (int y = 0; y < 2; y++) {
                    for (int x = 0; x < 2; x++) source.setRGB(x, y, rgb);
                }
                writer.writeToSequence(new IIOImage(source, null, null), null);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
    }

    private void colour(String name, int rgb) throws IOException {
        BufferedImage source = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, rgb);
        Path file = game.resolve("resources/customloadingscreen/" + name);
        Files.createDirectories(file.getParent());
        ImageIO.write(source, "png", file.toFile());
    }

    private interface Body {
        void run() throws IOException;
    }

    private String capture(Body body) throws IOException {
        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        try {
            System.setOut(new java.io.PrintStream(buffer, true,
                    java.nio.charset.StandardCharsets.UTF_8));
            body.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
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
        return splash.render(100, 100, 1, false,
                new ClsSplash.Progress("Loading", "example", .5, seconds));
    }
}
