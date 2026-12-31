package org.soutalab.facet.core;

import java.util.Set;

/**
 * Central registry and minimal-set gate for {@code -Dfacet.*} JVM properties (R-352).
 * <p>
 * Direct JVM system properties are capped at {@link #MAX_DIRECT_PROPERTIES} and must be
 * listed in {@link #REGISTERED_PROPERTIES}. Internal diagnostic probes that are not part of the
 * operational or test/script surface are consolidated under the single {@link #PROBES_PROPERTY}
 * switch ({@code -Dfacet.debug.probes=name1,name2=value}).
 */
public final class FacetDebugFlags {

    /**
     * Hard upper bound on distinct direct {@code -Dfacet.*} JVM system properties in {@code src/main}.
     * The ceiling is not a hand-picked number: since the ruling of 2026-12-05
     * (ELON-RULINGS-2026-12-05, Elon-sweep judgement item C2/D2) it is derived from the
     * current registered count by the fixed formula
     * {@code ceil(registered / 16) * 16 + 16}, and
     * {@code FacetDebugFlagsContractTest} pins this literal to that formula. Manual
     * raises are abolished: registering a key past a 16-key boundary moves the ceiling
     * mechanically, and the basis (the registered count at the time) is recorded here.
     * Current basis: 141 registered keys -> ceil(141 / 16) * 16 + 16 = 160.
     * (140th key: {@code facet.native.cloudCells}: the cloud-cell mesh's
     * kill switch was documented as {@code -Dfacet.native.cloudCells=false} but read
     * only through {@link #probeString}, which searches the
     * {@code facet.debug.probes} token list and never the direct property, so the
     * documented switch was silently ignored. It is now registered and read
     * directly in ForgeCloudCellsMixin, following the itemMeshCache precedent.)
     * (139th key: {@code facet.itemMeshCache}: the item mesh cache's
     * kill switch was documented as {@code -Dfacet.itemMeshCache=false} but read
     * only through {@link #probeString}, which searches the
     * {@code facet.debug.probes} token list and never the direct property, so the
     * documented switch was silently ignored. It is now registered and read
     * directly in RenderItemMixin, following the particleCache precedent.)
     * (138th key: {@code facet.particleCache}: the particle render fast path's
     * kill switch was documented as {@code -Dfacet.particleCache=false} but read
     * only through {@link #probeString}, which searches the
     * {@code facet.debug.probes} token list and never the direct property, so the
     * documented switch was silently ignored. It is now registered and read
     * directly in ParticleMixin, following the droppedItemRange precedent.)
     * (137th key: {@code facet.droppedItemRange}: the dropped-item render range's
     * kill switch was documented as {@code -Dfacet.droppedItemRange=false} but read
     * only through {@link #probeString}, which searches the
     * {@code facet.debug.probes} token list and never the direct property, so the
     * documented switch was silently ignored. It is now registered and read
     * directly in EntityItemRangeMixin, following the parallelAtlas precedent.)
     * (136th key: {@code facet.releaseTextureCpuData.exclude}: the texture CPU-data
     * release's exclusion list was documented as
     * {@code -Dfacet.releaseTextureCpuData.exclude=name,name} but read only through
     * {@link #probeString}, which searches the {@code facet.debug.probes} token list
     * and never the direct property, so the documented exclusion list was silently
     * ignored and the named sprites were released anyway. It is now registered and
     * read directly in FacetFrameRelease, following its parent switch's precedent.)
     * (135th key: {@code facet.shaderc.maxConcurrent}: the shaderc compile cap was read only
     * through {@link #probeInt}, which searches the {@code facet.debug.probes} token list and
     * never the direct property, so a standalone {@code -Dfacet.shaderc.maxConcurrent=1} was
     * silently ignored while its siblings {@code facet.shaderc.timeoutMs} /
     * {@code facet.shaderc.slotWaitMs} read directly. It is now registered and read directly in
     * ModShaderCompiler, following the vsync precedent below.)
     * (134th key: {@code facet.vulkan.crashBreadcrumbs}: the crash breadcrumb ring's kill
     * switch was documented as {@code -Dfacet.vulkan.crashBreadcrumbs=false} but read only
     * through {@link #probeString}, which searches the {@code facet.debug.probes} token
     * list and never the direct property, so the documented switch was silently ignored.
     * It is now registered and read directly in CrashBreadcrumbs, following the vsync
     * precedent below.)
     * (133rd key: {@code facet.parallelAtlas}: the parallel atlas loader's kill switch was
     * documented as {@code -Dfacet.parallelAtlas=false} but read only through
     * {@link #probeString}, which searches the {@code facet.debug.probes} token list and
     * never the direct property, so the documented switch was silently ignored. It is now
     * registered and read directly in FacetAtlasLoader, following the vsync precedent below.)
     * (130th key: {@code facet.entityLightCache}: it was read only through
     * {@link #probeString}, which searches the {@code facet.debug.probes} token list and
     * never the direct property, so the documented {@code -Dfacet.entityLightCache=false}
     * kill switch on FacetLightCache was silently ignored. It is now registered and read
     * directly there, following the vsync/asyncCompute precedents.)
     * (129th key: {@code facet.vulkan.asyncCompute}, #1878: it was read only through
     * {@link #probeString}, which searches the {@code facet.debug.probes} token list and
     * never the direct property, so a standalone {@code -Dfacet.vulkan.asyncCompute=false}
     * was silently ignored - the SEAT-A leg's first run proved the flag dead this way.
     * It is now registered and read directly in VulkanContext, following the vsync
     * precedent below.)
     * (122nd key: {@code facet.debug.leaseTrace}, PR #1758: the opt-in trace for
     * shader/program names entering the live-name set without moving a texture's
     * lease in GlsmNameLedger, read there through DebugProps.)
     * (120th/121st keys: {@code facet.vulkan.disablePackWorker} and
     * {@code facet.vulkan.packWorkerStage1}, PR #1741 Wave 11: opt-out and
     * stage gate for the zero-stall async PackRenderWorker.)
     * (118th/119th keys: {@code facet.vulkan.disablePipelinedRender} and
     * {@code facet.vulkan.pipelinedMinEntries}, PR #1740 Wave 10: opt-out and
     * minimum-entry threshold for the PipelinedRenderThread, read directly in
     * PipelinedRenderThread.)
     * (116th/117th keys: {@code facet.vulkan.disableAsyncLane2} and
     * {@code facet.vulkan.disableBatchMdi}, PR #1727 Wave 8: opt-outs for the
     * Lane 2 async command-stream worker and batch MDI draw coalescing.)
     * (141st key: {@code facet.debug.hudCallerCensus}, the opt-in stack snapshot for
     * the HUD NONE-bucket caller census, default off.)
     * (115th key: {@code facet.debug.hudFrontFaceReadback}, #1608 / q-facet-v040-1747:
     * the HUD cache front-face readback at the composite seat.)
     * (114th key: {@code facet.debug.samplingResolveTrace}, #1646: the draw-time
     * sampling-resolution trace for the registry's bare-name doors.)
     * (112th/113th keys: {@code facet.vulkan.disableFullscreenChainCache} and
     * {@code facet.vulkan.disableMainPassCoalesce}, PR #1657 Wave 6: opt-outs for the
     * pre-recorded pack fullscreen chain cache and the main-pass coalescing.)
     * (111th key: {@code facet.debug.panoramaStageReadback}, #1178 / q-facet-v040-1672:
     * opt-in per-stage RGBA readback in PanoramaVulkanSink for faces/blur/composite.)
     * (The 103rd key is {@code facet.native.panorama}, #1609 step 1: the opt-out for
     * the hybrid native panorama guard gate, read directly in PanoramaNativeGate.)
     * (The 102nd key is {@code facet.vulkan.vsync}, #1396: it was read only through
     * {@link #probeString}, which searches the {@code facet.debug.probes} token list and
     * never the direct property, so a standalone {@code -Dfacet.vulkan.vsync=false} was
     * silently ignored. It is now registered and read directly in VulkanSwapchain,
     * following the flicker-key precedent below.)
     * (The five GLSM diagnostic keys {@code facet.glDebug} /
     * {@code facet.glsm.verboseDrawLogs} / {@code facet.glsmFullClientArrayUpload} /
     * {@code facet.glsmHooksAlwaysActive} / {@code facet.glsmPerfDebug} were renamed
     * into the {@code facet.*} namespace and registered, taking it 96 -&gt; 101 and
     * moving the ceiling mechanically.)
     * (The Lane 4 item-3 keys {@code facet.debug.lane4DisableOverlapCullSkip} /
     * {@code facet.debug.lane4DisableOverlapFragmentDiscard} /
     * {@code facet.debug.lane4LightDebug} followed, q-facet-v040-1094, taking it
     * 93 -&gt; 96 without moving the ceiling.)
     * (92nd key: {@code facet.debug.lane4DumpTiles}, added by q-facet-v040-1079's
     * tile disposition dump but left unregistered there, which turned main's
     * contract test red; registered by q-facet-v040-1091 without moving the ceiling.)
     * (The 81 figure previously recorded here had gone stale; the actual count was 88
     * when the flicker sampling keys {@code facet.debug.flickerEvery} /
     * {@code facet.debug.flickerFrom} / {@code facet.debug.flickerPairs} were registered,
     * q-facet-v040-1082, taking it to 91 without moving the ceiling. The
     * sampler-resolve readout key {@code facet.debug.samplerResolve} followed,
     * q-facet-v040-1084, taking it to 93, still without moving the ceiling.)
     * (History: pinned at 70 at the measured tree state of 2026-12-05 (G5 Phase 7),
     * then hand-raised to 72 the same day for the quickbench corpus capture switches,
     * q-facet-v040-0198 — the ungrounded raise that motivated this rule — and to 73
     * for {@code facet.vulkan.shadowUpdateInterval}, #429-9.)
     */
    public static final int MAX_DIRECT_PROPERTIES = 160;

