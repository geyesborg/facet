package org.soutalab.facet.glcompat.ffp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item 29(b) re-separation instruments, executed against the real census.
 * <p>
 * {@code FACET_FFP_LIGHTMAP} names the unit-1 term's inputs at the draw - unit 1 enabled/bound,
 * the tex-env mode and constant alpha, the resident coordinate pair, and the texture matrix -
 * so one leg separates a disabled or unbound unit, a combine that zeroes the term, and a matrix
 * that misses the 16x16 from the light-map content itself. The census body is pure mirror reads:
 * {@code GLStateManager}'s unit states, tex-env records, texture matrices and the resident
 * brightness pair are all CPU ledgers, so these tests drive the census itself through every
 * value the contract exists to distinguish, and verify the print carries the live values, the
 * value-change cap suppresses an unchanged signature, and the print limit holds. Only the
 * preDraw seat placement stays structural (a shape property of the draw path, per
 * docs/test-contracts.md).
 */
class FfpLightmapCensusContractTest {

    private PrintStream savedOut;
    private ByteArrayOutputStream captured;
    private Object savedProgram;

    @BeforeEach
    void captureStdoutAndResetCensus() throws ReflectiveOperationException {
        this.savedOut = System.out;
        this.captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(this.captured));
        setStatic("ffpLightmapPrints", 0);
        setStatic("ffpLightmapLastSignature", null);
        // The census reads the live program's uniform contents through the GL executor when a
        // program is bound - a device-bound read no CPU run can perform. With no program bound
        // the census takes its "none" variant path and every input it names is a CPU mirror
        // read, which is the half these tests execute.
        Field programField = ShaderManager.class.getDeclaredField("currentProgram");
        programField.setAccessible(true);
        this.savedProgram = programField.get(ShaderManager.getInstance());
        programField.set(ShaderManager.getInstance(), null);
    }

    @AfterEach
    void restoreStdoutAndMirror() throws ReflectiveOperationException {
        System.setOut(this.savedOut);
        Field programField = ShaderManager.class.getDeclaredField("currentProgram");
        programField.setAccessible(true);
        programField.set(ShaderManager.getInstance(), this.savedProgram);
        org.soutalab.facet.glcompat.GLStateManager.setTexture2DEnabled(1, false);
        setBrightness(0.0f, 0.0f);
        try {
            Object matrix = org.soutalab.facet.glcompat.GLStateManager.getTextures().getTextureUnitMatrix(1);
            Method identity = matrix.getClass().getMethod("identity");
            identity.invoke(matrix);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        setEnvAlpha(1, 1.0f);
        setEnvField(1, "mode", 8448); // GL_MODULATE
        setEnvField(1, "combineRgb", 0);
    }

    private static void setStatic(String name, Object value) throws ReflectiveOperationException {
        Field field = ShaderManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    private static int staticInt(String name) throws ReflectiveOperationException {
        Field field = ShaderManager.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(null);
    }

    private static void note() {
        try {
            Method method = ShaderManager.class.getDeclaredMethod("noteFfpLightmapState");
            method.setAccessible(true);
            method.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void setBrightness(float x, float y) throws ReflectiveOperationException {
        // glCtx is the GLStateManager context object; the resident pair are plain float fields on it.
        Method ctxMethod = org.soutalab.facet.glcompat.GLStateManager.class.getDeclaredMethod("ctx");
        ctxMethod.setAccessible(true);
        Object ctx = ctxMethod.invoke(null);
        Class<?> type = ctx.getClass();
        while (type != null) {
            try {
                Field bx = type.getDeclaredField("lastBrightnessX");
                Field by = type.getDeclaredField("lastBrightnessY");
                bx.setAccessible(true);
                by.setAccessible(true);
                bx.setFloat(ctx, x);
                by.setFloat(ctx, y);
                return;
            } catch (NoSuchFieldException e) {
                type = type.getSuperclass();
            }
        }
        throw new IllegalStateException("lastBrightnessX not found on the GLStateManager context");
    }

    private static Object texEnvState(int unit) {
        return org.soutalab.facet.glcompat.GLStateManager.getTextures().getTexEnvState(unit);
    }

    private static void setEnvField(int unit, String name, int value) {
        try {
            Field field = texEnvState(unit).getClass().getField(name);
            field.setInt(texEnvState(unit), value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void setEnvAlpha(int unit, float value) {
        try {
            Field field = texEnvState(unit).getClass().getField("envColorA");
            field.setFloat(texEnvState(unit), value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private String output() {
        return this.captured.toString();
    }

    // ---- Execution tests ----------------------------------------------------------

    @Test
    void theCensusPrintsTheLiveUnitOneTerm() throws ReflectiveOperationException {
        org.soutalab.facet.glcompat.GLStateManager.setTexture2DEnabled(1, true);
        setBrightness(0.0f, 240.0f / 256.0f);
        setEnvAlpha(1, 0.75f);

        note();

        String line = output();
        assertTrue(line.contains("FACET_FFP_LIGHTMAP"), "the census prints under its instrument name: " + line);
        assertTrue(line.contains("enabled=1"), "the census reads unit 1's enable: " + line);
        assertTrue(line.contains("envColorA=0.75"),
                "the census reads the tex-env constant alpha, the INTERPOLATE factor: " + line);
        assertTrue(line.contains("coord=0.0," + (240.0f / 256.0f)),
                "the census reads the resident coordinate pair the draw shades with: " + line);
    }

    @Test
    void aDisabledUnitPrintsAsDisabled() throws ReflectiveOperationException {
        org.soutalab.facet.glcompat.GLStateManager.setTexture2DEnabled(1, false);

        note();

        assertTrue(output().contains("enabled=0"),
                "a disabled unit is named as such - the separation the census exists for: " + output());
    }

    @Test
    void theValueChangeCapSuppressesAnUnchangedSignature() throws ReflectiveOperationException {
        org.soutalab.facet.glcompat.GLStateManager.setTexture2DEnabled(1, true);

        note();
        int lengthAfterFirst = output().length();
        note();
        assertEquals(lengthAfterFirst, output().length(),
                "the same signature twice prints once - the cap that keeps the instrument affordable");
        assertEquals(1, staticInt("ffpLightmapPrints"), "one print counted");

        setEnvAlpha(1, 0.5f);
        note();
        assertTrue(output().length() > lengthAfterFirst,
                "a changed input prints again with the new signature");
        assertEquals(2, staticInt("ffpLightmapPrints"), "the second signature counted");
    }

    @Test
    void theTexEnvModeAndCombineAreNamed() throws ReflectiveOperationException {
        setEnvField(1, "mode", 34160); // GL_COMBINE
        setEnvField(1, "combineRgb", 34165); // GL_INTERPOLATE

        note();

        assertTrue(output().contains("envMode=34160"),
                "the census reads the tex-env mode: " + output());
        assertTrue(output().contains("combineRgb=34165"),
                "the census reads the combine that can zero the term: " + output());
    }

    @Test
    void thePrintLimitHolds() throws ReflectiveOperationException {
        note();
        assertEquals(1, staticInt("ffpLightmapPrints"));

        setStatic("ffpLightmapPrints", 256); // FFP_LIGHTMAP_PRINT_LIMIT
        String before = output();
        note();
        assertEquals(before, output(),
                "at the print limit the census falls silent - an instrument must never flood the log");
    }

    @Test
    void theTextureMatrixIsRead() throws ReflectiveOperationException {
        Object matrix = org.soutalab.facet.glcompat.GLStateManager.getTextures().getTextureUnitMatrix(1);
        try {
            Method m00 = matrix.getClass().getMethod("m00", float.class);
            m00.invoke(matrix, 0.5f);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }

        note();

        assertTrue(output().contains("mat=0.5,"),
                "the census reads the texture matrix that maps the pair onto the 16x16: " + output());
    }

    // ---- Documented structural exception (docs/test-contracts.md) -------------------

    /**
     * Structural exception: the census body is fully executed above, but the seat placement -
     * the census running only for draws that carry no vertex lightmap - is a property of the
     * preDraw call shape, and preDraw itself drives the FFP variant machinery behind a GL
     * executor no CPU run can stand up. It remains a source pin.
     */
    @Test
    void censusRunsOnlyForBrightnessLessDraws() throws IOException {
        String source = shaderManager();
        int preDraw = source.indexOf("public void preDraw(boolean hasColor");
        assertTrue(preDraw >= 0, "the FFP preDraw seat was not found");
        int gate = source.indexOf("if (!hasLightmap)", preDraw);
        int call = source.indexOf("noteFfpLightmapState();", preDraw);
        assertTrue(gate > preDraw && call > gate,
                "the census is gated on the draw carrying no vertex lightmap");
    }

    private static String shaderManager() throws IOException {
        Path[] candidates = {
                Paths.get("facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ShaderManager.java"),
                Paths.get("src/main/java/org/soutalab/facet/glcompat/ffp/ShaderManager.java"),
                Paths.get("../facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ShaderManager.java"),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        return Files.readString(candidates[0]);
    }
}
