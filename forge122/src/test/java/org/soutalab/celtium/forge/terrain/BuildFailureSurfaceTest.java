package org.soutalab.celtium.forge.terrain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The R-124 path 3 failure surface: an exception-completed build must leave a readable
 * trace - the unwrapped exception type, counted per type, the section it died on and
 * the stack head - where the drain's bare counter used to be the only evidence.
 */
class BuildFailureSurfaceTest {

    private static RuntimeException failure(String message) {
        return new ArrayIndexOutOfBoundsException(message);
    }

    @Test
    void emptySurfaceReadsAsNoFailures() {
        BuildFailureSurface surface = new BuildFailureSurface();
        assertEquals(0L, surface.total());
        assertEquals(" buildFailureTypes=0 buildFailureTop=none", surface.censusFragment());
        assertTrue(surface.detailLines().isEmpty());
    }

    @Test
    void completionWrappersUnwrapToTheThrowingType() {
        BuildFailureSurface surface = new BuildFailureSurface();
        Throwable raw = failure("Index -324 out of bounds for length 5832");
        surface.note(3, 4, 5, new CompletionException(new CompletionException(raw)));
        assertEquals(1L, surface.total());
        String fragment = surface.censusFragment();
        assertTrue(fragment.contains("buildFailureTypes=1"), fragment);
        assertTrue(fragment.contains(
                "buildFailureTop=java.lang.ArrayIndexOutOfBoundsException:1"), fragment);
        List<String> lines = surface.detailLines();
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("java.lang.ArrayIndexOutOfBoundsException=1"), lines.get(0));
        assertTrue(lines.get(0).contains("first(3,4,5)"), lines.get(0));
        assertTrue(lines.get(1).contains("section=(3,4,5)"), lines.get(1));
        assertTrue(lines.get(1).contains("Index -324 out of bounds"), lines.get(1));
        assertTrue(lines.get(1).contains("BuildFailureSurfaceTest"),
                "the stack head names the throwing frame: " + lines.get(1));
    }

    @Test
    void countsGroupByTypeAndTheTopTypeLeadsTheCensus() {
        BuildFailureSurface surface = new BuildFailureSurface();
        surface.note(0, 0, 0, failure("a"));
        surface.note(1, 0, 0, new IllegalStateException("b"));
        surface.note(2, 0, 0, failure("c"));
        assertEquals(3L, surface.total());
        String fragment = surface.censusFragment();
        assertTrue(fragment.contains("buildFailureTypes=2"), fragment);
        assertTrue(fragment.contains(
                "buildFailureTop=java.lang.ArrayIndexOutOfBoundsException:2"), fragment);
        String census = surface.detailLines().get(0);
        assertTrue(census.contains("java.lang.IllegalStateException=1 first(1,0,0)"), census);
        // The last line always describes the most recent failure.
        assertTrue(surface.detailLines().get(1).contains("section=(2,0,0)"),
                surface.detailLines().get(1));
    }

    @Test
    void firstSeenSticksToTheFirstSectionOfAType() {
        BuildFailureSurface surface = new BuildFailureSurface();
        surface.note(7, 8, 9, failure("first"));
        surface.note(-1, -2, -3, failure("second"));
        String census = surface.detailLines().get(0);
        assertTrue(census.contains("first(7,8,9)"), census);
        assertTrue(surface.detailLines().get(1).contains("section=(-1,-2,-3)"),
                surface.detailLines().get(1));
    }

    @Test
    void theTypeTableIsBoundedButTheTotalIsNot() {
        // More distinct exception types than the table holds: the tabulated set caps
        // at MAX_TYPES, the overflow folds into a count, and the total still counts
        // every failure.
        Throwable[] samples = {
                new IllegalArgumentException(), new IllegalStateException(),
                new NullPointerException(), new ArithmeticException(),
                new ClassCastException(), new NumberFormatException(),
                new UnsupportedOperationException(), new IndexOutOfBoundsException(),
                new ArrayIndexOutOfBoundsException(), new StringIndexOutOfBoundsException(),
                new NegativeArraySizeException(), new ArrayStoreException(),
                new java.nio.BufferOverflowException(), new java.nio.BufferUnderflowException(),
                new java.util.NoSuchElementException(),
                new java.util.ConcurrentModificationException(),
                new java.util.EmptyStackException(),
                new java.io.UncheckedIOException(new java.io.IOException("x")),
                new SecurityException(), new java.util.MissingResourceException("x", "y", "z"),
                new java.time.DateTimeException("x"),
        };
        BuildFailureSurface surface = new BuildFailureSurface();
        for (int i = 0; i < samples.length; i++) {
            surface.note(i, 0, 0, samples[i]);
        }
        assertEquals((long) samples.length, surface.total());
        String fragment = surface.censusFragment();
        assertTrue(fragment.contains("buildFailureTypes=" + BuildFailureSurface.MAX_TYPES),
                fragment);
        assertTrue(surface.detailLines().get(0).contains(
                "overflowTypes=" + (samples.length - BuildFailureSurface.MAX_TYPES)),
                surface.detailLines().get(0));
    }

    @Test
    void longMessagesAreTruncatedToOneLine() {
        BuildFailureSurface surface = new BuildFailureSurface();
        StringBuilder message = new StringBuilder("start\n");
        for (int i = 0; i < 40; i++) {
            message.append("0123456789");
        }
        surface.note(0, 0, 0, new IllegalStateException(message.toString()));
        String last = surface.detailLines().get(1);
        assertTrue(!last.contains("\n"), "the readout stays one line");
        assertTrue(last.contains("..."), last);
        assertTrue(!last.contains("0123456789012345678901234567890123456789"
                + "0123456789012345678901234567890123456789"
                + "0123456789012345678901234567890123456789"
                + "0123456789012345678901234567890123456789"), "the message was truncated");
    }
}
