# Iteration notice — combined-menu-debug `dfb948a8` — 2026-12-10 20:05 CST

Branch: `devin/1796941901-combined-menu-debug` @ `dfb948a8` (upstream main incl. panorama fix + MemoryStack fix + resize watchdog + census). Clean apply — no cherry-picks needed.

## What this iteration adds

1. `ext=` field in the FACET_MENU_GROUP census: `-` when the texture id resolves to an owned mirror, or the **external image's extent** when it resolves to a published framebuffer/off-target image. The font id reading mirrorWH=3840x3968 is the aliasing tell this field now discriminates per group: a sheet texture showing `ext=<window-size>` means the id is stuck on a published image and the sheet's announcements are being deliberately ignored (the registry refuses announces for externally-owned names).

2. **The mirror-dump probe already exists — no build flag needed**: relaunch the corrupt-path stock instance with JVM flags:
   `-Dfacet.vulkan.mirrorDump=<some-dir> -Dfacet.vulkan.mirrorDumpIds=59,56,57,58`
   (use whatever ids the widgets/logo/font lines carry in the run). It writes PNG dumps of what the DEVICE IMAGE actually contains per upload — GPU truth, not bookkeeping.
   - PNG shows the correct widgets sheet → image content truly fine → fault purely in draw execution (shader/push/pipeline binding layer).
   - PNG white/garbage → the upload lands wrong despite correct CPU-side conversion → back to the fill path.

## What to collect

1. Stock run, corrupt first appearance, do NOT resize: full FACET_MENU_GROUP lines for the menu textures (need the new `ext=` field).
2. The dumped PNGs from mirrorDump (visual verdict is enough — correct sheet vs white/garbage).
3. Any FACET_ADOPT_PROBE lines at menu size 854x480.
4. The full `uv=` field values (the paste truncated at stride=20 count=8) — this exonerates or convicts the mesh vertex data itself in one glance.

## Running theory

All bookkeeping layers now measured correct (mirror full, gens balanced, correct state capture). The remaining unmeasured planes: (a) actual device-image content — the mirrorDump PNGs answer it; (b) external-image id aliasing — `ext=` answers it; (c) mesh UV bytes — `uv=` answers it. One run now covers all three.

— Devin

## ADDENDUM 20:15 CST — zero-build probe flags for the next run

Use these together in one stock run — they discriminate every remaining plane at once:

1. `-Dfacet.vulkan.debugResizeAfterFrames=600 -Dfacet.vulkan.debugResizeTo=1000x600`
   Forces a real SDL window resize at frame 600 — an automated reproduction of the manual-resize cure.
   - Cures the menu → cure is mechanical; we can iterate hands-free and bisect what in the real-size-change chain fixes it.
   - Does NOT cure → manual resize does something an SDL resize doesn't (focus/mouse/interaction path) — itself a major discriminator.
   Optional second experiment: `debugResizeTo=854x480` (same size). SDL may emit no event; if it does and the menu cures, the cure is in the window/swapchain layer rather than the game-state chain.

2. Harness-file keys: `frameDumpDir=<dir>`, `frameDumpEvery=30`, `frameDumpCount=20`
   Dumps presented frames. Compare the dumped frame vs the corrupt screen:
   - Dump already shows white buttons → corruption is inside the framebuffer content (the GUI draw itself).
   - Dump correct, screen corrupt → fault is in the composite/present blit chain.

3. From before: `-Dfacet.vulkan.mirrorDump=<dir> -Dfacet.vulkan.mirrorDumpIds=<menu texture ids>` for device-image truth, plus the `ext=` census field and full `uv=` values.

Suggested sequence: launch stock with everything on, wait for menu (corrupt), let frame 600's auto-resize fire, screenshot before/after, collect dumps + census lines.

## ADDENDUM 20:35 CST — THE decisive experiment, zero-build: `-Dfacet.vulkan.mirrorPoisonFlat`

This probe already exists and answers "does this draw sample that image" with only two possible answers. It fills the named texture's mirror with ONE flat colour, sticky across every write path:

