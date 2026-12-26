package org.soutalab.facet.forge.ui;

import com.mojang.realmsclient.gui.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.soutalab.facet.FacetMod;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.soutalab.facet.core.DebugProps;

/**
 * Facet's F3 debug overlay panel, separated from the mod entry class.
 */
public final class FacetF3Overlay {
    /** Calls, total and worst build time, and the shape of what was added; printed once per 120 F3 frames. */
    private static long f3Calls;
    private static long f3Nanos;
    private static long f3WorstNanos;
    private static long f3Chars;
    private static long f3MaxChars;
    private static int f3MaxLines;
    private static final long[] f3Recent = new long[120];
    private static int f3RecentAt;

    /**
     * Whether the panel shows the full counter set.
     *
     * <p>Off by default: the full set is one line of ~31,000 characters which wraps into ~780 rows
     * in the font renderer (~28 ms/frame of glyph drawing). {@code -Dfacet.f3.fullSummary=true}
     * restores the full panel on demand; the authoritative counter surface is the log's
     * {@code FACET_VERIFY} line.
     */
    private static final boolean FULL_SUMMARY = DebugProps.bool("facet.f3.fullSummary");

    /** How many F3 frames a built section is shown for; {@code -Dfacet.f3.sectionRefreshFrames} overrides it. */
    private static final int SECTION_REFRESH_FRAMES =
            Math.max(1, org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.f3.sectionRefreshFrames", 20).intValue());

    // Whether the launch line named each property above, latched with the
    // values: fullSummary() runs on every F3 frame and sectionRefreshFrames()
    // on every cached-section check, so re-asking presence per call paid a
    // synchronized System.getProperty lookup (and, for the probes token, the
    // cached-token-map comparison) per F3 frame for an answer that cannot
    // change after launch. The settings overrides below stay live.
    private static final boolean FULL_SUMMARY_PROPERTY_PRESENT =
            System.getProperty("facet.f3.fullSummary") != null;
    private static final boolean SECTION_REFRESH_PROPERTY_PRESENT =
            org.soutalab.facet.core.FacetDebugFlags.probeString("facet.f3.sectionRefreshFrames") != null;

    // The video settings screen's overrides, or null when unset: the properties above
    // stay the launch-time seats, and the settings win while they are pushed (through
    // EngineSettingsBridge, at config load and on apply).
    private static volatile Boolean panelEnabledOverride;
    private static volatile Boolean fullSummaryOverride;
    private static volatile Integer sectionRefreshFramesOverride;

    public static void setPanelEnabledOverride(Boolean enabled) {
        panelEnabledOverride = enabled;
    }

    public static void setFullSummaryOverride(Boolean enabled) {
        fullSummaryOverride = enabled;
    }

    public static void setSectionRefreshFramesOverride(Integer frames) {
        sectionRefreshFramesOverride = frames == null ? null
                : Integer.valueOf(Math.max(1, frames.intValue()));
    }

    /** {@return whether the Facet panel is added to the F3 overlay at all}. */
    public static boolean panelEnabled() {
        Boolean override = panelEnabledOverride;
        return override == null || override.booleanValue();
    }

    private static boolean fullSummary() {
        // A launch line that named the property keeps the last word over the
        // settings value pushed at startup.
        if (FULL_SUMMARY_PROPERTY_PRESENT) {
            return FULL_SUMMARY;
        }
        Boolean override = fullSummaryOverride;
        return override != null ? override.booleanValue() : FULL_SUMMARY;
    }

    private static int sectionRefreshFrames() {
        if (SECTION_REFRESH_PROPERTY_PRESENT) {
            return SECTION_REFRESH_FRAMES;
        }
        Integer override = sectionRefreshFramesOverride;
        return override != null ? override.intValue() : SECTION_REFRESH_FRAMES;
    }

    private static List<String> cachedSection;
    private static long cachedSectionBuiltAt;
    private static long sectionRebuilds;

    // The header line, cached against the version string it was built
    // from. It cannot be a static final: FacetMod.VERSION is assigned in
    // onConstruct, and this class is already touched before that (the
    // engine-settings push during FacetMod's static init calls the
    // override setters above), so a class-init line would bake in
    // "(null)". Keying on the version's identity rebuilds exactly when
    // VERSION is (re)assigned and otherwise hands back the same string
    // every F3 frame instead of a fresh String.format (Formatter,
    // varargs array and result string) per frame for a constant line.
    private static String rendererLineVersion;
    private static String rendererLine;

    static String rendererLine(String version) {
        if (rendererLine == null || rendererLineVersion != version) {
            rendererLineVersion = version;
            rendererLine = ChatFormatting.AQUA + "Facet Renderer (" + version + ")";
        }
        return rendererLine;
    }

    private static long f3Events;
    private static long f3ReducedReturns;

    private static void addCuratedLines(List<String> strings) {
        String deviceLine = org.soutalab.facet.vulkan.VulkanContext.deviceSummary();
        strings.add("Device: " + (deviceLine == null || deviceLine.isEmpty()
                ? "no native device selected yet" : deviceLine));
        strings.add("Backend: " + org.soutalab.facet.forge.TerrainBackendStatus.name());
        strings.add("Frame: " + org.soutalab.facet.vulkan.FramePassTimings.summaryShort());
        strings.add("Full counters: FACET_VERIFY in the log (-Dfacet.f3.fullSummary=true for the panel)");
    }

    private static List<String> cachedSection() {
        boolean stale = cachedSection == null
                || f3Events - cachedSectionBuiltAt >= sectionRefreshFrames();
        if (stale) {
            cachedSection = new ArrayList<>();
            org.soutalab.facet.vulkan.FacetBackend backend =
                    org.soutalab.facet.vulkan.FacetBackends.current();
            if (backend != null) {
                cachedSection.add("Terrain backend: " + backend.getName());
                if (backend instanceof org.soutalab.facet.vulkan.VulkanBackendAdapter vulkan) {
                    cachedSection.add(vulkan.facet$lane1DiagnosticsSummary());
                    String lodLine = vulkan.facet$lane4DiagnosticsSummary();
                    if (lodLine != null && !lodLine.isEmpty()) {
                        cachedSection.add(lodLine);
                    }
                }
            }
            cachedSectionBuiltAt = f3Events;
            sectionRebuilds++;
            if (sectionRebuilds == 1 || (sectionRebuilds % 20 == 0 && org.soutalab.facet.vulkan.PeriodicLog.enabled())) {
                int chars = 0;
                for (String line : cachedSection) {
                    chars += line.length();
                }
                System.out.println("[Facet] FACET_F3_SECTION_REBUILD builds=" + sectionRebuilds
                        + " lines=" + cachedSection.size() + " chars=" + chars
                        + " refreshFrames=" + sectionRefreshFrames());
            }
        }
        return cachedSection;
    }

    private static void noteF3Event(int event, boolean reducedReturn) {
        if (event != 0) {
            f3Events++;
            if (org.soutalab.facet.vulkan.PeriodicLog.enabled() && f3Events % 120 == 0) {
                System.out.println("[Facet] FACET_F3_EVENT events=" + f3Events + " reducedDebugReturns="
                        + f3ReducedReturns + " showDebugInfo="
                        + Minecraft.getMinecraft().gameSettings.showDebugInfo + " hideGUI="
                        + Minecraft.getMinecraft().gameSettings.hideGUI);
            }
        }
        if (reducedReturn) {
            f3ReducedReturns++;
        }
    }

    private static void noteSectionBuild(long nanos, int linesAdded, List<String> strings) {
        long chars = 0L;
        for (int i = strings.size() - linesAdded; i < strings.size(); i++) {
            chars += strings.get(i).length();
        }
        f3Calls++;
        f3Nanos += nanos;
        f3Chars += chars;
        if (nanos > f3WorstNanos) {
            f3WorstNanos = nanos;
        }
        if (chars > f3MaxChars) {
            f3MaxChars = chars;
        }
        f3Recent[f3RecentAt++ % f3Recent.length] = nanos;
        if (linesAdded > f3MaxLines) {
            f3MaxLines = linesAdded;
        }
        if (f3Calls % 120 == 0 && org.soutalab.facet.vulkan.PeriodicLog.enabled()) {
            long[] sorted = f3Recent.clone();
            Arrays.sort(sorted);
            System.out.println("[Facet] FACET_F3_SECTION calls=" + f3Calls
                    + " buildMillisTotal=" + (f3Nanos / 1000000L)
                    + " buildMillisPerCall=" + (f3Nanos / f3Calls / 1000L) / 1000.0
                    + " worstMillis=" + (f3WorstNanos / 1000000L)
                    + " recentP50Micros=" + (sorted[sorted.length / 2] / 1000L)
                    + " recentWorstMicros=" + (sorted[sorted.length - 1] / 1000L)
                    + " charsPerCall=" + (f3Chars / f3Calls)
                    + " charsWorst=" + f3MaxChars + " linesAdded=" + linesAdded + " linesWorst=" + f3MaxLines);
        }
    }

    @SubscribeEvent
    public void onF3Text(RenderGameOverlayEvent.Text event) {
        noteF3Event(1, false);
        if (!Minecraft.getMinecraft().gameSettings.showDebugInfo) {
            return;
        }
        if (!panelEnabled()) {
            return;
        }

        List<String> strings = event.getRight();
        strings.add("");
        strings.add(rendererLine(FacetMod.VERSION));

        if (Minecraft.getMinecraft().isReducedDebug()) {
            noteF3Event(0, true);
            return;
        }

        String deviceLine = org.soutalab.facet.vulkan.VulkanContext.driverSummary();
        Boolean matchedGl = org.soutalab.facet.vulkan.VulkanContext.matchedOpenGlDevice();
        String matched = matchedGl == null ? "no device selected yet" : matchedGl.toString();
        if (deviceLine == null || deviceLine.isEmpty() || "unavailable".equals(deviceLine)) {
            strings.add("Facet device: not created yet (no Vulkan device has been selected); loader="
                    + org.soutalab.facet.vulkan.VulkanContext.loaderVersion()
                    + "; matchedOpenGl=" + matched);
        } else {
            strings.add("Facet device: " + deviceLine + "; loader="
                    + org.soutalab.facet.vulkan.VulkanContext.loaderVersion()
                    + "; matchedOpenGl=" + matched);
        }

        long sectionStart = System.nanoTime();
        int stringsBefore = strings.size();

        if (org.soutalab.facet.vulkan.FacetBackends.current() != null) {
            if (fullSummary()) {
                strings.addAll(cachedSection());
            } else {
                addCuratedLines(strings);
            }
        }
        noteSectionBuild(System.nanoTime() - sectionStart, strings.size() - stringsBefore, strings);

        for (int i = 0; i < strings.size(); i++) {
            String str = strings.get(i);
            if (str.startsWith("Allocated:")) {
                strings.add(i + 1, getNativeMemoryString());
                break;
            }
        }
    }

    private static String getNativeMemoryString() {
        return "Off-Heap: +" + (getNativeMemoryUsage() / (1024L * 1024L)) + "MB";
    }

    private static long getNativeMemoryUsage() {
        return ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage().getUsed();
    }
}
