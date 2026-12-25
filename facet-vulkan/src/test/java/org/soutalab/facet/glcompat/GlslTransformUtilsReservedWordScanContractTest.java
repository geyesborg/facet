package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code renameReservedWords} used to regex-scan the whole shader once per
 * reserved word as soon as any one of them appeared, and
 * {@code restoreReservedWords} ran two to four full {@code String.replace}
 * scans even when no renamed identifier was present. The per-rename guard is
 * exact because each pattern only matches its needle between ASCII word
 * boundaries, which is what {@code containsWholeWord} checks; the restore
 * guard is exact because every restore target starts with the renamed
 * prefix. Longer names merely containing a needle, the version gate on
 * {@code sampler}, and the sampler-before-sample restore order must all keep
 * their existing outcomes.
 */
class GlslTransformUtilsReservedWordScanContractTest {

    @Test
    void absentReservedWordsReturnTheSourceUntouched() {
        String source = "void main() { float samples = newsampler; }";
        assertSame(source, GlslTransformUtils.renameReservedWords(source, 450));
        assertSame(source, GlslTransformUtils.restoreReservedWords(source, 330));
    }

    @Test
    void onlyThePresentReservedWordRenames() {
        assertEquals("float glsm_renamed_sample = 1.0; float sampler2D = 2.0;",
                GlslTransformUtils.renameReservedWords(
                        "float sample = 1.0; float sampler2D = 2.0;", 450));
        assertEquals("float glsm_renamed_new = 1.0; float sampleCount = 2.0;",
                GlslTransformUtils.renameReservedWords(
                        "float new = 1.0; float sampleCount = 2.0;", 330));
    }

    @Test
    void samplerRenamesOnlyFromVersion400() {
        String source = "uniform sampler s; float sample = 1.0;";
        assertEquals("uniform sampler s; float glsm_renamed_sample = 1.0;",
                GlslTransformUtils.renameReservedWords(source, 330));
        assertEquals("uniform glsm_renamed_sampler s; float glsm_renamed_sample = 1.0;",
                GlslTransformUtils.renameReservedWords(source, 400));
    }

    @Test
    void needleBesideANonAsciiLetterStillRenames() {
        // Java's \b is ASCII by default, so the accented letter is a boundary
        // on both sides and the guard must not rule the rename out.
        assertEquals("églsm_renamed_sample glsm_renamed_sampleé",
                GlslTransformUtils.renameReservedWords("ésample sampleé", 330));
    }

    @Test
    void restoreKeepsVersionGateAndSamplerBeforeSampleOrder() {
        String source = "glsm_renamed_texture glsm_renamed_new"
                + " glsm_renamed_sampler glsm_renamed_sample";
        assertEquals("texture new sampler sample",
                GlslTransformUtils.restoreReservedWords(source, 330));
        assertEquals("texture new glsm_renamed_sampler glsm_renamed_sample",
                GlslTransformUtils.restoreReservedWords(source, 400));
    }
}
