package org.soutalab.facet.gradle.remapper;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s or dotless-i spelling of
 * {@code META-INF/MANIFEST.MF} is a regular entry under its own name,
 * not the manifest, instead of being canonicalised because
 * {@code equalsIgnoreCase} folded U+017F to {@code s} and U+0131 to
 * {@code i}. Drives the pure seat {@code makeDeterministic} reads
 * through.
 */
class ManifestEntryNameUnicodeFoldContractTest {

    @Test
    void unicodeSpellingsAreNotTheManifest() {
        assertFalse(ReobfuscateCodeAndMixinsTask.isManifestEntryName("META-INF/MANIFE\u017fT.MF"));
        assertFalse(ReobfuscateCodeAndMixinsTask.isManifestEntryName("META-\u0131NF/MANIFEST.MF"));
        assertFalse(ReobfuscateCodeAndMixinsTask.isManifestEntryName("META-INF/MAN\u0131FEST.MF"));
    }

    @Test
    void canonicalAsciiAnyCaseManifestIsUnchanged() {
        assertTrue(ReobfuscateCodeAndMixinsTask.isManifestEntryName("META-INF/MANIFEST.MF"));
        assertTrue(ReobfuscateCodeAndMixinsTask.isManifestEntryName("meta-inf/manifest.mf"));
        assertTrue(ReobfuscateCodeAndMixinsTask.isManifestEntryName("Meta-Inf/Manifest.Mf"));
        assertFalse(ReobfuscateCodeAndMixinsTask.isManifestEntryName("META-INF/OTHER.MF"));
        assertFalse(ReobfuscateCodeAndMixinsTask.isManifestEntryName("MANIFEST.MF"));
        assertFalse(ReobfuscateCodeAndMixinsTask.isManifestEntryName(null));
    }
}
