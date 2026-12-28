package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@code canonicalPackPath} runs for every scanned pack path. It used
 * to split the whole path into an array of substrings and join it
 * back, so the normal already-canonical spelling paid the split, a
 * substring per segment and the join only to rebuild the identical
 * string (and the extension check rebuilt it again before that).
 * The first four segments are now read on their spans: an
 * already-canonical path returns itself, and a path that changes is
 * one copy with the changed same-length spans overwritten. The
 * rulings are unchanged: ASCII-only folds, so a long-s assets folder
 * or a dotless-i root, kind, stem or extension stays dead exactly as
 * before, and the namespace, everything past the kind folder and
 * trailing empty segments keep the pack's spelling.
 */
class McPatcherPackScannerCanonicalPackPathSpanContractTest {

    @Test
    void alreadyCanonicalPathsReturnThemselves() {
        String ctm = new String("assets/minecraft/optifine/ctm/glass.properties");
        assertSame(ctm, McPatcherPackScanner.canonicalPackPath(ctm));
        String rootFile = new String("assets/minecraft/optifine/emissive.properties");
        assertSame(rootFile, McPatcherPackScanner.canonicalPackPath(rootFile));
        String cit = new String("assets/minecraft/mcpatcher/cit/armor/diamond.properties");
        assertSame(cit, McPatcherPackScanner.canonicalPackPath(cit));
        // A non-pack path with a lowercase extension is itself too.
        String texture = new String("assets/minecraft/textures/block/stone.png");
        assertSame(texture, McPatcherPackScanner.canonicalPackPath(texture));
        String shortPath = new String("pack.mcmeta");
        assertSame(shortPath, McPatcherPackScanner.canonicalPackPath(shortPath));
    }

    @Test
    void differentlyCasedSegmentsCanonicalize() {
        assertEquals("assets/minecraft/optifine/ctm/glass.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "ASSETS/minecraft/OPTIFINE/CTM/glass.PROPERTIES"));
        assertEquals("assets/minecraft/mcpatcher/cit/diamond.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "Assets/minecraft/McPatcher/CIT/diamond.properties"));
        // The namespace segment keeps the pack's spelling.
        assertEquals("assets/SomeMod/optifine/ctm/glass.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "ASSETS/SomeMod/OPTIFINE/CTM/glass.properties"));
        // Everything past the kind folder keeps its spelling, and
        // trailing empty segments survive; the extension spelling is
        // only canonicalized at the very end of the path, so here it
        // keeps the pack's case exactly as the split-and-join ruled.
        assertEquals("assets/minecraft/optifine/ctm/Sub/Glass.PROPERTIES//",
                McPatcherPackScanner.canonicalPackPath(
                        "ASSETS/minecraft/OPTIFINE/CTM/Sub/Glass.PROPERTIES//"));
        // A kind folder that is neither kind stays as shipped; only
        // the assets, root and extension spellings canonicalize.
        assertEquals("assets/minecraft/optifine/colormap/water.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "ASSETS/minecraft/OPTIFINE/colormap/water.PROPERTIES"));
    }

    @Test
    void fixedNameRootStemsCanonicalize() {
        assertEquals("assets/minecraft/optifine/color.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/optifine/COLOR.PROPERTIES"));
        assertEquals("assets/minecraft/mcpatcher/cit.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "ASSETS/minecraft/MCPATCHER/Cit.Properties"));
        assertEquals("assets/minecraft/optifine/emissive.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/optifine/EMISSIVE.properties"));
        assertEquals("assets/minecraft/optifine/natural.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/optifine/Natural.PROPERTIES"));
        // A non-fixed root file keeps its stem spelling.
        assertEquals("assets/minecraft/optifine/Custom.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/optifine/Custom.PROPERTIES"));
        // A fixed stem with a trailing slash is five segments, not a
        // root file: the stem segment is read as a kind folder, which
        // it is not, so it keeps its spelling.
        assertEquals("assets/minecraft/optifine/COLOR.properties/",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/optifine/COLOR.properties/"));
    }

    @Test
    void extensionOnlyAndNonPackPaths() {
        assertEquals("readme.properties",
                McPatcherPackScanner.canonicalPackPath("readme.PROPERTIES"));
        assertEquals("assets/minecraft/textures/stone.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/textures/stone.PROPERTIES"));
        // A root that is neither optifine nor mcpatcher does not
        // canonicalize its folders; the extension still does.
        assertEquals("ASSETS/minecraft/other/CTM/glass.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "ASSETS/minecraft/other/CTM/glass.PROPERTIES"));
        assertEquals("", McPatcherPackScanner.canonicalPackPath(""));
        assertEquals("/", McPatcherPackScanner.canonicalPackPath("/"));
        assertEquals("assets/minecraft/optifine",
                McPatcherPackScanner.canonicalPackPath("assets/minecraft/optifine"));
        assertEquals("assets//optifine/ctm/glass.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "ASSETS//OPTIFINE/CTM/glass.properties"));
    }

    @Test
    void unicodeFoldsStayDead() {
        // Long-s assets, dotless-i root/kind/stem/extension: ASCII-only
        // folds, so none of these canonicalize as the known spelling.
        assertEquals("a\u017fsets/minecraft/optifine/ctm/glass.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "a\u017fsets/minecraft/optifine/ctm/glass.PROPERTIES"));
        assertEquals("ASSETS/minecraft/opt\u0131fine/CTM/glass.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "ASSETS/minecraft/opt\u0131fine/CTM/glass.PROPERTIES"));
        assertEquals("assets/minecraft/optifine/c\u0131t/glass.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/optifine/c\u0131t/glass.properties"));
        assertEquals("assets/minecraft/optifine/em\u0131ss\u0131ve.properties",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/optifine/em\u0131ss\u0131ve.properties"));
        assertEquals("assets/minecraft/optifine/emissive.propert\u0131es",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/optifine/emissive.propert\u0131es"));
        assertEquals("assets/minecraft/optifine/emissive.propertie\u017f",
                McPatcherPackScanner.canonicalPackPath(
                        "assets/minecraft/optifine/emissive.propertie\u017f"));
    }
}
