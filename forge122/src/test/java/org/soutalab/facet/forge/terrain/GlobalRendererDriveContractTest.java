package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #5934: a {@code TileEntitySpecialRenderer} that declares
 * {@code isGlobalRenderer(te) == true} renders globally (beacon-style), and
 * vanilla drives it with no frustum test on {@code getRenderBoundingBox()}.
 * Facet's block-entity drive must not frustum- or Hi-Z-cull it just because
 * its render box is ordinary and contained in its section.
 *
 * <p>The classification and drive verdicts are executed below against stub
 * tile entities with registered stub renderers. Structural pins (AGENTS.md):
 * the index classification seat and the section-bucket seat inside
 * {@code renderBlockEntities} are game-bound (live chunk map, live world,
 * backend), so their routing through the executed verdicts is pinned on the
 * source shape, which is itself the contract there; the pins are labelled.
 */
class GlobalRendererDriveContractTest {

    private static final AxisAlignedBB CONTAINED = new AxisAlignedBB(4, 4, 4, 5, 5, 5);

    private static class StubTileEntity extends TileEntity {
        @Override
        public AxisAlignedBB getRenderBoundingBox() {
            return CONTAINED;
        }
    }

    private static final class GlobalStubTileEntity extends StubTileEntity {
    }

    private static final class PlainStubTileEntity extends StubTileEntity {
    }

    private static final class UnregisteredStubTileEntity extends StubTileEntity {
    }

    static {
        ClientRegistry.bindTileEntitySpecialRenderer(GlobalStubTileEntity.class,
                new TileEntitySpecialRenderer<GlobalStubTileEntity>() {
                    @Override
                    public void render(GlobalStubTileEntity te, double x, double y, double z,
                                       float partialTicks, int destroyStage, float alpha) {
                    }

                    @Override
                    public boolean isGlobalRenderer(GlobalStubTileEntity te) {
                        return true;
                    }
                });
        ClientRegistry.bindTileEntitySpecialRenderer(PlainStubTileEntity.class,
                new TileEntitySpecialRenderer<PlainStubTileEntity>() {
                    @Override
                    public void render(PlainStubTileEntity te, double x, double y, double z,
                                       float partialTicks, int destroyStage, float alpha) {
                    }
                });
    }

    /** A camera whose frustum rejects every box. */
    private static final ICamera REJECT_ALL = new ICamera() {
        @Override
        public void setPosition(double x, double y, double z) {
        }

        @Override
        public boolean isBoundingBoxInFrustum(AxisAlignedBB box) {
            return false;
        }
    };

    /** A camera whose frustum accepts every box. */
    private static final ICamera ACCEPT_ALL = new ICamera() {
        @Override
        public void setPosition(double x, double y, double z) {
        }

        @Override
        public boolean isBoundingBoxInFrustum(AxisAlignedBB box) {
            return true;
        }
    };

    @Test
    void globalRendererIsDetectedFromTheRegisteredRenderer() {
        assertTrue(FacetTerrainDriver.isGlobalRenderer(new GlobalStubTileEntity()),
                "a renderer returning isGlobalRenderer == true is global");
        assertFalse(FacetTerrainDriver.isGlobalRenderer(new PlainStubTileEntity()),
                "the default renderer answer is not global");
        assertFalse(FacetTerrainDriver.isGlobalRenderer(new UnregisteredStubTileEntity()),
                "no registered renderer cannot prove global");
    }

    @Test
    void globalRendererWithAContainedBoxIsDrivenOffFrustum() {
        // The defect's exact shape: the stub's box is contained in its
        // section and the camera rejects it, yet the drive verdict is drive.
        assertTrue(FacetTerrainDriver.renderBoxContainedInSection(CONTAINED, 0, 0, 0),
                "the stub box really is contained in section (0,0,0)");
        assertTrue(FacetTerrainDriver.blockEntityPassesFrustum(new GlobalStubTileEntity(), REJECT_ALL),
                "a global renderer is driven even when its box is off-frustum");
        assertFalse(FacetTerrainDriver.blockEntityPassesFrustum(new PlainStubTileEntity(), REJECT_ALL),
                "a non-global renderer with the same box stays frustum-culled");
        assertTrue(FacetTerrainDriver.blockEntityPassesFrustum(new PlainStubTileEntity(), ACCEPT_ALL),
                "a non-global renderer inside the frustum is driven");
        assertTrue(FacetTerrainDriver.blockEntityPassesFrustum(new PlainStubTileEntity(), null),
                "a null camera drives everything, as before");
    }

    // Structural pin (AGENTS.md): indexChunkTileEntities reads a live chunk's
    // tile-entity map, so its classification routing - global renderers are
    // never sectioned - is pinned on the source shape. The verdict it routes
    // through (isGlobalRenderer) is executed above.
    @Test
    void indexClassificationNeverSectionsAGlobalRenderer() throws Exception {
        String source = readMainSource(
                "org/soutalab/facet/forge/terrain/FacetTerrainDriver.java");
        assertEquals(1, countOccurrences(source,
                        "pos != null && !isGlobalRenderer(renderer, te)"),
                "index classification sections only non-global renderers");
    }

    // Structural pin (AGENTS.md): the section-bucket seat needs a live
    // backend for its Hi-Z queries, so its exemption routing is pinned on
    // the source shape. The verdict it routes through is executed above.
    @Test
    void sectionBucketSeatExemptsGlobalRenderersFromFrustumAndHiZ() throws Exception {
        String source = readMainSource(
                "org/soutalab/facet/forge/terrain/FacetTerrainDriver.java");
        assertEquals(1, countOccurrences(source,
                        "if (!globalRenderer && (!bucketInFrustum || !sectionOcclusionVisible))"),
                "the bucket seat's section-level culling exempts global renderers");
        assertEquals(1, countOccurrences(source,
                        "if (!globalRenderer && backend != null && box != null"),
                "the bucket seat's per-entity Hi-Z test exempts global renderers");
    }

    private static String readMainSource(String relative) throws Exception {
        Path moduleRelative = Path.of("src/main/java", relative);
        if (Files.exists(moduleRelative)) {
            return Files.readString(moduleRelative);
        }
        return Files.readString(Path.of("forge122/src/main/java", relative));
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }
}
