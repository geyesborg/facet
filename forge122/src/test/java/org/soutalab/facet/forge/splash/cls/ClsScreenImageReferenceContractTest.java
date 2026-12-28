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
 * Reference-string {@code image} (#5997 slice 1e): a RenderingPart
 * wrapper's {@code image} may be a reference string resolved under
 * the {@code image} folder. The string form used to throw and the
 * element was skipped; the referenced Render now reads through the
 * same route as a top-level render reference, every wrapper
 * {@code should_render} along the way applies, a missing, invalid or
 * cyclic reference warns naming it and is skipped, and the inline
 * forms are unchanged.
 */
class ClsScreenImageReferenceContractTest {
    @TempDir Path game;

    @Test
    void referencedImageDrawsAndWrapperConditionApplies() throws IOException {
        // Bare, namespaced and namespace/slash spellings of references
        // under the image folder, each painting its own band; the
        // middle one goes through a chained reference string. A
        // full-screen referenced image whose wrapper condition is
        // false must not paint over any band.
        write("resources/customloadingscreen/image/left.json", band("0xffff0000", "0"));
        write("resources/customloadingscreen/image/mid.json", "\"customloadingscreen:inner\"");
        write("resources/customloadingscreen/image/inner.json",
                band("0xff00ff00", "screen_width / 3"));
        write("resources/example/image/right.json", band("0xffffff00", "screen_width * 2 / 3"));
        write("resources/customloadingscreen/image/full.json", """
                {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                 "colour":"0xffff00ff",
                 "position":{"width":"screen_width","height":"screen_height"}}
                """);
        root("""
                {"renders":[
                  {"image":"left","should_render":"1"},
                  {"image":"customloadingscreen:mid"},
                  {"image":"example/right"},
                  {"image":"full","should_render":"0"}
                ]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "referenced images render");
        assertEquals(0xffff0000, frame.getRGB(16, 50), "bare reference draws");
        assertEquals(0xff00ff00, frame.getRGB(50, 50), "chained namespaced reference draws");
        assertEquals(0xffffff00, frame.getRGB(83, 50), "namespace/slash reference draws");
    }

    @Test
    void referencedWrapperConditionAlsoApplies() throws IOException {
        // A referenced file may hold a RenderingPart with its own
        // should_render; it and the outer wrapper's condition must
        // both hold, in either order. The middle band is the positive
        // control proving the reference route itself draws.
        write("resources/customloadingscreen/image/gated.json", """
                {"image":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                  "colour":"0xffff0000",
                  "position":{"width":"screen_width / 3","height":"screen_height"}},
                 "should_render":"0"}
                """);
        write("resources/customloadingscreen/image/open.json", """
                {"image":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                  "colour":"0xffff0000",
                  "position":{"x":"screen_width * 2 / 3","width":"screen_width / 3",
                              "height":"screen_height"}},
                 "should_render":"1"}
                """);
        write("resources/customloadingscreen/image/mid.json",
                band("0xff00ff00", "screen_width / 3"));
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff0000ff",
                   "position":{"width":"screen_width","height":"screen_height"}},
                  {"image":"gated","should_render":"1"},
                  {"image":"mid"},
                  {"image":"open","should_render":"0"}
                ]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "screen renders");
        assertEquals(0xff0000ff, frame.getRGB(16, 50),
                "inner condition false keeps the band unpainted");
        assertEquals(0xff00ff00, frame.getRGB(50, 50), "plain reference draws");
        assertEquals(0xff0000ff, frame.getRGB(83, 50),
                "outer condition false keeps the band unpainted");
    }

    @Test
    void missingOrCyclicReferenceWarnsAndTheRestStillLoads() throws IOException {
        write("resources/customloadingscreen/image/loop.json", "\"loop\"");
        write("resources/customloadingscreen/image/loop2.json", "\"loop2\"");
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff0000ff",
                   "position":{"width":"screen_width","height":"screen_height"}},
                  {"image":"nope"},
                  {"image":"loop"},
                  "loop2"
                ]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused elements");
            assertEquals(0xff0000ff, frame.getRGB(50, 50));
        });
        assertTrue(output.contains("missing render nope"), output);
        assertTrue(output.contains("render reference cycle or chain too deep: loop"), output);
        assertTrue(output.contains("render reference cycle or chain too deep: loop2"), output);
    }

    @Test
    void invalidReferenceWarningsNameTheReference() throws IOException {
        // Resolution, JSON read, non-object and unsupported-render
        // failures must name the reference that failed, as factory
        // reference warnings do. A chained reference names the
        // failing link.
        write("resources/customloadingscreen/image/broken.json", "{");
        write("resources/customloadingscreen/image/notobject.json", "[1,2]");
        write("resources/customloadingscreen/image/chain.json", "\"broken2\"");
        write("resources/customloadingscreen/image/broken2.json", "{");
        write("resources/customloadingscreen/image/slides.json",
                "{\"parent\":\"builtin/slideshow\"}");
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff0000ff",
                   "position":{"width":"screen_width","height":"screen_height"}},
                  {"image":"../escape"},
                  {"image":"broken"},
                  {"image":"notobject"},
                  {"image":"chain"},
                  {"image":"slides"}
                ]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused elements");
            assertEquals(0xff0000ff, frame.getRGB(50, 50));
        });
        assertTrue(output.contains("render reference ../escape ignored"), output);
        assertTrue(output.contains("render reference broken ignored"), output);
        assertTrue(output.contains("render reference notobject ignored"), output);
        assertTrue(output.contains("render reference broken2 ignored"), output);
        assertTrue(output.contains("render reference slides ignored"), output);
    }

    @Test
    void inlineAndTopLevelFormsStillDraw() throws IOException {
        // Boundaries that already worked: an inline wrapper image, a
        // top-level render reference string, and a factory array
        // entry whose image is a reference string.
        write("resources/customloadingscreen/image/mid.json",
                band("0xff00ff00", "screen_width / 3"));
        write("resources/customloadingscreen/image/right.json",
                band("0xffffff00", "screen_width * 2 / 3"));
        root("""
                {"renders":[
                  {"image":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                    "colour":"0xffff0000",
                    "position":{"width":"screen_width / 3","height":"screen_height"}},
                   "should_render":"1"},
                  "mid"
                ],"factories":[
                  {"parent":"builtin/change","change":"1","to_create":[{"image":"right"}]}
                ]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "inline and referenced forms render");
        assertEquals(0xffff0000, frame.getRGB(16, 50), "inline wrapper image draws");
        assertEquals(0xff00ff00, frame.getRGB(50, 50), "top-level reference draws");
        assertEquals(0xffffff00, frame.getRGB(83, 50),
                "factory array entry reference draws");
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
