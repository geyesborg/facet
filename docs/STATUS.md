# rustvulkan — status as of 2026-11-01 (late)

**M1 done, M2 started ("M2a"): real terrain from the live game renders in Rust/Vulkan,
in a separate debug window.** Verified in the Prism instance: 120 fps (vsync), ~2500
section meshes at render distance 12, trees/water/sand/mountains and fog visible, camera
follows the player.

## Direction change: debug window until M6

The game's own window is left completely alone (OpenGL, vanilla rendering, splash all
untouched). The renderer opens its **own window** (winit, on its own thread) and draws its
view of the world there. You play in the normal window and compare against the Rust one.

Why: one HWND can't hold both a GL context and a Vulkan swapchain
(`VK_ERROR_NATIVE_WINDOW_IN_USE_KHR` on NVIDIA). Taking the window from GL while vanilla
still renders through GL means chasing every GL-on-the-main-window path in
Cleanroom/Forge/mods — the attempt with a hidden "GL host" window + mixins got the window
Vulkan-flagged, then died on a swallowed init exception (LWJGL "no context current" while
building the crash report). Once Rust renders everything (M6) vanilla barely touches GL, and
the takeover gets much simpler. Options at that point: GL/Vulkan interop (Vulkan image
imported into GL, blitted, GL swaps — keeps the window and a fallback, allows compositing
leftover GL/mod rendering), the hidden-GL-host approach, or a small upstream Cleanroom hook.
Stay mod-only — no Cleanroom fork, so users don't need a custom Cleanroom.

## What exists

Two Prism instances (RTX 4080, Temurin 25.0.5); `dev-run.ps1` deploys the jar to both:

| `-Instance` | Folder | Cleanroom | How it loads |
|---|---|---|---|
| `stock` (default) | `1.12.2 Cleanroom-Rust-Vulkan Mod` | 0.7.14-alpha release | Forge 14.23.5.2864 + CleanroomRelauncher mod (Java 8 launches, relaunches on 25) |
| `wide-ids` | `1.12.2 Rust-Vulkan wide-ids` | local build of `..\cleanroom-wide-ids` | MMC pack (`gradlew publishMmcPackZip`), Cleanroom as the `net.minecraftforge` component, Java 25 directly |

They can't be one instance with a toggle: the MMC Cleanroom component uses the same uids as
Forge (`net.minecraftforge`) and LWJGL (`org.lwjgl`). Saves are deliberately **not** shared —
wide IDs rewrites chunks into its name-based palette format. To update the wide-IDs build: run
`publishMmcPackZip` there, then replace the instance's `patches\` and `libraries\` with the new
zip's (keep `instance.cfg` and `minecraft\`). Currently built from branch
`pr/data-components-0.7.14` in the worktree `..\cleanroom-wide-ids-0.7.14`: `pr/data-components`
(= `pr/wide-ids` + data components) with upstream `origin/main` (0.7.14 + 5) merged in, version
`0.7.15-pr-data-components-0-7-14.26.local`. Merge had no conflicts (a rebase conflicts in the
early commits); `test` 153/153 and `isolatedTest` 171/171 pass. The previous 0.7.9-based pack
is in `PrismLauncher\instance-backups\wide-ids-0.7.9-pr-data-components.21`.

Prism only notices a new instance folder on a rescan of the instances directory; if `-l` says
the ID "resolves to nothing", create and delete an empty folder there.

