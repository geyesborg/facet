package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.NativeRasterState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 scissor-seed scratch contract.
 * {@code DirectGlStateTracker.syncFromRegister} seeds its scissor field from
 * the household ledger and {@code syncToRegister} compares the ledger's box
 * against its own field on the way back; both run once per raw-GL excursion
 * and both used to resolve the box through the copying getter
 * {@code NativeRasterState.scissorBox()}, paying one {@code int[4]} per sync
 * for values read synchronously (an arraycopy in the seed, an elementwise
 * comparison in the write-back) and never retained. Both sites now read the
 * ledger's refill scratch {@code scissorBoxScratch()}, whose contract the
 * execution tests below pin against the production ledger state.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which getter
 * form the two sync methods call is a wiring shape no device-free execution
 * can observe (the syncs need the live register and mirror), so the shape
 * itself is the contract there.
 */
final class DirectGlScissorSeedScratchContractTest {

    private static final String TRACKER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        return direct;
    }

    private NativeRasterState raster;
    private int[] savedBox;

    @BeforeEach
    void snapshotLedger() {
        this.raster = NativeRasterState.current();
        this.raster.beforeChange(null);
        int[] box = this.raster.scissorBox();
        this.savedBox = box == null ? null : box.clone();
    }

    @AfterEach
    void restoreLedger() {
        if (this.savedBox != null) {
            this.raster.scissor(this.savedBox[0], this.savedBox[1], this.savedBox[2], this.savedBox[3]);
        }
    }

    @Test
    void theScratchIsOneSharedInstancePerLedger() {
        this.raster.scissor(5, 6, 70, 80);
        assertSame(this.raster.scissorBoxScratch(), this.raster.scissorBoxScratch(),
                "the scissor box scratch must be one shared instance");
    }

    @Test
    void theScratchResolvesExactlyLikeTheCopyingGetter() {
        this.raster.scissor(5, 6, 70, 80);
        assertArrayEquals(this.raster.scissorBox(), this.raster.scissorBoxScratch());
        this.raster.scissor(9, 9, 90, 90);
        assertArrayEquals(new int[] {9, 9, 90, 90}, this.raster.scissorBoxScratch(),
                "a refill must fully overwrite the previous box");
        assertArrayEquals(this.raster.scissorBox(), this.raster.scissorBoxScratch());
    }

    @Test
    void theCopyingGetterKeepsItsCopySemantics() {
        this.raster.scissor(5, 6, 70, 80);
        int[] first = this.raster.scissorBox();
        int[] second = this.raster.scissorBox();
        assertNotSame(first, second, "the copying getter must keep handing out fresh copies");
        assertNotSame(first, this.raster.scissorBoxScratch(),
                "the copying getter must never hand out the scratch");
        first[0] = -1;
        assertEquals(5, this.raster.scissorBoxScratch()[0],
                "writes into a handed-out copy must not reach the scratch or the ledger");
    }

    @Test
    void noBoxRecordedResolvesToNullOnBothForms() {
        NativeRasterState fresh = new NativeRasterState();
        assertNull(fresh.scissorBox());
        assertNull(fresh.scissorBoxScratch());
    }

    @Test
    void theTrackerSyncsReadTheScratchForm() throws IOException {
        String tracker = read(TRACKER);
        assertEquals(2, tracker.split("raster\\.scissorBoxScratch\\(\\)", -1).length - 1,
                "both sync sites (seed and write-back) must read the refill scratch");
        assertTrue(!tracker.contains("raster.scissorBox()"),
                "the tracker must not resolve the box through the copying getter");
    }
}
