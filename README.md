<p align="center">
  <img alt="Facet" src="forge122/src/main/resources/icon.png" width="128">
</p>

<h1 align="center">Facet</h1>

<p align="center">A full Vulkan renderer for Minecraft 1.12.2 on CleanroomMC.</p>

<p align="center">
  <a href="https://github.com/souta-lab/facet/releases"><img alt="Release" src="https://img.shields.io/github/v/release/souta-lab/facet?include_prereleases&style=for-the-badge&logo=github&label=release&color=24292f"></a>
  <a href="https://jitpack.io/#souta-lab/facet"><img alt="JitPack" src="https://img.shields.io/jitpack/version/com.github.souta-lab/facet?style=for-the-badge&logo=jitpack&logoColor=white"></a>
  <a href="#requirements"><img alt="Minecraft 1.12.2" src="https://img.shields.io/badge/Minecraft-1.12.2-3C8527?style=for-the-badge&logo=minecraft&logoColor=white"></a>
  <a href="#requirements"><img alt="CleanroomMC 0.7+" src="https://img.shields.io/badge/CleanroomMC-0.7%2B-7B42BC?style=for-the-badge"></a>
  <a href="#requirements"><img alt="Vulkan 1.3" src="https://img.shields.io/badge/Vulkan-1.3-AC162C?style=for-the-badge&logo=vulkan&logoColor=white"></a>
  <a href="#requirements"><img alt="Java 25" src="https://img.shields.io/badge/Java-25-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white"></a>
  <a href="#license"><img alt="License LGPL-3.0" src="https://img.shields.io/badge/license-LGPL--3.0-0F6CBD?style=for-the-badge"></a>
</p>

## Overview

Facet replaces Minecraft 1.12.2's renderer on CleanroomMC with a native Vulkan 1.3 engine. It creates the game window without an OpenGL context and renders terrain, entities, items, particles, sky, clouds, and the GUI directly through Vulkan.

Facet is a full rewrite from the former `celtium` codebase. It is not based on Celeritas and contains zero Celeritas code.

Key design choices:

- **Client-side only.** Facet does not touch server-side logic or game ticks.
- **No GPU vendor-specific features.** Facet avoids extensions such as mesh shaders and instead uses GPU culling and indirect drawing to keep rendering GPU-driven. The same build is designed to run on integrated Intel GPUs (such as Intel UHD Graphics 630 and HD Graphics 620) as well as discrete GPUs. Outperforming Celeritas on integrated GPUs is a design goal.
- **Native shader pack support.** Iris-format shader packs are parsed in-house and translated directly into Facet's own Vulkan pipeline, rather than bolting on an Iris fork or an external addon.
- **Direct-GL converter for mods only.** Mods that issue raw OpenGL calls are served by a general-purpose GL-to-Vulkan converter. Vanilla rendering (Tessellator), Forge baked models (`ModelReplay`), terrain, and the built-in shader-pack pipeline all run on native Vulkan paths and never go through the GL converter. No external addons are required.
- **Built-in video settings.** Facet ships its own video settings and shader-pack configuration UI, localized in English and Japanese.

## What Facet Replaces

