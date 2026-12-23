package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The readback probe's numeric knobs
 * ({@code facet.debug.packAttachmentReadbackFrame} / {@code Frames} /
 * {@code DumpLimit}) resolve through the tree's numeric grammar:
 * surrounding ASCII whitespace is ignored, so a padded value counts
 * instead of {@code Integer.getInteger} silently resolving it to the
 * default, matching the string knobs' ASCII trim. Drives the raw-property
 * production parse {@code create()} uses.
 */
class PackAttachmentReadbackNumericGrammarContractTest {

    @Test
    void asciiPaddedKnobsAreTheValuesAskedFor() {
        PackAttachmentReadbackProbe.Config config = PackAttachmentReadbackProbe.parseConfig(
                null, null, null, " 12 ", "\t8\r\n", " 64");
        assertEquals(12, config.firstFrame());
        assertEquals(8, config.frameCount());
        assertEquals(64, config.dumpLimit());
    }

    @Test
    void paddedZeroIsNotTheDefault() {
        PackAttachmentReadbackProbe.Config config = PackAttachmentReadbackProbe.parseConfig(
                null, null, null, " 0 ", " 0 ", " 0 ");
        assertEquals(0, config.firstFrame());
        assertEquals(0, config.frameCount());
        assertEquals(0, config.dumpLimit());
    }

    @Test
    void canonicalAndDecodeValuesAreUnchanged() {
        PackAttachmentReadbackProbe.Config config = PackAttachmentReadbackProbe.parseConfig(
                null, null, null, "0x10", "010", "+8");
        assertEquals(16, config.firstFrame());
        assertEquals(8, config.frameCount());
        assertEquals(8, config.dumpLimit());
    }

    @Test
    void unsetUnrecognisedAndNegativeKeepDefaultsOrClamp() {
        PackAttachmentReadbackProbe.Config unset = PackAttachmentReadbackProbe.parseConfig(
                null, null, null, null, null, null);
        assertEquals(0, unset.firstFrame());
        assertEquals(4, unset.frameCount());
        assertEquals(256, unset.dumpLimit());

        PackAttachmentReadbackProbe.Config bad = PackAttachmentReadbackProbe.parseConfig(
                null, null, null, "garbage", "", "99999999999999999999");
        assertEquals(0, bad.firstFrame());
        assertEquals(4, bad.frameCount());
        assertEquals(256, bad.dumpLimit());

        PackAttachmentReadbackProbe.Config padded = PackAttachmentReadbackProbe.parseConfig(
                null, null, null, "\u200312", "8\u001c", " -5 ");
        assertEquals(0, padded.firstFrame());
        assertEquals(4, padded.frameCount());
        assertEquals(0, padded.dumpLimit());
    }
}
