package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A watch size is plain ASCII digits: {@code Integer.parseInt} alone also
 * accepts a leading {@code +} and non-ASCII digits through
 * {@code Character.digit}, so plus-signed and Arabic-Indic/fullwidth digit
 * sizes aimed the watch as canonical even though a control-padded size
 * already drops as malformed and property whitespace is ASCII.
 */
final class MirrorSourceWatchNumericSpellingContractTest {

    @Test
    void plusSignedAndUnicodeDigitSizesDoNotAimTheWatch() {
        assertTrue(MirrorSourceWatch.parse("+64x64:capture").isEmpty(),
                "a plus-signed width drops like a garbled one");
        assertTrue(MirrorSourceWatch.parse("64x+64:capture").isEmpty(),
                "a plus-signed height drops");
        assertTrue(MirrorSourceWatch.parse("\u0666\u0664x64:capture").isEmpty(),
                "an Arabic-Indic digit width drops");
        assertTrue(MirrorSourceWatch.parse("64x\uff16\uff14:capture").isEmpty(),
                "a fullwidth digit height drops");
        assertTrue(MirrorSourceWatch.parse("6\u0664x64:capture").isEmpty(),
                "a mixed ASCII/Unicode digit width drops");
        assertTrue(MirrorSourceWatch.parse("+064x64:capture").isEmpty(),
                "a plus-signed leading-zero width drops");
    }

    @Test
    void canonicalSizesStillAimAndMalformedSizesStillDrop() {
        MirrorSourceWatch watch = MirrorSourceWatch.parse("64x64:capture");
        assertEquals(1, watch.size());
        assertNotNull(watch.match(64, 64, "capture"));

        MirrorSourceWatch padded = MirrorSourceWatch.parse(" 064x64 : capture ");
        assertEquals(1, padded.size(), "ASCII pads and leading zeros still parse");
        assertNotNull(padded.match(64, 64, "capture"));

        assertEquals(1, MirrorSourceWatch.parse("2147483647x1:capture").size(),
                "Integer.MAX_VALUE still parses");
        assertTrue(MirrorSourceWatch.parse("2147483648x1:capture").isEmpty(),
                "overflow still drops the entry");
        assertTrue(MirrorSourceWatch.parse("0x64:capture").isEmpty(), "zero still drops");
        assertTrue(MirrorSourceWatch.parse("-2x64:capture").isEmpty(), "negative still drops");
        assertTrue(MirrorSourceWatch.parse("-0x64:capture").isEmpty(), "signed zero still drops");
        assertTrue(MirrorSourceWatch.parse("64x\u000164:capture").isEmpty(),
                "a control-padded height still drops");
        assertTrue(MirrorSourceWatch.parse("garbledx64:capture").isEmpty(),
                "a garbled width still drops");
    }
}
