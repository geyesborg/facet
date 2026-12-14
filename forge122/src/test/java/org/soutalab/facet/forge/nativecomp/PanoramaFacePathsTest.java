package org.soutalab.facet.forge.nativecomp;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.nativecomp.PanoramaNativeWiring.FacePaths;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The native panorama draws the pictures the menu names, not a fixed list of its own. */
class PanoramaFacePathsTest {

    private static ResourceLocation[] six(String domain) {
        ResourceLocation[] paths = new ResourceLocation[6];
        for (int i = 0; i < paths.length; i++) {
            paths[i] = new ResourceLocation(domain, "panorama_" + i + ".png");
        }
        return paths;
    }

    @Test
    void aModsPicturesReplaceTheOldOnes() {
        FacePaths paths = new FacePaths();
        ResourceLocation[] live = six("minecraft");
        assertTrue(paths.update(live));
        assertFalse(paths.update(six("minecraft")), "the same pictures need no new upload");
        live[3] = new ResourceLocation("biomesoplenty", "panorama_3.png");
        assertTrue(paths.update(live), "an entry replaced in place counts too");
        assertArrayEquals(live, paths.get());
    }

    @Test
    void anUnusableArrayLeavesTheFrameToCapture() {
        FacePaths paths = new FacePaths();
        paths.update(six("minecraft"));
        assertTrue(paths.update(new ResourceLocation[5]));
        assertNull(paths.get());
        assertFalse(paths.update(null));
        assertFalse(paths.update(new ResourceLocation[6]));
        assertNull(paths.get());
    }

    @Test
    void largerFacesAreAveragedAndOthersKeepTheirPixels() {
        BufferedImage large = new BufferedImage(4, 2, BufferedImage.TYPE_INT_ARGB);
        large.setRGB(0, 0, 0xFF000000);
        large.setRGB(1, 0, 0xFF640000);
        large.setRGB(0, 1, 0xFF000000);
        large.setRGB(1, 1, 0xFF640000);
        assertEquals(0xFF320000, PanoramaNativeWiring.resample(large, 1 << 1)[0] | 0xFF000000);

        BufferedImage same = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        same.setRGB(1, 0, 0xFF123456);
        assertEquals(0xFF123456, PanoramaNativeWiring.resample(same, 2)[1]);
        assertEquals(0xFF123456, PanoramaNativeWiring.resample(same, 4)[3]);
    }
}
