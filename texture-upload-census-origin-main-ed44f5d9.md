| Scope | Detail |
|---|---|
| Repo / ref | `~/workspace/facet`, `origin/main` @ `ed44f5d9055802172559ac71e8b17acada876c27` (2026-12-14 17:13:15 +0900, merge PR #1718), via `git show` / `git grep origin/main` |
| Primary file | `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java` (8966 lines on origin/main) |

| Method | Direct caller(s) in repo | Indirect call chain | Other callers |
|---|---|---|---|
| `facet$recordTextureUploadWhole` (def. `VulkanContext.java:1073`, `private`) | `facet$recordTextureUpload:1055` — only when `request.generateMips` | `facet$submitTextureBatch:970` → `facet$recordTextureUpload`; `facet$recordTextureBatchIntoFrame:1022` → `facet$recordTextureUpload`; `facet$submitTextureBatch` registered as batch submitter at `:1273`, `:1278`, `:1301` | None in production code repo-wide (git grep on origin/main). Test code references the name only as a string delimiter (`TransferPreludeOrderingTest.java:173`, `:219`), never as an invocation |
| `facet$recordTextureUploadLevel` (def. `VulkanContext.java:1168`, `private`) | `facet$recordTextureUpload:1057` — else branch (`!request.generateMips`) | Same chain as above | None in production code repo-wide (git grep on origin/main) |
| `facet$recordTextureUpload` (def. `VulkanContext.java:1048`, `private`) — the sole direct caller of both | — | `facet$submitTextureBatch:970` (standalone one-shot buffer); `facet$recordTextureBatchIntoFrame:1022` (frame-riding, via `facet$submitTextureBatch:964`) | Pushes one `MemoryStack.stackPush()` per upload at `:1053`, dispatches at `:1055`/`:1057`, pops on try-with-resources exit |

| Method | Allocation site (`VulkanContext.java`) | Expression | Count per invocation | Count per mip level / condition | Notes |
|---|---|---|---|---|---|
| `facet$recordTextureUploadWhole` | `:1079-1080` | `VkImageMemoryBarrier.calloc(1, stack)` (`barrier`) | 1 | Per call (not per level); subresource range spans all `levels` | Same buffer mutated and re-recorded as tail barrier at `:1153-1161` — no second allocation |
| `facet$recordTextureUploadWhole` | `:1093` | `VkBufferImageCopy.calloc(1, stack)` (`copy`) | 1 | Per call; level-0 copy only | — |
| `facet$recordTextureUploadWhole` | `:1108-1109` | `VkImageMemoryBarrier.calloc(1, stack)` (`toSource`) | 1 if `levels > 1`, else 0 | Once per call, inside loop only when `level == 1` | Transitions level 0 DST→SRC |
| `facet$recordTextureUploadWhole` | `:1123` | `VkImageBlit.calloc(1, stack)` (`blit`) | `max(0, levels - 1)` | **1 per generated mip level** (loop `level = 1..levels-1` at `:1104`) | — |
| `facet$recordTextureUploadWhole` | `:1134-1135` | `VkImageMemoryBarrier.calloc(1, stack)` (`toSrc`) | `max(0, levels - 1)` | **1 per generated mip level** | Transitions each generated level DST→SRC |
| `facet$recordTextureUploadWhole` | — total | — | `levels == 1` → **2**; `levels >= 2` → **2·levels + 1** (e.g. 8 levels → 17) | Per generated level beyond 0: +1 blit, +1 barrier; +1 one-off `toSource` barrier | 5 distinct `calloc` sites; **zero `stack.malloc*` in the method** |
| `facet$recordTextureUploadLevel` | `:1172-1173` | `VkImageMemoryBarrier.calloc(1, stack)` (`barrier`) | 1 | Per call; single level only (`region.mipLevel`, layerCount from region) | Same buffer mutated and re-recorded as exit barrier at `:1198-1205` — no second allocation |
| `facet$recordTextureUploadLevel` | `:1188` | `VkBufferImageCopy.calloc(1, stack)` (`copy`) | 1 | Per call; single level only | — |
| `facet$recordTextureUploadLevel` | — total | — | **2 per invocation**, independent of mip index/total levels | — | 2 distinct `calloc` sites; **zero `stack.malloc*` in the method** |
| Both methods | caller `:1053` | `MemoryStack.stackPush()` in `facet$recordTextureUpload` | 1 stack frame per upload (shared by whichever method runs) | Popped per upload, so stack growth does not accumulate across a batch (per comment `:1041-1047`) | All allocations above are `calloc(1, stack)` on this frame |

| Item | Location (origin/main) | Value / finding |
|---|---|---|
| LWJGL version property | `gradle.properties:26` | `facet_mod_lwjgl_version=3.4.3` ("the LWJGL that Cleanroom 0.7 ships") |
| LWJGL version fallback | `facet-vulkan/build.gradle:46` | `providers.gradleProperty('facet_mod_lwjgl_version').getOrElse('3.4.3')` |
| LWJGL BOM / vulkan binding | `facet-vulkan/build.gradle:86-89`, `:142-152` | `org.lwjgl:lwjgl-bom:$lwjglVersion`; compileOnly `lwjgl`, `lwjgl-opengl`, `lwjgl-vulkan` (never bundled) |
| `VkImageMemoryBarrier.SIZEOF` referenced in repo | git grep over all of origin/main (`*.java` and all files) | **0 references** — constant never used anywhere in the repo |
| `VkBufferImageCopy.SIZEOF` referenced in repo | git grep over all of origin/main | **0 references** |
| `VkImageBlit.SIZEOF` referenced in repo | git grep over all of origin/main | **0 references** |
| Only `SIZEOF` uses in repo (for contrast) | `Lane1TerrainFrontend.java:210`, `FrameTargetPoolSeparationTest.java:67`, `TerrainCullStageContractTest.java:81` | `VkDrawIndexedIndirectCommand.SIZEOF`, `VkMemoryType.SIZEOF` — none of the three target structs |

| Batch-limit question | Location | Finding |
|---|---|---|
| Explicit per-batch request-count limit (`MAX_BATCH`, drain size, …) in `TextureUploadService` | `TextureUploadService.java:475-538` (`flush`) | **None.** No count cap constant or check exists; the inner loop (`:489-499`) adds FIFO requests until the gate refuses or `pool.allocate` fails |
| Staging-pool bound (hard, byte-based) | `TextureUploadService.java:493-496`; pool capacity `VulkanContext.java:825`, `:868` | Batch formation breaks at first request whose slice does not fit reusable pool space (`allocate < 0`). Pool = `TEXTURE_STAGING_CAPACITY_BYTES = 128L << 20` (128 MiB), alignment 16 (`new TextureUploadService(..., 16L)`). Single requests > capacity refused at enqueue (`TextureUploadService.java:330-339`) |
| Per-frame-window byte budget (gated flush, the production frame path) | `UploadBudgetLedger.java:29` (integrated), `:31` (discrete); gate `VulkanContext.java:909-925` (`facet$textureUploadMayIssue`), consulted at `TextureUploadService.java:490` | DEFERRABLE request refused (batch ends, FIFO preserved) when it would take the window over budget: **4 MiB/frame integrated GPU, 16 MiB/frame discrete/other**, unless the 16 MiB deferred cap (`UploadBudgetLedger.java:33`) forces issue anyway |
| Urgency mix today | `TextureUploadService.java:36-38` | Every production enqueue is `DEFERRABLE`; `IMMEDIATE` (gate-bypassing) is implemented but has no caller yet — so the budget gate bounds typical frame batches |
| Ungated drain bound | `VulkanContext.java:1292-1301` (`facet$drainTextureUploads`, gate = null) | No budget bound; bounded only by reusable staging-pool space (≤128 MiB) per flush round, repeating after awaiting in-flight stamps |
| **Typical frame batch upload count** | Derived from the above | **No fixed number exists in code.** It is the count of queued DEFERRABLE requests (FIFO) whose cumulative `byteCount` fits within (a) the remaining per-frame budget window — 16 MiB discrete / 4 MiB integrated — and (b) currently reusable staging-pool space; the batch ends at the first refusal/non-fit. Absolute ceiling per flush round is byte-based: cumulative bytes ≤ reusable pool (≤128 MiB), count unbounded for tiny uploads |
