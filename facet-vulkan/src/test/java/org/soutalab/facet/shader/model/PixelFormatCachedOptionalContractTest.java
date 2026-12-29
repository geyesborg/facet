package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Second-round perf fix for seat 266 under #1822:
 * {@code PixelFormat.fromString} allocated a fresh
 * {@code Optional.of(...)} on every hit, though there are twelve
 * formats and {@code Optional} is immutable. Each format now returns
 * its one cached Optional; spellings and refusals are unchanged.
 */
class PixelFormatCachedOptionalContractTest {

    @Test
    void everyFormatSharesItsOneOptional() {
        for (PixelFormat format : PixelFormat.values()) {
            assertSame(PixelFormat.fromString(format.name()),
                    PixelFormat.fromString(format.name()));
            assertEquals(Optional.of(format),
                    PixelFormat.fromString(format.name()));
        }
        assertSame(PixelFormat.fromString("RGBA"),
                PixelFormat.fromString("RGBA"));
        assertNotSame(PixelFormat.fromString("RGBA"),
                PixelFormat.fromString("BGRA"));
        assertNotSame(PixelFormat.fromString("RED"),
                PixelFormat.fromString("RED_INTEGER"));
    }

    @Test
    void refusalsAndNullAreUnchanged() {
        assertEquals(Optional.empty(), PixelFormat.fromString("rgba"));
        assertEquals(Optional.empty(), PixelFormat.fromString(" RGBA"));
        assertEquals(Optional.empty(), PixelFormat.fromString(""));
        assertEquals(Optional.empty(),
                PixelFormat.fromString("RED_\u0131NTEGER"));
        assertThrows(NullPointerException.class,
                () -> PixelFormat.fromString(null));
    }
}
