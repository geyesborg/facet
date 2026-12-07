# Facet's minimum Vulkan capabilities

What a device must expose for Facet to run, taken from the code that asks for it rather than from what a
typical GPU happens to support. Every line names its consumer in the tree; a capability with no consumer
found by grep does not belong in the required table — a list that names features the renderer never asks
for is the same unsupported claim as a performance number with no measurement behind it. (This discipline
and the first version of this contract are from the pre-0.3 `docs/minimum-capabilities.md`, deleted
2026-10-25 and restored here in current form.)

## Required at device selection

A candidate that fails any row is **passed over at selection**, with the reason recorded, rather than
failing later inside pipeline creation. Enforcement is in `VulkanContext` (device selection) unless a
row says otherwise.

| Requirement | Why | Where |
|---|---|---|
| Physical-device `apiVersion` >= Vulkan **1.3** | the frame executor is built on the 1.3 core surface (synchronization2 barriers) | `VulkanContext.REQUIRED_API_MAJOR/MINOR` = 1/3; candidates below are skipped |
| Not a CPU device | a software ICD sitting alongside real GPUs must not be silently selected; test legs that intend one opt in explicitly | device-type check in selection (`ALLOW_CPU_DEVICE` is the opt-in) |
| One queue family with GRAPHICS and TRANSFER that can present to the probe surface | every submission and the present go through it | selection records candidates skipped for present support (BH-19) |
| `maxPushConstantsSize` >= **128** | the spec-guaranteed floor; the renderer's full immediate form spends more per draw, so a device in the 128..255 window is **not** skipped — its immediate pipelines are built in the narrow form (fog through flat varyings, item range capped at 128; see `facet$pushFallbackFor`) | selection skips only below 128 and records the candidate's own number |
| `VK_KHR_swapchain` | the finished frame is presented from the Vulkan swapchain | enabled when advertised; the present path reports the refusal without it |

## Required only on the interop path

`VK_KHR_external_memory_fd` / `VK_KHR_external_semaphore_fd` are part of the **interop** contract (a GL
identity to share images with), not of the native one. Since audit B02 they are required — and candidates
skipped for lacking them — only when the context has an OpenGL identity; on the GL-less path there is no
other end of a file descriptor, and requiring them excluded otherwise valid devices.

## Enabled when reported (not required)

Core and Vulkan 1.2/1.3 features are queried and enabled when the device reports them, and consumers ask
through the `…Supported()` accessors on `VulkanContext` instead of assuming: among them
`samplerAnisotropy` (BH-32), `independentBlend`, `geometryShader`, `depthBounds`, `multiDrawIndirect`,
`drawIndirectFirstInstance`, `drawIndirectCount`, `timelineSemaphore`, `shaderFloat16`, and
synchronization2. A feature in this list is **not** a requirement: a device that does not report it is
accepted, and the paths that use the feature stay off.

`depthClamp` is deliberately **not** required (the pre-0.3 contract required it for the vanilla
`GL_DEPTH_CLAMP` state; the current pipelines set `depthClampEnable(false)` and no consumer asks for the
feature).

## Formats

| Format | Use |
|---|---|
| `VK_FORMAT_B8G8R8A8_UNORM` / `VK_FORMAT_R8G8B8A8_UNORM` | swapchain and framebuffer colour; both are queried and the first supported is chosen |
| depth, from the candidate list in `VulkanDepthFormat` (`D32_SFLOAT_S8_UINT` → `D24_UNORM_S8_UINT` → `D32_SFLOAT` → …, most capable first) | depth attachment; per-candidate refusal with the reason, never a guess |

## What is deliberately not required

- **No mesh shader.** Mesh shaders are never a requirement, by policy; terrain, entities and the UI draw
  with the classic vertex/fragment pipeline. (The reference-implementation decision behind this is in
  [rejected-approaches.md](<rejected-approaches.md>).)
- **No vendor-specific extension and no GPU-name check.** Selection is by API version, features, formats
  and surface capabilities.
- **Optional instrumentation stays optional.** `VK_EXT_debug_utils` is enabled when the validation layer
  is requested and is not required; the renderer runs without it.

## Verified devices

The devices actually accepted and measured are the ones named in [plan.md](<plan.md>) and the leg records
(AMD RX 6400 and Intel UHD 630 / HD 620 class). Every other vendor, driver and operating system is
**unverified**; nothing in this file claims otherwise.
