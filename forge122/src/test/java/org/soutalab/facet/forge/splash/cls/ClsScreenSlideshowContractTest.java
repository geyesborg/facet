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
 * Slideshow render (#5997 slice 3a): {@code builtin/slideshow}
 * inherits the image fields except {@code loop}, replaces every
 * {@code #} in {@code image} with the slide index (0..999, stopping
 * at the first missing slide after a skipped missing 0), and
 * redefines {@code frame} as that index, defaulting to {@code time}
 * as for image. It was refused as {@code unsupported render parent}
 * and the element skipped. The frame expression sees a scoped
 * {@code frame_count} (the loaded slide count, as the shipped CLS
 * sample's {@code slideshow_frame(transition_duration, frame_count)}
 * needs); a positive index past the end wraps, a negative index is
 * the first slide. A pattern with no loadable slide warns naming the
 * pattern and skips just that element; {@code builtin/panorama}
 * stays refused by name for its own slice.
 */
class ClsScreenSlideshowContractTest {
    @TempDir Path game;

    @Test
    void frameSelectsTheSlideByIndex() throws IOException {
        slides();
        assertEquals(0xffff0000, centre(show("\"frame\":\"0\"")), "frame 0 is the first slide");
        assertEquals(0xff00ff00, centre(show("\"frame\":\"1\"")), "frame 1 is the second slide");
        assertEquals(0xff0000ff, centre(show("\"frame\":\"1 + 1\"")),
                "frame is an expression, so 1 + 1 is the third slide");
        assertEquals(0xff00ff00, centre(show("\"frame\":\"1.9\"")),
                "a fractional frame floors to its slide");
        assertEquals(0xff00ff00, centre(show("\"frame\":\"4\"")),
                "a frame past the end wraps to the next cycle");
        assertEquals(0xffff0000, centre(show("\"frame\":\"99\"")),
                "99 wraps through 3 slides back to the first");
        assertEquals(0xff0000ff, centre(show("\"frame\":\"2147483648\"")),
                "a finite frame past 2^31 wraps by its true remainder, not Integer.MAX_VALUE");
        assertEquals(0xffff0000, centre(show("\"frame\":\"-5\"")),
                "a negative frame is the first slide, not a wrap");
        assertEquals(0xff0000ff, centre(show("\"frame\":\"frame_count - 1\"")),
                "frame_count is the loaded slide count inside frame");
        assertEquals(0xffff0000, centre(show("\"frame\":\"frame_count\"")),
                "frame_count itself wraps to the first slide");
        // No frame field defaults to time: at 1.2 seconds the
        // second slide shows, at 0 the first.
        root(show(""));
        assertEquals(0xffff0000, frame(load(), 0).getRGB(50, 50),
                "default frame at time 0 is the first slide");
        assertEquals(0xff00ff00, frame(load(), 1.2).getRGB(50, 50),
                "default frame follows time to the second slide");
        assertEquals(0xffff0000, frame(load(), 3.2).getRGB(50, 50),
                "default frame wraps after one full cycle of time");
        assertEquals(0xff00ff00, frame(load(), 4.2).getRGB(50, 50),
                "default frame keeps cycling instead of freezing");
    }

    @Test
    void frameCountIsScopedToTheFrameExpression() throws IOException {
        slides();
        colour("pixel.png", 0xffffffff);
        // A user variable of the same name must not move the scoped
        // count inside frame: frame_count - 1 is still the last slide.
        root("""
                {"variables":{"frame_count":"1"},
                 "renders":[{"parent":"builtin/slideshow",
                   "image":"customloadingscreen:slide#.png","frame":"frame_count - 1",
                   "position":{"width":"screen_width","height":"screen_height"}}]}
                """);
        assertEquals(0xff0000ff, frame(load(), 1).getRGB(50, 50),
                "scoped frame_count shadows the user variable inside frame");
        // And it must not leak: the following element has no
        // frame_count, so it is skipped and the slide stays.
        root("""
                {"renders":[
                  {"parent":"builtin/slideshow","image":"customloadingscreen:slide#.png",
                   "frame":"0","position":{"width":"screen_width","height":"screen_height"}},
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff00ff00",
                   "position":{"width":"frame_count * 100","height":"screen_height"}}
                ]}
                """);
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the leaking element");
            assertEquals(0xffff0000, frame.getRGB(50, 50),
                    "frame_count does not leak to later elements");
        });
        assertTrue(output.contains("unknown variable frame_count"), output);
    }

    @Test
    void loadingStopsAtTheFirstMissingSlideAfterZero() throws IOException {
        // gap0 is missing and skipped, so gap1/gap2 are the slides;
        // stop1 is missing, so stop2 never loads even though it
        // exists; a pattern without '#' is a single slide.
        colour("gap1.png", 0xff00ff00);
        colour("gap2.png", 0xff0000ff);
        colour("stop0.png", 0xffff0000);
        colour("stop2.png", 0xff0000ff);
        colour("single.png", 0xff00ff00);
        assertEquals(0xff00ff00, centre(showPattern("gap#.png", "\"frame\":\"0\"")),
                "missing index 0 is skipped, not the end");
        assertEquals(0xff0000ff, centre(showPattern("gap#.png", "\"frame\":\"1\"")),
                "the next loaded slide follows");
        assertEquals(0xffff0000, centre(showPattern("stop#.png", "\"frame\":\"1\"")),
                "loading stops at missing stop1, so frame 1 wraps to the one slide");
        assertEquals(0xff00ff00, centre(showPattern("single.png", "\"frame\":\"3\"")),
                "a pattern without '#' draws its one image");
    }

    @Test
    void missingSlideshowWarnsNamingThePatternAndSkipsJustThatElement()
            throws IOException {
        colour("pixel.png", 0xffffffff);
        root("""
                {"renders":[
                  {"parent":"builtin/slideshow","image":"customloadingscreen:nope#.png",
                   "frame":"0","position":{"width":"screen_width","height":"screen_height"}},
                  {"parent":"builtin/panorama","image":"customloadingscreen:pixel.png",
                   "position":{"width":"screen_width","height":"screen_height"}},
                  {"parent":"builtin/slideshow","image":"customloadingscreen:nope#.png",
                   "frame":"1e308 * 10","position":{"width":"screen_width","height":"screen_height"}},
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff00ff00",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ]}
                """);
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused elements");
            assertEquals(0xff00ff00, frame.getRGB(50, 50),
                    "the valid band after them still draws");
        });
        assertTrue(output.contains("missing slideshow image customloadingscreen:nope#.png"),
                output);
        assertTrue(output.contains("unsupported render parent: builtin/panorama"), output);
    }

    @Test
    void nonFiniteFrameRefusesJustThatElement() throws IOException {
        slides();
        colour("pixel.png", 0xffffffff);
        root("""
                {"renders":[
                  {"parent":"builtin/slideshow","image":"customloadingscreen:slide#.png",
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
    void everyEntryRouteDrawsTheSlideshow() throws IOException {
        slides();
        // Wrapper inline image, factory to_create, a parent
        // reference inheriting the slideshow fields (child frame
        // wins), and an alias file naming the builtin type.
        write("resources/customloadingscreen/imagemeta/show.json",
                "{\"parent\":\"builtin/slideshow\","
                        + "\"image\":\"customloadingscreen:slide#.png\",\"frame\":\"0\","
                        + "\"position\":{\"width\":\"screen_width\","
                        + "\"height\":\"screen_height\"}}");
        write("resources/customloadingscreen/imagemeta/alias.json",
                "\"builtin/slideshow\"");
        root("""
                {"renders":[{"should_render":"true","image":
                  {"parent":"builtin/slideshow","image":"customloadingscreen:slide#.png",
                   "frame":"1","position":{"width":"screen_width","height":"screen_height"}}}]}
                """);
        assertEquals(0xff00ff00, frame(load(), 1).getRGB(50, 50),
                "wrapper inline slideshow draws");
        root("""
                {"renders":[],"factories":[
                  {"parent":"builtin/change","change":"1",
                   "to_create":{"parent":"builtin/slideshow",
                     "image":"customloadingscreen:slide#.png","frame":"2",
                     "position":{"width":"screen_width","height":"screen_height"}}}]}
                """);
        assertEquals(0xff0000ff, frame(load(), 1).getRGB(50, 50),
                "factory slideshow draws");
        root("""
                {"renders":[{"parent":"show","frame":"2"}]}
                """);
        assertEquals(0xff0000ff, frame(load(), 1).getRGB(50, 50),
                "parent reference inherits the pattern, child frame wins");
        root("""
                {"renders":[{"parent":"alias","image":"customloadingscreen:slide#.png",
                  "frame":"1","position":{"width":"screen_width","height":"screen_height"}}]}
                """);
        assertEquals(0xff00ff00, frame(load(), 1).getRGB(50, 50),
                "alias file naming builtin/slideshow draws with child fields");
    }

    private int centre(String config) throws IOException {
        root(config);
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "screen renders");
        return frame.getRGB(50, 50);
    }

    private String show(String extra) {
        return showPattern("slide#.png", extra);
    }

    private String showPattern(String pattern, String extra) {
        return """
                {"renders":[{"parent":"builtin/slideshow",
                  "image":"customloadingscreen:%s",%s
                  "position":{"width":"screen_width","height":"screen_height"}}]}
                """.formatted(pattern, extra.isEmpty() ? "" : extra + ",");
    }

    private void slides() throws IOException {
        colour("slide0.png", 0xffff0000);
        colour("slide1.png", 0xff00ff00);
        colour("slide2.png", 0xff0000ff);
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