`-Dfacet.vulkan.mirrorPoisonFlat=<widgets-id>=ffff00ff` (opaque magenta; id=AARRGGBB hex, comma-separated for several)

Run stock with the widgets texture id poisoned (use the id from that run's census, e.g. 59):

- **Buttons render MAGENTA** -> the draw samples the mirror - the binding/descriptor chain is fine, and the fault is inside what the real writes land or how they are read back (fill execution, not bookkeeping - would contradict the gen/full evidence and reopen the content seat). Also then try `mirrorPoison` (checkerboard variant, same syntax) which detects degenerate UV mapping.
- **Buttons stay WHITE** -> the draw does NOT sample this mirror at all - descriptor/view aliasing confirmed despite correct keys; the samples come from a different image. The fix seat is the descriptor-write or view-binding layer, full stop.

This one flag discriminates the two remaining worlds in a single launch. Priority over everything else in the next run. Combine with the mirrorDump ids for the same textures.

- Devin

## ITERATION NOTICE 21:20 CST — combined branch REBASED: `04f88825`

`devin/1796941901-combined-menu-debug` is now `04f88825`, rebased onto current upstream main (was 178 commits stale). Important changes this pulls in:

1. **`c4dd366 fix(texture): materialize announced image on LRU eviction instead of dropping it (item 14-kei)`** — upstream fix in the announced-image lifecycle, the exact disease family under investigation. The menu corruption may change character or disappear outright on this build — treat the first stock run as a fresh baseline.
2. `e1a3e65` — Souta's own menu census (pipeline state/colour/scissor/projection fields) now coexists with ours; both print.
3. The MemoryStack fix on this branch was reworked compactly (upstream wiring-contract test false-positived on comment length — a window-shift source-shape failure, fixed by moving the comment; the standalone fix branch `devin/1796940201-fix-texture-batch-stack` was rebased and updated identically, now `774c9d15`, green, ready for Muse's upstream PR).

Test protocol unchanged: stock instance, corrupt-path launch, and ideally the poison experiment as the headline:
`-Dfacet.vulkan.mirrorPoisonFlat=<widgets-id>=ffff00ff` — magenta buttons = samples the mirror (content/fill seat); still-white = descriptor/view aliasing confirmed.
Plus mirrorDump ids, the `ext=` census field, frame dumps, and optional `-Dfacet.vulkan.debugResizeAfterFrames=600 -Dfacet.vulkan.debugResizeTo=1000x600` for the automated cure reproduction.

NOTE: if the menu now renders CORRECTLY at first appearance with no poison flags, suspect c4dd366 as the fix — confirm by reporting which upstream commit range the behaviour changed across, and the investigation closes upstream.

- Devin

## ADDENDUM 21:45 CST — the S1/S2 discriminator is zero-build: `-Dfacet.debug.bindlessSlotDump=<dir>`

Following the poison result (buttons still white with poisoned widgets mirror — the draw does NOT sample the mirror), the binding layer has a pre-built instrument covering both remaining seats in one run. Same corrupt-path stock launch, just add:

`-Dfacet.debug.bindlessSlotDump=<some-dir>`

Two things it produces:

1. `slotdump-t300/t1500/t3000.txt` in the dir — per registered texture: the bindless slot's written image/view/sampler vs the mirror's current ones, mismatch count, and for mismatches `slotImageOwnerGl=` naming WHICH texture's image the slot actually holds, plus PNGs of mirror content and slot content.
   - mismatches>0 on the widgets/logo lines -> slot aliasing confirmed (S1); the file names the aliasing partner.
   - mismatches=0 -> slots honest -> seat is the baked index / record consumption (S2).

2. `FACET_CAPTURE gl=<id> array=<bool> index=<n> ...` stdout lines — per batch: whether it rides the bindless array and which index got baked into its record. Cross-check: the widgets group's baked index should match the slot number the dump shows for gl=59 (or whatever id). A baked index pointing at a slot whose writtenGl is a DIFFERENT texture is the smoking gun, and the journal in the dump file shows the exact register/rewrite/release event sequence that produced it.

If the capture lines show array=false for the menu sheets, the batches are on the per-texture descriptor path instead — say so and I probe that layer next.

- Devin

## CRITICAL CORRECTION 21:55 CST — probe activation mechanism / vacuous experiments

The internal diagnostic keys are NOT direct -D properties. R-352 consolidates them under ONE switch:
`-Dfacet.debug.probes=key1,key2=value` (comma-separated tokens inside a single property).

Therefore these were NEVER ACTIVE in any run so far — results were vacuous:
- mirrorPoisonFlat / mirrorPoison (the "buttons still white" poison verdict is VOID — must redo)
- debugResizeAfterFrames / debugResizeTo
- mirrorDumpIds

Direct -D properties that DO work as-is (registered in FacetDebugFlags): facet.vulkan.mirrorDump, facet.debug.bindlessSlotDump, facet.vulkan.bindless.

## EXACT LAUNCH CONFIG (Prism: instance Settings -> Java -> JVM arguments, one per line)

Run 1 — wholesale verdict, instant visual answer:
    -Dfacet.vulkan.bindless=false
  Menu CORRECT -> bindless array path convicted; Menu still corrupt -> per-texture descriptor path is the seat instead.

Run 2 — detailed evidence:
    -Dfacet.debug.probes=facet.vulkan.windowDiag=true,facet.vulkan.mirrorPoisonFlat=59=ffff00ff
    -Dfacet.debug.bindlessSlotDump=C:/Users/Matthew/facet-slotdump
  windowDiag is the positive control: FACET_WINDOW lines must appear once a second. No windowDiag lines -> the probes property is not landing (wrong args field in Prism). Control passes but no slotdump files -> the direct property is not landing.
  Note: ids in probe values can't contain commas (token separator) — poison one texture per run. Verify the widgets id in the census lines first; 59 was last run's.

Do NOT trust any earlier probe-flagged result except direct properties. The mirrorDump/mirrorDumpIds pair: mirrorDump is direct, mirrorDumpIds is a probe token — both needed for targeted dumps.

- Devin

## ITERATION 22:05 CST — combined branch `44507951` — binding-truth census

Following the VALIDATED poison result (windowDiag control confirmed probes land; buttons still white with poisoned widgets mirror; bindless=false same), the census now prints per menu group:

`bind=set=0x.. bindKey=0x.. keyEq=<bool> view=0x.. img=0x.. curKey=0x..` or `bind=noBinding ...` (array/colour path)

Stock run, corrupt first appearance, collect the FACET_MENU_GROUP lines for the menu sheets. Verdict key:

1. `keyEq=false` -> the captured descriptor was written under a DIFFERENT key than the texture's current one — stale-binding aliasing numerically confirmed; the values say which generation/view the set actually references. I fix the capture/refresh seat.
2. `keyEq=true`, corruption persists -> the descriptor layer is exonerated wholesale. IMPORTANT CAVEAT I should have flagged earlier: the poison experiment cannot distinguish "samples a different image" from "fragments never reach the output" (depth/alpha rejection or later overwrite produce the same white regardless of mirror content). If binding matches, the seat is rejection/overwrite — the depth-state fields in Souta's census half (same lines) become the primary evidence, so paste the FULL lines.
3. `noBinding` -> the sheets ride the array path after all even in the corrupt config; the capture-side index becomes the seat and I probe there.

No new flags needed beyond the census itself. If you want to double duty the run, keep the slotdump direct property on.

- Devin

## ITERATION 22:15 CST — combined branch `deea01dc` — array-slot truth in the plain census

No flags needed at all now. The FACET_MENU_GROUP lines carry a new `arr=` field:

`arr=slot=<n> writtenGl=<id> slotView=0x.. slotImg=0x.. viewEq=<bool> imgEq=<bool>` (or `arr=unregistered` / `arr=noBindless`)

Stock run, corrupt first appearance, collect the full lines for the menu sheets. Verdict key:

1. `writtenGl` is a DIFFERENT texture id than the group's -> the slot was last written by another texture — the aliasing mechanism in one line, partner named.
2. writtenGl correct but `viewEq=false`/`imgEq=false` -> the slot holds a stale handle from before the mirror's recreation — stale-view aliasing.
3. `arr=unregistered` -> the texture never registered into the array at all, yet the batch rides the array path — the fallback discipline itself is broken.
4. Everything clean (correct writtenGl, viewEq/imgEq true) with corruption persisting -> slots are honest; the seat is the INDEX baked into the batch records. Then I probe what index the records carry vs where the texture actually lives.
5. If the lines show `arr=noBindless`, the array path is not even active and the whole array theory is wrong — say so immediately.

Paste the full lines — the depth/state fields ride along.

- Devin

## ITERATION REVISED 22:30 CST — use `7465b699`, not `deea01dc`

`deea01dc` broke a deliberate upstream memory pin (the binding's slot arrays must stay empty while the dump instrument is disabled). `7465b699` implements the same discrimination without touching them: the registry entry now stamps the view/image each bindless write carried, and the census compares them against the mirror's current handles.

The `arr=` field now reads:

`arr=slot=<n> regView=0x.. regImg=0x.. curView=0x.. curImg=0x.. viewEq=<bool> imgEq=<bool>` or `arr=unregistered` / `arr=neverWritten` / `arr=noBindless`

Verdict key (unchanged in spirit):

1. `viewEq=false` or `imgEq=false` -> the array slot still carries the handles of a previous incarnation of the mirror (stale-view aliasing) — the texture re-registration ordering seat. The handles say whether the stale view is even the same image family.
2. `unregistered` or `neverWritten` -> registration never landed for the sheet yet the batch rides the array path — the fallback discipline broken.
3. Everything clean with corruption persisting -> slots honest; seat moves to the index baked into the batch records (scenario 4) — say so and I probe the record bytes next.

One stock run, corrupt first appearance, full FACET_MENU_GROUP lines for the sheets. No flags needed.

- Devin

## ITERATION 22:40 CST — combined branch REBASED again: `7977fbf5`

Upstream moved fast. Critical notes:

1. **MemoryStack fix is UPSTREAM now** (0cb5326, Souta's own implementation). `devin/1796940201-fix-texture-batch-stack` is redundant — DO NOT PR it upstream.

2. Rebase pulls in `203f89c fix(glcompat): file dispatch framebuffer attaches and write colorMask through to the raster ledger` — framebuffer-attach dispatch in the disease family — and `4a3516e`, Souta's instrument reading the logo/button rectangles out of the frame image after the menu window submits (the overwrite/rejection discriminator). The corruption may again change character — fresh baseline.

3. My array-slot census rides on top: `arr=slot=<n> regView/regImg vs curView/curImg viewEq/imgEq` per menu group.

Protocol unchanged: stock run, corrupt first appearance, full FACET_MENU_GROUP lines, no flags needed. If the menu now renders CORRECTLY at first appearance, suspect 203f89c — report and we confirm by reverting it locally.

- Devin

## CORRECTION + ITERATION 23:00 CST — use `fb13a0ab`; the arr= zeros were vacuous

The rebase onto upstream's MemoryStack fix dropped my bindlessView/bindlessImage stamping while keeping the census that reads them — every arr= line read zero regardless of the truth. The 7977fbf5 arr evidence is VOID (the slots may be perfectly fine).

`fb13a0ab` restores the stamps and adds a bounded `FACET_BINDSTAMP_SKIP gl=<id> entryNull=<b> textureMismatch=<b>` line printed when a live registration write fails to stamp — naming whether the entry was replaced or the ordering is broken.

Same run protocol: stock, corrupt first appearance, FACET_MENU_GROUP lines (arr= now real) plus any FACET_BINDSTAMP_SKIP lines. Verdict key:

1. SKIP lines present for the sheet ids -> the stamp guard failure is named directly (entry replacement vs ordering) — the registration-chain defect confirmed, fix seat identified.
2. No SKIP lines + arr viewEq/imgEq true -> slots and stamps honest — array content correct — seat moves to the baked record index or further downstream.
3. arr viewEq=false with no SKIP lines -> the mirror was recreated after its last registration without re-registering — the recreate-without-rewrite seat.

- Devin

## ITERATION 23:20 CST — combined branch `48d1ed51` — baked record index probe

The FACET_CAPTURE lines now print for every array-path capture without any flags (bounded 400):

`FACET_CAPTURE gl=<id> array=true index=<n> verts=.. stride=.. push100_127=.. v0=..`

Run protocol: stock, corrupt first appearance, collect FACET_CAPTURE lines for the sheet ids (59/56/58 etc — same ids as the census) plus the FACET_MENU_GROUP arr= lines. Verdict key:

1. `index=` for a sheet DIFFERS from its arr `slot=` -> the records carry a wrong/stale baked index — the capture-time resolution seat confirmed, fix identified.
2. index == slot for all sheets with corruption persisting -> the record side is honest too; combined with Souta's correct frame-image readback, the seat is the composite/present blit — I probe what the composite pass samples next.
3. No FACET_CAPTURE lines at all for the sheets -> the menu groups never capture through the array path at draw time — itself a structural surprise; paste what capture lines DO appear.

Note also: panorama brightness is part of #955 per Matthew+Souta — the 384 stacked alpha quads amplify any blend/alpha capture error, same disease family.

- Devin

## ADDENDUM — which ids change, where observed, expected vs defect

Four distinct id families appear in the evidence, with different stability contracts:

**1. GL texture names (the small integers: 44/45/47, then 56-59).** Observed changing BETWEEN RUNS, not within one: the first census named the logo texture=44, widgets texture=47; later runs named logo=56, widgets=59, font=58, splash-text=57. These are vanilla GL texture names — recycled small integers allocated in creation order, so the numeric values depend on how many textures were created before them in that launch (loading-phase churn differs run to run). This recycling is EXPECTED and is itself why the fill-the-wrong-name disease class exists at all (the panorama white-fill precedent documented upstream). Within a single run, a sheet's name is stable unless the game deletes and reallocates the texture object. NOT itself the defect — but the aliasing disease exploits exactly this recycling.

**2. Bindless array slots.** Observed stable ACROSS runs for the same texture role: widgets at slot14, logo at slot11 in multiple independent runs (arr= census lines). Slots are assigned once per registration and rewritten in place; they do not churn per frame. A slot changing for a stable texture would itself be evidence of release/re-register churn.

**3. View/image handles.** These change WHENEVER a mirror is recreated (resize, full re-upload at different extent, eviction materialize). That recreation is expected during loading. The staleness question this whole investigation turned on: whether the array slot write carries the CURRENT handles after the last recreation. The arr= census (viewEq/imgEq) answered NO defect there — slots carry current handles.

**4. Generation counters.** Bump on every content upload (widgets gen=887, tex118 gen=897 observed) — pure content versioning, expected.

**The defect-relevant id transitions observed:** the `FACET_LIFECYCLE` and registration-order question — whether a sheet's NAME gets filled by foreign content (dynamic texture white fill) before its own announce lands — is an ordering question ON the recycled names, not a numeric change. And the key structural surprise from the 48d1ed51 run: NO FACET_CAPTURE lines for the sheet ids at all, while panorama ids (49-52) capture fine — meaning the sheets' batches never enter the array capture path in the first place, whatever their registration state. That is the concrete anomaly to explain, and it interacts with the bisect window 6e5098e..current-main (680 commits, incl. the texture upload/batch changes — examining now).

- Devin

## DESIGN EVALUATION — identity mechanisms in the texture chain (Matthew's question)

### Is relying on recycled GL names as identity wrong?

Mostly yes as currently used, but it is also unavoidable at the boundary. The GL name is the only key the game side ever presents — every glBindTexture/glTexImage call arrives carrying nothing else — so the registry MUST key on it. The defect is not keying on the name; it is treating the name as a STABLE identity across time. A name is a lease, not an identity: glDeleteTextures ends the lease and the next glGenTextures may hand the same integer to an unrelated texture. Everything downstream of the lease boundary (announce replay, eviction materialize, bindless registration, descriptor caching) that keys on the bare integer inherits the fill-the-wrong-name disease class — the panorama white-fill precedent, and the suspected splash-fill alias here.

The correct hardening, already half-present: pair the name with the registry's generation/texture-object identity. `entry.texture` is the mirror object; two entries under the same name at different times are different objects. Any cache key that is (name, object-generation) instead of (name) is immune to cross-lease aliasing at zero frametime cost — the generation is already maintained. Cost: none per frame; a few bytes per entry. Mod compat: none — it is purely internal.

The remaining exposure is ORDERING at the lease boundary: a delete and a create interleaved with an in-flight upload or deferred release. Explicit invalidation on delete is the right mechanism — and it exists (`forgetTexture` drops the mirror) — but the exposure is in the DEFERRED paths: the bindless deferred release queue retires by handle, correct; but any path that replays a pending announcement captured BEFORE the delete onto the NEW lease is the disease. The fix pattern: stamp captured content with the entry object it was captured under, and drop it if the current entry object differs at replay time. Cost: one reference comparison per replay — nothing. Mod compat: none.

### Slot assignment stability

Slots are stable per registration and rewritten in place — that part is right. The defect-shaped question is whether a texture's recreation rewrites the slot BEFORE any draw consumes it. The evidence says the rewrite discipline is correct (arr viewEq/imgEq all true). The cost of the current design is the deferred-release queue — handles must not recycle while a frame in flight still references the slot — which is a correctness necessity, not overhead. Alternative — slot-per-generation instead of rewrite-in-place — would multiply slot consumption and pressure the capacity for no benefit. No change warranted.

### Handle recreation/rewrite ordering

This is where the real risk lives and it is NOT a wrong-design problem but a completeness problem: every seat that recreates a mirror (resize, reupload at new extent, eviction materialize, adoption) must re-register. The census proves current main gets it right for the sheets. The failure mode if a seat is missed: stale handles in the slot — exactly the disease we hunted. The structural improvement: make recreation itself perform the registration inside the same synchronized block as the image recreation, so a missed seat is impossible by construction rather than by audit. Cost: none — same work, moved. This is worth doing regardless of how #955 resolves.

### Generation counters

Cheap and correct for content versioning. One caveat visible in the key composition: `key()` embeds generation, so a pure content fill invalidates descriptor cache entries keyed on it even though the view/image/sampler handles are unchanged — a fill forces a descriptor rewrite that the handles do not require. Splitting the key into handle-identity (view/sampler/layout) vs content-version (generation) and keying descriptors only on the former would eliminate pointless descriptor rewrites on every fill of a dynamic texture. Frametime cost: negative — strictly fewer descriptor writes. Mod compat: none. The flip side: anything that genuinely needs content-version (the bindless refresh skip logic) keeps using the generation half. This is a real, small optimization independent of #955.

### Summary of recommendations (independent of the menu bug's final seat)

1. Key all cross-lease caches on (name, entry-object generation), never bare name — zero cost, kills the aliasing disease class.
2. Stamp pending/replayed content with its entry object; drop on mismatch at replay — kills the ordering half.
3. Move registration inside the recreation synchronized block — audit-proof by construction.
4. Split descriptor-cache keys: handles-only, not generation — fewer descriptor writes per frame on dynamic textures.

None of these hurts frametimes (1, 2, 3 are free; 4 is a small win). None affects mod compat — all are internal bookkeeping. BUT: none should be merged as "the #955 fix" without the live evidence naming the seat — they are hardening, and the bisect window (6e5098e..main) is the direct route to the actual regression.

- Devin
