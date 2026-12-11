package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The honest-advertisement contract for the image-unit surface (issue #437): the Lane 3
 * compiler refuses every program that names a storage image, so the context advertises no
 * image extension and zero image units - whatever the binding ledger's size. The pins run
 * through the public query path ({@link DirectGlCaptureEntry#getInteger}), and the refusal
 * itself is pinned in the compiler's source so the advertisement and the refusal cannot
 * drift apart silently: wiring storage images into the pipeline must move both.
 */
class GlCapsHonestyContractTest {

    @BeforeEach
    void install() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, ctor.newInstance());
    }

    @AfterEach
    void uninstall() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
        GlContextTerms.resetForTest();
    }

    @Test
    void compilerRefusesStorageImagesInBothCompilePaths() throws Exception {
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlShaderCompiler.java"));
        String refusal = "storage images are unsupported by the Lane 3 pipeline layout";
        int first = source.indexOf(refusal);
        assertTrue(first >= 0, "the graphics compile path refuses storage images");
        assertTrue(source.indexOf(refusal, first + 1) > first,
                "the compute compile path refuses storage images too");
    }

    @Test
    void maxImageUnitsAnswersTheServedCount() {
        assertEquals(0, DirectGlCaptureEntry.IMAGE_UNITS_SERVED,
                "no image unit is consumable while the compiler refuses storage images");
        assertEquals(DirectGlCaptureEntry.IMAGE_UNITS_SERVED, DirectGlCaptureEntry.getInteger(0x8F38),
                "GL_MAX_IMAGE_UNITS answers the served count, not the binding ledger size (32)");
    }

    @Test
    void numExtensionsIsTheWhitelistCount() {
        assertEquals(DirectGlCaptureEntry.advertisedExtensions().size(),
                DirectGlCaptureEntry.getInteger(0x821D),
                "GL_NUM_EXTENSIONS counts the whitelist the capability flags claim");
        assertTrue(DirectGlCaptureEntry.advertisedExtensionsString()
                        .contains("GL_EXT_framebuffer_object"),
                "the extension string names the framebuffer-object whitelist entry VoxelMap gates on");
    }

    @Test
    void combinedImageUnitsAndFragmentOutputsIsItsOwnLimit() {
        // Issue #438: 0x8F39 is GL_MAX_COMBINED_IMAGE_UNITS_AND_FRAGMENT_OUTPUTS, not a
        // spelling of the combined texture count - that count is 0x8B4D and is unchanged.
        assertEquals(DirectGlCaptureEntry.COMBINED_IMAGE_UNITS_AND_FRAGMENT_OUTPUTS,
                DirectGlCaptureEntry.getInteger(0x8F39));
        assertEquals(8, DirectGlCaptureEntry.getInteger(0x8F39),
                "0 image units served + 8 writable fragment outputs");
        assertEquals(64, DirectGlCaptureEntry.getInteger(0x8B4D),
                "GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS was already correct and does not move");
    }

    @Test
    void profileMaskClaimsTheCompatibilityBit() {
        // Issue #438: a 3.3 compatibility context must report
        // GL_CONTEXT_COMPATIBILITY_PROFILE_BIT; the mask used to fall through to 0.
        assertEquals(GlContextTerms.COMPATIBILITY_PROFILE_BIT, DirectGlCaptureEntry.getInteger(0x9126),
                "GL_CONTEXT_PROFILE_MASK under the default (compatibility) terms");
    }

    @Test
    void maxSamplesStaysZeroWhileNoMultisampleIsServed() {
        // Issue #438, recorded rather than "fixed" to the spec minimum: the serving code
        // creates every image single-sample (renderbufferStorageMultisample records the
        // requested count and never honors it), so 4 would advertise MSAA that does not
        // exist. The pin holds the honest 0 until real multisample serving lands.
        assertEquals(0, DirectGlCaptureEntry.getInteger(0x8D57), "GL_MAX_SAMPLES");
        assertEquals(0, DirectGlCaptureEntry.getInteger(0x80A9), "GL_SAMPLES tells the same story");
    }

    @Test
    void majorVersionIntegerPathIsIntact() {
        // 0x821B is GL_MAJOR_VERSION: the hint's string switch no longer mislabels it, and
        // the integer path still answers it from the terms.
        assertEquals(3, DirectGlCaptureEntry.getInteger(0x821B));
        assertEquals(3, DirectGlCaptureEntry.getInteger(0x821C), "GL_MINOR_VERSION");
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