Facet owns the entire rendering pipeline, so the renderer and shader mods in its space cannot coexist with it — they are refused at startup (see [Compatibility](#compatibility)). What they provided is built in instead:

- **OptiFine** — the renderer, shader packs, and video settings. Facet renders everything itself, interprets Iris-format shader packs natively, and ships its own video settings UI (including an OptiFine-style FOV zoom). The OptiFine / MCPatcher resource-pack features are built in as well — packs in either the `mcpatcher/` or the `optifine/` layout are read, and Facet interprets natively:
  - **CTM** — connected textures: `.properties` tile rules, tile selection, and overlays, applied while terrain is meshed.
  - **CIT** — custom item textures, including custom armor textures.
  - **CEM** — custom entity models: `.jem` models with the OptiFine expression and animation system.
  - **Custom skies** — layered sky definitions, including replacement sun and moon textures.
  - **Custom colors** — `color.properties` definitions and colormap palettes.
  - **Random entities** — per-entity texture variants chosen by pack rules.
- **Demonica** — the OpenGL shader-pack pipeline. Shader packs are interpreted by Facet itself (see [Shader Packs](#shader-packs)).
- **Celeritas** — the chunk renderer. Terrain is rendered by Facet's own GPU-driven Vulkan pipeline, with zero Celeritas code. The other terrain renderers (Nothirium, Vintagium, Relictium) are refused at startup for the same reason.
- **Celeritas addons** (Dynamic Lights, Leaf Culling, Extra) — these hook into Celeritas through external addon APIs, which Facet removes. Their features are built in instead; dynamic lights are native and on by default.
- **Custom Loading Screen (CLS)** — the mod cannot run alongside Facet, which draws the loading screen natively; CLS screen configurations are interpreted on Facet's own splash surface instead, so existing CLS setups still apply.
- **LOD mods** — LOD is a supported, built-in feature of Facet: its own LOD system (Lane 4) builds simplified terrain from live chunks and from region files on disk, and draws it beyond the loaded area in the same pipeline. The video-settings toggle is off by default for now, while the final LOD acceptance gates complete.

One item is a goal rather than a finished replacement: the **Angelica** stack as a whole — a Vulkan-native counterpart to the 1.7.10 GL-backend mod whose lineage Actinium carried to 1.12.2. Facet's Direct-GL converter already serves the mods that issue raw OpenGL calls; full Angelica equivalence is the stated design target, not a claim.

## Built Into Facet

Facet also reimplements, clean-room and in its own shape, the mechanisms of several utility mods (see the "Built into Facet" accounting in [docs/mod-compatibility.md](docs/mod-compatibility.md)):

- **EntityCulling** (both the tr7zw and meldexun builds) — entity and block-entity occlusion culling. Facet tests each subject's AABB against its Hi-Z pyramid on the GPU instead of tracing CPU rays, and its implementation is the superset, so both builds are refused at startup.
- **TexFix** — releasing settled CPU-side texture data (sprite pixel data, the font atlas) after load settles. The release is census-first and opt-in (the `facet.releaseTextureCpuData` property); off by default.
- **FPS Reducer** — the idle/unfocused frame cap, as the `idle_frame_cap` video setting (off by default).
- **Visible-only animated textures** (the LoliASM / VanillaFix feature) — only animated sprites actually in use are ticked and re-uploaded (`animate_only_visible_textures`, on by default).
- **VulkanMod-Next** — the packed 24-byte terrain vertex format (the default), frame-to-frame retention of the terrain draw list, and per-group patch toggles with a cross-launch quarantine for failed patch groups.
- **Vulcanizator** — failure isolation for native stages (kill switches, self-quarantine, hardware profile gates), opt-in per-frame terrain vertex/draw budget caps, and generation bookkeeping for recycled GL names.

## Requirements

| Component | Requirement |
| --- | --- |
| Minecraft | 1.12.2 |
| Mod loader | CleanroomMC 0.7 line (`0.7.12-alpha` or later; SDL 3 and LWJGL 3.4.3). Stock Forge (Java 8 / LWJGL 2) and Cleanroom 0.6.x (GLFW) are not supported. |
| Java | Java 25 or newer (both runtime and build floor). |
| GPU / Driver | Vulkan 1.3 loader and device with standard graphics and presentation support. No vendor-specific extensions (such as mesh shaders) are required. |

## Installation

1. Prepare a CleanroomMC 0.7+ instance (Cleanroom Relauncher) configured to run on Java 25 or newer.
2. Download `facet-forge-mc1.12.2-<version>.jar` from [Releases](https://github.com/souta-lab/facet/releases) and place it in `mods/`. Use the plain distribution jar, not `-dev` or `-reobf`.
3. Remove any other renderer or shader-pipeline mods (Celeritas, OptiFine, Demonica, Actinium, and Celeritas addons). See [Compatibility](#compatibility).
4. If you use a lighting engine mod, use [Pulsar Lighting Engine](https://modrinth.com/mod/pulsar-lighting-engine). Alfheim and Phosphor are not supported.
5. Launch the game. Video settings and shader packs can be configured from **Options → Video Settings**.

## Shader Packs

Facet supports Iris-format shader packs natively without any addon mod. Pack programs and options are interpreted directly by Facet and compiled into its Vulkan rendering pipeline.

- **Reference packs:** BSL and Complementary are the primary compatibility benchmarks.
- **Installing a pack:** Place shader pack `.zip` archives or extracted folders into `<gameDir>/shaderpacks/`.
- **Configuring in-game:** Open **Options → Video Settings → Shader Packs**, choose a pack, adjust profiles or pack options as needed, and click **Apply**.

## Compatibility

- **Dedicated servers:** Facet is client-side only (`clientSideOnly = true`) and does not need to be installed on servers.
- **Direct-GL mods:** Mods that call OpenGL directly are routed through Facet's general-purpose GL-to-Vulkan converter automatically, with no per-mod addons needed.
- **Incompatible mods:** Because Facet owns the entire rendering pipeline, competing renderer and shader mods cannot coexist with it and are refused at startup:
  - **Other renderer mods:** Celeritas, OptiFine, Vintagium, Relictium, Nothirium (and Naughthirium), Actinium.
  - **Shader pipeline mods:** Demonica (cannot be used alongside Facet; shader pack support is built in).
  - **Celeritas addons:** Celeritas Dynamic Lights, Celeritas Leaf Culling, Celeritas Extra (external addon hooks are removed; equivalent features are built into Facet).
  - **Conflicting screen / HUD / font mods:** Custom Loading Screen, SmoothFont, Gnetum.
  - **Lighting engines:** Phosphor (refused at startup) and Alfheim (unsupported; warns at startup). Use [Pulsar Lighting Engine](https://modrinth.com/mod/pulsar-lighting-engine) instead.

For detailed compatibility notes, see [docs/mod-compatibility.md](docs/mod-compatibility.md).

## Building from Source

Building requires **JDK 25** to run Gradle (the build also uses JDK 21 for mod compilation and JDK 8 for Minecraft preparation):

```sh
JAVA_HOME=/path/to/jdk-25 scripts/build.sh
```

The distribution jar is written to:

```text
build-1122/build/libs/<version>/facet-forge-mc1.12.2-<version>.jar
```

CPU-side checks (no GPU required):

```sh
python3 -m unittest discover -s scripts/tests -p 'test_*.py'
python3 scripts/check_celeritas_zero.py
python3 scripts/check_agent_docs.py
python3 scripts/instrument-index.py --check
```

For development setup and GPU verification procedures, see [docs/development.md](docs/development.md).

## JitPack

Add JitPack as a Maven repository and depend on a release tag (for example, `0.4.0`):

```kotlin
repositories {
    maven("https://jitpack.io")
}

dependencies {
    implementation("com.github.souta-lab.facet:forge122:0.4.0")
}
```

JitPack builds the `forge122` subproject with JDK 25. Its Maven publication uses the artifact ID `facet-forge-mc1.12.2`.

## Performance

Frame rates measured with Facet's own benchmark legs. Each table is one GPU; where a
table combines sessions, each row names its own build and form, and figures from
different sessions are never placed in the same row. Reference figures are pinned
values measured once under the same conditions.

### AMD Radeon RX 6400 — 1280×720, measured 2026-12-05 – 2026-12-07

Three sessions on this GPU; the rows are not from the same run, so each row names its
own build, form, and date. All are generated-world measurements at render distance 12
with present mode MAILBOX and validation layers and present readback off (speed
form). Facet FPS is the measured average over the measurement window (512
frames). Reference FPS is derived from the pinned median (p50) frame time —
p50 is the typical frame (Demonica + BSL 6.170 ms; Celeritas vanilla 0.779 ms,
pinned from the direct A/B of 2026-12-05).

| Scene | Facet | Reference | Build / form |
| --- | ---: | ---: | --- |
| Vanilla (static pose) | 932.8 FPS | — | `39da5ff50` (PR #678 integration build), static high-altitude pose, 2026-12-07. Runs: `auditc3-0461` |
| Vanilla (in flight) | 785.6 FPS | Celeritas: 1,284 FPS | `d0855182` (main), in flight (G4 benchmark form), 2026-12-07. Runs: `g4remeasure-1207` |
| BSL v10.1.8 | 216.3 FPS | Demonica (OpenGL) + BSL: 162 FPS | `d0855182` (main), in flight (G4 benchmark form), 2026-12-07. Runs: `g4remeasure-1207` |

Complementary has no established measurement on this GPU yet: a defect in Facet's
startup shader compilation (shader-compile timeouts during pack loading) prevented
the pack from becoming active in the benchmark window. The fix has landed (PR #692);
the first established Complementary measurement on this GPU is still to come.

### Intel UHD Graphics 630 — 1280×720, measured 2026-12-06

Build `b1e5fd20` (main). Generated world, render distance 12, in flight (the project's
G4 benchmark form); validation layers and present readback off (speed form). FPS is
derived from the median (p50) frame time — p50 is the typical frame. Reference figures
are pinned values measured once under the same conditions: Demonica (OpenGL) for the
packs, and Celeritas for vanilla (direct A/B, measured 2026-12-05, pinned median
frame time 4.145 ms). Runs: `g4-remeasure-sol-1206`.

| Scene | Facet | Reference |
| --- | ---: | ---: |
| Vanilla | 143 FPS | Celeritas: 241 FPS |
| BSL v10.1.8 | 24.7 FPS | Demonica (OpenGL) + BSL: 20.2 FPS |
| ComplementaryReimagined r5.9.3 | 14.3 FPS | Demonica (OpenGL) + Complementary: 12.6 FPS |

At p50 Facet is ahead of the Demonica reference in both packs on this GPU, but still
short of the project's own target of half the reference frame time (40.3 FPS for BSL,
25.2 FPS for Complementary): the goal is not yet met on UHD Graphics 630.

### Intel HD Graphics 620 — 1280×720, measured 2026-12-06 – 2026-12-07

Two sessions on this GPU; the rows are not from the same run, so each row names its
own build and date. All are generated-world measurements (seed 12345678) at render
distance 12, in flight; validation layers and present readback off (speed form). FPS
is derived from the median (p50) frame time — p50 is the typical frame. Reference
figures are pinned values measured once under the same conditions.

| Scene | Facet | Reference | Build / form |
| --- | ---: | ---: | --- |
| Vanilla | 129 FPS | Celeritas: 208 FPS | `811ba3b0` (main), in flight, 2026-12-06. Runs: `agera-2x-plan-1206` |
| BSL v10.1.8 | 23.0 FPS | Demonica (OpenGL) + BSL: 21.9 FPS | `811ba3b0` (main), in flight, 2026-12-06. Runs: `agera-2x-plan-1206` |
| ComplementaryReimagined r5.9.3 | 20.2 FPS | Demonica (OpenGL) + Complementary: 10.5 FPS | `43b2ea33` (main), in flight, 2026-12-07. Runs: `leg566-1207` |

The Complementary row is **+92% FPS** against the Demonica reference (Facet p50 frame
time 49.574 ms; Demonica pinned at 95.273 ms). It is the first established
Complementary measurement on this GPU since the pack's shader compilation ran away:
on the builds immediately before it, compilation accumulated memory until the process
was killed before the pack became active. The fix — a cap on transitive expansion in
the register-pressure pass (PR #718) — is what made the run complete. At 20.2 FPS the
pack is still just short of the project's own target of half the reference frame time
(21.0 FPS).

## License

Facet is licensed under the **GNU Lesser General Public License v3.0 (LGPL-3.0)**.

Because Facet incorporates converted code derived from Actinium (LGPL-3.0), the license texts ([COPYING](COPYING) and [COPYING.LESSER](COPYING.LESSER)) are kept in the repository root and bundled inside every distribution jar, together with third-party notices in [facet-vulkan/THIRD_PARTY_NOTICES.md](facet-vulkan/THIRD_PARTY_NOTICES.md) and `licenses/`.

## Credits

- **Actinium** (`Actinium-Dev/Actinium`, LGPL-3.0) — the GL state machine and Iris-format shader-pack interpreter (originating from GTNewHorizons/Angelica, Iris, and a minimal subset of GTNHLib and mitchej123's LWJGL2 compatibility utilities) were converted natively into Facet's Vulkan architecture. See [facet-vulkan/THIRD_PARTY_NOTICES.md](facet-vulkan/THIRD_PARTY_NOTICES.md) for file-level attribution.
- **Neon (Gemini)** — architectural and design assistance.
