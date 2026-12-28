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
 * {@code parent} reference inheritance (#5997 slice 2c): a
 * RenderingPart's {@code parent} names another RenderingPart whose
 * fields are inherited, and a Render's {@code parent} references
 * another Render and inherits its type and fields. Facet refused
 * every non-builtin parent as unsupported and skipped the element.
 * Parent fields now merge under the child's, the child overriding
 * same names and nested objects merging field by field; chained
 * parents follow with the reference cap and cycle refusal, and a
 * missing or invalid parent warns naming the reference.
 * {@code builtin/slideshow} and {@code builtin/panorama} stay
 * refused by name for their own slices.
 */
class ClsScreenParentReferenceContractTest {
    @TempDir Path game;

    @Test
    void partParentFieldsAreInheritedAndChildOverrides() throws IOException {
        // The base part is gated off; each child overrides
        // should_render back on, which only draws if the child's
        // field replaces the parent's instead of ANDing with it.
        // The middle child overrides only colour and position.x
        // inside the inherited image, keeping the parent's width
        // and height; the right band chains through a second part.
        write("resources/customloadingscreen/imagemeta/basepart.json", """
                {"image":%s,"should_render":"0"}
                """.formatted(band("0xffff0000", "0")));
        write("resources/customloadingscreen/imagemeta/midpart.json", """
                {"parent":"basepart","should_render":"1",
                 "image":{"colour":"0xffffff00",
                          "position":{"x":"screen_width * 2 / 3"}}}
                """);
        root("""
                {"renders":[
                  {"parent":"basepart","should_render":"1"},
                  {"parent":"basepart","should_render":"1",
                   "image":{"colour":"0xff00ff00",
                            "position":{"x":"screen_width / 3"}}},
                  {"parent":"midpart"}
                ]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "inheriting parts render");
        assertEquals(0xffff0000, frame.getRGB(16, 50),
                "pure part inheritance draws the parent image");
        assertEquals(0xff00ff00, frame.getRGB(50, 50),
                "child colour and position.x override, size inherited");
        assertEquals(0xffffff00, frame.getRGB(83, 50),
                "chained part parent draws");
    }

    @Test
    void renderParentTypeAndFieldsAreInheritedOnEveryRoute() throws IOException {
        // A Render parent under image supplies the builtin type,
        // texture and size; children override colour and
        // position.x only. The same inheritance works inline, by
        // namespace/slash reference, inside a factory to_create,
        // and through a parent file that holds a reference string.
        write("resources/customloadingscreen/image/baserender.json",
                band("0xffff0000", "0", "screen_width / 4"));
        write("resources/example/image/baserender.json",
                band("0xff00ff00", "0", "screen_width / 4"));
        write("resources/customloadingscreen/imagemeta/alias.json", "\"baserender\"");
        root("""
                {"renders":[
                  {"parent":"baserender"},
                  {"parent":"example/baserender",
                   "position":{"x":"screen_width / 4"}},
                  {"parent":"alias","colour":"0xffffff00",
                   "position":{"x":"screen_width * 3 / 4"}}
                ],"factories":[
                  {"parent":"builtin/change","change":"1",
                   "to_create":{"parent":"baserender","colour":"0xff0000ff",
                                "position":{"x":"screen_width / 2"}}}
                ]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "inheriting renders render");
        assertEquals(0xffff0000, frame.getRGB(12, 50),
                "pure render inheritance draws");
        assertEquals(0xff00ff00, frame.getRGB(37, 50),
                "namespace/slash render parent draws at the child x");
        assertEquals(0xff0000ff, frame.getRGB(62, 50),
                "factory to_create parent inheritance draws");
        assertEquals(0xffffff00, frame.getRGB(87, 50),
                "parent file holding a reference string draws");
    }

    @Test
    void missingCyclicAndUnsupportedParentsAreNamedAndSkipped() throws IOException {
        // Every refusal names its reference and skips just that
        // element: a missing parent, a two-file parent cycle, a
        // self-parent, a malformed parent file, a non-string
        // parent, a chain past the cap, and the still-unsupported
        // builtin/slideshow. The valid inline band still draws.
        write("resources/customloadingscreen/imagemeta/cyclea.json",
                "{\"parent\":\"cycleb\"}");
        write("resources/customloadingscreen/imagemeta/cycleb.json",
                "{\"parent\":\"cyclea\"}");
        write("resources/customloadingscreen/imagemeta/self.json", """
                {"parent":"self","image":%s}
                """.formatted(band("0xffff00ff", "0")));
        write("resources/customloadingscreen/imagemeta/broken.json", "{");
        for (int i = 0; i <= 8; i++) {
            write("resources/customloadingscreen/imagemeta/deep" + i + ".json",
                    i == 8 ? "{\"image\":" + band("0xffff00ff", "0") + "}"
                            : "{\"parent\":\"deep" + (i + 1) + "\"}");
        }
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff0000ff",
                   "position":{"width":"screen_width","height":"screen_height"}},
                  {"parent":"nope"},
                  {"parent":"cyclea"},
                  {"parent":"self"},
                  {"parent":"broken"},
                  {"parent":7},
                  {"parent":"deep0"},
                  {"parent":"builtin/slideshow"}
                ]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused elements");
            assertEquals(0xff0000ff, frame.getRGB(50, 50),
                    "valid inline render still draws");
        });
        assertTrue(output.contains("missing parent nope"), output);
        assertTrue(output.contains("parent reference cycle or chain too deep: cyclea"),
                output);
        assertTrue(output.contains("parent reference cycle or chain too deep: self"),
                output);
        assertTrue(output.contains("parent reference broken ignored"), output);
        assertTrue(output.contains("invalid parent field"), output);
        assertTrue(output.contains("parent reference cycle or chain too deep: deep8"),
                output);
        assertTrue(output.contains("unsupported render parent: builtin/slideshow"),
                output);
    }

    @Test
    void invalidGrandparentWarnsNamingTheReferencedFile() throws IOException {
        // A parent file whose own parent is invalid — non-string,
        // builtin/slideshow, builtin/panorama, or an alias file
        // holding a slideshow reference — must warn naming the
        // file the child referenced, not generically. A parent
        // file with a valid builtin/image grandparent still draws.
        write("resources/customloadingscreen/imagemeta/badslides.json",
                "{\"parent\":7}");
        write("resources/customloadingscreen/imagemeta/showparent.json",
                "{\"parent\":\"builtin/slideshow\"}");
        write("resources/customloadingscreen/imagemeta/panoparent.json",
                "{\"parent\":\"builtin/panorama\"}");
        write("resources/customloadingscreen/imagemeta/aliasshow.json",
                "\"builtin/slideshow\"");
        write("resources/customloadingscreen/imagemeta/validparent.json",
                band("0xff0000ff", "0", "screen_width"));
        root("""
                {"renders":[
                  {"parent":"badslides"},
                  {"parent":"showparent"},
                  {"parent":"panoparent"},
                  {"parent":"aliasshow"},
                  {"parent":"validparent"}
                ]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "screen renders without the refused elements");
            assertEquals(0xff0000ff, frame.getRGB(50, 50),
                    "valid builtin grandparent still draws");
        });
        assertTrue(output.contains(
                "parent reference badslides ignored: invalid parent field"),
                output);
        assertTrue(output.contains("parent reference showparent ignored: "
                + "unsupported render parent: builtin/slideshow"), output);
        assertTrue(output.contains("parent reference panoparent ignored: "
                + "unsupported render parent: builtin/panorama"), output);
        assertTrue(output.contains("parent reference aliasshow ignored: "
                + "unsupported render parent: builtin/slideshow"), output);
    }

    private String band(String colour, String x) {
        return band(colour, x, "screen_width / 3");
    }

    private String band(String colour, String x, String width) {
        return """
                {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                 "colour":"%s",
                 "position":{"x":"%s","width":"%s","height":"screen_height"}}
                """.formatted(colour, x, width);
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
        return splash.render(100, 100, 1, false,
                new ClsSplash.Progress("Loading", "example", .5, seconds));
    }
}
