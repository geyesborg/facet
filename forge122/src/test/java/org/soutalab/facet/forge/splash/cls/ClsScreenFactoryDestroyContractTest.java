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
 * Factory {@code should_destroy} (#5997 slice 2b): the documented
 * {@code builtin/change} field is an expression evaluated per element
 * per frame that removes that element. It used to be silently ignored,
 * so elements lived until the history cap evicted them. It now runs in
 * the same per-element context as drawing (kept variables, factory
 * locals, {@code factory_index}/{@code factory_count}), a destroyed
 * element is removed before it draws that frame and does not come
 * back, an absent or false expression keeps every element, and a
 * failing expression warns and keeps the element.
 */
class ClsScreenFactoryDestroyContractTest {
    @TempDir Path game;

    @Test
    void destroysOlderElementsByIndexAndKeptVariable() throws IOException {
        // One element per second at x = index * 30. The destroy rule
        // reads both factory_index/factory_count and the kept `born`
        // time: at t=2 the t=0 element (age 2, count-index 3) is gone
        // while the t=1 and t=2 elements still draw, and at t=3 the
        // t=1 element goes too instead of the destroyed one returning.
        root("""
                {"renders":[],"factories":[
                  {"parent":"builtin/change","change":"floor(time)",
                   "kept_variables":{"born":"time"},
                   "should_destroy":"factory_count - factory_index > 2 && time - born >= 2",
                   "to_create":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                    "colour":"0xff00ff00",
                    "position":{"x":"factory_index * 30","width":"30","height":"screen_height"}}}
                ]}
                """);
        pixel();
        ClsSplash splash = load();
        assertNotNull(frame(splash, 0));
        assertNotNull(frame(splash, 1));
        BufferedImage atTwo = frame(splash, 2);
        assertNotNull(atTwo, "factory renders at t=2");
        assertEquals(0xff000000, atTwo.getRGB(15, 50), "oldest element destroyed, not drawn");
        assertEquals(0xff00ff00, atTwo.getRGB(45, 50), "t=1 element kept");
        assertEquals(0xff00ff00, atTwo.getRGB(75, 50), "t=2 element kept");
        BufferedImage atThree = frame(splash, 3);
        assertNotNull(atThree, "factory renders at t=3");
        assertEquals(0xff000000, atThree.getRGB(15, 50), "destroyed element does not return");
        assertEquals(0xff000000, atThree.getRGB(45, 50), "t=1 element destroyed at t=3");
        assertEquals(0xff00ff00, atThree.getRGB(75, 50), "t=2 element kept at t=3");
    }

    @Test
    void trueDestroysBeforeFirstDrawAndAbsentOrFalseKeeps() throws IOException {
        pixel();
        // should_destroy true: the green factory element is removed in
        // the frame it is created, so the red render underneath shows,
        // and it is not recreated while `change` stays the same.
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xffff0000",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"factories":[
                  {"parent":"builtin/change","change":"1","should_destroy":"true",
                   "to_create":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                    "colour":"0xff00ff00",
                    "position":{"width":"screen_width","height":"screen_height"}}}
                ]}
                """);
        ClsSplash destroyed = load();
        assertEquals(0xffff0000, frame(destroyed, 1).getRGB(50, 50),
                "destroyed element never draws");
        assertEquals(0xffff0000, frame(destroyed, 2).getRGB(50, 50),
                "destroyed element is not recreated");
        // Absent should_destroy (the pre-existing behaviour) and an
        // explicit false both keep the element drawing.
        for (String field : new String[] {"", ",\"should_destroy\":\"false\""}) {
            root("""
                    {"renders":[],"factories":[
                      {"parent":"builtin/change","change":"1"%s,
                       "to_create":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                        "colour":"0xff00ff00",
                        "position":{"width":"screen_width","height":"screen_height"}}}
                    ]}
                    """.formatted(field));
            ClsSplash kept = load();
            assertEquals(0xff00ff00, frame(kept, 1).getRGB(50, 50), "kept element draws");
            assertEquals(0xff00ff00, frame(kept, 5).getRGB(50, 50), "kept element stays");
        }
    }

    @Test
    void failingExpressionWarnsAndKeepsTheElement() throws IOException {
        root("""
                {"renders":[],"factories":[
                  {"parent":"builtin/change","change":"1",
                   "should_destroy":"missing_name > 1",
                   "to_create":{"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                    "colour":"0xff00ff00",
                    "position":{"width":"screen_width","height":"screen_height"}}}
                ]}
                """);
        pixel();
        String output = capture(() -> {
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "factory renders despite the failing expression");
            assertEquals(0xff00ff00, frame.getRGB(50, 50),
                    "element kept when should_destroy cannot be evaluated");
        });
        assertTrue(output.contains("missing_name"), output);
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
