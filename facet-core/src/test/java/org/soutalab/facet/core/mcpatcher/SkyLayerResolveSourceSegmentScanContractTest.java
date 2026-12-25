package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link SkyLayer#resolveSource} reads the assets/namespace/root spelling
 * from the first three properties-path segments with one in-place scan
 * instead of a {@code split("/")} per extract helper, and scans the
 * resolved path for {@code ..} segments in place too. These pins keep
 * the split form's exact ruling: the pack's spelling is preserved, the
 * namespace stays exact, trailing-empty segments still drop (so
 * {@code assets//} defaults the namespace while {@code assets//sky/...}
 * reads the empty one), root lookalikes stay dead, and only a whole
 * {@code ..} segment refuses as traversal.
 */
class SkyLayerResolveSourceSegmentScanContractTest {

    private static final String LOWER_PROPS =
            "assets/minecraft/optifine/sky/world0/sky1.properties";

    @Test
    void packSpellingAndExactNamespacePreserved() {
        String props = "ASSETS/ExampleMod/OPTIFINE/sky/world0/sky1.properties";
        assertEquals("ASSETS/ExampleMod/OPTIFINE/x.png",
                SkyLayer.resolveSource("~/x.png", props));
        assertEquals("ASSETS/ExampleMod/t/x.png",
                SkyLayer.resolveSource("ExampleMod:t/x.png", props));
        // A differently-cased namespace is another namespace: canonical
        // assets spelling, as before.
        assertEquals("assets/examplemod/t/x.png",
                SkyLayer.resolveSource("examplemod:t/x.png", props));
        assertEquals("ASSETS/minecraft/OPTIFINE/x.png",
                SkyLayer.resolveSource("~/x.png",
                        "ASSETS\\minecraft\\OPTIFINE\\sky\\sky1.properties"));
    }

    @Test
    void trailingEmptySegmentsStillDropLikeSplit() {
        // Empty namespace segment with more path after it reads empty.
        assertEquals("assets//mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png", "assets//sky/sky1.properties"));
        assertEquals("assets//optifine/x.png",
                SkyLayer.resolveSource("~/x.png", "assets//optifine/sky1.properties"));
        // Nothing but slashes after assets: split dropped the trailing
        // empties, so namespace and root both default.
        assertEquals("assets/minecraft/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png", "assets//"));
        assertEquals("assets/minecraft/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png", "assets/"));
        assertEquals("assets/minecraft/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png", "assets"));
        // Short paths still read what segments they have.
        assertEquals("assets/examplemod/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png", "assets/examplemod"));
        assertEquals("assets/examplemod/optifine/x.png",
                SkyLayer.resolveSource("~/x.png", "assets/examplemod/optifine"));
    }

    @Test
    void segmentNearMissesStayDead() {
        assertEquals("assets/minecraft/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png",
                        "assetsx/minecraft/optifine/sky1.properties"));
        assertEquals("assets/minecraft/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png",
                        "foo/minecraft/optifine/sky1.properties"));
        assertEquals("assets/minecraft/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png",
                        "/assets/minecraft/optifine/sky1.properties"));
        assertEquals("assets/minecraft/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png",
                        "assets/minecraft/optifineX/sky1.properties"));
        assertEquals("assets/minecraft/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png",
                        "assets/minecraft/mcpatcher2/sky1.properties"));
        assertEquals("assets/minecraft/mcpatcher/x.png",
                SkyLayer.resolveSource("~/x.png",
                        "assets/minecraft/optifin/sky1.properties"));
    }

    @Test
    void onlyWholeDotDotSegmentRefuses() {
        assertNull(SkyLayer.resolveSource("a/../b.png", LOWER_PROPS));
        assertNull(SkyLayer.resolveSource("x/..", LOWER_PROPS));
        assertNull(SkyLayer.resolveSource("../x.png", LOWER_PROPS));
        assertNull(SkyLayer.resolveSource("..", LOWER_PROPS));
        assertEquals("assets/minecraft/.../x.png",
                SkyLayer.resolveSource(".../x.png", LOWER_PROPS));
        assertEquals("assets/minecraft/..x/y.png",
                SkyLayer.resolveSource("..x/y.png", LOWER_PROPS));
        assertEquals("assets/minecraft/x/.../y.png",
                SkyLayer.resolveSource("x/.../y.png", LOWER_PROPS));
        assertEquals("assets/minecraft/x/..y",
                SkyLayer.resolveSource("x/..y", LOWER_PROPS));
    }
}
