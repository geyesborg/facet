# rustvulkan — status as of 2026-11-02

**M1 done, M2 mostly done: the live world renders in Rust/Vulkan with real textures and
block shapes, in a separate debug window.** Rust reads blockstates, models and textures from
the jars itself; Java only names each block state once. 120 fps (vsync), ~2750 section meshes
at render distance 12. See "M2b" below.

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

## M2b: textures and real block shapes, owned by Rust (2026-11-02)

Java's per-state work is one definition record (state ids, see `StateTable`): the model
location from the block's state mapper (`ns:path#variant`; `fluid:<still texture>` for fluids;
empty for builtin renderers like chests), code-only flags, default tint (`BlockColors` with no
world), map colour. Plus the asset roots once per world load. Everything else is Rust:

- `assets.rs` — reads the roots (zip jars or folders) highest priority first.
- `atlas.rs` — loads every `assets/*/textures/blocks/**.png` (first frame of animated strips),
  shelf-packs a square RGBA8 atlas (vanilla: 478 textures in 512x512, ~20 ms), checker tile for
  missing textures, white tile for flat-colour fallbacks.
- `models.rs` — blockstate (vanilla `variants`, `multipart` with OR/AND/`a|b`, Forge
  `forge_marker` defaults + per-property merge) → model JSON with `parent` chain and `#texture`
  variables → `FaceBakery`-equivalent baking (vertex order, default UVs, UV rotation, element
  rotation + rescale, x/y variant rotation, rotated cullfaces, directional shade).
- `world.rs` — per state: baked model + tint; fluids as a cube of their still texture; anything
  unresolvable falls back to a flat map-colour cube. Quads with a cullface are skipped behind
  opaque neighbours, identical see-through neighbours (glass, leaves) and same-kind liquids.
- Renderer samples the atlas (nearest, no mips); cutout layers discard alpha < 0.5, the solid
  layer ignores texture alpha (vertex colour alpha carries the switch).
- Culling follows vanilla: same-state faces are hidden only for `BlockBreakable` (glass, ice;
  `SELF_CULL` flag), so fancy leaves keep their inner faces; flowers/grass get vanilla's
  per-position offset (`OFFSET_XZ`/`OFFSET_XYZ`, `MathHelper.getCoordinateRandom` ported).
- Focus is the wide-IDs build (`dev-run.ps1` default); stock Cleanroom isn't re-tested for now.

Verified in the stock instance: leaves, logs, birch, flowers and tall grass (cross models),
grass/dirt, water all textured and shaped, 120 fps, no unresolved models in vanilla.

## Known limitations

- No lighting/AO; translucent blocks drawn as cutout; no mipmaps (distant shimmer).
- Biome tint: Java classifies each state's colour handler once with `TintProbe`: it calls the
  real handler with the real world at a real position and observes Forge's
  `BiomeEvent.GetGrassColor/GetFoliageColor/GetWaterColor` (never changing them); biomes that
  skip the events are caught by matching the result against `BiomeColorHelper` at that spot;
  anything still unexplained that differs from the world-less answer is `TINT_CUSTOM`, whose
  real per-block colours Java sends as tint records (only for those states). It also sends
  each chunk's biome id per column once and each biome's three colours once (at y=64, so swamp
  noise isn't modelled). Rust blends 3x3 columns like `BiomeColorHelper`. Handlers that aren't
  biome-based (redstone power, spruce/birch constants, stems) keep the fixed default tint, which
  for state-dependent ones (redstone, stems) is the no-world value.
- Actual states (`getActualState`: tall flowers, doors, fences, snowy grass) are computed Java-side,
  but only for blocks whose class overrides it, and sent as override records / set-blocks; a
  change refreshes the 6 neighbours. Not refreshed yet: cells on a section border when the
  neighbouring section arrives later (e.g. a fence at a chunk edge connecting into a new chunk).
  Neighbour refreshes are sent even when unchanged (Rust ignores them) — cheap, could be filtered.
- No `uvlock`; custom model loaders (OBJ/B3D/code-built `IBakedModel`s) fall back to flat cubes;
  textures outside `textures/blocks/` show the missing checker; animated textures are static.
- Fluids are full cubes (no level heights or flow).
- Initial load is bounded by the 6 ms/tick Java budget (a few seconds at render distance 12).
- Closing the debug window stops the render thread for the rest of the session.

## Next

1. (done) Biome tint.
2. Actual state for connected blocks (Rust-side rules for vanilla fences/panes/walls; Java fallback for mods).
3. Mipmaps with per-tile padding; animated textures (`.mcmeta`).
4. M3: lighting (sky + block light in the mirror), smooth lighting/AO, translucency pass, occlusion culling.

## Parity checks against the game (2026-11-02)

Measured with `tools/compare.ps1` (resizes the debug view to the game's client size, captures both,
reports per-pixel differences) in frozen noon light, using the dev automation in
`rustvulkan-dev.properties` (`autoJoin`, `commands`, optional `probe`/`probeOffset`/`standInWater`).

- Light data, Forge `BlockInfo` light matrices and final vertex output (colour bytes, lightmap
  coordinates) are identical to the game's for grass, water surface, riverbed and underwater walls
  (`-Drustvulkan.probe=true` logs both sides for the block under the player).
- Fixed from these checks: liquids report the brighter of their cell and the cell above
  (`BlockLiquid.getPackedLightmapCoords`), so faces under water are no longer 3 levels too dark;
  the camera uses the game's effective FOV (`getFOVModifier`) and sits 0.05 behind the eye
  (`orientCamera`); the atlas samples its base level by default (with mip sampling on, flat
  surfaces came out ~7% darker than the game; the mip chain is built and the `mips` debug flag in
  `rustvulkan-debug.txt` enables it).
- Sky, sun, moon, stars, clouds: 96% of pixels within 8 levels. Terrain and water: within 1-4 levels
  mean; remaining differences are texel registration at block edges, not colour.
