package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The capture-tool name tables are frozen in probe order: startup detection
 * walks them as-is, so a holder rewriting an entry must not silently change
 * which environment keys or loaded libraries turn instrumentation on.
 */
class CaptureGateFrozenCaptureTablesContractTest {

    @SuppressWarnings("unchecked")
    private static List<String> table(String field) throws Exception {
        Field f = CaptureGate.class.getDeclaredField(field);
        f.setAccessible(true);
        return (List<String>) f.get(null);
    }

    @Test
    void tablesAreExactFrozenAndInProbeOrder() throws Exception {
        List<String> env = table("CAPTURE_ENV");
        List<String> libs = table("CAPTURE_LIBS");
        assertEquals(List.of("RENDERDOC_CAPTURE_KEYPRESS",
                "ENABLE_VULKAN_RENDERDOC_CAPTURE", "RENDERDOC_HOOK_EGL"), env);
        assertEquals(List.of("renderdoc", "glxtrace", "egltrace", "apitrace"), libs);
        assertThrows(UnsupportedOperationException.class, () -> env.set(0, "renamed"));
        assertThrows(UnsupportedOperationException.class, () -> env.add("extra"));
        assertThrows(UnsupportedOperationException.class, () -> libs.remove(0));
        assertThrows(UnsupportedOperationException.class, libs::clear);
    }

    @Test
    void everyEnvKeyDetectsAndNearMissesDoNot() throws Exception {
        for (String key : table("CAPTURE_ENV")) {
            Map<String, String> present = Map.of(key, "");
            assertTrue(CaptureGate.detectFromEnv(present::get), key);
        }
        assertFalse(CaptureGate.detectFromEnv(key -> null));
        Map<String, String> nearMiss = Map.of(
                "RENDERDOC_CAPTURE_KEYPRES", "1",
                "renderdoc_capture_keypress", "1",
                "RENDERDOC_HOOK_EGL ", "1");
        assertFalse(CaptureGate.detectFromEnv(nearMiss::get));
    }

    @Test
    void everyLibNameDetectsInMapsAndUnrelatedLinesDoNot() throws Exception {
        for (String lib : table("CAPTURE_LIBS")) {
            assertTrue(CaptureGate.detectFromMaps(
                    List.of("7f0000000000-7f0000010000 r-xp 00000000 08:01 1 /usr/lib/lib"
                            + lib + ".so")), lib);
            assertTrue(CaptureGate.detectFromMaps(
                    List.of("/opt/tools/" + lib.toUpperCase() + ".dll")), lib);
        }
        assertFalse(CaptureGate.detectFromMaps(List.of()));
        assertFalse(CaptureGate.detectFromMaps(List.of(
                "7f0000000000-7f0000010000 r-xp 00000000 08:01 1 /usr/lib/libvulkan.so",
                "7f0000010000-7f0000020000 r--p 00000000 08:01 2 /usr/lib/render.so")));
    }
}
