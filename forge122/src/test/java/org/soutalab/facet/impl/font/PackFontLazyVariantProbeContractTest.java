package org.soutalab.facet.impl.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Probe-order contract for the lazy folder-spelling variants in
 * {@link PackFont#load}: building each candidate only when its probe is
 * reached must not change which paths are probed, in which order, or
 * which page wins. The expected sequence is the pre-seat mirror: roots
 * mcpatcher, optifine, textures; within a root the exact, upper-root,
 * upper-folder and upper-both spellings; within a spelling the lowercase
 * extension before {@code .PNG}.
 */
class PackFontLazyVariantProbeContractTest {

    private static byte[] png() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB), "png", out);
        return out.toByteArray();
    }

    /** The full pre-seat probe sequence for one relative font path. */
    private static List<String> mirrorProbes(String relative) {
        List<String> probes = new ArrayList<>();
        for (String root : List.of("mcpatcher", "optifine", "textures")) {
            String upperRoot = root.toUpperCase(Locale.ROOT);
            String upperFont = "FONT" + relative.substring("font".length());
            for (String candidate : List.of(
                    root + "/" + relative,
                    upperRoot + "/" + relative,
                    root + "/" + upperFont,
                    upperRoot + "/" + upperFont)) {
                probes.add(candidate);
                probes.add(candidate.substring(0, candidate.length() - 4) + ".PNG");
            }
        }
        return probes;
    }

    private static PackFont.Resources recording(
            Map<String, byte[]> files, List<String> probed) {
        return path -> {
            probed.add(path);
            byte[] bytes = files.get(path);
            return bytes == null ? null : new ByteArrayInputStream(bytes);
        };
    }

    @Test
    void fullMissProbesEverySpellingInMirrorOrder() {
        List<String> probed = new ArrayList<>();
        assertNull(PackFont.load("textures/font/ascii.png", recording(Map.of(), probed)));
        assertEquals(mirrorProbes("font/ascii.png"), probed);
    }

    @Test
    void firstHitProbesNothingPastItButTheSidecar() throws IOException {
        List<String> probed = new ArrayList<>();
        PackFont.Page page = PackFont.load("textures/font/ascii.png",
                recording(Map.of("mcpatcher/font/ascii.png", png()), probed));
        assertNotNull(page);
        assertEquals("mcpatcher/font/ascii.png", page.path());
        assertEquals(List.of(
                "mcpatcher/font/ascii.png",
                "mcpatcher/font/ascii.properties",
                "mcpatcher/font/ascii.PROPERTIES"), probed);
    }

    @Test
    void lateUppercaseHitProbesTheMirrorPrefixThenTheSidecar() throws IOException {
        List<String> probed = new ArrayList<>();
        PackFont.Page page = PackFont.load("textures/font/unicode_page_2a.png",
                recording(Map.of("TEXTURES/FONT/unicode_page_2a.PNG", png()), probed));
        assertNotNull(page);
        assertEquals("TEXTURES/FONT/unicode_page_2a.PNG", page.path());
        List<String> expected = new ArrayList<>(mirrorProbes("font/unicode_page_2a.png"));
        expected.add("TEXTURES/FONT/unicode_page_2a.properties");
        expected.add("TEXTURES/FONT/unicode_page_2a.PROPERTIES");
        assertEquals(expected, probed);
    }
}