    /** Single consolidated property for opt-in internal diagnostic probes ({@code k1,k2=val}). */
    public static final String PROBES_PROPERTY = "facet.debug.probes";

    /**
     * Authoritative set of direct {@code -Dfacet.*} JVM properties allowed in production sources.
     * Enforced by {@code FacetDebugFlagsContractTest} (size <= {@link #MAX_DIRECT_PROPERTIES},
     * zero unregistered keys).
     */
    public static final Set<String> REGISTERED_PROPERTIES = Set.of(
            PROBES_PROPERTY,
            // Operational & user-facing switches
            "facet.allowCompetitors",
            "facet.1878.worldStateCensus",
            "facet.early.gpuDevice",
            "facet.dynamicLights",
            "facet.droppedItemRange",
            "facet.entityLightCache",
            "facet.luxColoredLights",
            "facet.parallelAtlas",
            "facet.particleCache",
            "facet.itemMeshCache",
            "facet.native.cloudCells",
            "facet.f3.fullSummary",
            "facet.releaseTextureCpuData",
            "facet.releaseTextureCpuData.exclude",
            "facet.scheduledTaskBudgetMs",
            "facet.vulkan.asyncCompute",
            "facet.vulkan.crashBreadcrumbs",
            "facet.vulkan.asyncPresent",
            "facet.vulkan.asyncPresentWaitBoundMillis",
            "facet.vulkan.loadingThread",
            "facet.vulkan.bindless",
            "facet.vulkan.disableAsyncLane2",
            "facet.vulkan.disableBatchMdi",
            "facet.vulkan.disablePackWorker",
            "facet.vulkan.packWorkerStage1",
            "facet.vulkan.disableFullscreenChainCache",
            "facet.vulkan.disableMainPassCoalesce",
            "facet.vulkan.disablePipelinedRender",
            "facet.vulkan.pipelinedMinEntries",
            "facet.vulkan.frameSlots",
            "facet.vulkan.swapchainImages",
            "facet.vulkan.vsync",
            "facet.vulkan.paceToRefresh",
            "facet.native.panorama",
            "facet.vulkan.paceDivisor",
            "facet.vulkan.paceDivisorFifo",
            "facet.vulkan.presentTransferOnly",
            "facet.vulkan.packShadowRebuildBudget",
            "facet.vulkan.packShadowRebuildCap",
            "facet.vulkan.packShadowRebuildTargetMicros",
            "facet.vulkan.shadowCache",
            "facet.vulkan.shadowUpdateInterval",
            "facet.lane1.gpuCull",
            "facet.lane1.hiZ",
            "facet.pack.noFp16",
            "facet.terrain.greedy",
            "facet.pack.fp16TypeLevel",
            "facet.shaderc.maxConcurrent",
            "facet.shaderc.slotWaitMs",
            "facet.shaderc.timeoutMs",
            "facet.spirvCache.dir",
            "facet.spirvCache.enabled",
            "facet.pack.gpuVertexRepack",
            "facet.pack.repackCachePersistent",
            // Active test / script / verification-traps switches
            "facet.debug.bindlessSlotDump",
            "facet.debug.drawDiagnostics",
            "facet.glDebug",
            "facet.glsm.verboseDrawLogs",
            "facet.glsmFullClientArrayUpload",
            "facet.glsmHooksAlwaysActive",
            "facet.glsmPerfDebug",
            "facet.debug.faceTableWatch",
            "facet.debug.flickerArm",
            "facet.debug.flickerDump",
            "facet.debug.flickerEvery",
            "facet.debug.flickerFrom",
            "facet.debug.flickerPairs",
            "facet.debug.flickerSample",
            "facet.debug.glprobeDrawUv",
            "facet.debug.groupCensus",
            "facet.debug.c03ArmCensus",
            "facet.debug.c03MainTargetDump",
            "facet.debug.c03MainTargetDumpCount",
            "facet.debug.c03MainTargetDumpEvery",
            "facet.debug.c03MainTargetDumpStart",
            "facet.debug.guiDrawCensus",
            "facet.debug.hudCallerCensus",
            "facet.debug.hudFrontFaceReadback",
            "facet.debug.indirectGateDump",
            "facet.debug.indirectGateDumpLimit",
            "facet.debug.leaseTrace",
            "facet.debug.lightLevelDump",
            "facet.debug.lightLevelDumpLimit",
            "facet.debug.bloomCensus",
            "facet.debug.bloomContentCensus",
            "facet.debug.lineNoDepth",
            "facet.debug.lineStreamDump",
            "facet.debug.logLinesPerTag",
            "facet.debug.mirrorSourceLogLimit",
            "facet.debug.mirrorSourceWatch",
            "facet.debug.modelPerCommandDraw",
            "facet.debug.packAttachmentReadback",
            "facet.debug.packAttachmentReadbackDumpLimit",
            "facet.debug.packAttachmentReadbackFrame",
            "facet.debug.packAttachmentReadbackFrames",
            "facet.debug.packAttachmentReadbackPoints",
            "facet.debug.packAttachmentReadbackRegions",
            "facet.debug.packAttachmentReadbackTargets",
            "facet.debug.panoramaStageReadback",
            "facet.debug.perfSampler",
            "facet.debug.cutoutFragDiag",
            "facet.debug.cutoutSuppress",
            "facet.debug.periodicLogs",
            "facet.debug.quadCensusSections",
            "facet.debug.samplerResolve",
            "facet.debug.samplingResolveTrace",
            "facet.debug.slotTableSnapshotCounter",
            "facet.quickbench.capture",
            "facet.quickbench.captureMax",
            "facet.debug.skipDrawCalls",
            "facet.glless.census",
            "facet.vulkan.atlasReadback",
            "facet.vulkan.failFenceWait",
            "facet.vulkan.fractionalPowGuard",
            "facet.vulkan.mirrorDump",
            "facet.vulkan.packFaultInject",
            "facet.vulkan.packFinalPoison",
            "facet.vulkan.passSplit",
            "facet.vulkan.presentMarker",
            "facet.vulkan.recordsDedicatedPool",
            "facet.vulkan.terrainToBoundTarget",
            "facet.vulkan.terrainCensusLog",
            // External leg / script switches read through named constants
            // Harness master switch: owned by HarnessConfig (harness sourceset) and read
            // directly in src/main by FramePassTimings' switch-latch fingerprint (F-2).
            "facet.validation",
            "facet.debug.atlasPoisonCells",
            "facet.debug.atlasPoisonRepeat",
            "facet.debug.lane1SinkTrace",
            "facet.debug.lane4DisableBayerFade",
            "facet.debug.lane4DisableOverlapCullSkip",
            "facet.debug.lane4DisableOverlapDiscard",
            "facet.debug.lane4DisableOverlapFragmentDiscard",
            "facet.debug.lane4DumpTiles",
            "facet.debug.lane4LightDebug",
            "facet.debug.ltCacheProbe",
            "facet.debug.packRepackGrowthLog",
            "facet.debug.sampledTexelCapture",
            "facet.patch.census",
            "facet.patch.file",
            "facet.vulkan.atlasWriteJournal",
            "facet.vulkan.depthFormat",
            "facet.vulkan.diagnostics",
            "facet.vulkan.hideExternalFdExtensions"
    );