Toolchain/crates (latest stable as of 2026-11-01): Rust 1.99.1, edition 2024 (newest stable
edition; 2027 isn't in rustc yet); wgpu 30.0.1, winit 0.30.13 (0.31 is still beta), glam 0.34.2,
bytemuck 1.25.2, pollster 1.0.1. Java 25 FFM.

### FFI boundary (minimal crossings)

- **Camera: zero calls.** Rust exposes a 48-byte struct of atomics (`camera.rs`, `rv_camera_block`
  returns its address once). Java writes it every render frame through `VarHandle`s on a
  `StructLayout` using a seqlock (seq odd while writing, release ordering); Rust reads a
  consistent snapshot lock-free. Layout is asserted on both sides.
- **World: one call per tick.** `FeedBuffer` (2 MB off-heap segment) collects records — palette
  section, direct section, clear, unload, reset (format in `protocol.rs`) — and `rv_submit` hands
  them over once per client tick (early if the buffer fills). `rv_submit` is bound with
  `Linker.Option.critical(false)`: it only memcpys into a `Vec<u8>`, never calls back, so the
  thread-state transition is skipped. Decoding happens on the render thread.
- **Sections ship as Minecraft stores them**: palette + the raw `BitArray` longs, read through a
  mixin `@Accessor` on `BlockStateContainer` (`BlockStateContainerAccessor`). Java packs only the
  palette entries (cached per `IBlockState`), not 4096 blocks; a typical section is ~2 KB instead
  of 16 KB. Rust ports `BitArray.getAt` (entries straddle longs in 1.12). Sections on the global
  registry palette (>8 bits) fall back to one packed int per block.
- Remaining exports: `rv_init`, `rv_last_error`, `rv_shutdown`.

### Java (`src/main/java/com/geyesborg/rustvulkan/`)
- `RustVulkanMod` — client preInit: `NativeRender.load()` (extract DLL, bind exports, map the
  camera block), then registers `WorldFeed` on the Forge bus.
- `NativeRender` — FFM bridge. `start()` runs `rv_init` (spawns render thread + window) on the
  **first client tick**, i.e. after the splash (see gotchas). Any failure stops the feed for the
  session; if the debug window is closed, `rv_submit` reports it and the feed stops quietly.
- `FeedBuffer` — the record writer (little-endian, unaligned, tags shared with `protocol.rs`).
- `WorldFeed` — `IWorldEventListener` on the client world:
  - `markBlockRangeForRenderUpdate` / `notifyBlockUpdate` → dirty section set (fastutil
    `LongOpenHashSet`; chunk packets trigger the former, same signal vanilla's chunk renderer uses).
  - client tick END: queue dirty sections nearest-first (6 ms budget), then one submit.
  - `ChunkEvent.Unload` → unload record; world load/unload → reset record (discarding anything queued).
  - render tick START: interpolated eye position, yaw/pitch, FOV setting, render distance → shared camera.
  - Block packing (must match `world.rs`): `0` = skip, else `PRESENT(1<<24) | OPAQUE(1<<25)? | 0xRRGGBB`
    (map colour; "air" map colour → glass grey). Skipped: invisible render type, and
    non-full, non-colliding, non-liquid blocks (grass, flowers, torches). Slabs/stairs are full cubes for now.
- `mixin/BlockStateContainerAccessor` — `storage`, `palette`, `bits` (refmap maps them to SRG).

### Rust (`native/src/`)
- `lib.rs` — exports, all wrapped in `catch_unwind`; batches are refused while the render thread
  isn't alive. File logger → `minecraft/logs/rustvulkan.log`, panic hook logs there too.
- `camera.rs` — shared camera block + seqlock reader (tests: layout offsets, no torn reads under contention).
- `protocol.rs` — batch decoder + `BitArray` unpacking for both layouts — vanilla 1.12
  (straddling) and 1.16+/Cleanroom wide IDs (padded), told apart by long count — plus uniform
  (zero-bit) sections from wide IDs. Tests: every bit width in both layouts, long counts only
  coincide when layouts are identical, record ordering, malformed input is an error not a panic.
  Verified in game on both instances.
- `world.rs` — mirror (`HashMap<IVec3, Box<[u32; 4096]>>`) + mesher: one quad per visible face,
  faces culled against opaque neighbours (including across section borders) and between identical
  see-through blocks; fixed per-face shading. Unit tests.
- `renderer.rs` — winit event loop with `with_any_thread` (Windows), wgpu Vulkan device. Each frame:
  drain feed → remesh dirty sections nearest-first (6 ms budget) → draw. Camera-relative rendering:
  section-local vertices + per-draw section offset as **immediate data** (`Features::IMMEDIATES`),
  f64 subtraction on the CPU, so no jitter far from spawn. Reverse-Z infinite projection
  (`glam::camera::rh::proj::directx`, wgpu clip space). Frustum (4 side planes) + distance culling.
  Linear fog to sky colour at render distance. Title shows fps / meshes / drawn / pending. Unit tests
  for angle conventions, frustum, projection.

## Build / deploy / run

`dev-run.ps1` does it all: `gradlew reobfJar` (also runs `cargo build --release`), copies + hash-checks
the jar into the instance, launches Prism, waits, prints `[Rust Vulkan]` log lines, `rustvulkan.log`
and the tail of the **Prism console** (read via UI Automation — game stderr only shows up there).
`-NoLaunch` to just build+deploy, `-WaitSeconds N`.

`tools\screenshot.ps1` (run with Windows PowerShell 5.1: `powershell.exe -File tools\screenshot.ps1`)
saves both game windows to `%TEMP%\rv-game.png` / `%TEMP%\rv-debug.png`.

Rust tests: `cd native; cargo test --release`; lint: `cargo clippy --release --all-targets`.

## Gotchas learned the hard way

- **Don't open the debug window during the Forge splash.** Cleanroom shows a "patch mods missing
  (Fugue, Scalar)" confirm prompt on the splash whenever an FML-type mod is present (Fugue and
  Scalar are now installed in the instance, so it no longer appears there); a new window
  stealing focus gets reported as key events, auto-answers the prompt, and Cleanroom's splash thread
  then NPEs (`SplashProgress.warningWarning is null`) → crash. Hence `start()` on first client tick.
- Cleanroom relaunches the game in a child JVM (the `CleanroomRelauncher` process). Look for the
  game process by its windows, not by Prism's command line.
- Cleanroom only discovers mixin configs through the jar manifest (`MixinConfigs`); `reobfJar` doesn't
  inherit `jar { manifest {} }`, so it's applied in `doFirst` (see `build.gradle`).
- Game stderr is not in `latest.log` — check the Prism console (`dev-run.ps1` prints it) or
  `logs/rustvulkan.log`.
- A Rust panic across `extern "C"` kills the JVM; every export is wrapped in `catch_unwind`.
- FFM `SymbolLookup` arena must be `Arena.ofShared()` (calls come from several threads).
- JVM crash dumps (`hs_err_pid*.log`) contain the session token — don't paste them anywhere.
- Mixins on Cleanroom classes need `remap = false`.
- wgpu 30 API notes: `Instance::new(desc)` by value (`InstanceDescriptor::new_without_display_handle()`),
  `get_current_texture()` returns the `CurrentSurfaceTexture` enum, present via `queue.present(frame)`,
  depth state fields are `Option`s, push constants are now "immediates".
- glam 0.34 removed `Mat4::perspective_*` / `look_to_*`; use the `glam::camera` module.

## Known limitations (M2a)

- Flat map colours, no textures; every drawable block is a full cube; plants/torches skipped.
- No lighting, no translucency sorting (water/glass drawn opaque), no smooth chunk fade-in.
- Initial load is bounded by the 6 ms/tick Java budget (a few seconds at render distance 12).
- f32 section offsets are fine; vertex data is u8-range positions stored as f32 (16 B/vertex) — packing later.
- Closing the debug window stops the render thread for the rest of the session (winit allows one event loop per process).

## Next (rest of M2)

1. Texture atlas: ship the stitched block atlas pixels + per-state UVs from Java once per resource reload.
2. Real block models: bake `IBakedModel` quads per state Java-side (or ship the model JSON data) so
   slabs/stairs/plants/torches have correct shapes; mesher consumes quads instead of cubes.
3. Biome tint (grass/leaves/water colour) per block.
4. Then M3: lighting (sky + block light in the mirror), translucency pass, occlusion culling.
