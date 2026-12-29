package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * GIF compositing and delays (#5997 slice 3b follow-up): a stored
 * GIF frame is usually only the changed rectangle, so decoding
 * {@code reader.read(index)} raw drew delta tiles stretched over
 * the element box at a fixed one frame per second, and the pixel
 * budget counted tile area while a composited frame is the whole
 * logical screen. Tiles now composite onto a logical-screen
 * canvas (offset, transparent pixels showing the previous frame,
 * disposal none/background/previous), the budget counts logical
 * screen area per frame, and a default {@code frame} (time) plays
 * on the frames' own delays while an explicit {@code frame}
 * expression stays an index. A delay-less GIF keeps the old
 * one-second step. The GIFs are hand-built bytes so tile offsets,
 * transparency, disposal and delays are exact; the palette is
 * red/green/blue/white at indices 0/1/2/3.
 */
class ClsGifCompositingContractTest {
    private static final int RED = 0xffff0000;
    private static final int GREEN = 0xff00ff00;
    private static final int BLUE = 0xff0000ff;
    private static final int CLEAR = 0x00000000;

    @TempDir Path game;

    @Test
    void partialFrameCompositesAtItsOffsetOnTheLogicalScreen() throws IOException {
        List<BufferedImage> frames = frames("partial.gif", gif(4, 4,
                tile(2, 0, 2, 2, 0, 10, -1, 1, 1, 1, 1),
                tile(0, 3, 1, 1, 0, 10, -1, 2)));
        assertEquals(4, frames.get(0).getWidth(), "stored frame is the logical screen, not the tile");
        assertEquals(4, frames.get(0).getHeight(), "stored frame is the logical screen, not the tile");
        assertEquals(CLEAR, frames.get(0).getRGB(0, 0),
                "outside the first tile the canvas is transparent");
        assertEquals(GREEN, frames.get(0).getRGB(2, 0), "tile lands at its offset");
        assertEquals(GREEN, frames.get(0).getRGB(3, 1), "tile lands at its offset");
        assertEquals(GREEN, frames.get(1).getRGB(2, 0),
                "unspecified disposal keeps the previous frame under the next tile");
        assertEquals(BLUE, frames.get(1).getRGB(0, 3), "second tile lands at its offset");
    }

    @Test
    void transparentDeltaPixelsShowThePreviousFrame() throws IOException {
        List<BufferedImage> frames = frames("delta.gif", gif(4, 4,
                tile(0, 0, 4, 4, 0, 10, -1, filled(16, 0)),
                tile(1, 1, 2, 2, 1, 10, 3, 3, 1, 1, 3)));
        assertEquals(RED, frames.get(1).getRGB(1, 1),
                "a transparent delta pixel leaves the previous frame showing");
        assertEquals(GREEN, frames.get(1).getRGB(2, 1), "an opaque delta pixel replaces it");
        assertEquals(GREEN, frames.get(1).getRGB(1, 2), "an opaque delta pixel replaces it");
        assertEquals(RED, frames.get(1).getRGB(2, 2),
                "a transparent delta pixel leaves the previous frame showing");
        assertEquals(RED, frames.get(1).getRGB(0, 0), "outside the tile nothing changes");
    }

    @Test
    void disposalBackgroundClearsTheTileRectangle() throws IOException {
        List<BufferedImage> frames = frames("background.gif", gif(4, 4,
                tile(0, 0, 4, 4, 0, 10, -1, filled(16, 0)),
                tile(1, 1, 2, 2, 2, 10, -1, 1, 1, 1, 1),
                tile(0, 0, 1, 1, 0, 10, -1, 2)));
        assertEquals(GREEN, frames.get(1).getRGB(1, 1), "the disposed frame itself still shows");
        assertEquals(CLEAR, frames.get(2).getRGB(1, 1),
                "restore-to-background clears the tile rectangle for the next frame");
        assertEquals(CLEAR, frames.get(2).getRGB(2, 2),
                "restore-to-background clears the whole tile rectangle");
        assertEquals(BLUE, frames.get(2).getRGB(0, 0), "the next tile draws over the cleared canvas");
        assertEquals(RED, frames.get(2).getRGB(3, 3), "outside the cleared rectangle nothing changes");
    }

    @Test
    void disposalPreviousRestoresTheCanvasBeforeTheTile() throws IOException {
        List<BufferedImage> frames = frames("previous.gif", gif(4, 4,
                tile(0, 0, 4, 4, 0, 10, -1, filled(16, 0)),
                tile(1, 1, 2, 2, 3, 10, -1, 1, 1, 1, 1),
                tile(0, 0, 1, 1, 0, 10, -1, 2)));
        assertEquals(GREEN, frames.get(1).getRGB(1, 1), "the disposed frame itself still shows");
        assertEquals(RED, frames.get(2).getRGB(1, 1),
                "restore-to-previous puts back the canvas from before the tile");
        assertEquals(BLUE, frames.get(2).getRGB(0, 0), "the next tile draws over the restored canvas");
    }

    @Test
    void logicalScreenAreaCountsAgainstThePixelBudget() throws IOException {
        // Five 1x1 tiles on a 2000x2000 logical screen store five
        // 4M-pixel frames: past the 16M decoded-pixel budget even
        // though the tiles total five pixels.
        IOException refused = assertThrows(IOException.class, () -> frames("huge.gif", gif(2000, 2000,
                tile(0, 0, 1, 1, 0, 10, -1, 0),
                tile(0, 0, 1, 1, 0, 10, -1, 1),
                tile(0, 0, 1, 1, 0, 10, -1, 2),
                tile(0, 0, 1, 1, 0, 10, -1, 0),
                tile(0, 0, 1, 1, 0, 10, -1, 1))));
        assertTrue(refused.getMessage().contains("decoded image budget"), refused.getMessage());
        // One tiny tile on a logical screen past the whole budget
        // refuses the same way.
        assertThrows(IOException.class, () -> frames("wide.gif", gif(5000, 4000,
                tile(0, 0, 1, 1, 0, 10, -1, 0))));
        // Three such frames fit and decode at logical size.
        List<BufferedImage> frames = frames("fits.gif", gif(2000, 2000,
                tile(0, 0, 1, 1, 0, 10, -1, 0),
                tile(0, 0, 1, 1, 0, 10, -1, 1),
                tile(0, 0, 1, 1, 0, 10, -1, 2)));
        assertEquals(2000, frames.get(2).getWidth(), "a fitting animation decodes at logical size");
        assertEquals(BLUE, frames.get(2).getRGB(0, 0), "tiles composite in order");
    }

    @Test
    void defaultFramePlaysOnTheFrameDelays() throws IOException {
        writeGif("anim.gif", gif(2, 2,
                tile(0, 0, 2, 2, 0, 50, -1, filled(4, 0)),
                tile(0, 0, 2, 2, 0, 25, -1, filled(4, 1)),
                tile(0, 0, 2, 2, 0, 25, -1, filled(4, 2))));
        assertEquals(List.of(500L, 250L, 250L),
                new ClsAssets(game, (namespace, path) -> null)
                        .animation("customloadingscreen:anim.gif").delayMillis(),
                "delays are read in hundredths of a second");
        root(show(""));
        assertEquals(RED, centre(load(), 0.4), "first frame holds for its 500 ms");
        assertEquals(GREEN, centre(load(), 0.6), "second frame starts at 500 ms, not one second");
        assertEquals(BLUE, centre(load(), 0.8), "third frame starts at 750 ms");
        assertEquals(RED, centre(load(), 1.4), "looping wraps the one-second cycle");
        root(show("\"loop\":\"false\""));
        assertEquals(BLUE, centre(load(), 5), "without loop the last frame holds past the cycle");
        assertEquals(RED, centre(load(), 0.4), "without loop the delays still select the frame");
        root(show("\"frame\":\"2\""));
        assertEquals(BLUE, centre(load(), 0),
                "an explicit frame expression is still an index, delays do not move it");
    }

    @Test
    void delaylessGifKeepsTheOneSecondStep() throws IOException {
        writeGif("still-step.gif", gif(2, 2,
                tile(0, 0, 2, 2, 0, 0, -1, filled(4, 0)),
                tile(0, 0, 2, 2, 0, 1, -1, filled(4, 1))));
        assertEquals(List.of(1000L, 100L),
                new ClsAssets(game, (namespace, path) -> null)
                        .animation("customloadingscreen:still-step.gif").delayMillis(),
                "a zero delay keeps the old one-second step and a 10 ms delay clamps to 100 ms");
        root(show("").replace("anim.gif", "still-step.gif"));
        assertEquals(RED, centre(load(), 0.9), "delay-less first frame holds for one second");
        assertEquals(GREEN, centre(load(), 1.05), "delay-less animation advances at one frame per second");
    }

    private record Tile(int left, int top, int width, int height, int disposal,
            int delayHundredths, int transparentIndex, int[] indices) {}

    private static Tile tile(int left, int top, int width, int height, int disposal,
            int delayHundredths, int transparentIndex, int... indices) {
        return new Tile(left, top, width, height, disposal, delayHundredths, transparentIndex, indices);
    }

    private static int[] filled(int count, int index) {
        int[] indices = new int[count];
        java.util.Arrays.fill(indices, index);
        return indices;
    }

    /**
     * A GIF89a with a four-colour global palette. Each tile's
     * pixels are LZW literals with a clear code before each one,
     * which keeps every code at the initial three bits.
     */
    private static byte[] gif(int logicalWidth, int logicalHeight, Tile... tiles) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("GIF89a".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        writeShort(out, logicalWidth);
        writeShort(out, logicalHeight);
        out.write(0xf1); // global colour table, 8-bit colour resolution, four entries
        out.write(0); // background colour index
        out.write(0); // pixel aspect ratio
        out.writeBytes(new byte[] {
                (byte) 255, 0, 0, 0, (byte) 255, 0, 0, 0, (byte) 255,
                (byte) 255, (byte) 255, (byte) 255});
        for (Tile tile : tiles) {
            out.writeBytes(new byte[] {0x21, (byte) 0xf9, 4,
                    (byte) (tile.disposal() << 2 | (tile.transparentIndex() >= 0 ? 1 : 0))});
            writeShort(out, tile.delayHundredths());
            out.write(Math.max(0, tile.transparentIndex()));
            out.write(0);
            out.write(0x2c);
            writeShort(out, tile.left());
            writeShort(out, tile.top());
            writeShort(out, tile.width());
            writeShort(out, tile.height());
            out.write(0);
            out.write(2); // LZW minimum code size
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            int bits = 0;
            int bitCount = 0;
            int[] codes = new int[tile.indices().length * 2 + 1];
            for (int i = 0; i < tile.indices().length; i++) {
                codes[i * 2] = 4; // clear
                codes[i * 2 + 1] = tile.indices()[i];
            }
            codes[codes.length - 1] = 5; // end of information
            for (int code : codes) {
                bits |= code << bitCount;
                bitCount += 3;
                while (bitCount >= 8) {
                    data.write(bits & 0xff);
                    bits >>>= 8;
                    bitCount -= 8;
                }
            }
            if (bitCount > 0) data.write(bits & 0xff);
            byte[] packed = data.toByteArray();
            for (int offset = 0; offset < packed.length; offset += 255) {
                int length = Math.min(255, packed.length - offset);
                out.write(length);
                out.write(packed, offset, length);
            }
            out.write(0);
        }
        out.write(0x3b);
        return out.toByteArray();
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write(value & 0xff);
        out.write(value >>> 8 & 0xff);
    }

    private List<BufferedImage> frames(String name, byte[] gif) throws IOException {
        writeGif(name, gif);
        return new ClsAssets(game, (namespace, path) -> null)
                .frames("customloadingscreen:" + name);
    }

    private void writeGif(String name, byte[] gif) throws IOException {
        Path file = game.resolve("resources/customloadingscreen/" + name);
        Files.createDirectories(file.getParent());
        Files.write(file, gif);
    }

    private int centre(ClsSplash splash, double seconds) {
        assertNotNull(splash, "splash loads");
        BufferedImage frame = splash.render(100, 100, 1, false,
                new ClsSplash.Progress("Loading", "example", .5, seconds));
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
}
