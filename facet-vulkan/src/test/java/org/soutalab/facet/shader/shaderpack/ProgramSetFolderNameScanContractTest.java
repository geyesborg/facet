package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@link ProgramSet}'s folder name is the dimension directory path with
 * its leading and trailing slash runs trimmed. That was two
 * {@code replaceAll} regex compiles per construction (one per dimension
 * folder at pack load); it is now a bounds scan with the regexes'
 * rulings kept exactly: only {@code '/'} trims, interior slashes stay,
 * and an empty or all-slashes path answers the empty name.
 */
class ProgramSetFolderNameScanContractTest {

    @Test
    void leadingAndTrailingSlashRunsTrim() {
        assertEquals("world0", ProgramSet.folderNameOf("/world0/"));
        assertEquals("world0", ProgramSet.folderNameOf("world0"));
        assertEquals("world0", ProgramSet.folderNameOf("//world0//"));
        assertEquals("world-1", ProgramSet.folderNameOf("/world-1"));
        assertEquals("world1", ProgramSet.folderNameOf("world1/"));
    }

    @Test
    void interiorSlashesStay() {
        assertEquals("a/b", ProgramSet.folderNameOf("//a/b//"));
        assertEquals("a//b", ProgramSet.folderNameOf("/a//b/"));
        assertEquals("a/b/c", ProgramSet.folderNameOf("a/b/c"));
    }

    @Test
    void emptyAndAllSlashesAnswerEmpty() {
        assertEquals("", ProgramSet.folderNameOf(""));
        assertEquals("", ProgramSet.folderNameOf("/"));
        assertEquals("", ProgramSet.folderNameOf("///"));
    }

    @Test
    void slashRunBeforeOneFinalLineTerminatorTrims() {
        // The old "/+$" $ also matched before one final line terminator,
        // so the slash run there trimmed and the terminator stayed.
        assertEquals("world0\n", ProgramSet.folderNameOf("world0/\n"));
        assertEquals("world0\r\n", ProgramSet.folderNameOf("/world0//\r\n"));
        assertEquals("\n", ProgramSet.folderNameOf("///\n"));
        // Two terminators: the slash run is no longer before the final
        // one, so nothing trims at the tail.
        assertEquals("world0/\n\n", ProgramSet.folderNameOf("world0/\n\n"));
    }

    @Test
    void onlyForwardSlashTrims() {
        assertEquals("\\world0\\", ProgramSet.folderNameOf("\\world0\\"));
        assertEquals(" /world0/ ", ProgramSet.folderNameOf(" /world0/ "));
        assertEquals(" ", ProgramSet.folderNameOf("/ /"));
        assertEquals(".world0.", ProgramSet.folderNameOf("/.world0./"));
    }
}
