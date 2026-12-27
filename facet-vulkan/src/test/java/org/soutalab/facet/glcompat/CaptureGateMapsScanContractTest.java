package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The maps scan looks for four ASCII capture-library names in place
 * instead of lower-casing every {@code /proc/self/maps} line first.
 * Matching stays exactly the old lower-cased {@code contains}: any
 * ASCII case spelling of a library name hits, near misses do not,
 * and a line carrying non-ASCII characters still resolves through
 * the old fold.
 */
class CaptureGateMapsScanContractTest {

    @Test
    void libraryNamesHitInAnyAsciiCase() {
        assertTrue(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /usr/lib/librenderdoc.so")));
        assertTrue(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /usr/lib/libRENDERDOC.so")));
        assertTrue(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /opt/GlxTrace/libgl.so")));
        assertTrue(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /usr/lib/libEGLTRACE.so",
                        "7f20-7f30 r-xp /usr/lib/libc.so.6")));
        assertTrue(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /home/user/apitrace/libapitrace.so")));
    }

    @Test
    void nearMissesAndOrdinaryLinesDoNotHit() {
        assertFalse(CaptureGate.detectFromMaps(List.of()));
        assertFalse(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /usr/lib/librender.so")));
        assertFalse(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /usr/lib/libglxtrac.so",
                        "7f20-7f30 r-xp /usr/lib/libegltrac.so",
                        "7f40-7f50 r-xp /usr/lib/libapitrac.so")));
        assertFalse(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /usr/lib/libvulkan.so.1",
                        "7f20-7f30 rw-p [heap]")));
    }

    @Test
    void nonAsciiLinesKeepTheOldFold() {
        assertTrue(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /home/caf\u00e9/libRENDERDOC.so")));
        assertFalse(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /home/caf\u00e9/librender.so")));
        assertFalse(CaptureGate.detectFromMaps(
                List.of("7f00-7f10 r-xp /home/\u212aelvin/libc.so.6")));
    }

    @Test
    void shortAndLongLinesKeepTheirRulings() {
        // Short lines resolve in place; long lines keep the fold.
        assertTrue(CaptureGate.detectFromMaps(List.of("/opt/libRENDERDOC.so")));
        assertFalse(CaptureGate.detectFromMaps(List.of("/usr/lib/libc.so.6")));
        String longMiss = "7f0000000000-7f0000100000 r-xp 00000000 08:01 1234567 "
                + "/usr/lib/x86_64-linux-gnu/libGLX_mesa.so.0";
        assertTrue(longMiss.length() >= 64);
        assertFalse(CaptureGate.detectFromMaps(List.of(longMiss)));
        assertTrue(CaptureGate.detectFromMaps(List.of(longMiss + " /opt/RenderDoc/lib.so")));
    }

}
