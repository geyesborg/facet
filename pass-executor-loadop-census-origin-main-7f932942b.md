# PassExecutor native-pass load-op census (#1822 seat) — origin/main 7f932942b

Note: local checkout HEAD is `010e6501a`, stale vs fetched `origin/main` = `7f932942b`. All citations below are from `origin/main`.

## 1) Defect on main

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PassExecutor.java:203-206`

```java
var attachment = attachments.get(0).sType$Default().imageView(output.view()).imageLayout(attachmentLayout)
        .loadOp(shouldClear ? VK_ATTACHMENT_LOAD_OP_CLEAR
                : (output.depth() ? VK_ATTACHMENT_LOAD_OP_LOAD : VK_ATTACHMENT_LOAD_OP_DONT_CARE))
        .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
```

On any non-clearing colour output, loadOp is unconditionally `VK_ATTACHMENT_LOAD_OP_DONT_CARE`; the pass's
`PassState.colorBlend()` is ignored when choosing the load op. Depth already gets `LOAD`.

Clearing is decided at `PassExecutor.java:156` via `shouldClearOutput` (`:260-274`):
`CLEAR_EACH_FRAME -> true`, `CLEAR_ON_CREATE -> false after the first recorded clear`, `DONT_CARE -> false`.
So a blending pass or partial-write-mask pass hits `DONT_CARE` on every non-clearing frame (e.g. from the
second frame of a `CLEAR_ON_CREATE` colour target, or any `DONT_CARE` target).

## 2) VulkanColorBlendState fields

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanColorBlendState.java`

- `public static int allChannels()` (`:40-43`) — returns R|G|B|A `VK_COLOR_COMPONENT_*` bits.
- `public boolean blend()` (`:86-88`) — returns private `blend` field (`:45`).
- `public boolean facet$blends()` (`:48-50`) — alias for the same `blend` field.
- `public int writeMask()` (`:114-116`) — returns private `writeMask` field (`:57`).
- Other accessors: `srcColor()`, `dstColor()`, `srcAlpha()`, `dstAlpha()`, `colorOp()`, `alphaOp()`
  (`:90-112`); factories `of(...)` (`:76-79`) and `legacy()` (`:82-84`).
- `LEGACY` shape (`:32-37`): `blend=true`, `SRC_ALPHA/ONE_MINUS_SRC_ALPHA` RGB,
  `ONE/ONE_MINUS_SRC_ALPHA` alpha, `ADD/ADD`, `allChannels()`.

Pipeline consumes it in `FullscreenPassPipeline.java:109-112`:
`blendEnable(blendState.blend()).colorWriteMask(blendState.writeMask())` plus factors/ops.
`PassExecutor.ensurePipeline` supplies it at `PassExecutor.java:279-284`
(`state.colorBlend() == null ? legacy() : state.colorBlend()`).

## 3) Existing helper/test for load-op choice

On `origin/main`: **none for PassExecutor**. There is no load-op decision helper and no test asserting
`PassExecutor`'s attachment loadOp. Existing PassExecutor tests:
- `facet-vulkan/src/test/java/org/soutalab/facet/vulkan/PassExecutorFailureCleanupTest.java` — failure
  cleanup / dry-run only, no loadOp assertion.
- `facet-vulkan/src/test/java/org/soutalab/facet/vulkan/NativePassRegistryTest.java` — registration and
  dry-run; uses `alphaBlendFullscreen()` at `:142`, no loadOp assertion.
- `NamedTargetClearedWiringTest.java`, `NamedTargetLayoutWiringTest.java` — source-wiring checks only.
- `VulkanColorBlendStateTest.java` — equality/hash only.

Pack-path load-op tests exist but are for `PackFrameExecutor`, not `PassExecutor`, e.g.
`facet-vulkan/src/test/java/org/soutalab/facet/vulkan/pack/PackRenderGraphOptimizationTest.java`,
`PackExecPerfContractTest.java`, `UhdResidualPerfContractTest.java`, `ShadowOpaqueOptContractTest.java`.

Not merged into main: branch `origin/fix/1822-native-pass-loadop` has:
- `1abee8864` — adds `static int attachmentLoadOp(boolean shouldClear, boolean depth,
  VulkanColorBlendState blend)` to `PassExecutor`, returning `LOAD` when non-clearing and
  `depth || blend.blend() || blend.writeMask() != VulkanColorBlendState.allChannels()`, else `DONT_CARE`.
- `59b07d006` — adds `PassExecutorAttachmentLoadOpTest.java` (91 lines) covering clear/non-clear,
  depth, blending/opaque, partial/full mask, and both built-in `PassState` factories.

## 4) Callers / pass states / target policies affected

- **Execution entry points:** `PassExecutor.executeStage` (`PassExecutor.java:61`) is called from
  `Lane2ImmediateRecorder.facet$executeNativePasses` (`Lane2ImmediateRecorder.java:4060`, calls at `:4074`
  and `:4089`). Production stage callers:
  - `Lane2ImmediateRecorder.java:11313-11320` — `AFTER_TERRAIN_SOLID` and `AFTER_TERRAIN_TRANSLUCENT`.
  - `FrameCoordinator.java:2637` — `BEFORE_PRESENT`.
  - `AFTER_SHADOW` is declared in `NativePassRegistry.PassStage` (`NativePassRegistry.java:29`) but has no
    production call site on main.
  - `PassExecutor` is constructed/owned at `VulkanBackendAdapter.java:109,1820,2174`.
- **Built-in pass states:** `NativePassRegistry.PassState` (`NativePassRegistry.java:47-75`):
  - `alphaBlendFullscreen()` (`:71-74`) uses `VulkanColorBlendState.legacy()` → `blend=true`,
    full `allChannels()` mask → affected by the bug on non-clearing colour outputs.
  - `opaqueFullscreen()` (`:64-69`) → `blend=false`, full `allChannels()` mask → legitimately safe with
    `DONT_CARE` when not clearing.
  - `PassState` is public and accepts any non-null `VulkanColorBlendState`; custom states with
    `blend=true` or `writeMask() != allChannels()` are affected too.
- **Registrations:** no in-repo production `NativePassSpec` registration on main; tests only
  (`NativePassRegistryTest`, `PassExecutorFailureCleanupTest`). The registry is exposed publicly via
  `Lane2ImmediateRecorder.nativePassRegistry()` (`Lane2ImmediateRecorder.java:4052`; instantiated `:4046`)
  and `NativePassRegistry.register` (`NativePassRegistry.java:191`), so mod/external passes registering
  `alphaBlendFullscreen()` or partial-mask states are affected.
- **Output targets:** `shouldClearOutput` policy split above means affected targets are any non-depth output
  with `CLEAR_ON_CREATE` after its first clear, or `DONT_CARE`; `CLEAR_EACH_FRAME` always clears and is not
  affected. No production `declareNamedTarget(...)` declarations exist in the repo on main (only tests and
  the public `RenderTargetRegistry.declareNamedTarget` at `RenderTargetRegistry.java:863`); target declarations
  come from outside/tests. Depth outputs (`NamedTargetSpec.depth` / `shadowDepth`) already use `LOAD`.
