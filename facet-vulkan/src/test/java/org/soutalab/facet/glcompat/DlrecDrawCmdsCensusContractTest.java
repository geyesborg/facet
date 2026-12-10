package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The FACET_DLREC_DRAWCMDS census contract (q-facet-v040-0958): the per-list
 * draw-command census at glEndList must count every geometry-draw command a
 * compiled list can store - DRAW_RANGE, DRAW_RANGE_RESTORE and DRAW_ARRAYS -
 * and expose their sum as drawCmds, the value the GVCR2/Flan's discrimination
 * (GVCR2-GUN-2026-12-07 §6) reads to separate a record-side failure (drawCmds=0
 * with null returns) from a playback-side one. DRAW_RANGE_RESTORE is a real
 * VBO-range draw; leaving it out would let a list stored entirely in RESTORE
 * form read drawCmds=0 and falsely convict the record side. The behavioural
 * half (the printed line in a live list compilation) is a fixture-leg matter;
 * what the offline suite pins is that the census reads all three commands.
 */
class DlrecDrawCmdsCensusContractTest {

    private static final String MANAGER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/DisplayListManager.java";

    private static String source(String repoRelative) throws Exception {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        String moduleRelative = repoRelative.substring("facet-vulkan/".length());
        for (String candidate : new String[] {repoRelative, moduleRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    void theCensusCountsEveryGeometryDrawCommand() throws Exception {
        String manager = source(MANAGER);
        assertTrue(manager.contains("FACET_DLREC_DRAWCMDS"),
                "the per-list draw-command census is missing");
        assertTrue(manager.contains("counts.get(GLCommand.DRAW_RANGE)"),
                "the census does not count DRAW_RANGE");
        assertTrue(manager.contains("counts.get(GLCommand.DRAW_RANGE_RESTORE)"),
                "the census does not count DRAW_RANGE_RESTORE: a list stored entirely"
                        + " in RESTORE form would read as draw-less");
        assertTrue(manager.contains("counts.get(GLCommand.DRAW_ARRAYS)"),
                "the census does not count DRAW_ARRAYS");
        assertTrue(manager.contains("\" drawCmds=\""),
                "the census does not print the drawCmds total the discrimination reads");
    }
}
