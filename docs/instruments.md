# Celtium 計器索引（自動生成）

生成: `python3 scripts/instrument-index.py`。手で編集しない。

システムプロパティの読み取りキー **352 個**／文字列内マーカー **559 個**。
機能設定・故障注入も含む。すべてが計測用スイッチという意味ではない。

名前を検索してリンク先の実装を読む。既定値・有効条件・出力上限は推測で掲載しない。
索引は `System.getProperty` / `Boolean.getBoolean` / `Integer.getInteger` / `Long.getLong` / `DebugProps.bool` の
リテラルまたは単純な static String 定数引数だけを収録する。計算されたキー・別API・テストは対象外。
マーカーは接頭辞つきの文字列も収録するが、ログ出力以外の参照も含む。`--check` は鮮度検査であり網羅性の証明ではない。

手順と測定用途は [開発・検証手順](<development.md>)。全文を毎回ロードせず、用途から探す。

## 名前空間

| 名前空間 | 読み取りキー数 |
|---|---|
| [celtium.allowCompetitors](#group-celtium-allowCompetitors) | 1 |
| [celtium.backendCounters](#group-celtium-backendCounters) | 1 |
| [celtium.clearlatch](#group-celtium-clearlatch) | 1 |
| [celtium.debug](#group-celtium-debug) | 56 |
| [celtium.droppedItemRange](#group-celtium-droppedItemRange) | 1 |
| [celtium.droppedItemRangeBlocks](#group-celtium-droppedItemRangeBlocks) | 1 |
| [celtium.droppedItemRangeSoftCap](#group-celtium-droppedItemRangeSoftCap) | 1 |
| [celtium.dynamicLights](#group-celtium-dynamicLights) | 1 |
| [celtium.entityLightCache](#group-celtium-entityLightCache) | 1 |
| [celtium.f3](#group-celtium-f3) | 2 |
| [celtium.font](#group-celtium-font) | 8 |
| [celtium.fontAppend](#group-celtium-fontAppend) | 1 |
| [celtium.fontAtlas](#group-celtium-fontAtlas) | 3 |
| [celtium.fontGlyph](#group-celtium-fontGlyph) | 1 |
| [celtium.forceIdentityTexmat](#group-celtium-forceIdentityTexmat) | 1 |
| [celtium.glcompat](#group-celtium-glcompat) | 1 |
| [celtium.glless](#group-celtium-glless) | 3 |
| [celtium.glstub](#group-celtium-glstub) | 2 |
| [celtium.gpuPassTimings](#group-celtium-gpuPassTimings) | 1 |
| [celtium.itemMeshCache](#group-celtium-itemMeshCache) | 1 |
| [celtium.lane1](#group-celtium-lane1) | 2 |
| [celtium.mirrorDump](#group-celtium-mirrorDump) | 1 |
| [celtium.modelPhaseReport](#group-celtium-modelPhaseReport) | 1 |
| [celtium.native](#group-celtium-native) | 3 |
| [celtium.parallelAtlas](#group-celtium-parallelAtlas) | 1 |
| [celtium.particleCache](#group-celtium-particleCache) | 1 |
| [celtium.patch](#group-celtium-patch) | 2 |
| [celtium.probe](#group-celtium-probe) | 3 |
| [celtium.releaseTextureCpuData](#group-celtium-releaseTextureCpuData) | 2 |
| [celtium.shader](#group-celtium-shader) | 2 |
| [celtium.shaderc](#group-celtium-shaderc) | 2 |
| [celtium.spirvCache](#group-celtium-spirvCache) | 2 |
| [celtium.terrain](#group-celtium-terrain) | 1 |
| [celtium.validation](#group-celtium-validation) | 1 |
| [celtium.vulkan](#group-celtium-vulkan) | 239 |
| [celtium.vulkanTerrain](#group-celtium-vulkanTerrain) | 1 |

<a id="group-celtium-allowCompetitors"></a>
## `celtium.allowCompetitors.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.allowCompetitors` | `DebugProps.bool` | [CeltiumCompetitors.java:133](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumCompetitors.java#L133>) |

<a id="group-celtium-backendCounters"></a>
## `celtium.backendCounters.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.backendCounters` | `DebugProps.bool` | [BackendCallCounters.java:44](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendCallCounters.java#L44>) |

<a id="group-celtium-clearlatch"></a>
## `celtium.clearlatch.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.clearlatch.lines` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:709](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L709>) |

<a id="group-celtium-debug"></a>
## `celtium.debug.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.debug.abParity` | `System.getProperty` | [Lane2ImmediateRecorder.java:15437](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L15437>) |
| `celtium.debug.announceGrowth` | `System.getProperty` | [Lane2ImmediateRecorder.java:19519](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19519>) |
| `celtium.debug.announceLarge` | `System.getProperty` | [Lane2ImmediateRecorder.java:19521](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19521>) |
| `celtium.debug.announceRepeat` | `System.getProperty` | [Lane2ImmediateRecorder.java:19517](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19517>) |
| `celtium.debug.atlasPoisonCells` | `System.getProperty` | [AtlasWriteJournal.java:191](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasWriteJournal.java#L191>) |
| `celtium.debug.bindlessSlotDump` | `System.getProperty` | [Lane2ImmediateRecorder.java:20488](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L20488>), [VulkanTextureRegistry.java:431](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L431>), [BindlessTextureBinding.java:60](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/bindless/BindlessTextureBinding.java#L60>) |
| `celtium.debug.bufferCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18927](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18927>) |
| `celtium.debug.copyOrderProbe` | `DebugProps.bool` | [TextureCopyService.java:199](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L199>) |
| `celtium.debug.displayListCensus` | `DebugProps.bool` | [VulkanDisplayListCensus.java:392](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDisplayListCensus.java#L392>) |
| `celtium.debug.drawAtlasQuad` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:19526](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19526>) |
| `celtium.debug.drawBench` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:19498](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19498>) |
| `celtium.debug.drawKeyCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18916](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18916>) |
| `celtium.debug.dumpPairsAtPresent` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:4080](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4080>) |
| `celtium.debug.dumpTextureIds` | `System.getProperty` | [Lane2ImmediateRecorder.java:4116](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4116>) |
| `celtium.debug.extraAllocations` | `Integer.getInteger` | [VulkanContext.java:3665](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3665>) |
| `celtium.debug.faceTableWatch` | `System.getProperty` | [FaceTableCensus.java:64](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FaceTableCensus.java#L64>) |
| `celtium.debug.fboBind` | `DebugProps.bool` | [FramebufferMixin.java:39](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/FramebufferMixin.java#L39>) |
| `celtium.debug.ffpMatrixDump` | `DebugProps.bool` | [FfpMatrixDump.java:46](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/ffp/FfpMatrixDump.java#L46>) |
| `celtium.debug.ffpMatrixDumpFrame` | `Integer.getInteger` | [FfpMatrixDump.java:48](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/ffp/FfpMatrixDump.java#L48>) |
| `celtium.debug.ffpMatrixDumpFrames` | `Integer.getInteger` | [FfpMatrixDump.java:50](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/ffp/FfpMatrixDump.java#L50>) |
| `celtium.debug.flickerArm` | `DebugProps.bool`, `System.getProperty` | [VulkanSwapchain.java:563](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L563>), [VulkanSwapchain.java:2252](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L2252>) |
| `celtium.debug.flickerDump` | `DebugProps.bool` | [VulkanSwapchain.java:499](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L499>) |
| `celtium.debug.flickerEvery` | `Integer.getInteger` | [VulkanSwapchain.java:505](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L505>) |
| `celtium.debug.flickerFrom` | `Integer.getInteger` | [VulkanSwapchain.java:501](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L501>) |
| `celtium.debug.flickerPairs` | `Integer.getInteger` | [VulkanSwapchain.java:503](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L503>) |
| `celtium.debug.flickerSample` | `DebugProps.bool` | [VulkanSwapchain.java:495](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L495>) |
| `celtium.debug.fnCensus` | `DebugProps.bool` | [DirectGlCaptureEntry.java:405](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L405>) |
| `celtium.debug.frameTail` | `DebugProps.bool` | [GameLoopTiming.java:107](<../forge122/src/main/java/org/soutalab/celtium/impl/profile/GameLoopTiming.java#L107>) |
| `celtium.debug.glprobeDiscriminator` | `DebugProps.bool` | [GlProbeDiscriminatorLog.java:35](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/backend/GlProbeDiscriminatorLog.java#L35>) |
| `celtium.debug.glprobeDrawUv` | `DebugProps.bool` | [GlProbeDrawUvLog.java:28](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/backend/GlProbeDrawUvLog.java#L28>) |
| `celtium.debug.groupCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18919](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18919>) |
| `celtium.debug.itemCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18974](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18974>) |
| `celtium.debug.itemCensusLimit` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:18976](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18976>) |
| `celtium.debug.lane1SinkTrace` | `System.getProperty` | [Lane1SinkTrace.java:59](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1SinkTrace.java#L59>), [Lane1SinkTrace.java:384](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1SinkTrace.java#L384>) |
| `celtium.debug.lineNoDepth` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:823](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L823>) |
| `celtium.debug.lineStreamDump` | `DebugProps.bool` | [LineStreamDump.java:39](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/LineStreamDump.java#L39>) |
| `celtium.debug.logLinesPerTag` | `Integer.getInteger`, `System.getProperty` | [CeltiumLogLimiter.java:32](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumLogLimiter.java#L32>), [CeltiumLogLimiter.java:48](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumLogLimiter.java#L48>), [CeltiumLogLimiter.java:58](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumLogLimiter.java#L58>) |
| `celtium.debug.ltCacheProbe` | `System.getProperty` | [LittleTilesTerrainAdapter.java:60](<../forge122/src/main/java/org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java#L60>) |
| `celtium.debug.mirrorFontAtlas` | `DebugProps.bool` | [CeltiumFontAtlas.java:46](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontAtlas.java#L46>) |
| `celtium.debug.modelLightFrame` | `Long.getLong` | [ModelReplay.java:559](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L559>) |
| `celtium.debug.modelPerCommandDraw` | `DebugProps.bool` | [VulkanModelInstances.java:114](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelInstances.java#L114>) |
| `celtium.debug.modelRecords` | `Integer.getInteger` | [VulkanModelInstances.java:100](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelInstances.java#L100>), [VulkanModelInstances.java:200](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelInstances.java#L200>) |
| `celtium.debug.noAffineBake` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:11773](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L11773>) |
| `celtium.debug.periodicLogs` | `DebugProps.bool`, `System.getProperty` | [PeriodicLog.java:14](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PeriodicLog.java#L14>), [PeriodicLog.java:34](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PeriodicLog.java#L34>) |
| `celtium.debug.portalRing` | `DebugProps.bool` | [PortalRingTrace.java:39](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PortalRingTrace.java#L39>) |
| `celtium.debug.pushComponentCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:19023](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19023>) |
| `celtium.debug.quadCensusSections` | `System.getProperty` | [SectionQuadCensus.java:85](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/SectionQuadCensus.java#L85>) |
| `celtium.debug.replaceTextures` | `System.getProperty` | [Lane2ImmediateRecorder.java:4140](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4140>) |
| `celtium.debug.retainedCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18913](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18913>) |
| `celtium.debug.sampleWindowImages` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:4097](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4097>) |
| `celtium.debug.sampledTexelCapture` | `System.getProperty` | [SampledTexelCapture.java:69](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/SampledTexelCapture.java#L69>) |
| `celtium.debug.selectionMatrixDump` | `DebugProps.bool` | [SelectionMatrixDump.java:13](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/SelectionMatrixDump.java#L13>) |
| `celtium.debug.skipDrawCalls` | `DebugProps.bool` | [VulkanDynamicMesh.java:861](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDynamicMesh.java#L861>) |
| `celtium.debug.skipTextures` | `System.getProperty` | [Lane2ImmediateRecorder.java:4173](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4173>) |
| `celtium.debug.vertexDumpTexture` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:4105](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4105>) |
| `celtium.debug.windowCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:4164](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4164>) |

<a id="group-celtium-droppedItemRange"></a>
## `celtium.droppedItemRange.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.droppedItemRange` | `System.getProperty` | [EntityItemRangeMixin.java:33](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/EntityItemRangeMixin.java#L33>) |

<a id="group-celtium-droppedItemRangeBlocks"></a>
## `celtium.droppedItemRangeBlocks.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.droppedItemRangeBlocks` | `System.getProperty` | [EntityItemRangeMixin.java:36](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/EntityItemRangeMixin.java#L36>) |

<a id="group-celtium-droppedItemRangeSoftCap"></a>
## `celtium.droppedItemRangeSoftCap.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.droppedItemRangeSoftCap` | `System.getProperty` | [EntityItemRangeMixin.java:39](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/EntityItemRangeMixin.java#L39>) |

<a id="group-celtium-dynamicLights"></a>
## `celtium.dynamicLights.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.dynamicLights` | `System.getProperty` | [MinecraftDynamicLightService.java:48](<../forge122/src/main/java/org/soutalab/celtium/forge/light/MinecraftDynamicLightService.java#L48>) |

<a id="group-celtium-entityLightCache"></a>
## `celtium.entityLightCache.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.entityLightCache` | `System.getProperty` | [CeltiumLightCache.java:67](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumLightCache.java#L67>) |

<a id="group-celtium-f3"></a>
## `celtium.f3.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.f3.fullSummary` | `DebugProps.bool`, `System.getProperty` | [CeltiumF3Overlay.java:37](<../forge122/src/main/java/org/soutalab/celtium/forge/ui/CeltiumF3Overlay.java#L37>), [CeltiumF3Overlay.java:72](<../forge122/src/main/java/org/soutalab/celtium/forge/ui/CeltiumF3Overlay.java#L72>) |
| `celtium.f3.sectionRefreshFrames` | `Integer.getInteger`, `System.getProperty` | [CeltiumF3Overlay.java:41](<../forge122/src/main/java/org/soutalab/celtium/forge/ui/CeltiumF3Overlay.java#L41>), [CeltiumF3Overlay.java:80](<../forge122/src/main/java/org/soutalab/celtium/forge/ui/CeltiumF3Overlay.java#L80>) |

<a id="group-celtium-font"></a>
## `celtium.font.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.font.debugRgb` | `Integer.getInteger` | [CeltiumFontGlyphCapture.java:196](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L196>) |
| `celtium.font.isolation` | `System.getProperty` | [CeltiumFontGlyphCapture.java:208](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L208>) |
| `celtium.font.matrixProbe` | `DebugProps.bool` | [CeltiumFontGlyphCapture.java:249](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L249>) |
| `celtium.font.mode` | `System.getProperty` | [CeltiumFontGlyphCapture.java:218](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L218>) |
| `celtium.font.screenFill` | `DebugProps.bool` | [CeltiumFontGlyphCapture.java:239](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L239>) |
| `celtium.font.stateProbe` | `DebugProps.bool` | [CeltiumFontGlyphCapture.java:263](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L263>) |
| `celtium.font.timings` | `DebugProps.bool` | [CeltiumFontGlyphCapture.java:357](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L357>) |
| `celtium.font.winding` | `System.getProperty` | [CeltiumFontGlyphCapture.java:230](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L230>) |

<a id="group-celtium-fontAppend"></a>
## `celtium.fontAppend.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.fontAppend.debug` | `DebugProps.bool` | [FontBatch.java:349](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FontBatch.java#L349>) |

<a id="group-celtium-fontAtlas"></a>
## `celtium.fontAtlas.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.fontAtlas` | `DebugProps.bool` | [CeltiumFontAtlas.java:49](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontAtlas.java#L49>) |
| `celtium.fontAtlas.dump` | `System.getProperty` | [CeltiumFontAtlas.java:47](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontAtlas.java#L47>) |
| `celtium.fontAtlas.gray` | `DebugProps.bool` | [CeltiumFontAtlas.java:52](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontAtlas.java#L52>) |

<a id="group-celtium-fontGlyph"></a>
## `celtium.fontGlyph.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.fontGlyph.debug` | `DebugProps.bool` | [CeltiumFontGlyphCapture.java:51](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L51>) |

<a id="group-celtium-forceIdentityTexmat"></a>
## `celtium.forceIdentityTexmat.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.forceIdentityTexmat` | `DebugProps.bool` | [GroupChange.java:94](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/GroupChange.java#L94>) |

<a id="group-celtium-glcompat"></a>
## `celtium.glcompat.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.glcompat.forceOrphanStreaming` | `DebugProps.bool` | [PersistentStreamingBuffer.java:34](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/streaming/PersistentStreamingBuffer.java#L34>), [PersistentStreamingBuffer.java:43](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/streaming/PersistentStreamingBuffer.java#L43>) |

<a id="group-celtium-glless"></a>
## `celtium.glless.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.glless.callerCensus` | `DebugProps.bool` | [CeltiumGllessNativeTransformer.java:697](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessNativeTransformer.java#L697>) |
| `celtium.glless.census` | `DebugProps.bool` | [CeltiumGllessNativeTransformer.java:691](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessNativeTransformer.java#L691>) |
| `celtium.glless.modMatrixRoutes` | `DebugProps.bool` | [CeltiumGllessHint.java:2214](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L2214>), [CeltiumGllessNativeTransformer.java:514](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessNativeTransformer.java#L514>) |

<a id="group-celtium-glstub"></a>
## `celtium.glstub.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.glstub.alphaFuncOverride` | `Integer.getInteger` | [NativeRasterState.java:24](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/NativeRasterState.java#L24>) |
| `celtium.glstub.ffm` | `System.getProperty` | [GlTrampolines.java:116](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/GlTrampolines.java#L116>) |

<a id="group-celtium-gpuPassTimings"></a>
## `celtium.gpuPassTimings.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.gpuPassTimings` | `DebugProps.bool` | [GpuPassTimingReport.java:31](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/GpuPassTimingReport.java#L31>) |

<a id="group-celtium-itemMeshCache"></a>
## `celtium.itemMeshCache.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.itemMeshCache` | `System.getProperty` | [RenderItemMixin.java:77](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/RenderItemMixin.java#L77>) |

<a id="group-celtium-lane1"></a>
## `celtium.lane1.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.lane1.gpuCull` | `System.getProperty` | [Lane1TerrainFrontend.java:300](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1TerrainFrontend.java#L300>) |
| `celtium.lane1.hiZ` | `System.getProperty` | [Lane1TerrainFrontend.java:302](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1TerrainFrontend.java#L302>) |

<a id="group-celtium-mirrorDump"></a>
## `celtium.mirrorDump.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.mirrorDump` | `System.getProperty` | [CopyReadSide.java:917](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java#L917>) |

<a id="group-celtium-modelPhaseReport"></a>
## `celtium.modelPhaseReport.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.modelPhaseReport` | `DebugProps.bool` | [ModelPhaseTrace.java:35](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L35>) |

<a id="group-celtium-native"></a>
## `celtium.native.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.native.cloudCells` | `System.getProperty` | [ForgeCloudCellsMixin.java:46](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ForgeCloudCellsMixin.java#L46>) |
| `celtium.native.cloudCellsFastBuild` | `DebugProps.bool` | [ForgeCloudCellsMixin.java:54](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ForgeCloudCellsMixin.java#L54>) |
| `celtium.native.modelInstances` | `System.getProperty` | [Lane2ImmediateRecorder.java:3836](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3836>) |

<a id="group-celtium-parallelAtlas"></a>
## `celtium.parallelAtlas.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.parallelAtlas` | `System.getProperty` | [CeltiumAtlasLoader.java:49](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumAtlasLoader.java#L49>) |

<a id="group-celtium-particleCache"></a>
## `celtium.particleCache.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.particleCache` | `System.getProperty` | [ParticleMixin.java:53](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ParticleMixin.java#L53>) |

<a id="group-celtium-patch"></a>
## `celtium.patch.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.patch.census` | `DebugProps.bool` | [PatchLedger.java:134](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L134>) |
| `celtium.patch.file` | `System.getProperty` | [PatchLedger.java:130](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L130>) |

<a id="group-celtium-probe"></a>
## `celtium.probe.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.probe.format` | `Integer.getInteger` | [WorldVertexBufferUploaderMixin.java:897](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L897>) |
| `celtium.probe.texture` | `Integer.getInteger` | [WorldVertexBufferUploaderMixin.java:885](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L885>) |
| `celtium.probe.textureLines` | `Integer.getInteger` | [WorldVertexBufferUploaderMixin.java:904](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L904>) |

<a id="group-celtium-releaseTextureCpuData"></a>
## `celtium.releaseTextureCpuData.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.releaseTextureCpuData` | `DebugProps.bool` | [CeltiumFrameRelease.java:43](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumFrameRelease.java#L43>) |
| `celtium.releaseTextureCpuData.exclude` | `System.getProperty` | [CeltiumFrameRelease.java:63](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumFrameRelease.java#L63>) |

<a id="group-celtium-shader"></a>
## `celtium.shader.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.shader.debug` | `DebugProps.bool` | [ShaderLogger.java:15](<../celtium-vulkan/src/main/java/org/soutalab/celtium/shader/ShaderLogger.java#L15>) |
| `celtium.shader.dumpPropertiesDir` | `System.getProperty` | [ShaderProperties.java:132](<../celtium-vulkan/src/main/java/org/soutalab/celtium/shader/shaderpack/ShaderProperties.java#L132>) |

<a id="group-celtium-shaderc"></a>
## `celtium.shaderc.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.shaderc.maxConcurrent` | `Integer.getInteger` | [ModShaderCompiler.java:39](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/ModShaderCompiler.java#L39>) |
| `celtium.shaderc.timeoutMs` | `Long.getLong` | [ModShaderCompiler.java:31](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/ModShaderCompiler.java#L31>) |

<a id="group-celtium-spirvCache"></a>
## `celtium.spirvCache.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.spirvCache.dir` | `System.getProperty` | [SpirvDiskCache.java:67](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/SpirvDiskCache.java#L67>) |
| `celtium.spirvCache.enabled` | `System.getProperty` | [SpirvDiskCache.java:62](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/SpirvDiskCache.java#L62>) |

<a id="group-celtium-terrain"></a>
## `celtium.terrain.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.terrain.greedy` | `System.getProperty` | [CeltiumTerrainDriver.java:99](<../forge122/src/main/java/org/soutalab/celtium/forge/terrain/CeltiumTerrainDriver.java#L99>), [MesherOptions.java:44](<../forge122/src/main/java/org/soutalab/celtium/forge/terrain/MesherOptions.java#L44>) |

<a id="group-celtium-validation"></a>
## `celtium.validation.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.validation` | `Boolean.getBoolean` | [HarnessConfig.java:70](<../celtium-core/src/harness/java/org/soutalab/celtium/harness/HarnessConfig.java#L70>) |

<a id="group-celtium-vulkan"></a>
## `celtium.vulkan.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.vulkan.adoptGameFramebuffer` | `System.getProperty` | [CopyReadSide.java:822](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java#L822>) |
| `celtium.vulkan.allowCpuDevice` | `DebugProps.bool` | [VulkanContext.java:134](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L134>) |
| `celtium.vulkan.alphaFuncOverride` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:3502](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3502>) |
| `celtium.vulkan.alphaTest` | `System.getProperty` | [Lane2ImmediateRecorder.java:3441](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3441>) |
| `celtium.vulkan.arenaCensus` | `DebugProps.bool` | [VulkanArena.java:76](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanArena.java#L76>) |
| `celtium.vulkan.arenaVerify` | `DebugProps.bool` | [VulkanArena.java:78](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanArena.java#L78>) |
| `celtium.vulkan.arenaVerifyBytes` | `Integer.getInteger` | [VulkanArena.java:80](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanArena.java#L80>) |
| `celtium.vulkan.arenaVerifyOkReports` | `Integer.getInteger` | [VulkanArena.java:83](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanArena.java#L83>) |
| `celtium.vulkan.assumeNoPresentSupport` | `DebugProps.bool` | [VulkanSwapchain.java:63](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L63>) |
| `celtium.vulkan.atlasAudit` | `System.getProperty` | [VulkanTerrainPipeline.java:594](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainPipeline.java#L594>) |
| `celtium.vulkan.atlasReadback` | `System.getProperty` | [AtlasEstablishmentReadback.java:37](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasEstablishmentReadback.java#L37>) |
| `celtium.vulkan.atlasWriteJournal` | `System.getProperty` | [AtlasWriteJournal.java:81](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasWriteJournal.java#L81>) |
| `celtium.vulkan.batchReuseCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:19068](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19068>) |
| `celtium.vulkan.chainClearLog` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:4499](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4499>) |
| `celtium.vulkan.chainFrameDump` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:4073](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4073>) |
| `celtium.vulkan.chainFrameDumps` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:4082](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4082>) |
| `celtium.vulkan.chainInputFlush` | `System.getProperty` | [ShaderGroupMixin.java:61](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ShaderGroupMixin.java#L61>) |
| `celtium.vulkan.chainPreflightAdoption` | `System.getProperty` | [Lane2ImmediateRecorder.java:1560](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L1560>) |
| `celtium.vulkan.clearSkipFlush` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:6413](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L6413>) |
| `celtium.vulkan.coalesceRawWrites` | `System.getProperty` | [Lane2ImmediateRecorder.java:12642](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L12642>) |
| `celtium.vulkan.colourAttrOffset` | `Integer.getInteger` | [VulkanTerrainPipeline.java:199](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainPipeline.java#L199>) |
| `celtium.vulkan.compareBoundTexture` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:2119](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2119>) |
| `celtium.vulkan.copyOrderWithoutIdle` | `System.getProperty` | [TextureCopyService.java:183](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L183>) |
| `celtium.vulkan.cpuSplit` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:4296](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4296>) |
| `celtium.vulkan.crashBreadcrumbs` | `System.getProperty` | [CrashBreadcrumbs.java:17](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CrashBreadcrumbs.java#L17>) |
| `celtium.vulkan.debugFullscreenAfterFrames` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:3259](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3259>) |
| `celtium.vulkan.debugResizeAfterFrames` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:3272](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3272>) |
| `celtium.vulkan.debugResizeTo` | `System.getProperty` | [Lane2ImmediateRecorder.java:3274](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3274>) |
| `celtium.vulkan.depthFormat` | `System.getProperty` | [VulkanDepthFormat.java:226](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDepthFormat.java#L226>) |
| `celtium.vulkan.descWriteCensus` | `DebugProps.bool` | [VulkanDescriptorWrites.java:22](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDescriptorWrites.java#L22>) |
| `celtium.vulkan.descriptorPoolSets` | `Integer.getInteger` | [VulkanImmediateTextureRecordsPipeline.java:970](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateTextureRecordsPipeline.java#L970>) |
| `celtium.vulkan.diagnostics` | `DebugProps.bool`, `System.getProperty` | [VulkanDiagnostics.java:35](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDiagnostics.java#L35>), [VulkanDiagnostics.java:59](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDiagnostics.java#L59>) |
| `celtium.vulkan.disableGameClearStandalone` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:20011](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L20011>) |
| `celtium.vulkan.displaySync` | `DebugProps.bool` | [MinecraftMixin.java:21](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L21>) |
| `celtium.vulkan.drawSite` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:2770](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2770>) |
| `celtium.vulkan.drawSiteCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:19256](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19256>) |
| `celtium.vulkan.drawSiteFormat` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:2774](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2774>) |
| `celtium.vulkan.drawSiteLines` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:2754](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2754>) |
| `celtium.vulkan.drawSiteMinFrame` | `Long.getLong` | [Lane2ImmediateRecorder.java:2758](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2758>) |
| `celtium.vulkan.drawStateCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:3016](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3016>) |
| `celtium.vulkan.drawStateMinFrame` | `Long.getLong` | [Lane2ImmediateRecorder.java:3019](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3019>) |
| `celtium.vulkan.enqAll` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:2747](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2747>) |
| `celtium.vulkan.enqFormat` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:2750](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2750>) |
| `celtium.vulkan.entityCacheAudit` | `DebugProps.bool` | [EntityGatherCensus.java:25](<../forge122/src/main/java/org/soutalab/celtium/impl/render/entity/EntityGatherCensus.java#L25>) |
| `celtium.vulkan.entityGatherCensus` | `DebugProps.bool` | [EntityGatherCensus.java:24](<../forge122/src/main/java/org/soutalab/celtium/impl/render/entity/EntityGatherCensus.java#L24>) |
| `celtium.vulkan.entityGatherCensusEvery` | `Integer.getInteger` | [EntityGatherCensus.java:27](<../forge122/src/main/java/org/soutalab/celtium/impl/render/entity/EntityGatherCensus.java#L27>) |
| `celtium.vulkan.eventTrace` | `DebugProps.bool` | [CeltiumSdlEventTrace.java:16](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumSdlEventTrace.java#L16>) |
| `celtium.vulkan.failAllocationAt` | `Integer.getInteger` | [VulkanAllocationFault.java:14](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanAllocationFault.java#L14>) |
| `celtium.vulkan.failAllocationSite` | `System.getProperty` | [VulkanAllocationFault.java:24](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanAllocationFault.java#L24>) |
| `celtium.vulkan.failDescriptorSetAt` | `Long.getLong` | [VulkanDescriptorFault.java:16](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDescriptorFault.java#L16>) |
| `celtium.vulkan.failDescriptorSetSite` | `System.getProperty` | [VulkanDescriptorFault.java:17](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDescriptorFault.java#L17>) |
| `celtium.vulkan.failDeviceLost` | `DebugProps.bool` | [FrameCoordinator.java:2296](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L2296>) |
| `celtium.vulkan.failFenceWait` | `DebugProps.bool` | [FrameCoordinator.java:2289](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L2289>) |
| `celtium.vulkan.failIdleAfter` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:2456](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2456>) |
| `celtium.vulkan.failSubmitAt` | `Long.getLong` | [VulkanSubmitFault.java:15](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSubmitFault.java#L15>) |
| `celtium.vulkan.failSubmitSite` | `System.getProperty` | [VulkanSubmitFault.java:16](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSubmitFault.java#L16>) |
| `celtium.vulkan.failSubmits` | `Integer.getInteger` | [FrameCoordinator.java:81](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L81>) |
| `celtium.vulkan.failTextureUploadAt` | `Long.getLong` | [VulkanTextureFault.java:15](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureFault.java#L15>) |
| `celtium.vulkan.failTextureUploadSite` | `System.getProperty` | [VulkanTextureFault.java:16](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureFault.java#L16>) |
| `celtium.vulkan.flushEntryCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:4332](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4332>) |
| `celtium.vulkan.flushReasonCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:12546](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L12546>) |
| `celtium.vulkan.fogCaptureLog` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:5019](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5019>) |
| `celtium.vulkan.fontAtlasAggregation` | `DebugProps.bool` | [FontBatch.java:420](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FontBatch.java#L420>) |
| `celtium.vulkan.fontDrawStateBoundary` | `System.getProperty` | [Lane2ImmediateRecorder.java:4651](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4651>) |
| `celtium.vulkan.forceAcquireOutOfDate` | `DebugProps.bool` | [VulkanSwapchain.java:457](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L457>) |
| `celtium.vulkan.forceNoTerrainCulling` | `DebugProps.bool` | [TerrainStatisticsReport.java:90](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TerrainStatisticsReport.java#L90>) |
| `celtium.vulkan.forceNoTerrainStatistics` | `DebugProps.bool` | [TerrainStatisticsReport.java:89](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TerrainStatisticsReport.java#L89>) |
| `celtium.vulkan.forceNoTimestamps` | `DebugProps.bool` | [FrameCoordinator.java:1455](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L1455>) |
| `celtium.vulkan.forceOutOfDate` | `DebugProps.bool` | [VulkanSwapchain.java:452](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L452>) |
| `celtium.vulkan.fractionalPowGuard` | `System.getProperty` | [ModGlslTranslator.java:2713](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/ModGlslTranslator.java#L2713>) |
| `celtium.vulkan.fractionalPowGuard.census` | `DebugProps.bool` | [ModGlslTranslator.java:2723](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/ModGlslTranslator.java#L2723>) |
| `celtium.vulkan.fractionalPowGuard.fastSqrt` | `DebugProps.bool` | [ModGlslTranslator.java:2718](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/ModGlslTranslator.java#L2718>) |
| `celtium.vulkan.frameArenaInitialIndexBytes` | `Long.getLong` | [VulkanFrameArena.java:58](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanFrameArena.java#L58>) |
| `celtium.vulkan.frameArenaInitialVertexBytes` | `Long.getLong` | [VulkanFrameArena.java:56](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanFrameArena.java#L56>) |
| `celtium.vulkan.frameAtWindowFrame` | `Long.getLong` | [Lane2ImmediateRecorder.java:16991](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16991>) |
| `celtium.vulkan.frameAtWindowLines` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:16995](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16995>) |
| `celtium.vulkan.frameClearMark` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:16970](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16970>) |
| `celtium.vulkan.frameRingSlotMiB` | `Integer.getInteger` | [FrameLinearRing.java:83](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/hal/FrameLinearRing.java#L83>) |
| `celtium.vulkan.frameSignature` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18719](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18719>) |
| `celtium.vulkan.frameSlots` | `Integer.getInteger` | [FrameSubmissionScheduler.java:43](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameSubmissionScheduler.java#L43>) |
| `celtium.vulkan.freshPresentSemaphores` | `DebugProps.bool` | [VulkanSwapchain.java:596](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L596>) |
| `celtium.vulkan.gameClearLatch` | `System.getProperty` | [Lane2ImmediateRecorder.java:4068](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4068>) |
| `celtium.vulkan.glDrawExempt` | `System.getProperty` | [Lane2ImmediateRecorder.java:13442](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L13442>) |
| `celtium.vulkan.glDrawWindowCensus` | `DebugProps.bool` | [GlDrawWindowCensus.java:57](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/GlDrawWindowCensus.java#L57>) |
| `celtium.vulkan.glessKeepsInvalidations` | `System.getProperty` | [Lane2ImmediateRecorder.java:1426](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L1426>) |
| `celtium.vulkan.glsmPackState` | `System.getProperty` | [GlsmPackState.java:51](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/GlsmPackState.java#L51>) |
| `celtium.vulkan.groupBounds` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:2581](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2581>) |
| `celtium.vulkan.groupBoundsCount` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:2624](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2624>) |
| `celtium.vulkan.groupBoundsFormat` | `Integer.getInteger`, `System.getProperty` | [Lane2ImmediateRecorder.java:2584](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2584>), [Lane2ImmediateRecorder.java:2601](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2601>) |
| `celtium.vulkan.groupBoundsGuiOnly` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:2642](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2642>) |
| `celtium.vulkan.groupBoundsMinFrame` | `Long.getLong` | [Lane2ImmediateRecorder.java:2635](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2635>) |
| `celtium.vulkan.groupColour` | `System.getProperty` | [Lane2ImmediateRecorder.java:3481](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3481>) |
| `celtium.vulkan.groupDecayCensus` | `DebugProps.bool` | [GroupDecayCensus.java:26](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/GroupDecayCensus.java#L26>) |
| `celtium.vulkan.groupDecayCensusFrames` | `Integer.getInteger` | [GroupDecayCensus.java:28](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/GroupDecayCensus.java#L28>) |
| `celtium.vulkan.groupPool` | `DebugProps.bool` | [ImmediateGroup.java:287](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ImmediateGroup.java#L287>) |
| `celtium.vulkan.groupScissor` | `System.getProperty` | [Lane2ImmediateRecorder.java:3472](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3472>) |
| `celtium.vulkan.handleLog` | `DebugProps.bool` | [VulkanGlTexture.java:1601](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L1601>) |
| `celtium.vulkan.handoffTimings` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:3317](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3317>) |
| `celtium.vulkan.hideExternalFdExtensions` | `DebugProps.bool` | [VulkanContext.java:118](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L118>) |
| `celtium.vulkan.hudCaptureFrames` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:2660](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2660>) |
| `celtium.vulkan.hudCaptureMinFrame` | `Long.getLong` | [Lane2ImmediateRecorder.java:2671](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2671>) |
| `celtium.vulkan.hudCensusFrames` | `Integer.getInteger` | [HudCensus.java:32](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HudCensus.java#L32>) |
| `celtium.vulkan.hudCensusMinFrame` | `Long.getLong` | [HudCensus.java:33](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HudCensus.java#L33>) |
| `celtium.vulkan.hudP0Frames` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:2690](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2690>) |
| `celtium.vulkan.hudP0MinFrame` | `Long.getLong` | [Lane2ImmediateRecorder.java:2694](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2694>) |
| `celtium.vulkan.immediate` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:1277](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L1277>) |
| `celtium.vulkan.immediateBlendAlpha` | `System.getProperty` | [Lane2ImmediateRecorder.java:3458](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3458>) |
| `celtium.vulkan.immediateBlendEquation` | `System.getProperty` | [Lane2ImmediateRecorder.java:3461](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3461>) |
| `celtium.vulkan.immediateColorMask` | `System.getProperty` | [Lane2ImmediateRecorder.java:3464](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3464>) |
| `celtium.vulkan.immediateFog` | `System.getProperty` | [ImmediateFogState.java:74](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ImmediateFogState.java#L74>) |
| `celtium.vulkan.immediateFogDistance` | `System.getProperty` | [ImmediateFogState.java:85](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ImmediateFogState.java#L85>) |
| `celtium.vulkan.immediateFogLog` | `Integer.getInteger` | [ImmediateFogState.java:91](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ImmediateFogState.java#L91>) |
| `celtium.vulkan.immediateFormats` | `System.getProperty` | [Lane2ImmediateRecorder.java:3919](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3919>) |
| `celtium.vulkan.immediateStateCalls` | `DebugProps.bool` | [ImmediateStatistics.java:639](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ImmediateStatistics.java#L639>) |
| `celtium.vulkan.immediateWindows` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:4001](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4001>) |
| `celtium.vulkan.indirectTerrain` | `System.getProperty` | [Lane2ImmediateRecorder.java:2267](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2267>) |
| `celtium.vulkan.layoutTrace` | `DebugProps.bool` | [VulkanGlTexture.java:4717](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L4717>) |
| `celtium.vulkan.lightDiagnostics` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:2478](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2478>) |
| `celtium.vulkan.lightmapFullBrightGui` | `System.getProperty` | [CopyReadSide.java:775](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java#L775>) |
| `celtium.vulkan.mainClearInQueue` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:6517](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L6517>) |
| `celtium.vulkan.matrixDiagnostics` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:2566](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2566>) |
| `celtium.vulkan.matrixTrace` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:6246](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L6246>), [CeltiumGllessHint.java:2193](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L2193>) |
| `celtium.vulkan.memoPerName` | `System.getProperty` | [VulkanTextureRegistry.java:128](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L128>) |
| `celtium.vulkan.mergeCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18900](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18900>) |
| `celtium.vulkan.mergeCensusPipelines` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18981](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18981>) |
| `celtium.vulkan.meshUploadBudgetBytes` | `System.getProperty` | [MeshUploadBudget.java:71](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/MeshUploadBudget.java#L71>) |
| `celtium.vulkan.meshUploadBudgetMiB` | `Long.getLong` | [MeshUploadBudget.java:67](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/MeshUploadBudget.java#L67>) |
| `celtium.vulkan.mirrorCapturedLevels` | `System.getProperty` | [VulkanTextureRegistry.java:313](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L313>) |
| `celtium.vulkan.mirrorDrawLog` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:4492](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4492>) |
| `celtium.vulkan.mirrorDump` | `System.getProperty` | [VulkanGlTexture.java:140](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L140>) |
| `celtium.vulkan.mirrorDumpIds` | `System.getProperty` | [VulkanGlTexture.java:145](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L145>) |
| `celtium.vulkan.mirrorEncode` | `System.getProperty` | [VulkanGlTexture.java:225](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L225>) |
| `celtium.vulkan.mirrorGluPerspective` | `System.getProperty` | [GluProjectionMixin.java:48](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/GluProjectionMixin.java#L48>) |
| `celtium.vulkan.mirrorPoison` | `System.getProperty` | [VulkanGlTexture.java:169](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L169>) |
| `celtium.vulkan.mirrorPoisonFlat` | `System.getProperty` | [VulkanGlTexture.java:181](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L181>) |
| `celtium.vulkan.mirrorReachOverride` | `Integer.getInteger` | [VulkanTextureRegistry.java:311](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L311>) |
| `celtium.vulkan.mirrorRefreshFrames` | `Integer.getInteger` | [FrameCoordinator.java:1666](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L1666>) |
| `celtium.vulkan.mirrorUploadLog` | `Integer.getInteger` | [VulkanGlTexture.java:109](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L109>) |
| `celtium.vulkan.mirroredMatrices` | `System.getProperty` | [Lane2ImmediateRecorder.java:1330](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L1330>) |
| `celtium.vulkan.modelDraw` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:19968](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19968>) |
| `celtium.vulkan.modelDrawOnlyList` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:19955](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19955>) |
| `celtium.vulkan.modelMatrixLines` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:19156](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19156>) |
| `celtium.vulkan.modelMeshBuild` | `DebugProps.bool` | [ModelGeometryCache.java:33](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelGeometryCache.java#L33>) |
| `celtium.vulkan.modelQuadLimit` | `Integer.getInteger` | [ModelGeometryCache.java:35](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelGeometryCache.java#L35>) |
| `celtium.vulkan.modelSegmentRecords` | `System.getProperty` | [VulkanModelInstances.java:93](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelInstances.java#L93>) |
| `celtium.vulkan.noMerge` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:19010](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19010>) |
| `celtium.vulkan.noTerrainDepth` | `DebugProps.bool` | [VulkanTerrainPipeline.java:202](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainPipeline.java#L202>) |
| `celtium.vulkan.nullRenderer` | `DebugProps.bool` | [NullRenderer.java:29](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/NullRenderer.java#L29>) |
| `celtium.vulkan.paceToRefresh` | `System.getProperty` | [CeltiumFramePacing.java:48](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumFramePacing.java#L48>), [CeltiumFramePacing.java:63](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumFramePacing.java#L63>) |
| `celtium.vulkan.packFaultInject` | `Integer.getInteger` | [ShaderPackRuntime.java:185](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/ShaderPackRuntime.java#L185>) |
| `celtium.vulkan.packFinalPoison` | `System.getProperty` | [PackFinalPoison.java:83](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/PackFinalPoison.java#L83>) |
| `celtium.vulkan.packFrameCorrespondence` | `DebugProps.bool` | [PackFrameCorrespondence.java:32](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/PackFrameCorrespondence.java#L32>) |
| `celtium.vulkan.packPipelineRecord` | `DebugProps.bool` | [PackPipelineCreationLog.java:40](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/PackPipelineCreationLog.java#L40>) |
| `celtium.vulkan.packShadowCache` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:393](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L393>) |
| `celtium.vulkan.packShadowRebuildBudget` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:372](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L372>) |
| `celtium.vulkan.packTerrainPrograms` | `System.getProperty` | [Lane2ImmediateRecorder.java:362](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L362>) |
| `celtium.vulkan.packetTimings` | `DebugProps.bool` | [PacketCost.java:29](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PacketCost.java#L29>) |
| `celtium.vulkan.pairProbeClear` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:17067](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17067>) |
| `celtium.vulkan.patchMipLevels` | `System.getProperty` | [VulkanTextureRegistry.java:324](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L324>) |
| `celtium.vulkan.pipelineCache` | `System.getProperty` | [VulkanContext.java:120](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L120>) |
| `celtium.vulkan.pipelineCacheFile` | `System.getProperty` | [VulkanContext.java:3711](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3711>) |
| `celtium.vulkan.pipelineCreateCensus` | `DebugProps.bool` | [PipelineCreateCensus.java:52](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PipelineCreateCensus.java#L52>) |
| `celtium.vulkan.pipelineCreateCensusSlowMs` | `Long.getLong` | [PipelineCreateCensus.java:55](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PipelineCreateCensus.java#L55>) |
| `celtium.vulkan.pollUploadsAlways` | `DebugProps.bool` | [VulkanContext.java:490](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L490>) |
| `celtium.vulkan.positionNormalDepthTest` | `System.getProperty` | [Lane2ImmediateRecorder.java:3448](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3448>) |
| `celtium.vulkan.prepareCacheBits` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:15031](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L15031>) |
| `celtium.vulkan.presentDrainFinishGuard` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:13474](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L13474>) |
| `celtium.vulkan.presentFlushPending` | `System.getProperty` | [Lane2ImmediateRecorder.java:17050](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17050>) |
| `celtium.vulkan.presentFromComposite` | `System.getProperty` | [Lane2ImmediateRecorder.java:4030](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4030>), [VulkanContext.java:116](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L116>), [VulkanSwapchain.java:52](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L52>) |
| `celtium.vulkan.presentMarker` | `DebugProps.bool` | [VulkanSwapchain.java:450](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L450>) |
| `celtium.vulkan.presentNoRecord` | `DebugProps.bool` | [VulkanSwapchain.java:594](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L594>) |
| `celtium.vulkan.presentPatch` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:17042](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17042>) |
| `celtium.vulkan.presentPatchLines` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:17054](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17054>) |
| `celtium.vulkan.presentPatchMinPresent` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:17058](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17058>) |
| `celtium.vulkan.presentUnbindFlushGuard` | `System.getProperty` | [Lane2ImmediateRecorder.java:13456](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L13456>) |
| `celtium.vulkan.probeHighlight` | `DebugProps.bool` | [HighlightProbe.java:36](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HighlightProbe.java#L36>) |
| `celtium.vulkan.probeHighlightBorrow` | `DebugProps.bool` | [HighlightProbe.java:41](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HighlightProbe.java#L41>) |
| `celtium.vulkan.probeHighlightMinFrame` | `Long.getLong` | [HighlightProbe.java:38](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HighlightProbe.java#L38>) |
| `celtium.vulkan.probeOldShape` | `DebugProps.bool` | [VulkanSwapchain.java:598](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L598>) |
| `celtium.vulkan.pumpBeforePresent` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:3252](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3252>) |
| `celtium.vulkan.pumpInRedirect` | `System.getProperty` | [MinecraftMixin.java:32](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L32>) |
| `celtium.vulkan.pushBlockCache` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18713](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18713>) |
| `celtium.vulkan.rawFboTextureIdentity` | `DebugProps.bool` | [RenderTargetRegistry.java:58](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/RenderTargetRegistry.java#L58>) |
| `celtium.vulkan.rawWriteSampleGate` | `System.getProperty` | [Lane2ImmediateRecorder.java:12656](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L12656>) |
| `celtium.vulkan.readResolveLog` | `Integer.getInteger` | [TextureCopyService.java:203](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L203>) |
| `celtium.vulkan.rebuildDescriptors` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:17030](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17030>) |
| `celtium.vulkan.recordsDedicatedPool` | `DebugProps.bool` | [InstanceDataStore.java:374](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/InstanceDataStore.java#L374>) |
| `celtium.vulkan.recordsRingSlotMiB` | `Integer.getInteger`, `System.getProperty` | [RecordsRing.java:71](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/hal/RecordsRing.java#L71>), [RecordsRing.java:92](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/hal/RecordsRing.java#L92>) |
| `celtium.vulkan.referenceRender` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:2483](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2483>) |
| `celtium.vulkan.refuseImmediateFormat` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:4063](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4063>) |
| `celtium.vulkan.refuseTerrainPass` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:4065](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4065>) |
| `celtium.vulkan.replayValueVersions` | `System.getProperty` | [ModelReplayFastPath.java:47](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplayFastPath.java#L47>) |
| `celtium.vulkan.retainedIndexFlushExempt` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:4055](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4055>) |
| `celtium.vulkan.retireRecordingGuard` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:15597](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L15597>) |
| `celtium.vulkan.samplerConfirmEarly` | `System.getProperty` | [VulkanTextureRegistry.java:2739](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L2739>) |
| `celtium.vulkan.scratchZero` | `System.getProperty` | [Lane2ImmediateRecorder.java:4636](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4636>) |
| `celtium.vulkan.shaderModules` | `DebugProps.bool` | [SpirvShaders.java:34](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/SpirvShaders.java#L34>) |
| `celtium.vulkan.skipAnimatedUploads` | `System.getProperty` | [Lane2ImmediateRecorder.java:5362](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5362>) |
| `celtium.vulkan.skipGlComposite` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:4012](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4012>) |
| `celtium.vulkan.skipPresent` | `DebugProps.bool` | [FrameCoordinator.java:1636](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L1636>) |
| `celtium.vulkan.skipSelfComposite` | `System.getProperty` | [Lane2ImmediateRecorder.java:17023](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17023>) |
| `celtium.vulkan.skyCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:779](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L779>) |
| `celtium.vulkan.skyCensusLines` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:836](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L836>) |
| `celtium.vulkan.skyFrameProbe` | `Long.getLong` | [Lane2ImmediateRecorder.java:894](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L894>) |
| `celtium.vulkan.skyFrameProbeLimit` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:897](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L897>) |
| `celtium.vulkan.skyGroupLines` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:861](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L861>) |
| `celtium.vulkan.skyNoDepth` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:808](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L808>) |
| `celtium.vulkan.skyNoFog` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:798](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L798>) |
| `celtium.vulkan.skyPoison` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:789](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L789>) |
| `celtium.vulkan.splashCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:18910](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18910>) |
| `celtium.vulkan.suppressReadbackIds` | `System.getProperty` | [VulkanGlTexture.java:266](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L266>) |
| `celtium.vulkan.swapchainImages` | `Integer.getInteger`, `System.getProperty` | [VulkanSwapchain.java:308](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L308>), [VulkanSwapchain.java:309](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L309>) |
| `celtium.vulkan.swapchainProbe` | `DebugProps.bool` | [FrameCoordinator.java:1638](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L1638>), [VulkanContext.java:114](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L114>), [VulkanSwapchain.java:50](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L50>) |
| `celtium.vulkan.targetCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:7797](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7797>) |
| `celtium.vulkan.targetFormatCensus` | `DebugProps.bool` | [CaptureUploadContext.java:27](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CaptureUploadContext.java#L27>), [TargetFormatCensus.java:58](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TargetFormatCensus.java#L58>) |
| `celtium.vulkan.targetFormatClass` | `System.getProperty` | [Lane2ImmediateRecorder.java:319](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L319>) |
| `celtium.vulkan.targetImageLines` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:7787](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7787>) |
| `celtium.vulkan.terrainAtlasMaxLod` | `Integer.getInteger` | [VulkanTerrainPipeline.java:418](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainPipeline.java#L418>) |
| `celtium.vulkan.terrainShadow` | `System.getProperty` | [Lane2ImmediateRecorder.java:3622](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3622>) |
| `celtium.vulkan.terrainShadowDarkness` | `System.getProperty` | [Lane2ImmediateRecorder.java:3626](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3626>) |
| `celtium.vulkan.terrainStatistics` | `DebugProps.bool` | [TerrainStatisticsReport.java:88](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TerrainStatisticsReport.java#L88>) |
| `celtium.vulkan.terrainToBoundTarget` | `System.getProperty` | [Lane2ImmediateRecorder.java:3519](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3519>) |
| `celtium.vulkan.terrainToDepthTarget` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:3608](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3608>) |
| `celtium.vulkan.textureDiagnostics` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:2486](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2486>), [VulkanGlTexture.java:131](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L131>) |
| `celtium.vulkan.uiTest` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:16960](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16960>) |
| `celtium.vulkan.unflushedTargetLog` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:2232](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2232>) |
| `celtium.vulkan.uploadBudgetMiB` | `Long.getLong` | [VulkanContext.java:1100](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L1100>) |
| `celtium.vulkan.uploadCallerId` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:19124](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19124>) |
| `celtium.vulkan.uploadTrace` | `DebugProps.bool` | [VulkanContext.java:616](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L616>) |
| `celtium.vulkan.upstreamArrivalCensus` | `DebugProps.bool` | [UpstreamArrivalCensus.java:30](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/UpstreamArrivalCensus.java#L30>) |
| `celtium.vulkan.upstreamArrivalCensusFrames` | `Integer.getInteger` | [UpstreamArrivalCensus.java:32](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/UpstreamArrivalCensus.java#L32>) |
| `celtium.vulkan.vertexDiagnostics` | `DebugProps.bool` | [FrameCoordinator.java:2219](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L2219>) |
| `celtium.vulkan.vsync` | `System.getProperty` | [VulkanSwapchain.java:296](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L296>) |
| `celtium.vulkan.windowCopyBlit` | `System.getProperty` | [TextureCopyService.java:193](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L193>) |
| `celtium.vulkan.windowDiag` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:3348](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3348>) |
| `celtium.vulkan.windowDrawLines` | `Integer.getInteger` | [Lane2ImmediateRecorder.java:2778](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2778>) |
| `celtium.vulkan.windowDrawMinFrame` | `Long.getLong` | [Lane2ImmediateRecorder.java:2782](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L2782>) |
| `celtium.vulkan.windowSplit` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:1756](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L1756>) |
| `celtium.vulkan.worldMatrixCensus` | `DebugProps.bool` | [Lane2ImmediateRecorder.java:763](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L763>) |

<a id="group-celtium-vulkanTerrain"></a>
## `celtium.vulkanTerrain.*`

| キー | 読み取りAPI | 位置 |
|---|---|---|
| `celtium.vulkanTerrain` | `System.getProperty` | [VulkanTerrainFactory.java:27](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainFactory.java#L27>) |

## 文字列内マーカー

| マーカー | 位置 |
|---|---|
| `CELTIUM_ACCEPTED` | [Lane2ImmediateRecorder.java:11145](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L11145>) |
| `CELTIUM_ACCEPT_FLUSH` | [FramePassTimings.java:983](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FramePassTimings.java#L983>) |
| `CELTIUM_ADOPT_PROBE` | [FramebufferMixin.java:237](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/FramebufferMixin.java#L237>) |
| `CELTIUM_ALLOCATION_EXPERIMENT` | [VulkanContext.java:3682](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3682>) |
| `CELTIUM_ALLOCATION_FAULT` | [VulkanAllocationFault.java:46](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanAllocationFault.java#L46>), [VulkanAllocationFault.java:60](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanAllocationFault.java#L60>) |
| `CELTIUM_ALL_BLOCKS` | [ValidationClient.java:4144](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4144>) |
| `CELTIUM_ANIM` | [Lane2ImmediateRecorder.java:5792](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5792>) |
| `CELTIUM_ANIMATION_BATCH_FAILURE` | [TextureAtlasMixin.java:125](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/features/textures/TextureAtlasMixin.java#L125>) |
| `CELTIUM_ANIM_ANNOUNCE` | [Lane2ImmediateRecorder.java:5451](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5451>) |
| `CELTIUM_ANIM_TICK` | [TextureAtlasMixin.java:234](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/features/textures/TextureAtlasMixin.java#L234>) |
| `CELTIUM_ANNOUNCE_EXTENT` | [VulkanTextureRegistry.java:1678](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L1678>) |
| `CELTIUM_ARENA_FRAGMENTATION` | [VulkanArena.java:815](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanArena.java#L815>) |
| `CELTIUM_ARENA_UPLOAD` | [VulkanArena.java:633](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanArena.java#L633>) |
| `CELTIUM_ARENA_VERIFY` | [VulkanArena.java:848](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanArena.java#L848>), [VulkanArena.java:857](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanArena.java#L857>), [VulkanArena.java:868](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanArena.java#L868>) |
| `CELTIUM_ARRIVALS` | [WorldVertexBufferUploaderMixin.java:350](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L350>) |
| `CELTIUM_ATLAS_DESCRIPTOR` | [VulkanTerrainPipeline.java:1109](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainPipeline.java#L1109>), [VulkanTerrainPipeline.java:1150](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainPipeline.java#L1150>), [VulkanTerrainPipeline.java:1170](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainPipeline.java#L1170>) |
| `CELTIUM_ATLAS_POISON` | [AtlasWriteJournal.java:223](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasWriteJournal.java#L223>), [AtlasWriteJournal.java:228](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasWriteJournal.java#L228>) |
| `CELTIUM_ATLAS_READBACK` | [AtlasEstablishmentReadback.java:84](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasEstablishmentReadback.java#L84>), [AtlasEstablishmentReadback.java:92](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasEstablishmentReadback.java#L92>) |
| `CELTIUM_ATLAS_READBACK_CELL` | [AtlasEstablishmentReadback.java:185](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasEstablishmentReadback.java#L185>) |
| `CELTIUM_ATLAS_READBACK_CELLS` | [AtlasEstablishmentReadback.java:163](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasEstablishmentReadback.java#L163>) |
| `CELTIUM_ATLAS_READBACK_LEVEL` | [AtlasEstablishmentReadback.java:132](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasEstablishmentReadback.java#L132>) |
| `CELTIUM_ATLAS_SAMPLER` | [VulkanTerrainPipeline.java:477](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainPipeline.java#L477>) |
| `CELTIUM_BACKEND_CALLS` | [BackendCallCounters.java:161](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendCallCounters.java#L161>) |
| `CELTIUM_BACKEND_DELETE` | [VulkanBackendAdapter.java:1218](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanBackendAdapter.java#L1218>) |
| `CELTIUM_BATCH_ROUTE` | [Lane2ImmediateRecorder.java:22097](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L22097>) |
| `CELTIUM_BATCH_SITE` | [Lane2ImmediateRecorder.java:9845](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9845>) |
| `CELTIUM_BIND_ENTRY` | [Lane2ImmediateRecorder.java:8438](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8438>) |
| `CELTIUM_BIND_PENDING` | [Lane2ImmediateRecorder.java:8451](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8451>) |
| `CELTIUM_BLIT_DEPTH` | [DirectGlCaptureEntry.java:1425](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L1425>) |
| `CELTIUM_BLIT_UNSERVED` | [DirectGlCaptureEntry.java:1377](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L1377>) |
| `CELTIUM_BLOCKLAYER` | [RenderGlobalMixin.java:221](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/terrain/RenderGlobalMixin.java#L221>) |
| `CELTIUM_BORROW_BYPASS` | [PresentSwapchain.java:372](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PresentSwapchain.java#L372>) |
| `CELTIUM_BOUNDARY_SLOW` | [FrameCoordinator.java:1729](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L1729>) |
| `CELTIUM_BOUNDARY_SPLIT` | [FrameCoordinator.java:1771](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L1771>) |
| `CELTIUM_BOUND_TARGET_CENSUS` | [Lane2ImmediateRecorder.java:3555](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3555>) |
| `CELTIUM_BOX_PRE` | [Lane2ImmediateRecorder.java:14241](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14241>) |
| `CELTIUM_BOX_PROBE` | [TextureCopyService.java:952](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L952>) |
| `CELTIUM_BUFFER_CENSUS` | [FrameStatsReport.java:151](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameStatsReport.java#L151>) |
| `CELTIUM_BUFFER_RETIRED` | [VulkanContext.java:5967](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L5967>), [VulkanContext.java:6370](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L6370>) |
| `CELTIUM_CAMERA_EVENT_PROBE` | [CameraEventProbe.java:26](<../validation/client/src/main/java/org/soutalab/celtium/validation/CameraEventProbe.java#L26>) |
| `CELTIUM_CANCEL_NOT_CANCELLABLE` | [GlStateManagerMixin.java:86](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/GlStateManagerMixin.java#L86>) |
| `CELTIUM_CANCEL_STATE` | [GlStateManagerMixin.java:74](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/GlStateManagerMixin.java#L74>) |
| `CELTIUM_CAPS_PROBE` | [CeltiumGllessHint.java:61](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L61>), [CeltiumGllessHint.java:76](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L76>) |
| `CELTIUM_CAPTURE` | [Lane2ImmediateRecorder.java:20502](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L20502>) |
| `CELTIUM_CAPTURED_UPLOAD` | [VulkanGlTexture.java:1674](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L1674>) |
| `CELTIUM_CAPTURE_ENTITY_HOLD` | [ValidationClient.java:7833](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L7833>) |
| `CELTIUM_CAPTURE_MISS` | [VulkanGlTexture.java:1695](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L1695>) |
| `CELTIUM_CAPTURE_TRACE` | [ValidationClient.java:6546](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L6546>) |
| `CELTIUM_CHAIN_CLEAR` | [Lane2ImmediateRecorder.java:4431](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L4431>) |
| `CELTIUM_CHAIN_FRAME_DUMP` | [CopyReadSide.java:595](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java#L595>), [CopyReadSide.java:625](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java#L625>) |
| `CELTIUM_CHAIN_INPUT_FLUSH` | [VulkanBackendAdapter.java:780](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanBackendAdapter.java#L780>) |
| `CELTIUM_CHAIN_INPUT_FLUSH_FAILED` | [VulkanBackendAdapter.java:756](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanBackendAdapter.java#L756>) |
| `CELTIUM_CHAIN_PAIR_CLEAR` | [Lane2ImmediateRecorder.java:15987](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L15987>) |
| `CELTIUM_CHAIN_PASS` | [Lane2ImmediateRecorder.java:139](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L139>), [Lane2ImmediateRecorder.java:162](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L162>), [Lane2ImmediateRecorder.java:219](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L219>), [Lane2ImmediateRecorder.java:257](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L257>) |
| `CELTIUM_CHAIN_SKIP` | [ShaderGroupMixin.java:206](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ShaderGroupMixin.java#L206>) |
| `CELTIUM_CHANGE_DIM` | [EntityPlayerMPMixin.java:32](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/EntityPlayerMPMixin.java#L32>) |
| `CELTIUM_CHURN` | [ValidationClient.java:13589](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L13589>) |
| `CELTIUM_CLEANUP_RETIRED` | [VulkanContext.java:5800](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L5800>) |
| `CELTIUM_CLEAR_LATCH` | [Lane2ImmediateRecorder.java:18285](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18285>) |
| `CELTIUM_CLIENT_CHUNKS` | [ValidationClient.java:5166](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L5166>) |
| `CELTIUM_CLOUD_CELLS` | [ForgeCloudCellsMixin.java:190](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ForgeCloudCellsMixin.java#L190>), [ForgeCloudCellsMixin.java:297](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ForgeCloudCellsMixin.java#L297>) |
| `CELTIUM_COMMAND_BUFFER_TARGETS` | [ValidationClient.java:3264](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L3264>) |
| `CELTIUM_COMPACTED_BATCH` | [WorldVertexBufferUploaderMixin.java:429](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L429>) |
| `CELTIUM_COMPOSITE_LAYOUT_REFUSED` | [WorldVertexBufferUploaderMixin.java:531](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L531>) |
| `CELTIUM_COMPOSITE_REFUSED` | [NativeFramebufferCompositor.java:47](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/NativeFramebufferCompositor.java#L47>), [NativeFramebufferCompositor.java:97](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/NativeFramebufferCompositor.java#L97>), [WorldVertexBufferUploaderMixin.java:574](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L574>) |
| `CELTIUM_COPY_CALLER` | [TextureCopyService.java:453](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L453>) |
| `CELTIUM_COPY_IMAGE` | [CaptureUploadContext.java:338](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CaptureUploadContext.java#L338>), [CaptureUploadContext.java:375](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CaptureUploadContext.java#L375>) |
| `CELTIUM_COPY_ORDER` | [TextureCopyService.java:602](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L602>) |
| `CELTIUM_COPY_READ` | [TextureCopyService.java:1680](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L1680>) |
| `CELTIUM_COPY_READ_FORMAT_REFUSED` | [TextureCopyService.java:1669](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L1669>) |
| `CELTIUM_CRASH_BREADCRUMBS` | [CeltiumLogLimiter.java:76](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumLogLimiter.java#L76>), [CrashBreadcrumbs.java:277](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CrashBreadcrumbs.java#L277>), [CrashBreadcrumbs.java:302](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CrashBreadcrumbs.java#L302>) |
| `CELTIUM_CRASH_CONTEXT` | [CrashBreadcrumbs.java:287](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CrashBreadcrumbs.java#L287>) |
| `CELTIUM_CRUMB` | [CeltiumLogLimiter.java:76](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumLogLimiter.java#L76>), [CrashBreadcrumbs.java:294](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CrashBreadcrumbs.java#L294>) |
| `CELTIUM_DEAD_TEXTURE_REFUSED` | [VulkanDescriptorWrites.java:50](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDescriptorWrites.java#L50>) |
| `CELTIUM_DEBUG_ANNOUNCE` | [Lane2ImmediateRecorder.java:19609](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19609>), [Lane2ImmediateRecorder.java:19611](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19611>), [Lane2ImmediateRecorder.java:19613](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19613>) |
| `CELTIUM_DEBUG_ATLAS_QUAD` | [Lane2ImmediateRecorder.java:19638](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19638>), [Lane2ImmediateRecorder.java:19640](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19640>) |
| `CELTIUM_DEBUG_FULLSCREEN` | [PresentSwapchain.java:681](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PresentSwapchain.java#L681>) |
| `CELTIUM_DEBUG_GROWTH` | [Lane2ImmediateRecorder.java:19588](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19588>), [Lane2ImmediateRecorder.java:19591](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19591>), [Lane2ImmediateRecorder.java:19593](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19593>) |
| `CELTIUM_DEBUG_MIRROR` | [Lane2ImmediateRecorder.java:19646](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19646>), [Lane2ImmediateRecorder.java:19649](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19649>), [Lane2ImmediateRecorder.java:19652](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19652>), [Lane2ImmediateRecorder.java:19654](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19654>) |
| `CELTIUM_DEBUG_REPEAT` | [Lane2ImmediateRecorder.java:19566](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19566>), [Lane2ImmediateRecorder.java:19569](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19569>) |
| `CELTIUM_DEBUG_RESIZE` | [Lane2ImmediateRecorder.java:3299](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L3299>) |
| `CELTIUM_DELETE_SETTLED_SLOW` | [VulkanBackendAdapter.java:1180](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanBackendAdapter.java#L1180>) |
| `CELTIUM_DEPTH_COPY` | [CopyReadSide.java:295](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java#L295>) |
| `CELTIUM_DEPTH_COPY_SKIPPED` | [CeltiumGllessHint.java:1682](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1682>) |
| `CELTIUM_DEPTH_END` | [TextureCopyService.java:698](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L698>) |
| `CELTIUM_DEPTH_JUDGE` | [Lane2ImmediateRecorder.java:17411](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17411>) |
| `CELTIUM_DEPTH_NOTE` | [Lane2ImmediateRecorder.java:6969](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L6969>) |
| `CELTIUM_DEPTH_STAGE` | [TextureCopyService.java:920](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L920>) |
| `CELTIUM_DESCRIPTOR_FAULT` | [VulkanDescriptorFault.java:56](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDescriptorFault.java#L56>) |
| `CELTIUM_DESCRIPTOR_VK_RESULT` | [VulkanImmediateTextureRecordsPipeline.java:814](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateTextureRecordsPipeline.java#L814>) |
| `CELTIUM_DESC_LAYOUT_WRITE` | [VulkanDescriptorWrites.java:91](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDescriptorWrites.java#L91>) |
| `CELTIUM_DESC_POOL_DESTROYED_WHILE_RECORDING` | [VulkanContext.java:5729](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L5729>) |
| `CELTIUM_DESC_WRITE` | [VulkanImmediateBlockRecordsPipeline.java:60](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateBlockRecordsPipeline.java#L60>), [VulkanImmediateItemRecordsPipeline.java:80](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateItemRecordsPipeline.java#L80>), [VulkanImmediateParticleRecordsPipeline.java:67](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateParticleRecordsPipeline.java#L67>), [VulkanImmediateTextureRecordsPipeline.java:68](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateTextureRecordsPipeline.java#L68>) |
| `CELTIUM_DEVICE_CONTRACT` | [VulkanContext.java:4517](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L4517>) |
| `CELTIUM_DEVICE_DESCRIPTOR_LIMITS` | [VulkanContext.java:4881](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L4881>) |
| `CELTIUM_DEVICE_FEATURES` | [VulkanContext.java:5089](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L5089>) |
| `CELTIUM_DEVICE_LOST` | [FrameCoordinator.java:2685](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L2685>), [FrameCoordinator.java:2776](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L2776>) |
| `CELTIUM_DIM_ARRIVED` | [ValidationClient.java:4882](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4882>) |
| `CELTIUM_DIM_BACK_ARRIVED` | [ValidationClient.java:4899](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4899>) |
| `CELTIUM_DIM_CHANGE` | [ValidationClient.java:4979](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4979>) |
| `CELTIUM_DIM_GATE` | [ValidationClient.java:7713](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L7713>) |
| `CELTIUM_DIM_GATE_WAIT` | [ValidationClient.java:7707](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L7707>) |
| `CELTIUM_DIM_LEFT` | [ValidationClient.java:4990](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4990>) |
| `CELTIUM_DIM_PLACEMENT` | [ValidationClient.java:8926](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L8926>) |
| `CELTIUM_DIM_PORTAL_ESCAPE` | [ValidationClient.java:5045](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L5045>) |
| `CELTIUM_DIM_TRACE` | [ValidationClient.java:5001](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L5001>), [ValidationClient.java:8522](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L8522>) |
| `CELTIUM_DIRECT_SUPPLY` | [Lane2ImmediateRecorder.java:5652](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5652>) |
| `CELTIUM_DISPLAYLIST_COMPILED` | [DisplayListLegacyScreen.java:540](<../validation/client/src/main/java/org/soutalab/celtium/validation/DisplayListLegacyScreen.java#L540>) |
| `CELTIUM_DISPLAY_LIST` | [VulkanDisplayListCensus.java:447](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDisplayListCensus.java#L447>) |
| `CELTIUM_DISPLAY_LIST_CANCELLED` | [VulkanDisplayListCensus.java:372](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDisplayListCensus.java#L372>) |
| `CELTIUM_DISPLAY_LIST_COMPILE_TEXTURE` | [VulkanDisplayListCensus.java:196](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDisplayListCensus.java#L196>) |
| `CELTIUM_DISPLAY_LIST_ORIGIN` | [VulkanDisplayListCensus.java:155](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDisplayListCensus.java#L155>) |
| `CELTIUM_DISPLAY_LIST_ORIGIN_UNKNOWN` | [VulkanDisplayListCensus.java:171](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDisplayListCensus.java#L171>) |
| `CELTIUM_DISPLAY_LIST_REPLAY` | [VulkanDisplayListCensus.java:503](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDisplayListCensus.java#L503>) |
| `CELTIUM_DISPLAY_LIST_TEXTURE_UNKNOWN` | [VulkanDisplayListCensus.java:475](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDisplayListCensus.java#L475>) |
| `CELTIUM_DISPLAY_LIST_UNKNOWN` | [VulkanDisplayListCensus.java:421](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDisplayListCensus.java#L421>) |
| `CELTIUM_DRAWS` | [DrawCounters.java:103](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/DrawCounters.java#L103>) |
| `CELTIUM_DRAW_BENCH` | [Lane2ImmediateRecorder.java:19675](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19675>) |
| `CELTIUM_DRAW_KEY_CENSUS` | [FrameStatsReport.java:179](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameStatsReport.java#L179>) |
| `CELTIUM_DRAW_SITE` | [Lane2ImmediateRecorder.java:22025](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L22025>) |
| `CELTIUM_DRAW_STATE` | [Lane2ImmediateRecorder.java:22423](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L22423>) |
| `CELTIUM_DRIVER_INFO` | [VulkanContext.java:4661](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L4661>) |
| `CELTIUM_DUMP_WRITE` | [VulkanSwapchain.java:713](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L713>) |
| `CELTIUM_DYNAMIC_LIGHT_ITEM_SPAWNED` | [ValidationClient.java:4050](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4050>) |
| `CELTIUM_EFFECT_PAIR_SPAWNED` | [ValidationClient.java:3973](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L3973>) |
| `CELTIUM_EMPTY_UPLOAD` | [WorldVertexBufferUploaderMixin.java:174](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L174>) |
| `CELTIUM_ENTITIES_SPAWNED` | [ValidationClient.java:3907](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L3907>) |
| `CELTIUM_ENTITIES_SPAWNED_AFTER_TRANSFER` | [ValidationClient.java:4938](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4938>) |
| `CELTIUM_ENTITIES_SPAWN_DEFERRED` | [ValidationClient.java:4948](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4948>), [ValidationClient.java:5634](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L5634>) |
| `CELTIUM_ENTITY_CACHE_MISMATCH` | [EntityGatherCensus.java:93](<../forge122/src/main/java/org/soutalab/celtium/impl/render/entity/EntityGatherCensus.java#L93>) |
| `CELTIUM_ENTITY_GATHER` | [EntityGatherCensus.java:99](<../forge122/src/main/java/org/soutalab/celtium/impl/render/entity/EntityGatherCensus.java#L99>) |
| `CELTIUM_ENTITY_INDEX_MISMATCH` | [EntityGatherCensus.java:62](<../forge122/src/main/java/org/soutalab/celtium/impl/render/entity/EntityGatherCensus.java#L62>) |
| `CELTIUM_ENTITY_REFUSED` | [Lane2ImmediateRecorder.java:11167](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L11167>) |
| `CELTIUM_ENTITY_REFUSED_SITE` | [Lane2ImmediateRecorder.java:11175](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L11175>) |
| `CELTIUM_EXTERNAL_DEPTH_IMAGE` | [VulkanTextureRegistry.java:807](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L807>) |
| `CELTIUM_EXTERNAL_IMAGE` | [VulkanTextureRegistry.java:693](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L693>), [VulkanTextureRegistry.java:878](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L878>) |
| `CELTIUM_EXT_ANSWER` | [CeltiumGllessHint.java:237](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L237>), [CeltiumGllessHint.java:1067](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1067>) |
| `CELTIUM_F3_EVENT` | [CeltiumF3Overlay.java:135](<../forge122/src/main/java/org/soutalab/celtium/forge/ui/CeltiumF3Overlay.java#L135>) |
| `CELTIUM_F3_SECTION` | [CeltiumF3Overlay.java:167](<../forge122/src/main/java/org/soutalab/celtium/forge/ui/CeltiumF3Overlay.java#L167>) |
| `CELTIUM_F3_SECTION_REBUILD` | [CeltiumF3Overlay.java:123](<../forge122/src/main/java/org/soutalab/celtium/forge/ui/CeltiumF3Overlay.java#L123>) |
| `CELTIUM_FBO_BIND` | [FramebufferMixin.java:157](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/FramebufferMixin.java#L157>) |
| `CELTIUM_FBO_CENSUS` | [Lane2ImmediateRecorder.java:8030](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8030>) |
| `CELTIUM_FBO_DEPTH_PUBLISHED` | [Lane2ImmediateRecorder.java:8337](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8337>) |
| `CELTIUM_FBO_PUBLISH_REFUSED` | [Lane2ImmediateRecorder.java:8011](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8011>), [Lane2ImmediateRecorder.java:8082](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8082>), [Lane2ImmediateRecorder.java:8092](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8092>), [Lane2ImmediateRecorder.java:8113](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8113>), [Lane2ImmediateRecorder.java:8138](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8138>), [Lane2ImmediateRecorder.java:8283](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8283>), [Lane2ImmediateRecorder.java:8304](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8304>), [Lane2ImmediateRecorder.java:8323](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8323>), [Lane2ImmediateRecorder.java:8381](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8381>) |
| `CELTIUM_FBO_TARGET_ENSURED` | [Lane2ImmediateRecorder.java:8055](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8055>) |
| `CELTIUM_FBO_TEXTURE_PUBLISHED` | [Lane2ImmediateRecorder.java:8149](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8149>), [Lane2ImmediateRecorder.java:8393](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8393>) |
| `CELTIUM_FENCE_TIMEOUT` | [FrameCoordinator.java:2676](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L2676>), [FrameCoordinator.java:2712](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L2712>), [FrameCoordinator.java:2768](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L2768>), [FrameCoordinator.java:2800](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L2800>) |
| `CELTIUM_FIXTURE_FRAME` | [ValidationClient.java:7252](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L7252>), [ValidationClient.java:7266](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L7266>) |
| `CELTIUM_FIXTURE_TICK` | [ValidationClient.java:4596](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4596>) |
| `CELTIUM_FLICKER` | [VulkanSwapchain.java:2301](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L2301>) |
| `CELTIUM_FLICKER_ARMED` | [VulkanSwapchain.java:2261](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L2261>) |
| `CELTIUM_FLUSH_REASONS` | [Lane2ImmediateRecorder.java:12625](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L12625>) |
| `CELTIUM_FLUSH_SITES` | [Lane2ImmediateRecorder.java:17137](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17137>) |
| `CELTIUM_FLUSH_SOURCES` | [Lane2ImmediateRecorder.java:17149](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17149>) |
| `CELTIUM_FMT5_POS` | [Lane2ImmediateRecorder.java:9898](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9898>) |
| `CELTIUM_FMT5_SITE` | [Lane2ImmediateRecorder.java:9932](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9932>) |
| `CELTIUM_FMT5_VERTEX` | [Lane2ImmediateRecorder.java:9921](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9921>) |
| `CELTIUM_FN_CENSUS` | [DirectGlCaptureEntry.java:282](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L282>) |
| `CELTIUM_FOG_CAPTURE` | [Lane2ImmediateRecorder.java:5034](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5034>) |
| `CELTIUM_FOG_FEED` | [ImmediateFogState.java:222](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ImmediateFogState.java#L222>) |
| `CELTIUM_FOG_STATE` | [ImmediateFogState.java:362](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ImmediateFogState.java#L362>) |
| `CELTIUM_FONTAPPEND` | [FontBatch.java:548](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FontBatch.java#L548>) |
| `CELTIUM_FONT_FLUSH_REENTRY` | [FontBatch.java:864](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FontBatch.java#L864>) |
| `CELTIUM_FONT_GLYPH` | [CeltiumFontGlyphCapture.java:1323](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L1323>), [CeltiumFontGlyphCapture.java:1453](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L1453>) |
| `CELTIUM_FONT_GLYPH_CENSUS` | [Lane2ImmediateRecorder.java:9206](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9206>), [Lane2ImmediateRecorder.java:9208](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9208>) |
| `CELTIUM_FONT_GLYPH_MATRIX` | [CeltiumFontGlyphCapture.java:1296](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L1296>) |
| `CELTIUM_FONT_GLYPH_REFUSED` | [CeltiumFontGlyphCapture.java:900](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L900>), [CeltiumFontGlyphCapture.java:1435](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L1435>) |
| `CELTIUM_FONT_GLYPH_SUMMARY` | [CeltiumFontGlyphCapture.java:1535](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L1535>) |
| `CELTIUM_FONT_RETAINED_DROPPED` | [FontBatch.java:990](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FontBatch.java#L990>), [FontBatch.java:1030](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FontBatch.java#L1030>) |
| `CELTIUM_FONT_RUN_CENSUS` | [Lane2ImmediateRecorder.java:9178](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9178>) |
| `CELTIUM_FONT_RUN_REFUSED` | [Lane2ImmediateRecorder.java:9095](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9095>) |
| `CELTIUM_FONT_STATE` | [CeltiumFontGlyphCapture.java:458](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L458>), [CeltiumFontGlyphCapture.java:462](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L462>) |
| `CELTIUM_FONT_WITNESS_CENSUS` | [Lane2ImmediateRecorder.java:9190](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9190>) |
| `CELTIUM_FORMAT_SITE` | [WorldVertexBufferUploaderMixin.java:920](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L920>) |
| `CELTIUM_FRAMEBUFFER_HINT_FAILED` | [Lane2ImmediateRecorder.java:1213](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L1213>) |
| `CELTIUM_FRAME_AT_WINDOW` | [Lane2ImmediateRecorder.java:14007](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14007>) |
| `CELTIUM_FRAME_BASE` | [Lane2ImmediateRecorder.java:8896](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8896>) |
| `CELTIUM_FRAME_BUDGET` | [FrameBudgetTimings.java:682](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameBudgetTimings.java#L682>) |
| `CELTIUM_FRAME_BUDGET_SUMMARY` | [FrameBudgetTimings.java:735](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameBudgetTimings.java#L735>), [FrameBudgetTimings.java:739](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameBudgetTimings.java#L739>) |
| `CELTIUM_FRAME_CENSUS` | [CeltiumFrameRelease.java:150](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumFrameRelease.java#L150>) |
| `CELTIUM_FRAME_FORMAT_MOVED` | [VulkanContext.java:1366](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L1366>) |
| `CELTIUM_FRAME_PASS_SPLIT` | [FramePassTimings.java:979](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FramePassTimings.java#L979>) |
| `CELTIUM_FRAME_QUEUED` | [FrameCoordinator.java:1208](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L1208>) |
| `CELTIUM_FRAME_RELEASE` | [CeltiumFrameRelease.java:176](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumFrameRelease.java#L176>) |
| `CELTIUM_FRAME_STATS` | [FrameStatsReport.java:215](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameStatsReport.java#L215>) |
| `CELTIUM_FRAME_TAIL` | [GameLoopTiming.java:154](<../forge122/src/main/java/org/soutalab/celtium/impl/profile/GameLoopTiming.java#L154>) |
| `CELTIUM_FRAME_TARGET_DEFERRED` | [CopyReadSide.java:1083](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java#L1083>) |
| `CELTIUM_FRAME_TICK_CONSTANTS` | [FramePassTimings.java:520](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FramePassTimings.java#L520>) |
| `CELTIUM_FRAME_TICK_PASSES` | [FramePassTimings.java:603](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FramePassTimings.java#L603>) |
| `CELTIUM_FRAME_TICK_PERCENTILES` | [FramePassTimings.java:510](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FramePassTimings.java#L510>) |
| `CELTIUM_FRAME_TICK_SPLIT` | [GameLoopTiming.java:190](<../forge122/src/main/java/org/soutalab/celtium/impl/profile/GameLoopTiming.java#L190>) |
| `CELTIUM_FRAME_TICK_TAIL` | [FramePassTimings.java:571](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FramePassTimings.java#L571>) |
| `CELTIUM_FREE_MEMORY_SLOW` | [VulkanContext.java:3618](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3618>) |
| `CELTIUM_FUNNEL_FIRST_RAISE` | [CeltiumLightCache.java:342](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumLightCache.java#L342>) |
| `CELTIUM_FUNNEL_FIRST_SOURCE_HIT` | [CeltiumLightCache.java:333](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumLightCache.java#L333>) |
| `CELTIUM_FUNNEL_FIRST_SOURCE_QUERY` | [CeltiumLightCache.java:324](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumLightCache.java#L324>) |
| `CELTIUM_FUNNEL_NO_RAISE_YET` | [CeltiumLightCache.java:351](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumLightCache.java#L351>) |
| `CELTIUM_FUNNEL_SUMMARY` | [CeltiumLightCache.java:218](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumLightCache.java#L218>), [CeltiumLightCache.java:296](<../forge122/src/main/java/org/soutalab/celtium/impl/CeltiumLightCache.java#L296>) |
| `CELTIUM_GAME_CLEAR` | [Lane2ImmediateRecorder.java:18060](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18060>) |
| `CELTIUM_GAME_CLEAR_ROUTE` | [Lane2ImmediateRecorder.java:18188](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18188>) |
| `CELTIUM_GATHER_FIRST` | [MinecraftDynamicLightService.java:164](<../forge122/src/main/java/org/soutalab/celtium/forge/light/MinecraftDynamicLightService.java#L164>) |
| `CELTIUM_GET_TEX_IMAGE` | [TextureCopyService.java:1363](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L1363>) |
| `CELTIUM_GLDRAW_WINDOW_CENSUS` | [GlDrawWindowCensus.java:153](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/GlDrawWindowCensus.java#L153>) |
| `CELTIUM_GLESS_INVALIDATE` | [Lane2ImmediateRecorder.java:5851](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5851>) |
| `CELTIUM_GLPROBE_DRAW_UV` | [GlProbeDrawUvLog.java:43](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/backend/GlProbeDrawUvLog.java#L43>) |
| `CELTIUM_GLPROBE_FFP_MATRIX` | [FfpMatrixDump.java:198](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/ffp/FfpMatrixDump.java#L198>) |
| `CELTIUM_GLPROBE_LIST_COMPILE` | [GlProbeDiscriminatorLog.java:58](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/backend/GlProbeDiscriminatorLog.java#L58>) |
| `CELTIUM_GLPROBE_LIST_PLAYBACK` | [GlProbeDiscriminatorLog.java:80](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/backend/GlProbeDiscriminatorLog.java#L80>) |
| `CELTIUM_GLSTUB` | [DirectGlCaptureEntry.java:321](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L321>), [DirectGlCaptureEntry.java:324](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L324>), [CeltiumGllessHint.java:3564](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L3564>), [CeltiumGllessHint.java:3568](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L3568>), [CeltiumGllessNativeTransformer.java:152](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessNativeTransformer.java#L152>), [CeltiumGllessSdlSwapTransformer.java:49](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessSdlSwapTransformer.java#L49>), [CeltiumGllessSplashTransformer.java:81](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessSplashTransformer.java#L81>), [CeltiumGllessSplashTransformer.java:115](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessSplashTransformer.java#L115>), [CeltiumGllessWindowGlTransformer.java:125](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessWindowGlTransformer.java#L125>), [CeltiumGllessWindowTransformer.java:81](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessWindowTransformer.java#L81>), [CeltiumLoadingPlugin.java:59](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumLoadingPlugin.java#L59>), [CeltiumMixinPlugin.java:53](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/CeltiumMixinPlugin.java#L53>), [CeltiumMixinPlugin.java:55](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/CeltiumMixinPlugin.java#L55>), [MinecraftMixin.java:447](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L447>), [MinecraftMixin.java:453](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L453>) |
| `CELTIUM_GLUPERSPECTIVE` | [Lane2ImmediateRecorder.java:6160](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L6160>) |
| `CELTIUM_GLUPERSPECTIVE_SKIP` | [Lane2ImmediateRecorder.java:6189](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L6189>) |
| `CELTIUM_GLYPH` | [CeltiumFontGlyphCapture.java:632](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L632>), [CeltiumFontGlyphCapture.java:720](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L720>) |
| `CELTIUM_GLYPHEND` | [CeltiumFontGlyphCapture.java:1120](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L1120>) |
| `CELTIUM_GL_CALLERS` | [CeltiumGllessHint.java:1613](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1613>) |
| `CELTIUM_GL_CONTEXT_TERMS` | [CeltiumGllessContextTermsTransformer.java:88](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessContextTermsTransformer.java#L88>), [CeltiumGllessHint.java:3527](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L3527>), [CeltiumGllessHint.java:3534](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L3534>), [CeltiumGllessHint.java:3540](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L3540>) |
| `CELTIUM_GL_DISPATCH_FAILURE` | [DirectGlCaptureEntry.java:519](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L519>) |
| `CELTIUM_GL_SURFACE` | [CeltiumGllessNativeTransformer.java:844](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessNativeTransformer.java#L844>) |
| `CELTIUM_GL_SURFACE_DRAWING` | [CeltiumGllessNativeTransformer.java:874](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessNativeTransformer.java#L874>) |
| `CELTIUM_GL_SURFACE_NOOP` | [CeltiumGllessNativeTransformer.java:913](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessNativeTransformer.java#L913>) |
| `CELTIUM_GPU_VERTEX` | [FrameCoordinator.java:3147](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L3147>) |
| `CELTIUM_GREGTECH_STAGE` | [ValidationClient.java:15424](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L15424>) |
| `CELTIUM_GROUPS` | [Lane2ImmediateRecorder.java:5745](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5745>) |
| `CELTIUM_GROUP_BOUNDS` | [BackendDiagnostics.java:1720](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1720>) |
| `CELTIUM_GROUP_CLOSE` | [Lane2ImmediateRecorder.java:16824](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16824>) |
| `CELTIUM_GROUP_COMPOSITION` | [FrameStatsReport.java:174](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameStatsReport.java#L174>), [Lane2ImmediateRecorder.java:22090](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L22090>) |
| `CELTIUM_GROUP_DECAY` | [GroupDecayCensus.java:84](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/GroupDecayCensus.java#L84>) |
| `CELTIUM_GROUP_DETAIL` | [BackendDiagnostics.java:1215](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1215>) |
| `CELTIUM_GROUP_SCISSOR` | [Lane2ImmediateRecorder.java:22358](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L22358>) |
| `CELTIUM_GROUP_VIEWPORT` | [Lane2ImmediateRecorder.java:22383](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L22383>) |
| `CELTIUM_GUI_CLICK_FAILED` | [ValidationClient.java:10491](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L10491>) |
| `CELTIUM_GVC_A4_PROBE` | [GvcA4Probe.java:38](<../validation/client/src/main/java/org/soutalab/celtium/validation/GvcA4Probe.java#L38>), [GvcA4Probe.java:41](<../validation/client/src/main/java/org/soutalab/celtium/validation/GvcA4Probe.java#L41>) |
| `CELTIUM_HINT_DISPLAY_LISTS` | [CeltiumGllessHint.java:1608](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1608>) |
| `CELTIUM_HINT_MATRIXMODE` | [CeltiumGllessHint.java:2234](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L2234>) |
| `CELTIUM_HINT_MULTMATRIX` | [CeltiumGllessHint.java:2262](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L2262>) |
| `CELTIUM_HUD_CENSUS` | [HudCensus.java:237](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HudCensus.java#L237>), [HudCensus.java:240](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HudCensus.java#L240>) |
| `CELTIUM_HUD_GROUP` | [Lane2ImmediateRecorder.java:7564](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7564>) |
| `CELTIUM_HUD_P0` | [Lane2ImmediateRecorder.java:7630](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7630>) |
| `CELTIUM_HUD_P0_SUMMARY` | [Lane2ImmediateRecorder.java:7654](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7654>) |
| `CELTIUM_HURT_SPAWNED` | [ValidationClient.java:4079](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4079>) |
| `CELTIUM_ICONIFY` | [ValidationClient.java:5156](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L5156>) |
| `CELTIUM_IDLE_CAP` | [CeltiumFramePacing.java:124](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumFramePacing.java#L124>) |
| `CELTIUM_IMAGE_RELEASED` | [VulkanGlTexture.java:3215](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L3215>) |
| `CELTIUM_IMGUNIT_ANSWER` | [DirectGlCaptureEntry.java:1349](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L1349>), [CeltiumGllessHint.java:1072](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1072>) |
| `CELTIUM_IMMEDIATE_DESCRIPTORS` | [VulkanImmediateItemRecordsPipeline.java:630](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateItemRecordsPipeline.java#L630>), [VulkanImmediateTextureRecordsPipeline.java:1022](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateTextureRecordsPipeline.java#L1022>) |
| `CELTIUM_IMMEDIATE_ENQ` | [Lane2ImmediateRecorder.java:16715](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16715>) |
| `CELTIUM_IMMEDIATE_FOG` | [ImmediateFogState.java:349](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ImmediateFogState.java#L349>) |
| `CELTIUM_INCOMPLETE_TEXTURE_BLACK` | [Lane2ImmediateRecorder.java:10172](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L10172>) |
| `CELTIUM_INDIRECT_READBACK` | [Lane1TerrainFrontend.java:911](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1TerrainFrontend.java#L911>) |
| `CELTIUM_INDIRECT_READBACK_SUMMARY` | [Lane1TerrainFrontend.java:875](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1TerrainFrontend.java#L875>) |
| `CELTIUM_INVALIDATE_ORIGIN` | [Lane2ImmediateRecorder.java:5506](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5506>) |
| `CELTIUM_ITEM_GROUP` | [Lane2ImmediateRecorder.java:21461](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L21461>) |
| `CELTIUM_ITEM_MESH` | [RenderItemMixin.java:238](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/RenderItemMixin.java#L238>) |
| `CELTIUM_ITEM_MESH_EMPTY` | [RenderItemMixin.java:336](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/RenderItemMixin.java#L336>) |
| `CELTIUM_K6` | [WorldVertexBufferUploaderMixin.java:467](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L467>) |
| `CELTIUM_LANE1_ATLAS_SAMPLER` | [Lane1TerrainFrontend.java:2073](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1TerrainFrontend.java#L2073>) |
| `CELTIUM_LANE1_SETUP_STATS` | [CeltiumTerrainDriver.java:602](<../forge122/src/main/java/org/soutalab/celtium/forge/terrain/CeltiumTerrainDriver.java#L602>) |
| `CELTIUM_LANE1_SINK` | [Lane1SinkTrace.java:290](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1SinkTrace.java#L290>) |
| `CELTIUM_LARGE_MIRROR_REMOVED` | [VulkanTextureRegistry.java:2986](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L2986>) |
| `CELTIUM_LARGE_WINDOWS` | [BackendDiagnostics.java:1249](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1249>) |
| `CELTIUM_LAYOUT_TRACE` | [VulkanGlTexture.java:4770](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L4770>), [VulkanGlTexture.java:4773](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L4773>), [VulkanGlTexture.java:4775](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L4775>) |
| `CELTIUM_LIFECYCLE` | [VulkanTextureRegistry.java:1306](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L1306>), [VulkanTextureRegistry.java:2485](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L2485>) |
| `CELTIUM_LIGHTCOORD` | [Lane2ImmediateRecorder.java:9901](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9901>) |
| `CELTIUM_LIGHTMAP` | [Lane2ImmediateRecorder.java:14555](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14555>) |
| `CELTIUM_LIGHTMAP_EXTENT` | [Lane2ImmediateRecorder.java:14545](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14545>) |
| `CELTIUM_LIGHTMAP_FAILURE` | [Lane2ImmediateRecorder.java:14634](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14634>) |
| `CELTIUM_LIGHTMAP_FALLBACK` | [Lane2ImmediateRecorder.java:14666](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14666>) |
| `CELTIUM_LIGHTMAP_STAGE` | [Lane2ImmediateRecorder.java:14700](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14700>) |
| `CELTIUM_LINE_NARROWED` | [Lane2ImmediateRecorder.java:9868](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9868>) |
| `CELTIUM_LINE_STREAM` | [LineStreamDump.java:61](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/LineStreamDump.java#L61>) |
| `CELTIUM_LIT_FOG_SKIPPED` | [Lane2ImmediateRecorder.java:5167](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5167>) |
| `CELTIUM_LOADING_PROGRESS_CAPTURE` | [LoadingScreenRendererMixin.java:61](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/LoadingScreenRendererMixin.java#L61>), [ValidationClient.java:9602](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9602>) |
| `CELTIUM_LOADING_SCREEN` | [NativeLoadingScreen.java:226](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/NativeLoadingScreen.java#L226>), [CeltiumLoadingProgress.java:116](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumLoadingProgress.java#L116>), [CeltiumLoadingProgress.java:126](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumLoadingProgress.java#L126>), [CeltiumLoadingProgress.java:147](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumLoadingProgress.java#L147>) |
| `CELTIUM_LOG_LIMIT` | [CeltiumLogLimiter.java:194](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumLogLimiter.java#L194>) |
| `CELTIUM_LOOP_SPAN` | [FrameBudgetTimings.java:493](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameBudgetTimings.java#L493>) |
| `CELTIUM_LOOP_SPAN_SUMMARY` | [FrameBudgetTimings.java:726](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameBudgetTimings.java#L726>) |
| `CELTIUM_LOS_WALL` | [ValidationClient.java:3998](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L3998>), [ValidationClient.java:4018](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4018>) |
| `CELTIUM_LT_CACHE` | [LittleTilesTerrainAdapter.java:234](<../forge122/src/main/java/org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java#L234>), [LittleTilesTerrainAdapter.java:289](<../forge122/src/main/java/org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java#L289>) |
| `CELTIUM_LT_DISABLED` | [LittleTilesTerrainAdapter.java:138](<../forge122/src/main/java/org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java#L138>), [LittleTilesTerrainAdapter.java:410](<../forge122/src/main/java/org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java#L410>) |
| `CELTIUM_LT_QUAD` | [LittleTilesTerrainAdapter.java:429](<../forge122/src/main/java/org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java#L429>) |
| `CELTIUM_LT_TRIGGER` | [LittleTilesTerrainAdapter.java:169](<../forge122/src/main/java/org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java#L169>) |
| `CELTIUM_MACHINE_GUI` | [ValidationClient.java:10324](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L10324>), [ValidationClient.java:10334](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L10334>), [ValidationClient.java:10340](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L10340>) |
| `CELTIUM_MAP_RANGE_REFUSED` | [BufferStorageRecord.java:166](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BufferStorageRecord.java#L166>) |
| `CELTIUM_MARK_CALLER` | [RenderGlobalMixin.java:310](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/terrain/RenderGlobalMixin.java#L310>) |
| `CELTIUM_MARK_TRACE` | [RenderGlobalMixin.java:328](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/terrain/RenderGlobalMixin.java#L328>) |
| `CELTIUM_MATRIX_DUMP` | [Lane2ImmediateRecorder.java:16699](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16699>) |
| `CELTIUM_MATRIX_NATIVE` | [CeltiumGllessHint.java:1325](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1325>) |
| `CELTIUM_MATRIX_TRACE` | [Lane2ImmediateRecorder.java:6277](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L6277>) |
| `CELTIUM_MEMORY_PROFILE` | [VulkanContext.java:5083](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L5083>) |
| `CELTIUM_MENU_GROUP` | [Lane2ImmediateRecorder.java:21469](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L21469>) |
| `CELTIUM_MENU_REGION_GATE` | [ValidationClient.java:13027](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L13027>) |
| `CELTIUM_MERGE_CENSUS` | [Lane2ImmediateRecorder.java:22110](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L22110>) |
| `CELTIUM_MIRROR` | [VulkanGlTexture.java:1875](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L1875>) |
| `CELTIUM_MIRROR_COVERAGE` | [VulkanGlTexture.java:2211](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L2211>) |
| `CELTIUM_MIRROR_COVERAGE_PROGRESS` | [VulkanGlTexture.java:2383](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L2383>) |
| `CELTIUM_MIRROR_DEFERRED` | [VulkanTextureRegistry.java:219](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L219>) |
| `CELTIUM_MIRROR_DRAW` | [Lane2ImmediateRecorder.java:21479](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L21479>) |
| `CELTIUM_MIRROR_DUMP` | [VulkanGlTexture.java:3769](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L3769>) |
| `CELTIUM_MIRROR_LEVEL` | [VulkanGlTexture.java:3783](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L3783>) |
| `CELTIUM_MIRROR_MATERIALIZED` | [VulkanTextureRegistry.java:1155](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L1155>) |
| `CELTIUM_MIRROR_PATCH` | [VulkanTextureRegistry.java:2033](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L2033>) |
| `CELTIUM_MIRROR_PATCH_BEYOND_MIRROR` | [VulkanGlTexture.java:2327](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L2327>) |
| `CELTIUM_MIRROR_PATCH_REFUSED` | [VulkanGlTexture.java:2466](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L2466>) |
| `CELTIUM_MIRROR_RECREATE` | [VulkanGlTexture.java:3334](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L3334>) |
| `CELTIUM_MIRROR_SOURCE` | [VulkanTextureRegistry.java:2256](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L2256>) |
| `CELTIUM_MIRROR_UPLOAD` | [VulkanGlTexture.java:1779](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L1779>) |
| `CELTIUM_MODELVIEW_EXACT` | [BackendDiagnostics.java:1508](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1508>) |
| `CELTIUM_MODEL_BOUNDS` | [ModelReplay.java:456](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L456>) |
| `CELTIUM_MODEL_BUILD` | [ModelGeometryCache.java:439](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelGeometryCache.java#L439>) |
| `CELTIUM_MODEL_ENQ` | [ModelReplay.java:443](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L443>) |
| `CELTIUM_MODEL_ENTRY` | [ModelReplay.java:85](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L85>) |
| `CELTIUM_MODEL_FOG_TEST` | [ValidationClient.java:7231](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L7231>) |
| `CELTIUM_MODEL_GROUPS` | [CeltiumModelBatchGroups.java:94](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumModelBatchGroups.java#L94>) |
| `CELTIUM_MODEL_INSTANCES` | [ModelReplay.java:595](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L595>), [ModelReplay.java:631](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L631>) |
| `CELTIUM_MODEL_LAYER` | [ModelReplay.java:283](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L283>) |
| `CELTIUM_MODEL_LIFECYCLE` | [ModelListLifecycleProbe.java:294](<../validation/client/src/main/java/org/soutalab/celtium/validation/ModelListLifecycleProbe.java#L294>) |
| `CELTIUM_MODEL_LIFECYCLE_SEQUENCE` | [ModelListLifecycleProbe.java:123](<../validation/client/src/main/java/org/soutalab/celtium/validation/ModelListLifecycleProbe.java#L123>) |
| `CELTIUM_MODEL_LIGHT` | [ModelReplay.java:667](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L667>) |
| `CELTIUM_MODEL_LIST_CLOSE` | [VulkanModelQuadCapture.java:370](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelQuadCapture.java#L370>) |
| `CELTIUM_MODEL_LIST_OPEN` | [VulkanModelQuadCapture.java:348](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelQuadCapture.java#L348>) |
| `CELTIUM_MODEL_MATRIX` | [ModelReplay.java:305](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L305>) |
| `CELTIUM_MODEL_MESH` | [VulkanDynamicMesh.java:1397](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDynamicMesh.java#L1397>) |
| `CELTIUM_MODEL_MESH_DISPLACED` | [VulkanDynamicMesh.java:1357](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDynamicMesh.java#L1357>) |
| `CELTIUM_MODEL_MISSING` | [ModelGeometryCache.java:360](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelGeometryCache.java#L360>), [ModelReplay.java:172](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L172>) |
| `CELTIUM_MODEL_OFFTARGET` | [ModelReplay.java:109](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L109>) |
| `CELTIUM_MODEL_OFFTARGET_BATCHES` | [ModelReplay.java:116](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L116>) |
| `CELTIUM_MODEL_OFFTARGET_FLUSH` | [ModelReplay.java:539](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L539>) |
| `CELTIUM_MODEL_PHASE` | [PatchGroups.java:231](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchGroups.java#L231>), [ModelPhaseTrace.java:169](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L169>), [ModelPhaseTrace.java:171](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L171>), [ModelPhaseTrace.java:173](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L173>), [ModelPhaseTrace.java:175](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L175>), [ModelPhaseTrace.java:177](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L177>), [ModelPhaseTrace.java:179](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L179>), [ModelPhaseTrace.java:181](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L181>), [ModelPhaseTrace.java:183](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L183>), [ModelPhaseTrace.java:185](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L185>), [ModelPhaseTrace.java:187](<../forge122/src/main/java/org/soutalab/celtium/impl/model/ModelPhaseTrace.java#L187>) |
| `CELTIUM_MODEL_QUAD` | [VulkanModelQuadCapture.java:303](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelQuadCapture.java#L303>) |
| `CELTIUM_MODEL_QUAD_REFUSALS` | [VulkanModelQuadCapture.java:485](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelQuadCapture.java#L485>) |
| `CELTIUM_MODEL_QUAD_REFUSED` | [VulkanModelQuadCapture.java:478](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelQuadCapture.java#L478>) |
| `CELTIUM_MODEL_QUAD_SOURCE` | [VulkanModelQuadCapture.java:498](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelQuadCapture.java#L498>) |
| `CELTIUM_MODEL_RECORDED_REPLAY` | [ModelReplay.java:160](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L160>) |
| `CELTIUM_MODEL_RECORDS` | [VulkanModelInstances.java:394](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelInstances.java#L394>) |
| `CELTIUM_MODEL_RECORDS_GROW` | [VulkanModelInstances.java:354](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelInstances.java#L354>) |
| `CELTIUM_MODEL_RECORDS_GROW_FAILED` | [VulkanModelInstances.java:366](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanModelInstances.java#L366>) |
| `CELTIUM_MODEL_STATE` | [ModelReplay.java:295](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ModelReplay.java#L295>) |
| `CELTIUM_MOD_SHADERC_TIMEOUT` | [ModShaderCompiler.java:152](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/ModShaderCompiler.java#L152>) |
| `CELTIUM_MOUSEOVER` | [ValidationClient.java:15113](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L15113>) |
| `CELTIUM_MULT_MATRIX` | [DirectGlCaptureEntry.java:2264](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L2264>) |
| `CELTIUM_NATIVE_DEVICE` | [VulkanContext.java:4100](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L4100>) |
| `CELTIUM_NATIVE_DRAW_REFUSED` | [CeltiumNativeDraw.java:102](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumNativeDraw.java#L102>) |
| `CELTIUM_NATIVE_PASS` | [NativePassRegistry.java:302](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/NativePassRegistry.java#L302>) |
| `CELTIUM_NULLFORMAT` | [WorldVertexBufferUploaderMixin.java:368](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L368>), [WorldVertexBufferUploaderMixin.java:381](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L381>) |
| `CELTIUM_NULL_RENDERER` | [NullRenderer.java:65](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/NullRenderer.java#L65>), [NullRenderer.java:74](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/NullRenderer.java#L74>) |
| `CELTIUM_OCCLUDES_CENSUS` | [ForgeBlockFaceData.java:276](<../forge122/src/main/java/org/soutalab/celtium/forge/terrain/ForgeBlockFaceData.java#L276>) |
| `CELTIUM_OOD` | [Lane2ImmediateRecorder.java:8656](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8656>) |
| `CELTIUM_OPAQUE_COPY_PROBE` | [RawFboIdentityProbe.java:347](<../validation/client/src/main/java/org/soutalab/celtium/validation/RawFboIdentityProbe.java#L347>) |
| `CELTIUM_OPENGLYPH` | [CeltiumFontGlyphCapture.java:443](<../forge122/src/main/java/org/soutalab/celtium/impl/font/CeltiumFontGlyphCapture.java#L443>) |
| `CELTIUM_ORTHO` | [Lane2ImmediateRecorder.java:5986](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5986>) |
| `CELTIUM_OTHER_SPLIT` | [FrameBudgetTimings.java:634](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameBudgetTimings.java#L634>), [FrameBudgetTimings.java:649](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameBudgetTimings.java#L649>) |
| `CELTIUM_OWNED_BUFFER` | [ClientArrayBufferOwnershipMixin.java:68](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ClientArrayBufferOwnershipMixin.java#L68>), [ClientArrayBufferOwnershipMixin.java:80](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ClientArrayBufferOwnershipMixin.java#L80>), [ClientArrayBufferOwnershipMixin.java:89](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/ClientArrayBufferOwnershipMixin.java#L89>) |
| `CELTIUM_PACK_FRAME` | [PackFrameCorrespondence.java:104](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/PackFrameCorrespondence.java#L104>) |
| `CELTIUM_PACK_PIPELINE_ENTRY` | [PackPipelineFactory.java:508](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/PackPipelineFactory.java#L508>), [PackPipelineFactory.java:553](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/PackPipelineFactory.java#L553>) |
| `CELTIUM_PACK_PIPELINE_RETURN` | [PackPipelineFactory.java:484](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/PackPipelineFactory.java#L484>), [PackPipelineFactory.java:563](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/PackPipelineFactory.java#L563>) |
| `CELTIUM_PACK_STATE` | [ShaderPackRuntime.java:87](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/pack/ShaderPackRuntime.java#L87>) |
| `CELTIUM_PAIR_CLEAR_REFUSED` | [Lane2ImmediateRecorder.java:18471](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L18471>) |
| `CELTIUM_PAIR_PROBE_CLEAR` | [Lane2ImmediateRecorder.java:16295](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16295>) |
| `CELTIUM_PAIR_SKIP` | [PresentSwapchain.java:1600](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PresentSwapchain.java#L1600>) |
| `CELTIUM_PAIR_WINDOW_PRESERVE_DEPTH` | [Lane2ImmediateRecorder.java:16041](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16041>) |
| `CELTIUM_PASS_GPU` | [GpuPassTimingReport.java:84](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/GpuPassTimingReport.java#L84>) |
| `CELTIUM_PASS_GPU_MARKS` | [GpuPassTimingReport.java:87](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/GpuPassTimingReport.java#L87>) |
| `CELTIUM_PATCH_ESSENTIAL` | [PatchErrorRecorder.java:98](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchErrorRecorder.java#L98>) |
| `CELTIUM_PATCH_IGNORED` | [PatchLedger.java:178](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L178>), [PatchLedger.java:182](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L182>), [PatchLedger.java:185](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L185>), [PatchLedger.java:202](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L202>), [PatchLedger.java:208](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L208>) |
| `CELTIUM_PATCH_QUARANTINED` | [PatchErrorRecorder.java:110](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchErrorRecorder.java#L110>) |
| `CELTIUM_PATCH_RECORD_FAILED` | [PatchErrorRecorder.java:114](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchErrorRecorder.java#L114>) |
| `CELTIUM_PATCH_REGISTERED` | [CeltiumMixinPlugin.java:211](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/CeltiumMixinPlugin.java#L211>) |
| `CELTIUM_PATCH_REJECTED` | [VulkanTextureRegistry.java:2056](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L2056>) |
| `CELTIUM_PATCH_SKIPPED` | [PatchLedger.java:270](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L270>), [PatchLedger.java:273](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L273>), [PatchLedger.java:276](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L276>) |
| `CELTIUM_PATCH_TABLE` | [PatchLedger.java:306](<../celtium-vulkan/src/main/java/org/soutalab/celtium/patch/PatchLedger.java#L306>), [CeltiumMixinPlugin.java:166](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/CeltiumMixinPlugin.java#L166>), [CeltiumMixinPlugin.java:173](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/CeltiumMixinPlugin.java#L173>), [CeltiumMixinPlugin.java:219](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/CeltiumMixinPlugin.java#L219>) |
| `CELTIUM_PBO_REFUSED` | [DirectGlCaptureEntry.java:1445](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L1445>), [TextureCaptureStore.java:920](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCaptureStore.java#L920>) |
| `CELTIUM_PBO_UPLOAD` | [TextureCaptureStore.java:718](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCaptureStore.java#L718>) |
| `CELTIUM_PICTURE_IDENTITY` | [ValidationClient.java:9721](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9721>), [ValidationClient.java:9865](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9865>) |
| `CELTIUM_PIPELINE_CACHE` | [VulkanContext.java:3731](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3731>), [VulkanContext.java:3750](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3750>), [VulkanContext.java:3786](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3786>) |
| `CELTIUM_PIPELINE_CREATE` | [CeltiumLogLimiter.java:76](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumLogLimiter.java#L76>), [VulkanContext.java:3476](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3476>) |
| `CELTIUM_PIPELINE_CREATE_CENSUS` | [PipelineCreateCensus.java:176](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PipelineCreateCensus.java#L176>) |
| `CELTIUM_PIPELINE_DESTROYED_WHILE_RECORDING` | [VulkanContext.java:5702](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L5702>) |
| `CELTIUM_PIPELINE_SLOW` | [VulkanContext.java:3486](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3486>) |
| `CELTIUM_PORTAL_RING` | [PortalRingTrace.java:158](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PortalRingTrace.java#L158>), [PortalRingTrace.java:192](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PortalRingTrace.java#L192>), [PortalRingTrace.java:219](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PortalRingTrace.java#L219>), [PortalRingTrace.java:252](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PortalRingTrace.java#L252>), [PortalRingTrace.java:256](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PortalRingTrace.java#L256>) |
| `CELTIUM_POSITIONTEX_REFUSED` | [WorldVertexBufferUploaderMixin.java:567](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L567>) |
| `CELTIUM_POSITION_NORMAL_REFUSED` | [WorldVertexBufferUploaderMixin.java:548](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L548>) |
| `CELTIUM_POSITION_REFUSED` | [WorldVertexBufferUploaderMixin.java:538](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L538>) |
| `CELTIUM_POSTPROCESS` | [ValidationClient.java:6799](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L6799>) |
| `CELTIUM_POW_GUARD_CENSUS` | [ModGlslTranslator.java:2771](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/shader/ModGlslTranslator.java#L2771>) |
| `CELTIUM_PRESENT` | [CeltiumLogLimiter.java:76](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumLogLimiter.java#L76>), [PresentSwapchain.java:750](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PresentSwapchain.java#L750>) |
| `CELTIUM_PRESENTED_DUMP_HELD` | [PresentSwapchain.java:108](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PresentSwapchain.java#L108>) |
| `CELTIUM_PRESENTED_IMAGE` | [ValidationClient.java:12446](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L12446>) |
| `CELTIUM_PRESENT_COUNTER_RESTART` | [ValidationClient.java:5275](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L5275>) |
| `CELTIUM_PRESENT_DIAGNOSTICS_FAILED` | [VulkanSwapchain.java:2164](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L2164>) |
| `CELTIUM_PRESENT_INTERVAL` | [FrameBudgetTimings.java:408](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameBudgetTimings.java#L408>) |
| `CELTIUM_PRESENT_INTERVAL_SUMMARY` | [FrameBudgetTimings.java:718](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameBudgetTimings.java#L718>) |
| `CELTIUM_PRESENT_MODE` | [VulkanSwapchain.java:3287](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L3287>) |
| `CELTIUM_PRESENT_MODE_REQUEST` | [VulkanSwapchain.java:205](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L205>), [VulkanSwapchain.java:246](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L246>), [VulkanSwapchain.java:272](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L272>) |
| `CELTIUM_PRESENT_PATCH` | [PresentSwapchain.java:872](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PresentSwapchain.java#L872>) |
| `CELTIUM_PRESENT_SLOW` | [PresentSwapchain.java:719](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PresentSwapchain.java#L719>) |
| `CELTIUM_PRESENT_TIMING` | [VulkanSwapchain.java:1582](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L1582>) |
| `CELTIUM_PREWARM_TEARDOWN` | [VulkanContext.java:3844](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3844>) |
| `CELTIUM_PROBE_BORROW` | [HighlightProbe.java:166](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HighlightProbe.java#L166>) |
| `CELTIUM_PROBE_DRAW` | [HighlightProbe.java:128](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HighlightProbe.java#L128>) |
| `CELTIUM_PROBE_POISON` | [HighlightProbe.java:99](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/HighlightProbe.java#L99>) |
| `CELTIUM_PROJ_PROBE` | [Lane2ImmediateRecorder.java:16658](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16658>) |
| `CELTIUM_RAW_ATTACH` | [CeltiumGllessHint.java:2085](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L2085>) |
| `CELTIUM_RAW_BIND_GAME_FRAMEBUFFER` | [Lane2ImmediateRecorder.java:7117](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7117>) |
| `CELTIUM_RAW_BIND_REGISTER` | [Lane2ImmediateRecorder.java:7141](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7141>) |
| `CELTIUM_RAW_DEPTH_REGISTER` | [Lane2ImmediateRecorder.java:7208](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7208>) |
| `CELTIUM_RAW_FBO` | [DirectGlCaptureEntry.java:2360](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L2360>) |
| `CELTIUM_RAW_FBO_ADOPTED` | [Lane2ImmediateRecorder.java:7844](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7844>), [Lane2ImmediateRecorder.java:7871](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7871>) |
| `CELTIUM_RAW_FBO_DEPTH` | [DirectGlCaptureEntry.java:2327](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L2327>) |
| `CELTIUM_RAW_FBO_ID_PROBE` | [RawFboIdentityProbe.java:38](<../validation/client/src/main/java/org/soutalab/celtium/validation/RawFboIdentityProbe.java#L38>), [RawFboIdentityProbe.java:272](<../validation/client/src/main/java/org/soutalab/celtium/validation/RawFboIdentityProbe.java#L272>) |
| `CELTIUM_RAW_FBO_LEVEL` | [DirectGlCaptureEntry.java:2315](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L2315>) |
| `CELTIUM_READBACK_PHASES` | [VulkanSwapchain.java:895](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L895>) |
| `CELTIUM_READBACK_QUARANTINED` | [VulkanContext.java:298](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L298>) |
| `CELTIUM_READBACK_SUPPRESSED` | [VulkanGlTexture.java:1726](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L1726>) |
| `CELTIUM_READ_PIXELS` | [DirectGlCaptureEntry.java:1456](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L1456>), [DirectGlCaptureEntry.java:1465](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L1465>), [TextureCopyService.java:1223](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L1223>) |
| `CELTIUM_READ_PIXELS_ENTRY` | [DirectGlCaptureEntry.java:1437](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L1437>) |
| `CELTIUM_READ_PIXELS_WINDOW` | [TextureCopyService.java:1215](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L1215>) |
| `CELTIUM_READ_RESOLVE` | [TextureCopyService.java:1083](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L1083>) |
| `CELTIUM_READ_VIRGIN_PAIR` | [TextureCopyService.java:1070](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L1070>) |
| `CELTIUM_RECORD` | [BackendDiagnostics.java:43](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L43>) |
| `CELTIUM_REFUSALS_BY_FORMAT` | [WorldVertexBufferUploaderMixin.java:277](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L277>) |
| `CELTIUM_REGISTRY_TEXTURE` | [VulkanImmediateTextureRecordsPipeline.java:786](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateTextureRecordsPipeline.java#L786>) |
| `CELTIUM_RENDERENTITIES` | [RenderGlobalAnchorMixin.java:129](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/terrain/RenderGlobalAnchorMixin.java#L129>) |
| `CELTIUM_RENDERERLESS_ENTITY_SPAWNED` | [ValidationClient.java:4107](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4107>) |
| `CELTIUM_REPLACE_DROP` | [Lane2ImmediateRecorder.java:13748](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L13748>) |
| `CELTIUM_RESIDENT_ERROR` | [ValidationClient.java:13826](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L13826>), [ValidationClient.java:14198](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14198>), [ValidationClient.java:14214](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14214>), [ValidationClient.java:14423](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14423>), [ValidationClient.java:14455](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14455>), [ValidationClient.java:14468](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14468>) |
| `CELTIUM_RESIDENT_FAIL_IGNORED` | [ValidationClient.java:8422](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L8422>) |
| `CELTIUM_RESIDENT_JOB_DONE` | [ValidationClient.java:14420](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14420>), [ValidationClient.java:14935](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14935>) |
| `CELTIUM_RESIDENT_JOB_FAILED` | [ValidationClient.java:14977](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14977>) |
| `CELTIUM_RESIDENT_JOB_REFUSED` | [ValidationClient.java:14317](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14317>) |
| `CELTIUM_RESIDENT_JOB_START` | [ValidationClient.java:14608](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14608>) |
| `CELTIUM_RESIDENT_PACK` | [ValidationClient.java:14291](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14291>) |
| `CELTIUM_RESIDENT_PRISTINE` | [ValidationClient.java:14194](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14194>) |
| `CELTIUM_RESIDENT_PRISTINE_RESTORED` | [ValidationClient.java:14211](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14211>) |
| `CELTIUM_RESIDENT_SESSION` | [ValidationClient.java:13862](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L13862>) |
| `CELTIUM_RESIDENT_SHUTDOWN` | [ValidationClient.java:14543](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L14543>) |
| `CELTIUM_RESIZE` | [ValidationClient.java:9028](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9028>) |
| `CELTIUM_RESIZE_COMPOSITOR` | [ValidationClient.java:9175](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9175>), [ValidationClient.java:9176](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9176>) |
| `CELTIUM_RESIZE_FAILED` | [ValidationClient.java:9117](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9117>), [ValidationClient.java:9151](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9151>) |
| `CELTIUM_RESIZE_OBSERVED` | [ValidationClient.java:9278](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9278>) |
| `CELTIUM_RESIZE_REQUEST` | [ValidationClient.java:9178](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9178>), [ValidationClient.java:9180](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9180>) |
| `CELTIUM_RESOURCE_RELOAD` | [ValidationClient.java:5128](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L5128>) |
| `CELTIUM_RESOURCE_RELOAD_FAILED` | [ValidationClient.java:5133](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L5133>) |
| `CELTIUM_RETAINED_CENSUS` | [FrameStatsReport.java:199](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameStatsReport.java#L199>) |
| `CELTIUM_SAMPLED_TEXEL` | [SampledTexelCapture.java:195](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/SampledTexelCapture.java#L195>) |
| `CELTIUM_SAMPLED_TEXEL_AGG` | [SampledTexelCapture.java:204](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/SampledTexelCapture.java#L204>) |
| `CELTIUM_SAMPLED_TEXEL_PX` | [SampledTexelCapture.java:226](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/SampledTexelCapture.java#L226>) |
| `CELTIUM_SAMPLER` | [VulkanGlTexture.java:3318](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L3318>) |
| `CELTIUM_SAMPLER_FILTER` | [VulkanGlTexture.java:2905](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L2905>) |
| `CELTIUM_SAMPLER_REACH` | [VulkanGlTexture.java:2968](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L2968>) |
| `CELTIUM_SDL_EVENT` | [CeltiumSdlEventTrace.java:37](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumSdlEventTrace.java#L37>), [CeltiumSdlEventTrace.java:42](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumSdlEventTrace.java#L42>) |
| `CELTIUM_SDL_LOG` | [CeltiumSdlLogTransformer.java:70](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumSdlLogTransformer.java#L70>), [CeltiumSdlLogTransformer.java:75](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumSdlLogTransformer.java#L75>) |
| `CELTIUM_SELECTION_MATRIX` | [SelectionMatrixDump.java:118](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/SelectionMatrixDump.java#L118>) |
| `CELTIUM_SELECTION_MATRIX_MISSING` | [SelectionMatrixDump.java:106](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/SelectionMatrixDump.java#L106>) |
| `CELTIUM_SHADER_MODULE` | [SpirvShaders.java:231](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/SpirvShaders.java#L231>) |
| `CELTIUM_SHADER_PROGRAM_REFUSED` | [Lane2ImmediateRecorder.java:11184](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L11184>) |
| `CELTIUM_SHADER_PROGRAM_REFUSED_SITE` | [Lane2ImmediateRecorder.java:11193](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L11193>) |
| `CELTIUM_SHADOW_STAGE` | [ValidationClient.java:15159](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L15159>) |
| `CELTIUM_SHARED_DEPTH` | [Lane2ImmediateRecorder.java:15818](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L15818>) |
| `CELTIUM_SHARED_DEPTH_CLEAR_REFUSED` | [Lane2ImmediateRecorder.java:17522](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17522>) |
| `CELTIUM_SHARED_LAYOUT` | [VulkanGlTexture.java:1463](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L1463>), [VulkanGlTexture.java:1503](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L1503>) |
| `CELTIUM_SHARED_LAYOUT_ABANDON` | [VulkanGlTexture.java:680](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L680>), [VulkanGlTexture.java:772](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L772>) |
| `CELTIUM_SHARED_LAYOUT_COMMIT` | [VulkanGlTexture.java:732](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L732>) |
| `CELTIUM_SHARED_LAYOUT_DECLARED` | [VulkanGlTexture.java:805](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L805>) |
| `CELTIUM_SHARED_LAYOUT_UNBOUND` | [VulkanGlTexture.java:948](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L948>) |
| `CELTIUM_SIGN_TEXT_CACHE` | [SignTextCache.java:57](<../forge122/src/main/java/org/soutalab/celtium/impl/render/producer/SignTextCache.java#L57>) |
| `CELTIUM_SKIP_DECISION` | [VulkanTextureRegistry.java:1243](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L1243>) |
| `CELTIUM_SKY_DRAW` | [Lane2ImmediateRecorder.java:21877](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L21877>) |
| `CELTIUM_SKY_FAN` | [Lane2ImmediateRecorder.java:8784](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8784>) |
| `CELTIUM_SKY_FRAME` | [Lane2ImmediateRecorder.java:8771](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8771>) |
| `CELTIUM_SKY_FRAME_PROBE` | [Lane2ImmediateRecorder.java:8723](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8723>) |
| `CELTIUM_SKY_GROUP` | [Lane2ImmediateRecorder.java:8795](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L8795>) |
| `CELTIUM_SKY_PRESENT_PROBE` | [PresentSwapchain.java:922](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PresentSwapchain.java#L922>) |
| `CELTIUM_SLOTDUMP` | [VulkanTextureRegistry.java:447](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L447>), [VulkanTextureRegistry.java:454](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L454>), [VulkanTextureRegistry.java:547](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java#L547>) |
| `CELTIUM_SLOT_WAIT` | [FrameCoordinator.java:723](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L723>) |
| `CELTIUM_SPLASH_FLIP` | [Lane2ImmediateRecorder.java:14029](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14029>) |
| `CELTIUM_SPLASH_HANDLES` | [Lane2ImmediateRecorder.java:14142](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14142>), [Lane2ImmediateRecorder.java:14147](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14147>) |
| `CELTIUM_SPLASH_HOOK` | [MinecraftMixin.java:328](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L328>), [MinecraftMixin.java:346](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L346>), [MinecraftMixin.java:362](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L362>), [MinecraftMixin.java:366](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L366>), [ValidationClient.java:9510](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9510>) |
| `CELTIUM_SPLASH_PAIRPOST` | [Lane2ImmediateRecorder.java:14055](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14055>) |
| `CELTIUM_SPLASH_PROBE` | [Lane2ImmediateRecorder.java:14209](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L14209>) |
| `CELTIUM_SRC` | [VulkanGlTexture.java:3606](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L3606>), [VulkanGlTexture.java:3723](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L3723>) |
| `CELTIUM_STAGE_DUMP` | [TextureCopyService.java:884](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L884>) |
| `CELTIUM_STAGE_QUARANTINED` | [StageGate.java:195](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/StageGate.java#L195>) |
| `CELTIUM_STAGING_RELEASED` | [VulkanGlTexture.java:4652](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L4652>) |
| `CELTIUM_STALE_COLOR_TEXTURE` | [Lane2ImmediateRecorder.java:7920](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7920>) |
| `CELTIUM_STALL` | [FrameCoordinator.java:1611](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java#L1611>) |
| `CELTIUM_SUBMIT_FAULT` | [VulkanSubmitFault.java:41](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSubmitFault.java#L41>) |
| `CELTIUM_SURFACE_WAYLAND` | [VulkanSwapchain.java:1123](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L1123>) |
| `CELTIUM_SURFACE_WIN32` | [VulkanSwapchain.java:1063](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L1063>) |
| `CELTIUM_SWAPCHAIN` | [VulkanSwapchain.java:3396](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L3396>) |
| `CELTIUM_SWAPCHAIN_ACQUIRE_ABANDONED` | [VulkanSwapchain.java:2899](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L2899>) |
| `CELTIUM_SWAPCHAIN_DRAIN_UNCONFIRMED` | [VulkanSwapchain.java:2928](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L2928>) |
| `CELTIUM_SWAPCHAIN_FAILED` | [PresentSwapchain.java:318](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/PresentSwapchain.java#L318>) |
| `CELTIUM_SWAPCHAIN_IMAGE_INIT` | [VulkanSwapchain.java:3557](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L3557>), [VulkanSwapchain.java:3569](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L3569>), [VulkanSwapchain.java:3581](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L3581>) |
| `CELTIUM_SWAPCHAIN_INIT` | [VulkanSwapchain.java:3452](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanSwapchain.java#L3452>) |
| `CELTIUM_SWAPPOINT` | [MinecraftMixin.java:644](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L644>) |
| `CELTIUM_SWAPPOINT_EXCEPTION` | [VulkanBackendAdapter.java:832](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanBackendAdapter.java#L832>) |
| `CELTIUM_TARGET_FORMAT` | [TargetFormatCensus.java:270](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TargetFormatCensus.java#L270>) |
| `CELTIUM_TARGET_IMAGE` | [Lane2ImmediateRecorder.java:7685](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L7685>) |
| `CELTIUM_TEARDOWN` | [VulkanBackendAdapter.java:1362](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanBackendAdapter.java#L1362>), [VulkanContext.java:3212](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3212>), [VulkanContext.java:3296](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3296>) |
| `CELTIUM_TERRAIN_DEPTH_TARGET` | [Lane2ImmediateRecorder.java:17461](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17461>) |
| `CELTIUM_TERRAIN_DEPTH_TARGET_DRAW` | [Lane2ImmediateRecorder.java:17762](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17762>) |
| `CELTIUM_TERRAIN_DEPTH_TARGET_REFUSED` | [Lane2ImmediateRecorder.java:17429](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17429>), [Lane2ImmediateRecorder.java:17446](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17446>), [Lane2ImmediateRecorder.java:17454](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L17454>) |
| `CELTIUM_TERRAIN_LAYOUT` | [VulkanTerrainPipeline.java:1776](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTerrainPipeline.java#L1776>) |
| `CELTIUM_TERRAIN_STATS` | [TerrainStatisticsReport.java:170](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TerrainStatisticsReport.java#L170>) |
| `CELTIUM_TEXTURE_DELETED` | [CaptureUploadContext.java:224](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CaptureUploadContext.java#L224>) |
| `CELTIUM_TEXTURE_DIAG` | [CopyReadSide.java:1295](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java#L1295>) |
| `CELTIUM_TEXTURE_FAULT` | [VulkanTextureFault.java:98](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureFault.java#L98>) |
| `CELTIUM_TEXTURE_IMAGE` | [BackendDiagnostics.java:1162](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1162>) |
| `CELTIUM_TEXTURE_RESPECIFIED` | [CaptureUploadContext.java:116](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CaptureUploadContext.java#L116>) |
| `CELTIUM_TEXTURE_SITE` | [WorldVertexBufferUploaderMixin.java:944](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L944>) |
| `CELTIUM_TEXUNIT_ANSWER` | [DirectGlCaptureEntry.java:1341](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L1341>) |
| `CELTIUM_TEX_COPY` | [CaptureUploadContext.java:295](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CaptureUploadContext.java#L295>) |
| `CELTIUM_TEX_COPY_SERVED` | [TextureCopyService.java:816](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureCopyService.java#L816>) |
| `CELTIUM_TEX_PARAM` | [TextureParameterRecord.java:156](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureParameterRecord.java#L156>) |
| `CELTIUM_TEX_PARAM_QUERY` | [TextureParameterRecord.java:287](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TextureParameterRecord.java#L287>) |
| `CELTIUM_TEX_VERTICES` | [BackendDiagnostics.java:1196](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1196>) |
| `CELTIUM_TICK_SPLIT` | [TickTimings.java:361](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TickTimings.java#L361>), [TickTimings.java:376](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TickTimings.java#L376>) |
| `CELTIUM_TICK_SPLIT2` | [TickTimings.java:365](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TickTimings.java#L365>), [TickTimings.java:419](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/TickTimings.java#L419>) |
| `CELTIUM_TRANSFORM_CENSUS` | [CeltiumGllessHint.java:1610](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1610>) |
| `CELTIUM_UNIT_BIND` | [Lane2ImmediateState.java:1011](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/lane2/Lane2ImmediateState.java#L1011>) |
| `CELTIUM_UNIT_SWITCH` | [Lane2ImmediateState.java:1153](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/lane2/Lane2ImmediateState.java#L1153>) |
| `CELTIUM_UNKNOWN_SYMBOLS` | [DirectGlCaptureEntry.java:280](<../celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/capture/DirectGlCaptureEntry.java#L280>) |
| `CELTIUM_UNMAPPED` | [Lane2ImmediateRecorder.java:10044](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L10044>), [WorldVertexBufferUploaderMixin.java:354](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L354>) |
| `CELTIUM_UNMAPPED_LAYOUT` | [Lane2ImmediateRecorder.java:10045](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L10045>), [WorldVertexBufferUploaderMixin.java:798](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L798>) |
| `CELTIUM_UNMAPPED_REFUSED` | [WorldVertexBufferUploaderMixin.java:558](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java#L558>) |
| `CELTIUM_UNSUPPORTED_INSTANCED` | [CeltiumGllessHint.java:1739](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1739>), [CeltiumGllessNativeTransformer.java:922](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessNativeTransformer.java#L922>) |
| `CELTIUM_UPLOAD_CALLER` | [TextureUtilMixin.java:181](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/TextureUtilMixin.java#L181>) |
| `CELTIUM_UPLOAD_EXTENT` | [VulkanGlTexture.java:4466](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L4466>) |
| `CELTIUM_UPLOAD_FLUSH` | [VulkanContext.java:5633](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L5633>) |
| `CELTIUM_UPSTREAM` | [UpstreamArrivalCensus.java:144](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/UpstreamArrivalCensus.java#L144>) |
| `CELTIUM_VALIDATION` | [ValidationSupport.java:97](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/ValidationSupport.java#L97>) |
| `CELTIUM_VALIDATION_UNAVAILABLE` | [VulkanContext.java:3945](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3945>), [VulkanContext.java:3954](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3954>) |
| `CELTIUM_VERIFY` | [BackendReport.java:35](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendReport.java#L35>), [CeltiumF3Overlay.java:100](<../forge122/src/main/java/org/soutalab/celtium/forge/ui/CeltiumF3Overlay.java#L100>) |
| `CELTIUM_VULKAN` | [CeltiumPackCompiler.java:378](<../celtium-vulkan/src/main/java/org/soutalab/celtium/shader/compiler/CeltiumPackCompiler.java#L378>) |
| `CELTIUM_VULKAN_DEVICE_LOST` | [VulkanContext.java:2535](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L2535>), [VulkanContext.java:2695](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L2695>), [VulkanContext.java:3121](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3121>), [VulkanContext.java:3133](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3133>), [VulkanContext.java:3180](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3180>), [VulkanContext.java:3188](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3188>), [VulkanContext.java:3236](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3236>), [VulkanContext.java:3241](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3241>), [VulkanContext.java:3257](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3257>), [VulkanContext.java:3265](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3265>) |
| `CELTIUM_WAIT_CENSUS` | [VulkanContext.java:3146](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3146>), [VulkanContext.java:3169](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3169>), [VulkanContext.java:3273](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java#L3273>) |
| `CELTIUM_WARM_WINDOW` | [ValidationClient.java:4580](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4580>), [ValidationClient.java:4584](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L4584>) |
| `CELTIUM_WINDOW` | [CeltiumWindow.java:69](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumWindow.java#L69>), [CeltiumWindow.java:118](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumWindow.java#L118>), [CeltiumWindow.java:125](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CeltiumWindow.java#L125>) |
| `CELTIUM_WINDOW_CENSUS` | [BackendDiagnostics.java:1231](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1231>) |
| `CELTIUM_WINDOW_DESCRIPTORS` | [BackendDiagnostics.java:1470](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1470>) |
| `CELTIUM_WINDOW_DRAW` | [BackendDiagnostics.java:1244](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1244>), [Lane2ImmediateRecorder.java:16255](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L16255>) |
| `CELTIUM_WINDOW_GL` | [CeltiumGllessHint.java:1518](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1518>), [CeltiumGllessHint.java:1616](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java#L1616>) |
| `CELTIUM_WINDOW_IMAGES` | [BackendDiagnostics.java:1468](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1468>) |
| `CELTIUM_WINDOW_IMAGE_MEANS` | [BackendDiagnostics.java:1466](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1466>) |
| `CELTIUM_WINDOW_ORDER` | [Lane2ImmediateRecorder.java:13939](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L13939>) |
| `CELTIUM_WINDOW_PIPELINES` | [BackendDiagnostics.java:1506](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1506>) |
| `CELTIUM_WINDOW_RENDERER` | [MinecraftMixin.java:567](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L567>), [MinecraftMixin.java:573](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L573>), [MinecraftMixin.java:593](<../forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftMixin.java#L593>) |
| `CELTIUM_WINDOW_SITE` | [Lane2ImmediateRecorder.java:19775](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L19775>) |
| `CELTIUM_WINDOW_SIZE_CHANGED` | [ValidationClient.java:9241](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9241>) |
| `CELTIUM_WINDOW_SPLIT` | [Lane2ImmediateRecorder.java:9332](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L9332>) |
| `CELTIUM_WINDOW_STATE` | [BackendDiagnostics.java:1538](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1538>) |
| `CELTIUM_WINDOW_TEXMATRIX` | [BackendDiagnostics.java:1448](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1448>) |
| `CELTIUM_WINDOW_TILE_OFFSETS` | [BackendDiagnostics.java:1428](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1428>) |
| `CELTIUM_WINDOW_VERTEX_ALPHA` | [BackendDiagnostics.java:1433](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1433>) |
| `CELTIUM_WINDOW_VERTICES` | [BackendDiagnostics.java:1429](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java#L1429>) |
| `CELTIUM_WORLD_ENTRY` | [CeltiumWorldEntryWatch.java:34](<../forge122/src/main/java/org/soutalab/celtium/core/CeltiumWorldEntryWatch.java#L34>) |
| `CELTIUM_WORLD_MATRIX` | [Lane2ImmediateRecorder.java:5089](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java#L5089>) |
| `CELTIUM_WORLD_START` | [ValidationClient.java:9002](<../validation/client/src/main/java/org/soutalab/celtium/validation/ValidationClient.java#L9002>) |
| `CELTIUM_ZERO_HANDLE` | [VulkanGlTexture.java:2711](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java#L2711>) |
| `CELTIUM_ZERO_VIEW_REFUSAL` | [VulkanImmediateItemRecordsPipeline.java:432](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateItemRecordsPipeline.java#L432>), [VulkanImmediateTextureRecordsPipeline.java:835](<../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanImmediateTextureRecordsPipeline.java#L835>) |
