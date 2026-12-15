# Shader pack depth texture semantics

This document is the canonical statement of what the built-in shader pack
engine's depth textures contain. It exists because the semantics were
previously fixed only by code comments scattered across the compiler, the
attachment allocator and the executor (issue #429 section 8, item 3). When
code and this document disagree, the code seats listed at the bottom win and
this document must be corrected in the same change.

Base: `main` at 3439a0fd2 (2026-12-15). All statements below are read from
that tree.

## Value convention (all five textures)

- Format: `VK_FORMAT_D32_SFLOAT`, one depth value per texel.
- Range is the conventional, non-reversed depth range: **0.0 is the near
  plane, 1.0 is the far plane**. Every depth target clears to 1.0 (the
  clear colour `{1, 1, 1, 1}` in the target specs), and the G-buffer stages
  test with `LESS_OR_EQUAL`. There is no reversed-Z anywhere in the pack
  path.
- `depthtex*` targets are sized to the view extent. `shadowtex*` targets
  are sized to the shadow map extent.
- Depth textures carry no mip chain unless a pack directive asks for one
  (`shadowtex<N>Mipmap` and counterparts). A sampler paired with a
  chainless image is created with `maxLod` 0, so a plain `texture()` read
  of a depth texture reads level 0 whatever its implicit derivatives
  compute (the sampler LOD pin, issue #429 section 8 item 4).

## `depthtex` — the camera depth family

The three names are three points in the frame's stage order, not three
independent renders. The G-buffer stage renders in two halves around the
deferred passes, and the separations below are built purely by where the
snapshot copy sits in that order — never by withholding depth writes from
any draw.

| Name | Content |
| --- | --- |
| `depthtex0` | The live scene depth. Written by the opaque G-buffer half, then by the translucent half, then by the hand pass. Its final content is the depth of **everything drawn this frame**: opaque and translucent geometry, and the hand. This is the texture `centerDepth` is sampled from, at the point where its content is final. |
| `depthtex1` | A snapshot of `depthtex0` taken by the `depthtex1-copy` depth copy pass, which sits **after the opaque G-buffer half and before the deferred passes**. Base content: the opaque scene only — solid/cutout terrain, sky, entities. **No translucent geometry, no hand.** Exception: see "the hand rule" below. |
| `depthtex2` | The same snapshot point as `depthtex1`, and therefore the same base content: opaque scene only, **never the hand**. See "the hand rule" for when it is a distinct image. |

### The hand rule (depthtex1 vs depthtex2)

The hand pass is seated after the snapshot, so in the base plan the hand
leaks into neither snapshot name, and the two names denote bit-identical
content. The plan therefore carries **one** copy (into `depthtex1`), and
`PackAttachments` aliases `depthtex2` onto `depthtex1`'s image instead of
paying a second full-screen copy.

When a pack samples **both** names, the two names must differ, and the plan
switches to the distinct form (R-333 Plan D):

- `depthtex2` keeps its own image and stays the pure snapshot: opaque
  scene only, no translucent, no hand.
- The hand pass is armed with `depthEchoToDepthtex1`: after drawing the
  hand into `depthtex0`, it replays the hand geometry depth-only into
  `depthtex1` (on frames where hand inputs exist). `depthtex1` then means
  **opaque scene plus hand, still no translucent**.

Consequences a pack author can rely on:

- In a frame (or a pack) with no hand separation — only one of the two
  names sampled, or no hand content drawn — `depthtex1` and `depthtex2`
  are the same content under two names.
- `depthtex2` never contains the hand, in any configuration.
- Neither snapshot ever contains translucent geometry, in any
  configuration.

### Pruning

If no compiled program samples `depthtex1` or `depthtex2`, the copy pass
and both targets leave the plan entirely: no image is allocated and no
per-frame copy is recorded (`pruneUnreferencedSnapshots`). A pack sampling
only `depthtex2` still gets the copy, because the snapshot is referenced
under either of its two names.

## `shadowtex` — the shadow map depth family

Same construction, one stage earlier: the shadow pass renders the scene
from the shadow light's point of view in two phases around a snapshot
copy.

| Name | Content |
| --- | --- |
| `shadowtex0` | The live shadow depth. Written by the opaque caster phase, then by the translucent caster phase. Final content: **all shadow casters** the pack's shadow directives admit (terrain solid/cutout, entities, block entities, and translucent casters when translucent shadow rendering is on). |
| `shadowtex1` | A snapshot of `shadowtex0` copied by the executor **between the opaque and translucent caster phases**. Content: **opaque casters only** — translucent casters' depth must not reach it (BH10-3). |
| `shadowtex0HW` / `shadowtex1HW` | Not separate textures. These are the *sampled spellings* of `shadowtex0` / `shadowtex1` read through a hardware comparison sampler (a `sampler*Shadow` binding; the comparison follows the binding's GLSL declaration type). The raw spellings are plain depth reads of the same images. The comparison sampler tests `LESS_OR_EQUAL`. |

Two executor/compiler behaviours complete the contract:

- **Zero translucent casters:** when the frame's shadow stage had no
  translucent shadow casters, the snapshot copy and the second rendering
  scope are skipped and `shadowtex1` reads alias `shadowtex0`. The two
  names are then the same image, which is correct by construction: with
  no translucent phase, the snapshot would be a copy of the final content.
- **Unreferenced:** if no program samples `shadowtex1`, its spec leaves
  the plan and the executor's shadow snapshot (which keys off the target's
  presence) never runs.

The colour companions `shadowcolor0..7` are written by the same shadow
pass; their semantics are the pack's own shadow colour directives and are
out of scope here.

## Code seats (the originals this document summarises)

- Stage order and the depthtex contract comment, the `depthtex1-copy`
  pass, the hand pass seating: `FacetPackCompiler` (shader/compiler),
  G-buffer construction; the same contract stated on the plan records:
  `PackExecutionPlan` (facet-core), `GBufferPass` / `HandPass` /
  `DepthCopyPass`.
- Snapshot pruning and the both-names rule: `FacetPackCompiler`,
  `pruneUnreferencedSnapshots`.
- Target specs (format, clear value): `FacetPackCompiler`, render target
  spec construction (`DEPTH_VK_FORMAT = VK_FORMAT_D32_SFLOAT`).
- `depthtex2` aliasing and the distinct-image condition:
  `PackAttachments` (vulkan/pack), constructor and `hasDistinctDepthtex2`.
- `shadowtex1` aliasing on zero translucent casters: `PackAttachments`
  (`shadowTex1AliasedToShadowTex0`) and `PackFrameExecutor` (shadow
  snapshot execution).
- The shadow snapshot's phase contract: `PackFrameEnvironment`,
  `Lane2Windows.drawShadow`.
- Hardware-sampler spellings: `PackImageNames` (facet-core),
  `hardwareSamplerTarget`; comparison op: `PackTextures` (vulkan/pack).
- `centerDepth` source: `PackCenterDepthSampler` (vulkan/pack).
