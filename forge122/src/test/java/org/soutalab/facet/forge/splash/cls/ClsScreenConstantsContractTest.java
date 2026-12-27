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
 * Config {@code constants} and the {@code constant }/{@code const }/
 * {@code variable } name prefixes (#5997 slice 1a): constants evaluate
 * once and keep their first-frame value, variables keep evaluating per
 * frame and can read constants.
 */
class ClsScreenConstantsContractTest {
    @TempDir Path game;

    @Test
    void constantsBlockEvaluatesOnceAndVariablesReadIt() throws IOException {
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff000000 | paint",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"constants":{"base":"time < 2 ? 0xff0000 : 0x00ff00"},
                  "variables":{"paint":"base"}}
                """);
        pixel();
        ClsSplash splash = load();
        assertEquals(0xffff0000, frame(splash, 1).getRGB(0, 0), "constant resolves on the first frame");
        assertEquals(0xffff0000, frame(splash, 5).getRGB(0, 0),
                "constant keeps its first value instead of re-evaluating with time");
    }

    @Test
    void namePrefixesSwapTheKind() throws IOException {
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"0xff000000 | tint | shade | live",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"variables":{"constant tint":"0x00ff00","const shade":"0x0000ff"},
                  "constants":{"variable live":"time < 2 ? 0xff0000 : 0"}}
                """);
        pixel();
        ClsSplash splash = load();
        assertEquals(0xffffffff, frame(splash, 1).getRGB(0, 0),
                "prefixed names are readable without the prefix");
        assertEquals(0xff00ffff, frame(splash, 5).getRGB(0, 0),
                "variable-prefixed entry in the constants block still re-evaluates per frame");
    }

    @Test
    void sameNamedVariableDoesNotMoveAConstant() throws IOException {
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"paint | base",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"constants":{"base":"0xffff0000"},
                  "variables":{"paint":"base | 0x00ff00","base":"0x0000ff"}}
                """);
        pixel();
        ClsSplash splash = load();
        assertEquals(0xffffff00, frame(splash, 1).getRGB(0, 0),
                "render reads the constant, not the same-named variable");
        assertEquals(0xffffff00, frame(splash, 5).getRGB(0, 0), "and still does on later frames");
        // Same definitions, same-named variable declared first: a later
        // variable reading the name must still observe the constant.
        root("""
                {"renders":[
                  {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                   "colour":"paint | base",
                   "position":{"width":"screen_width","height":"screen_height"}}
                ],"constants":{"base":"0xffff0000"},
                  "variables":{"base":"0x0000ff","paint":"base | 0x00ff00"}}
                """);
        ClsSplash reversed = load();
        assertEquals(0xffffff00, frame(reversed, 1).getRGB(0, 0),
                "variable order does not change constant precedence");
        assertEquals(0xffffff00, frame(reversed, 5).getRGB(0, 0), "in either order, on later frames too");
    }

    @Test
    void prefixedNamesFollowTheExpressionIdentifierGrammar() throws IOException {
        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        String output;
        BufferedImage frame;
        try {
            System.setOut(new java.io.PrintStream(buffer, true, java.nio.charset.StandardCharsets.UTF_8));
            root("""
                    {"renders":[
                      {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                       "colour":"0xff000000 | \u03c0 | $x",
                       "position":{"width":"screen_width","height":"screen_height"}}
                    ],"variables":{"constant \u03c0":"0xff0000","constant $x":"0x00ff00",
                                    "constant true":"1","variable false":"2"}}
                    """);
            pixel();
            frame = frame(load(), 1);
        } finally {
            System.setOut(original);
            output = buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
        }
        assertNotNull(frame, "element reading the prefixed names renders: " + output);
        assertEquals(0xffffff00, frame.getRGB(0, 0),
                "non-ASCII and $ prefixed names the parser can read are honoured");
        assertTrue(output.contains("invalid definition name: constant true"), output);
        assertTrue(output.contains("invalid definition name: variable false"), output);
    }

    @Test
    void invalidPrefixedNameIsNamedAndSkipped() throws IOException {
        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        String output;
        BufferedImage frame;
        try {
            System.setOut(new java.io.PrintStream(buffer, true, java.nio.charset.StandardCharsets.UTF_8));
            root("""
                    {"renders":[
                      {"parent":"builtin/image","image":"customloadingscreen:pixel.png",
                       "colour":"0xffff0000",
                       "position":{"width":"screen_width","height":"screen_height"}}
                    ],"variables":{"constant ":"1","constant two words":"2"}}
                    """);
            pixel();
            frame = frame(load(), 1);
        } finally {
            System.setOut(original);
            output = buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
        }
        assertEquals(0xffff0000, frame.getRGB(0, 0), "valid element still renders");
        assertTrue(output.contains("invalid definition name: constant two words"), output);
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
        return splash.render(100, 100, 1, false, new ClsSplash.Progress("Loading", "example", .5, seconds));
    }
}
