package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * FacetPackCompiler's index reads parse from bounds in the caller's
 * string instead of cutting the digits out first: the mipmap-directive
 * key, the fragment-output location literal, the iris_FragData index,
 * the target-name sort compare and the stage-format target index.
 * Every spelling ruling is the old substring form's - canonical
 * colortex names only, legacy names in list order, hex/octal/u-suffix
 * locations, invalid octal left for the shader compiler, overflow
 * saturating instead of throwing.
 */
class PackCompilerBoundsParseContractTest {

    private static String remap(String fragment, int[] remap, int unionSize) throws Exception {
        Method method = FacetPackCompiler.class.getDeclaredMethod(
                "remapFragOutputs", String.class, int[].class, int.class, String.class);
        method.setAccessible(true);
        try {
            return (String) method.invoke(null, fragment, remap, unionSize, "gbuffers_terrain");
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw e;
        }
    }

    private static int compare(String a, String b) throws Exception {
        Method method = FacetPackCompiler.class.getDeclaredMethod(
                "compareTargetNames", String.class, String.class);
        method.setAccessible(true);
        try {
            return (Integer) method.invoke(null, a, b);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw e;
        }
    }

    @Test
    void mipmapDirectiveSpellingsUnchanged() {
        assertEquals(0, FacetPackCompiler.mipmappedBufferIndex("colortex0MipmapEnabled"));
        assertEquals(15, FacetPackCompiler.mipmappedBufferIndex("colortex15MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex01MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex+1MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex-1MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex16MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex9999999999MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex(
                "colortex000000000001MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortexMipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex1xMipmapEnabled"));
        assertEquals(4, FacetPackCompiler.mipmappedBufferIndex("gaux1MipmapEnabled"));
        assertEquals(0, FacetPackCompiler.mipmappedBufferIndex("gcolorMipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("gaux1xMipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("somethingElse"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("MipmapEnabled"));
    }

    @Test
    void fragOutputLocationSpellingsUnchanged() throws Exception {
        int[] remap = {2, 5};
        assertEquals("layout (location = 5) out vec4 packOutput;\n",
                remap("layout (location = 0x1) out vec4 packOutput;\n", remap, 6));
        assertEquals("layout (location = 5) out vec4 packOutput;\n",
                remap("layout (location = 01u) out vec4 packOutput;\n", remap, 6));
        assertEquals("layout (location = 5) out vec4 iris_FragData1;\n",
                remap("layout (location = 1) out vec4 iris_FragData1;\n", remap, 6));
        String invalidOctal = "layout (location = 08u) out vec4 packOutput;\n";
        assertEquals(invalidOctal, remap(invalidOctal,
                new int[] {2, 3, 4, 5, 6, 7, 8, 9, 12}, 13));
        String overflowFragData = "layout (location = 0) out vec4 iris_FragData9999999999;\n";
        assertEquals(overflowFragData, remap(overflowFragData, remap, 6));
        IllegalStateException named = assertThrows(IllegalStateException.class,
                () -> remap("layout (location = 0x999999999) out vec4 packOutput;\n",
                        remap, 6));
        assertTrue(named.getMessage().contains("no stage slot exists"));
    }

    @Test
    void targetNameCompareUnchanged() throws Exception {
        assertTrue(compare("colortex2", "colortex10") < 0);
        assertTrue(compare("colortex10", "colortex2") > 0);
        assertEquals(0, compare("colortex1", "colortex01"));
        assertTrue(compare("colortex1", "shadowcolor0") < 0);
        assertTrue(compare("gaux1", "gaux12") < 0);
        assertTrue(compare("a1", "aa1") < 0);
        assertTrue(compare("aa1", "a1") > 0);
    }
}
