package org.soutalab.facet.forge.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * The drop import lowercased the whole dropped file name -- copying
 * it whenever it carried a capital, as pack names usually do --
 * just to test whether it ended in {@code .zip}. Only the last
 * four characters decide that, so they are now folded in place,
 * matching the enumeration ruling in ShaderpackDirectoryManager.
 * Rulings are unchanged: ASCII case spellings of the extension
 * pass, everything else refuses exactly as the old
 * {@code toLowerCase(Locale.ROOT).endsWith(".zip")} did.
 */
class ShaderPackFilesZipSuffixContractTest {

    private static boolean hasZipSuffix(String fileName) throws Exception {
        Method method = ShaderPackFiles.class.getDeclaredMethod("hasZipSuffix", String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(null, fileName);
    }

    @Test
    void everyAsciiCaseSpellingPasses() throws Exception {
        assertTrue(hasZipSuffix("Pack.zip"));
        assertTrue(hasZipSuffix("Pack.ZIP"));
        assertTrue(hasZipSuffix("Pack.Zip"));
        assertTrue(hasZipSuffix("Pack.zIp"));
        assertTrue(hasZipSuffix("ComplementaryReimagined_r5.2.1.zip"));
        assertTrue(hasZipSuffix(".zip"));
        assertTrue(hasZipSuffix("a.b.ZIP"));
        assertTrue(hasZipSuffix("....zip"));
    }

    @Test
    void nonZipEndingsRefuse() throws Exception {
        assertFalse(hasZipSuffix(""));
        assertFalse(hasZipSuffix("z"));
        assertFalse(hasZipSuffix("zip"));
        assertFalse(hasZipSuffix(".zi"));
        assertFalse(hasZipSuffix("Pack.txt"));
        assertFalse(hasZipSuffix("Pack.PNG"));
        assertFalse(hasZipSuffix("Pack.zipx"));
        assertFalse(hasZipSuffix("Pack.zip "));
        assertFalse(hasZipSuffix("Packzip"));
        assertFalse(hasZipSuffix("Pack.ziq"));
    }

    @Test
    void nonAsciiKeepsItsExactRuling() throws Exception {
        // Dotted capital I lowercases to i plus a combining dot, so a
        // name spelled with it never ended in .zip under the old
        // ruling either; the Kelvin sign folds to k, not a zip letter.
        assertFalse(hasZipSuffix("Pack.z\u0130p"));
        assertFalse(hasZipSuffix("Pack.ZI\u212a"));
        assertTrue(hasZipSuffix("\u212a.zip"));
        assertTrue(hasZipSuffix("caf\u00e9.ZIP"));
        assertFalse(hasZipSuffix("Pack.\u017fip"));
    }
}
