package org.soutalab.facet.glcompat.shader;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The folder-marker line scan that replaced {@code body.split("\n")} plus
 * an empty-line skip in {@code forgetFolderIn}: the non-empty lines, in
 * order, with the split's rulings kept exactly.
 */
class ProgramBinaryCacheFolderMarkerLinesContractTest {
    private static List<String> lines(String body) {
        List<String> out = new ArrayList<>();
        ProgramBinaryCache.forEachFolderMarkerLine(body, out::add);
        return out;
    }

    @Test
    void nonEmptyLinesInOrder() {
        assertEquals(List.of("aa", "bb", "cc"), lines("aa\nbb\ncc"));
        assertEquals(List.of("aa", "bb"), lines("aa\nbb\n"));
        assertEquals(List.of("aa"), lines("aa"));
    }

    @Test
    void emptyLinesSkippedWhereverTheySit() {
        assertEquals(List.of(), lines(""));
        assertEquals(List.of(), lines("\n"));
        assertEquals(List.of(), lines("\n\n\n"));
        assertEquals(List.of("aa", "bb"), lines("\naa\n\nbb\n\n"));
    }

    @Test
    void carriageReturnStaysAttachedToItsLine() {
        // The old split was on "\n" alone, so a CRLF marker body handed
        // fromHex a digest with the carriage return still attached (and
        // refused there); the scan must not quietly trim it.
        assertEquals(List.of("aa\r", "bb\r"), lines("aa\r\nbb\r\n"));
        assertEquals(List.of("\r"), lines("\r\n"));
    }

    @Test
    void otherWhitespaceIsLineContent() {
        assertEquals(List.of(" ", "\t", " aa "), lines(" \n\t\n aa \n"));
    }
}
