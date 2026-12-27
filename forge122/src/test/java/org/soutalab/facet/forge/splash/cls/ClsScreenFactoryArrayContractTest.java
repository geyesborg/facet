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
 * Array {@code to_create} (#5997 slice 1c): a {@code builtin/change}
 * factory's documented {@code to_create} is one RenderingPart or an
 * array of them. The array form used to be rejected and the whole
 * factory skipped; each entry now takes the single form's element
 * route and draws in array order for each history item, an invalid
 * entry warns and is skipped, and an array with no valid entry still
 * refuses the factory.
 */
class ClsScreenFactoryArrayContractTest {
    @TempDir Path game;

    @Test
    void arrayEntriesDrawInOrderForEachHistoryItem() throws IOException {
        // The second entry is a reference string resolved through the
        // image folder, the third a wrapper whose should_render is
        // false; the wrapper must not paint over the first two.
        write("resources/customloadingscreen/image/stripe.json", """
                {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                 "colour":"0xff000000 | paint",
                 "position":{"x":"screen_width / 2","width":"screen_width / 2",
                             "height":"screen_height"}}
                """);
        root("""
                {"renders":[],"factories":[
                  {"parent":"builtin/change","change":"1",
                   "variables":{"paint":"0x00ff00"},
                   "to_create":[
                     {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                      "colour":"0xffff0000",
                      "position":{"width":"screen_width","height":"screen_height"}},
                     "stripe",
                     {"should_render":"false","image":
                       {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                        "colour":"0xff0000ff",
                        "position":{"width":"screen_width","height":"screen_height"}}}
                   ]}
                ]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "array to_create factory renders");
        assertEquals(0xffff0000, frame.getRGB(25, 50), "first entry draws");
        assertEquals(0xff00ff00, frame.getRGB(75, 50),
                "reference entry draws after it, with the factory local applied");
    }

    @Test
    void invalidEntryWarnsAndTheRestOfTheFactoryStillDraws() throws IOException {
        root("""
                {"renders":[],"factories":[
                  {"parent":"builtin/change","change":"1",
                   "to_create":[
                     {"parent":"builtin/slideshow"},
                     {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                      "colour":"0xff00ff00",
                      "position":{"width":"screen_width","height":"screen_height"}}
                   ]}
                ]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "factory renders despite the invalid entry");
            assertEquals(0xff00ff00, frame.getRGB(50, 50), "valid entry draws");
        });
        assertTrue(output.contains("unsupported render parent"), output);
    }

    @Test
    void emptyOrAllInvalidArrayStillRefusesTheFactory() throws IOException {
        pixel();
        String output = capture(() -> {
            root("""
                    {"renders":[
                      {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                       "colour":"0xffff0000",
                       "position":{"width":"screen_width","height":"screen_height"}}
                    ],"factories":[
                      {"parent":"builtin/change","change":"1","to_create":[]},
                      {"parent":"builtin/change","change":"1",
                       "to_create":[{"parent":"builtin/slideshow"}]}
                    ]}
                    """);
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused factories");
            assertEquals(0xffff0000, frame.getRGB(50, 50));
        });
        assertTrue(output.contains("no valid to_create elements"), output);
    }

    @Test
    void singleObjectFormStillDraws() throws IOException {
        root("""
                {"renders":[],"factories":[
                  {"parent":"builtin/change","change":"1",
                   "to_create":
                     {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                      "colour":"0xff0000ff",
                      "position":{"width":"screen_width","height":"screen_height"}}}
                ]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "single to_create factory renders");
        assertEquals(0xff0000ff, frame.getRGB(50, 50));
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
