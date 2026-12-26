package org.soutalab.facet.impl.font;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for #436: {@link FacetFontAtlas#loadSheet} separates the expected absence of a sheet
 * (quiet, uncounted) from abnormal load failures (counted, and warned about within the rate
 * limit). Before the fix every load site swallowed its exceptions, so a corrupt font PNG or an
 * I/O failure surfaced only as blank glyphs with no log line and no counter anywhere.
 */
class FacetFontAtlasSheetLoadTest {

    private static final ResourceLocation PAGE =
            new ResourceLocation("textures/font/unicode_page_00.png");

    private static byte[] validPng() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", out);
        return out.toByteArray();
    }

    @Test
    void validSheetDecodesAndCountsNothing() throws IOException {
        FacetFontAtlas.resetLoadFailures();
        BufferedImage image = FacetFontAtlas.loadSheet("unicode page", PAGE,
                () -> new ByteArrayInputStream(validPng()));
        assertNotNull(image, "a readable sheet decodes");
        assertEquals(16, image.getWidth());
        assertEquals(0, FacetFontAtlas.loadFailureCount(),
                "the success path counts nothing");
    }

    @Test
    void absentSheetIsQuietAndUncounted() {
        FacetFontAtlas.resetLoadFailures();
        BufferedImage image = FacetFontAtlas.loadSheet("unicode page", PAGE,
                () -> {
                    throw new FileNotFoundException("no pack ships it");
                });
        assertNull(image, "an absent sheet has nothing to draw");
        assertEquals(0, FacetFontAtlas.loadFailureCount(),
                "absence is the expected case and is not a failure");
    }

    @Test
    void ioFailureIsCounted() {
        FacetFontAtlas.resetLoadFailures();
        BufferedImage image = FacetFontAtlas.loadSheet("unicode page", PAGE,
                () -> {
                    throw new IOException("disk error");
                });
        assertNull(image);
        assertEquals(1, FacetFontAtlas.loadFailureCount(),
                "a non-absence I/O failure is counted");
    }

    @Test
    void runtimeFailureIsCounted() {
        FacetFontAtlas.resetLoadFailures();
        BufferedImage image = FacetFontAtlas.loadSheet("unicode page", PAGE,
                () -> {
                    throw new IllegalStateException("broken pack");
                });
        assertNull(image);
        assertEquals(1, FacetFontAtlas.loadFailureCount(),
                "a runtime failure inside a pack's resource path is counted");
    }

    @Test
    void undecodableBytesAreCounted() {
        FacetFontAtlas.resetLoadFailures();
        BufferedImage image = FacetFontAtlas.loadSheet("unicode page", PAGE,
                () -> new ByteArrayInputStream(
                        "this is not a png".getBytes(StandardCharsets.UTF_8)));
        assertNull(image, "undecodable bytes have nothing to draw");
        assertEquals(1, FacetFontAtlas.loadFailureCount(),
                "bytes no decoder accepts are a decode failure, not an absence");
    }

    @Test
    void corruptStreamIsCountedAndLogged() throws IOException {
        FacetFontAtlas.resetLoadFailures();
        byte[] png = validPng();
        byte[] truncated = new byte[16];
        System.arraycopy(png, 0, truncated, 0, truncated.length);
        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8.name()));
        try {
            BufferedImage image = FacetFontAtlas.loadSheet("unicode page", PAGE,
                    () -> new ByteArrayInputStream(truncated));
            assertNull(image, "a corrupt stream has nothing to draw");
        } finally {
            System.setOut(originalOut);
        }
        assertEquals(1, FacetFontAtlas.loadFailureCount(),
                "a corrupt stream increments the failure counter");
        assertTrue(captured.toString(StandardCharsets.UTF_8.name())
                        .contains("[Facet] font atlas: failed to load unicode page"),
                "a corrupt stream produces the rate-limited warning line");
    }

    @Test
    void warningsAreRateLimitedButTheCountIsNot() throws Exception {
        FacetFontAtlas.resetLoadFailures();
        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8.name()));
        try {
            for (int i = 0; i < 20; i++) {
                FacetFontAtlas.loadSheet("unicode page", PAGE,
                        () -> {
                            throw new IOException("disk error");
                        });
            }
        } finally {
            System.setOut(originalOut);
        }
        assertEquals(20, FacetFontAtlas.loadFailureCount(),
                "every failure is counted, past the log limit");
        String log = captured.toString(StandardCharsets.UTF_8.name());
        long lines = log.lines().filter(line -> line.contains("failed to load")).count();
        assertTrue(lines >= 1 && lines < 20,
                "warning lines are rate-limited below the failure count, got " + lines);
    }

    @Test
    void pageLocationsMatchTheOldFormatAndAreShared() {
        for (int page = 0; page < 256; page++) {
            assertEquals(String.format("textures/font/unicode_page_%02x.png", page),
                    FacetFontAtlas.unicodePagePath("textures", page));
            assertEquals(new ResourceLocation(String.format("textures/font/unicode_page_%02x.png", page)),
                    FacetFontAtlas.pageLocation(page));
            assertEquals(new ResourceLocation(String.format("mcpatcher/font/unicode_page_%02x.png", page)),
                    FacetFontAtlas.alternatePageLocation(true, page));
            assertEquals(new ResourceLocation(String.format("optifine/font/unicode_page_%02x.png", page)),
                    FacetFontAtlas.alternatePageLocation(false, page));
            assertSame(FacetFontAtlas.pageLocation(page), FacetFontAtlas.pageLocation(page),
                    "repeat probes hand back the shared instance");
            assertSame(FacetFontAtlas.alternatePageLocation(true, page),
                    FacetFontAtlas.alternatePageLocation(true, page));
            assertSame(FacetFontAtlas.alternatePageLocation(false, page),
                    FacetFontAtlas.alternatePageLocation(false, page));
        }
    }
}