    private FacetDebugFlags() {
    }

    private record ParsedProbeMap(String raw, java.util.Map<String, String> tokens) {
    }

    private static volatile ParsedProbeMap cachedProbeMap;

    private static ParsedProbeMap parseProbeMap(String rawList) {
        java.util.HashMap<String, String> map = new java.util.HashMap<>();
        int start = 0;
        int len = rawList.length();
        while (start <= len) {
            int comma = rawList.indexOf(',', start);
            int end = comma < 0 ? len : comma;
            String entry = asciiTrim(rawList.substring(start, end));
            if (!entry.isEmpty()) {
                int eq = entry.indexOf('=');
                if (eq < 0) {
                    map.putIfAbsent(entry, "true");
                } else {
                    String k = asciiTrim(entry.substring(0, eq));
                    if (!k.isEmpty()) {
                        map.putIfAbsent(k, asciiTrim(entry.substring(eq + 1)));
                    }
                }
            }
            if (comma < 0) {
                break;
            }
            start = comma + 1;
        }
        return new ParsedProbeMap(rawList, map);
    }

    /** Looks up a single probe token inside {@code -Dfacet.debug.probes}, or returns {@code null}. */
    static String lookupProbeToken(String rawList, String key) {
        if (rawList == null || rawList.isEmpty() || key == null || key.isEmpty()) {
            return null;
        }
        ParsedProbeMap snap = cachedProbeMap;
        if (snap == null || !rawList.equals(snap.raw)) {
            snap = parseProbeMap(rawList);
            cachedProbeMap = snap;
        }
        return snap.tokens.get(key);
    }

    public static String probeString(String key) {
        return lookupProbeToken(System.getProperty(PROBES_PROPERTY), key);
    }

    public static String probeString(String key, String defaultValue) {
        String value = probeString(key);
        return value == null ? defaultValue : value;
    }

    public static boolean probeBool(String key) {
        return probeBool(key, false);
    }

    public static boolean probeBool(String key, boolean defaultValue) {
        return DebugProps.parse(probeString(key), defaultValue);
    }

    public static Integer probeInt(String key) {
        String value = probeString(key);
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return Integer.decode(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static Integer probeInt(String key, int defaultValue) {
        Integer value = probeInt(key);
        return value == null ? Integer.valueOf(defaultValue) : value;
    }

    public static Long probeLong(String key) {
        String value = probeString(key);
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return Long.decode(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static Long probeLong(String key, long defaultValue) {
        Long value = probeLong(key);
        return value == null ? Long.valueOf(defaultValue) : value;
    }

    /** Trims ASCII whitespace only; a control pad is not probe whitespace. */
    private static String asciiTrim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isAsciiWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\f';
    }
}
