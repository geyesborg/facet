package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.soutalab.facet.core.DebugProps;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;

/** Decides whether instrumentation is worth emitting this frame. */
public final class CaptureGate {

    private static final Logger LOGGER = LogManager.getLogger("Facet");
    private static final boolean IS_LINUX = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux");
    private static final Path PROC_SELF_MAPS = Paths.get("/proc/self/maps");
    private static final List<String> CAPTURE_ENV = List.of(
            "RENDERDOC_CAPTURE_KEYPRESS", "ENABLE_VULKAN_RENDERDOC_CAPTURE", "RENDERDOC_HOOK_EGL");
    private static final List<String> CAPTURE_LIBS = List.of(
            "renderdoc", "glxtrace", "egltrace", "apitrace");
    public static final boolean FORCED = forcedValue(
            System.getProperty("angelica.debug.markers"),
            System.getProperty("org.lwjgl.util.Debug"));
    public static final boolean TOOL_ATTACHED = detectCaptureTool();
    public static boolean markersThisFrame = true;

    private CaptureGate() {}

    /**
     * The startup force switches over their raw property values. The
     * {@code angelica.debug.markers} key resolves through the tree's switch
     * grammar ({@link DebugProps}), so {@code =1} and a padded {@code " true "}
     * force markers as asked instead of raw {@code Boolean.getBoolean}
     * silently reading them as off. {@code org.lwjgl.util.Debug} deliberately
     * keeps LWJGL's own exact {@code parseBoolean} grammar: widening it here
     * would emit markers for a debug mode LWJGL itself reads as off.
     */
    static boolean forcedValue(String markers, String lwjglDebug) {
        return DebugProps.parse(markers, false) || "true".equalsIgnoreCase(lwjglDebug);
    }

    public static void refresh() {
        // No live profiler input: the Tracy integration from upstream is not ported.
        markersThisFrame = gateValue(FORCED, TOOL_ATTACHED, false);
    }

    static boolean gateValue(boolean forced, boolean toolAttached, boolean tracyConnected) {
        return forced || toolAttached || tracyConnected;
    }

    public static boolean enabledAtStartup() {
        return FORCED || TOOL_ATTACHED;
    }

    private static boolean detectCaptureTool() {
        if (detectFromEnv(System::getenv)) {
            LOGGER.info("Capture tool detected via environment; instrumentation enabled");
            return true;
        }
        if (!IS_LINUX) return false;
        try {
            if (detectFromMaps(Files.readAllLines(PROC_SELF_MAPS, StandardCharsets.ISO_8859_1))) {
                LOGGER.info("Capture tool library detected in process map; instrumentation enabled");
                return true;
            }
        } catch (IOException e) {
            LOGGER.warn("Could not read {} for capture tool detection: {}", PROC_SELF_MAPS, e.toString());
        }
        return false;
    }

    static boolean detectFromEnv(UnaryOperator<String> env) {
        for (String key : CAPTURE_ENV) {
            if (env.apply(key) != null) return true;
        }
        return false;
    }

    static boolean detectFromMaps(List<String> mapLines) {
        for (int i = 0; i < mapLines.size(); i++) {
            final String line = mapLines.get(i);
            // Long maps lines keep the intrinsic fold: a scalar
            // case-insensitive scan loses badly to toLowerCase plus
            // the vectorised contains on a full path line. Short
            // lines are matched in place first: the exact library
            // names are searched with the same intrinsic contains,
            // and only a line carrying an upper-case or non-ASCII
            // character (which could fold into a library name, the
            // Kelvin sign included) pays for the folded copy. A
            // short all-lower-case line therefore resolves with no
            // copy at all, and every line rules exactly as the old
            // lower-cased contains did.
            if (line.length() >= 64) {
                final String folded = line.toLowerCase(Locale.ROOT);
                for (String lib : CAPTURE_LIBS) {
                    if (folded.contains(lib)) return true;
                }
                continue;
            }
            for (String lib : CAPTURE_LIBS) {
                if (line.contains(lib)) return true;
            }
            boolean fold = false;
            for (int j = 0; j < line.length(); j++) {
                char c = line.charAt(j);
                if ((c >= 'A' && c <= 'Z') || c > 0x7f) {
                    fold = true;
                    break;
                }
            }
            if (fold) {
                final String folded = line.toLowerCase(Locale.ROOT);
                for (String lib : CAPTURE_LIBS) {
                    if (folded.contains(lib)) return true;
                }
            }
        }
        return false;
    }

}
