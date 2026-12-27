package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A uniform's type name is searched for the word {@code image} in
 * place, in any ASCII case, instead of allocating a lowered copy of
 * every type name on every program translation only to search it.
 * The rulings are the lowered copy's: a real image type is listed as
 * an image, a type merely carrying the word in any case is refused
 * as an unsupported image type, and an ordinary type packs as before.
 */
class ModGlslTranslatorImageWordScanContractTest {

    private static ModGlslTranslator.Result compute(String declaration) {
        return ModGlslTranslator.translateComputeDirect("""
                #version 450
                layout(local_size_x = 1) in;
                %s
                void main() {
                }
                """.formatted(declaration));
    }

    @Test
    void realImageTypesAreListedAsImages() {
        for (String type : new String[] {"image2D", "iimage3D", "uimage1D"}) {
            ModGlslTranslator.Result result = compute("uniform " + type + " img;");
            assertTrue(result.ok(), () -> type + " refused: " + result.failure());
            assertEquals(1, result.images().size(), type);
            assertEquals(type, result.images().get(0).type());
            assertTrue(result.uniforms().isEmpty(), type);
        }
    }

    @Test
    void aTypeCarryingTheWordInAnyCaseIsRefusedAsAnImage() {
        for (String type : new String[] {
                "IMAGE2D", "ImAgE2D", "myimage", "imagefoo", "xIMAGEy", "imageCube"}) {
            ModGlslTranslator.Result result = compute("uniform " + type + " img;");
            assertFalse(result.ok(), type);
            assertEquals("image uniform img has unsupported image type " + type,
                    result.failure(), type);
        }
    }

    @Test
    void ordinaryTypesPackAsBefore() {
        ModGlslTranslator.Result result = compute("uniform vec3 tint;\nuniform float gain;");
        assertTrue(result.ok(), () -> "refused: " + result.failure());
        assertEquals(2, result.uniforms().size());
        assertEquals("tint", result.uniforms().get(0).name());
        assertEquals("gain", result.uniforms().get(1).name());
        assertTrue(result.images().isEmpty());
    }

    @Test
    void aNearMissTypeIsNotAnImage() {
        // "imag" without the final e, and the letters out of order, are
        // ordinary (unknown) types: the refusal, if any, is not the
        // image one.
        for (String type : new String[] {"imag2D", "imgage", "amige"}) {
            ModGlslTranslator.Result result = compute("uniform " + type + " thing;");
            assertFalse(result.ok() && !result.images().isEmpty(), type);
            if (!result.ok()) {
                assertFalse(result.failure().contains("unsupported image type"),
                        () -> type + ": " + result.failure());
            }
        }
    }
}
