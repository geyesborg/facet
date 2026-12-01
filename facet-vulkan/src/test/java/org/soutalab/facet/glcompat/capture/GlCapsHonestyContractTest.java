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
    void noExtensionIsAdvertised() {
        assertEquals(0, DirectGlCaptureEntry.getInteger(0x821D),
                "GL_NUM_EXTENSIONS is 0: the extension string names nothing");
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
