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
 * Config {@code parent} merge (#5997 slice 1b): the parent reference
 * resolves to another Config whose fields are added before the child's,
 * so parent renders draw first and child definitions override same
 * names. A missing, invalid or cyclic parent is named in a warning and
 * the child config still loads.
 */
class ClsScreenConfigParentContractTest {
    @TempDir Path game;

    @Test
    void parentFieldsAreAddedBeforeTheChilds() throws IOException {
        write("resources/customloadingscreen/config/base.json", """
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff000000 | add_green(paint)",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"constants":{"tint":"0xff0000"},
                  "variables":{"paint":"tint","shade":"0x0000ff"},
                  "functions":{"add_green(x)":"x | 0x00ff00"}}
                """);
        root("""
                {"parent":"base","renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff000000 | shade",
                   "position":{"width":"screen_width / 2","height":"screen_height"}}
                ],"variables":{"shade":"0x000000"}}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "parent and child elements render");
        assertEquals(0xff000000, frame.getRGB(10, 50),
                "child render draws after the parent's, with the child's shade overriding the parent's");
        assertEquals(0xffffff00, frame.getRGB(90, 50),
                "parent render, constant, variable and function all apply");
    }

    @Test
    void nestedParentsResolveThroughConfigAndSampleReferences() throws IOException {
        write("resources/customloadingscreen/sample/config/grand.json", """
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff000000 | paint",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"constants":{"tint":"0xff0000"}}
                """);
        write("config/customloadingscreen/mid.json", """
                {"parent":"sample/grand","renders":[],
                  "variables":{"paint":"tint | 0x00ff00"}}
                """);
        root("""
                {"parent":"config/mid","renders":[]}
                """);
        pixel();
        BufferedImage frame = frame(load(), 1);
        assertNotNull(frame, "grandparent element renders through two parent hops");
        assertEquals(0xffffff00, frame.getRGB(50, 50),
                "grandparent render and constant merge with the middle variable");
    }

    @Test
    void missingOrInvalidParentIsNamedAndTheChildStillLoads() throws IOException {
        pixel();
        String output = capture(() -> {
            root("""
                    {"parent":"nope_missing","renders":[
                      {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                       "colour":"0xffff0000",
                       "position":{"width":"screen_width","height":"screen_height"}}
                    ]}
                    """);
            assertEquals(0xffff0000, frame(load(), 1).getRGB(50, 50),
                    "child renders without its missing parent");
            root("""
                    {"parent":42,"renders":[
                      {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                       "colour":"0xff00ff00",
                       "position":{"width":"screen_width","height":"screen_height"}}
                    ]}
                    """);
            assertEquals(0xff00ff00, frame(load(), 1).getRGB(50, 50),
                    "child renders with a non-string parent");
        });
        assertTrue(output.contains("config parent") && output.contains("nope_missing"), output);
        assertTrue(output.contains("invalid config parent"), output);
    }

    @Test
    void cyclicParentsWarnAndStopInsteadOfHanging() throws IOException {
        write("resources/customloadingscreen/config/loop_a.json", """
                {"parent":"loop_b","renders":[]}
                """);
        write("resources/customloadingscreen/config/loop_b.json", """
                {"parent":"loop_a","renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff00ff00",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ]}
                """);
        pixel();
        String output = capture(() -> {
            root("""
                    {"parent":"loop_a","renders":[]}
                    """);
            BufferedImage frame = frame(load(), 1);
            assertNotNull(frame, "the acyclic part of the chain still renders");
            assertEquals(0xff00ff00, frame.getRGB(50, 50));
        });
        assertTrue(output.contains("config parent") && output.contains("loop_a"), output);
    }


    @Test
    void selfParentAliasesWarnAndDoNotDuplicateTheRoot() throws IOException {
        pixel();
        // A semi-transparent render drawn twice is visibly darker, so a
        // root merged as its own parent cannot hide behind identical
        // opaque entries. Every spelling below names the root config.
        String[][] aliases = {
                {"config/example", "example"},
                {"config/example", "config/example"},
                {"example", "config/example"},
                {"config/example", "customloadingscreen:example"},
                {"config/example", "CustomLoadingScreen:example"},
                {"customloadingscreen/example", "example"},
                {"config/example", "customloadingscreen/example"},
        };
        for (String[] alias : aliases) {
            String output = capture(() -> {
                rootAs(alias[0], """
                        {"parent":"%s","renders":[
                          {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                           "colour":"0x80ff0000",
                           "position":{"width":"screen_width","height":"screen_height"}}
                        ]}
                        """.formatted(alias[1]));
                assertEquals(0xff800000, frame(load(), 1).getRGB(50, 50),
                        "root renders once for parent spelling " + alias[1]);
            });
            assertTrue(output.contains("config parent cycle") && output.contains(alias[1]),
                    alias[1] + ": " + output);
        }
    }

    @Test
    void aliasedCycleBackToTheRootWarnsBeforeMergingItAgain() throws IOException {
        write("resources/customloadingscreen/config/loop_a.json", """
                {"parent":"config/example","renders":[]}
                """);
        pixel();
        String output = capture(() -> {
            root("""
                    {"parent":"loop_a","renders":[
                      {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                       "colour":"0x80ff0000",
                       "position":{"width":"screen_width","height":"screen_height"}}
                    ]}
                    """);
            assertEquals(0xff800000, frame(load(), 1).getRGB(50, 50),
                    "the root is not merged again through its alias");
        });
        assertTrue(output.contains("config parent cycle") && output.contains("config/example"), output);
    }


    @Test
    void configStripFallbackAliasesWarnAndDoNotDuplicate() throws IOException {
        pixel();
        // The file lives under config/customloadingscreen/config/, so
        // "foo" reads it at the first lookup while
        // "customloadingscreen:config/foo" reaches it only through
        // ClsAssets' config-dir strip fallback. Both spellings, in
        // both root/parent orders, name the one file.
        String[][] aliases = {
                {"foo", "customloadingscreen:config/foo"},
                {"customloadingscreen:config/foo", "foo"},
                {"config/foo", "customloadingscreen:config/foo"},
        };
        for (String[] alias : aliases) {
            String output = capture(() -> {
                write("config/customloadingscreen.cfg", "S:screen_config=" + alias[0]);
                write("config/customloadingscreen/config/foo.json", """
                        {"parent":"%s","renders":[
                          {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                           "colour":"0x80ff0000",
                           "position":{"width":"screen_width","height":"screen_height"}}
                        ]}
                        """.formatted(alias[1]));
                assertEquals(0xff800000, frame(load(), 1).getRGB(50, 50),
                        "root renders once for parent spelling " + alias[1]);
            });
            assertTrue(output.contains("config parent cycle") && output.contains(alias[1]),
                    alias[1] + ": " + output);
        }
    }

    @Test
    void sampleStripFallbackAliasWarnsAndDoesNotDuplicate() throws IOException {
        pixel();
        // "sample/foo" reads sample/config/foo.json; the parent
        // spelling "config/sample/config/foo" reaches the same file
        // through the strip fallback.
        write("config/customloadingscreen/sample/config/foo.json", """
                {"parent":"config/sample/config/foo","renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0x80ff0000",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ]}
                """);
        String output = capture(() -> {
            root("""
                    {"parent":"sample/foo","renders":[]}
                    """);
            assertEquals(0xff800000, frame(load(), 1).getRGB(50, 50),
                    "the sample config is not merged again through its alias");
        });
        assertTrue(output.contains("config parent cycle")
                && output.contains("config/sample/config/foo"), output);
    }

    @Test
    void distinctFileBehindTheStripSpellingStillMerges() throws IOException {
        pixel();
        // A real config/config/foo.json is a different file from
        // config/foo.json: the parent spelling that reads it must
        // merge, not be refused as an alias of the root.
        write("config/customloadingscreen/config/config/foo.json", """
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff00ff00",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ]}
                """);
        write("config/customloadingscreen.cfg", "S:screen_config=foo");
        write("config/customloadingscreen/config/foo.json", """
                {"parent":"customloadingscreen:config/foo","renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xffff0000",
                   "position":{"width":"screen_width / 2","height":"screen_height"}}
                ]}
                """);
        BufferedImage frame = frame(load(), 1);
        assertEquals(0xffff0000, frame.getRGB(10, 50), "child render draws after the parent's");
        assertEquals(0xff00ff00, frame.getRGB(90, 50),
                "a distinct file behind the strip spelling still merges");
    }

    @Test
    void sameStemInAnotherNamespaceIsNotACycle() throws IOException {
        write("resources/other/config/example.json", """
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff00ff00",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ]}
                """);
        pixel();
        root("""
                {"parent":"other:example","renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xffff0000",
                   "position":{"width":"screen_width / 2","height":"screen_height"}}
                ]}
                """);
        BufferedImage frame = frame(load(), 1);
        assertEquals(0xffff0000, frame.getRGB(10, 50), "child render draws after the parent's");
        assertEquals(0xff00ff00, frame.getRGB(90, 50),
                "a same-stem config in another namespace still merges");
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
        rootAs("config/example", json);
    }

    private void rootAs(String ref, String json) throws IOException {
        write("config/customloadingscreen.cfg", "S:screen_config=" + ref);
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
