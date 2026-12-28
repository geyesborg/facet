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
 * Factory references (#5997 slice 1d): an entry in the config
 * {@code factories} array may be a reference string resolved under
 * the {@code factory} folder. The string form used to throw and the
 * factory was skipped; the referenced Factory now reads through the
 * same {@code builtin/change} route as an inline entry, a missing or
 * cyclic reference warns and is skipped, and the inline form is
 * unchanged.
 */
class ClsScreenFactoryReferenceContractTest {
    @TempDir Path game;

    @Test
    void referencedFactoryDrawsWithItsLocals() throws IOException {
        // Bare, namespaced and namespace/slash spellings of references
        // under the factory folder, each painting its own band; the
        // middle one goes through a chained reference string and uses
        // a factory local for its colour.
        write("resources/customloadingscreen/factory/left.json", factory("0xffff0000", "0"));
        write("resources/customloadingscreen/factory/mid.json", "\"customloadingscreen:inner\"");
        write("resources/customloadingscreen/factory/inner.json", """
                {"parent":"builtin/change","change":"1",
                 "variables":{"paint":"0x00ff00"},
                 "to_create":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                  "colour":"0xff000000 | paint",
                  "position":{"x":"screen_width / 3","width":"screen_width / 3",
                              "height":"screen_height"}}}
                """);
        write("resources/example/factory/right.json", factory("0xff0000ff", "screen_width * 2 / 3"));
        root("""
                {"renders":[],"factories":["left","customloadingscreen:mid","example/right"]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "referenced factories render");
        assertEquals(0xffff0000, frame.getRGB(16, 50), "bare reference draws");
        assertEquals(0xff00ff00, frame.getRGB(50, 50),
                "chained namespaced reference draws with its factory local applied");
        assertEquals(0xff0000ff, frame.getRGB(83, 50), "namespace/slash reference draws");
    }

    @Test
    void missingOrCyclicReferenceWarnsAndTheRestStillLoads() throws IOException {
        write("resources/customloadingscreen/factory/loop.json", "\"loop\"");
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xffff0000",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"factories":["nope","loop"]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused factories");
            assertEquals(0xffff0000, frame.getRGB(50, 50));
        });
        assertTrue(output.contains("missing factory nope"), output);
        assertTrue(output.contains("factory reference cycle or chain too deep: loop"), output);
    }

    @Test
    void invalidReferenceWarningsNameTheReference() throws IOException {
        // Resolution, JSON read and object recovery failures must name
        // the reference that failed, as config-parent warnings do, so a
        // pack author with several factory entries can tell which one
        // was skipped. A chained reference names the failing link.
        write("resources/customloadingscreen/factory/broken.json", "{");
        write("resources/customloadingscreen/factory/notobject.json", "[1,2]");
        write("resources/customloadingscreen/factory/chain.json", "\"broken2\"");
        write("resources/customloadingscreen/factory/broken2.json", "{");
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xffff0000",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"factories":["../escape","broken","notobject","chain"]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused factories");
            assertEquals(0xffff0000, frame.getRGB(50, 50));
        });
        assertTrue(output.contains("factory reference ../escape ignored"), output);
        assertTrue(output.contains("factory reference broken ignored"), output);
        assertTrue(output.contains("factory reference notobject ignored"), output);
        assertTrue(output.contains("factory reference broken2 ignored"), output);
    }

    @Test
    void inlineFactoryStillDraws() throws IOException {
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
        assertNotNull(frame, "inline factory renders");
        assertEquals(0xff0000ff, frame.getRGB(50, 50));
    }

    private String factory(String colour, String x) {
        return """
                {"parent":"builtin/change","change":"1",
                 "to_create":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                  "colour":"%s",
                  "position":{"x":"%s","width":"screen_width / 3","height":"screen_height"}}}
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
