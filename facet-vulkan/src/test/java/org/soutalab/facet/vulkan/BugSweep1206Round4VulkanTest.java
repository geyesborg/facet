package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.states.Color4;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class BugSweep1206Round4VulkanTest {

    @Test
    void modGlslTranslatorParsesHexLiteralsEndingInFAndUppercase0X() {
        float[] ff = ModGlslTranslator.tryEvaluateUniformInitializer("int", "uMask", 0, "0xFF");
        assertEquals(255.0f, ff[0], "0xFF must not have trailing 'F' stripped as a float suffix");

        float[] upperX = ModGlslTranslator.tryEvaluateUniformInitializer("int", "uMask", 0, "0X1F");
        assertEquals(31.0f, upperX[0], "Uppercase 0X hex literal must parse cleanly");

        float[] negUpperX = ModGlslTranslator.tryEvaluateUniformInitializer("int", "uMask", 0, "-0X0f");
        assertEquals(-15.0f, negUpperX[0], "Negative uppercase -0X0f hex literal must parse cleanly");

        float[] singleF = ModGlslTranslator.tryEvaluateUniformInitializer("int", "uMask", 0, "0xF");
        assertEquals(15.0f, singleF[0], "0xF must parse as 15 instead of throwing NumberFormatException");
    }

    @Test
    void modGlslTranslatorScalarComponentsRecognizesNonSquareAndDoubleMatrices() throws Exception {
        Method sc = ModGlslTranslator.class.getDeclaredMethod("scalarComponents", String.class);
        sc.setAccessible(true);

        assertEquals(2, sc.invoke(null, "mat2x3"));
        assertEquals(3, sc.invoke(null, "mat3x4"));
        assertEquals(4, sc.invoke(null, "dmat4"));
        assertNotEquals(1, sc.invoke(null, "dmat2x4"));
    }

    @Test
    void color4Clamp01ClampsNaNToZero() {
        assertEquals(0.0f, Color4.clamp01(Float.NaN));
        assertEquals(0.0f, Color4.clamp01(-0.5f));
        assertEquals(1.0f, Color4.clamp01(1.5f));
        assertEquals(0.5f, Color4.clamp01(0.5f));
    }
}
