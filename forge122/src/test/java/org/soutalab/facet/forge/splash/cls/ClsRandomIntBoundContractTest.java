package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code random_int} on the CLS splash must answer the era grammar of the
 * Custom Loading Screen mod (upstream {@code ClsRandom.java}): both
 * {@code random_int(seed, max)} and {@code random_int(seed, index, max)} are
 * registered, {@code max <= 1} yields 0, and the result is
 * {@code min(max - 1, (int) (random(seed, index) * max))} where {@code random}
 * seeds {@code new Random(seed ^ ((index & 0xffffffff) << 16))} and reads
 * {@code nextDouble()}. Expected values here are computed by that formula, not
 * taken from the implementation under test. Each check is one bit of a painted
 * pixel, so a wrong answer shows as a missing channel bit.
 */
class ClsRandomIntBoundContractTest {
    @TempDir Path game;

    /** The era formula, kept independent of the code under test. */
    private static long era(long seed, long index, long max) {
        if (max <= 1) return 0;
        double r = new Random(seed ^ ((index & 0xffff_ffffL) << 16)).nextDouble();
        return Math.min(max - 1, (int) (r * max));
    }

    @Test
    void randomIntAnswersTheDocumentedTwoAndThreeArgForms() throws IOException {
        long twoArg = era(5, 0, 10);
        long indexed = era(5, 2, 10);
        long million = era(7, 3, 1_000_000);
        // Guard the pins: these checks discriminate only while the era value is
        // not what the pre-fix implementation happened to produce anyway.
        assertEquals(4, indexed);
        String paint = "(random_int(5, 10) == " + twoArg + " ? 0x01 : 0)"
                + " | (random_int(5, 0, 10) == " + twoArg + " ? 0x02 : 0)"
                + " | (random_int(5, 2, 10) == " + indexed + " ? 0x04 : 0)"
                + " | (random_int(7, 3, 1000000) == " + million + " ? 0x08 : 0)"
                + " | (random_int(5, 2, 10) == random_int(5, 2, 10) ? 0x10 : 0)";
        BufferedImage frame = render(paint);
        assertNotNull(frame, "the element must render once the documented arities answer");
        assertEquals(0xff00001f, frame.getRGB(0, 0));
    }

    @Test
    void randomIntBoundEdgesFollowTheEraContract() throws IOException {
        // Era takes a long bound: huge values saturate through the (int) cast
        // instead of truncating to <= 0, and 0 / negative / 1 all yield 0.
        long huge = era(9, 0, 4_294_967_296L);
        long wide = era(9, 0, 3_000_000_000L);
        long beyond = era(9, 0, 1_000_000_000_000L);
        long range = era(3, 0, 1_000_000_000L);
        assertTrue(huge > 0 && wide > 0 && beyond > 0, "huge-bound pins must not be 0");
        String paint = "(random_int(3, 0, 0) == 0 && random_int(3, 0, -9) == 0 && random_int(3, 0, 1) == 0 ? 0x01 : 0)"
                + " | (random_int(9, 0, 4294967296) == " + huge + " ? 0x02 : 0)"
                + " | (random_int(9, 0, 3000000000) == " + wide + " ? 0x04 : 0)"
                + " | (random_int(9, 0, 1000000000000) == " + beyond + " ? 0x08 : 0)"
                + " | (random_int(3, 0, 1000000000) == " + range + " ? 0x10 : 0)";
        BufferedImage frame = render(paint);
        assertNotNull(frame);
        assertEquals(0xff00001f, frame.getRGB(0, 0));
    }

    private BufferedImage render(String paint) throws IOException {
        root("{\"renders\":["
                + "{\"image\":{\"parent\":\"builtin/image\",\"image\":\"customloadingscreen:pixel.png\","
                + "\"colour\":\"0xff000000 | paint\","
                + "\"position\":{\"width\":\"screen_width\",\"height\":\"screen_height\"}}}],"
                + "\"variables\":{\"paint\":\"" + paint + "\"}}");
        BufferedImage pixel = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        pixel.setRGB(0, 0, 0xffffffff);
        Path path = game.resolve("resources/customloadingscreen/pixel.png");
        Files.createDirectories(path.getParent());
        ImageIO.write(pixel, "png", path.toFile());
        ClsSplash splash = ClsSplash.load(game, "en_us", (namespace, p) -> null);
        return splash == null ? null : splash.render(100, 100, 1, false, progress());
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

    private static ClsSplash.Progress progress() {
        return new ClsSplash.Progress("Loading", "example", .5, 1);
    }
}
