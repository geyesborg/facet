# Chat history — Rust/Vulkan Cleanroom mod (Devin session, 2026-11-01/02)

Session: https://app.devin.ai/sessions/b3959ccb366d42b28a241e885aa647af

Messages are reproduced as exchanged. Between messages Devin was running
builds, reading Cleanroom source, and editing files; those working steps are
summarised in *[brackets]*.

---

**Matthew:** is there anyway we could build minecraft in rust and it be tweated like a mod or something?

**Devin:** Yeah, there are a few ways to skin this — depends what you mean by "treated like a mod":

1. A Rust rewrite that IS the game — this already exists: mc-rs (haunterdev/mc-rs, which you've forked). It's Minecraft 1.12.2 built from scratch in Rust/Bevy — no JVM at all. Downside: it's a separate game, not a mod. Java/Forge/Cleanroom mods can't run on it since there's no Java to load them.
2. A Java mod that's mostly Rust under the hood — the practical "treated like a mod" path. You'd ship a normal Cleanroom/Forge jar, but it's a thin Java shim that loads a Rust .dll/.so via JNI and delegates the heavy work to Rust. To Prism, Cleanroom, and other mods it looks and loads exactly like a normal mod. Cost: the JNI boundary.
3. Port individual Rust crates into a Java mod — the incremental version of #2.

If the dream is "the whole game in Rust but still loads Forge mods" — that's basically reimplementing a JVM or shipping one inside Rust, not realistic. #2 gets you 90% of the vibe though.

---

**Matthew:** going over jni could it be a lot more performant than java?

**Devin:** It can be, but only if you design around the JNI boundary — the overhead is in the crossing, not Rust itself.

Where Rust wins: no GC, memory layout control, SIMD/codegen, no bounds checks in release — typically 1.2-3x on numeric hot loops, more on memory-heavy workloads.

Where it loses: each JNI call costs ~10-100ns+ plus marshaling. Call Rust per-block or per-entity and you lose everything. Rule: coarse calls, fat buffers. Upcalls (Rust → Java) are even more expensive — design so Rust pulls data in bulk at call time.

Sweet spots: mesh building, light propagation, occlusion culling, worldgen — call once per section/chunk with a big buffer.

Since Cleanroom targets modern JVMs, use the FFM API (`java.lang.foreign`, Java 22+) instead of classic JNI — much cheaper calls and no JNI glue.

---

**Matthew:** and could you keep rewriting java stuff in rust so you could do less and less jni calls?

**Devin:** Yes — that's exactly the right mental model. It's the "strangler fig" pattern: each piece you port lets Rust call other Rust natively, so whole pipelines collapse into a single JNI call. If worldgen, lighting and meshing are all in Rust, Java calls once per chunk and everything in between runs native with zero crossings.

Where it converges: the Java layer shrinks to glue that must exist on the JVM side — Forge registration/event handlers, anything touching `net.minecraft.*` objects, mixins.

The catch: the boundary doesn't disappear, it moves to wherever Rust needs Minecraft state. Handle that by bulk-snapshotting: a Rust-side world mirror. Keep going far enough and you approach "Minecraft in Rust with a Java shell" — which keeps Forge compat as long as Java still runs. Rule stays: fewer, fatter calls.

---

**Matthew:** every time a block update or a lighting update happens do you have to use that jni call again

**Devin:** The update originates on the Java side so it has to cross eventually — but you don't cross per update. You queue them: Java appends each change to a shared buffer; once per tick (or when a section needs re-meshing) Java makes one call "here are the 847 queued updates"; Rust applies them to its own copy of the world, re-propagates lighting, rebuilds meshes — all in native memory.

Especially good for lighting: the cascade from one block change never touches Java if Rust owns the light data. Constraint: Rust has to own the data it operates on — a Rust-side mirror of block states and light, kept in sync by the update stream.

---

**Matthew:** so you have to keep syncs does that make things complcated?

**Devin:** Yes — that's the honest cost, and where most of the engineering effort lives. Manageable because: Java stays the source of truth (Rust's copy is a cache; resync on drift, never two writers); scope aggressively (mirror only what Rust reads); chunk load/unload is easy (send whole sections).

Where it bites: updates you didn't hook (explosions, pistons, fluids, mods writing chunks directly), ordering, and drift is invisible by default — add dev-mode checksums of Rust vs Java sections.

It's a known kind of complicated: a bounded tax paid once at the boundary vs the unbounded tax of per-call crossings.

---

**Matthew:** can we do rendering in rust like vulkan?

**Devin:** Yes — three distinct ways:

1. Rust builds, Java draws — Rust does culling/meshing/light, hands vertex buffers back, Java submits via OpenGL. ~80% of the benefit since most of MC's render cost is CPU-side.
2. Rust draws too, still OpenGL — Rust calls GL directly inside Minecraft's existing GL context. Native-speed submission, no interop pain.
3. Rust + Vulkan owning the window — the full one. wgpu/ash are mature. But the renderer needs the swapchain, so Minecraft's GL can't also own it: either GL↔VK interop (fragile) or Vulkan owns everything and Java becomes logic/input/world-data only.

The catch with #3: vanilla splits rendering across tons of GL passes; Vulkan-ing everything means reimplementing the entire render pipeline. Vulkan's headline win (lower CPU overhead per draw) matters less in MC than in most games because the CPU cost lives in producing geometry, which Rust fixes regardless of API.

---

**Matthew:** can we do option 3 as a mod using cleanroom?

**Devin:** Yes — a Cleanroom mod is a fine delivery vehicle. A mod is just a jar that runs code at startup; nothing stops it loading a Rust native lib, grabbing the window handle, and taking over presentation. VulkanMod (Fabric) proves the concept.

Shape: Java shim (entrypoint + mixins intercepting `EntityRenderer`/`RenderGlobal`, capture the window handle) · Rust lib (owns Vulkan instance/surface/swapchain, receives the world-data stream, renders) · Java keeps game logic, tick loop, input, registries, networking.

Hard fork: (A) reimplement everything in Vulkan (VulkanMod's approach), or (B) GL keeps drawing offscreen and Vulkan composites it (keeps mod compat, costs a transfer per frame).

1.12.2 wrinkle: the vanilla render path is old fixed-function GL — uglier to intercept. Honest scope: a renderer rewrite, the biggest of the three options.

---

**Matthew:** plan it out reimplement everyting in rust/vulkan as a mod right now cleanroom is using sdl does sdl work in rust?

**Devin:** On it — I'll verify the SDL detail on Cleanroom's side and write up the full plan as a doc.

*[Devin read Cleanroom's SDL code and wrote the plan — see PLAN.md.]*

**Devin:** Plan's attached. SDL works fine in Rust — mature `sdl3` crate, plain C ABI. Key function is `SDL_Vulkan_CreateSurface`.

One wrinkle: Cleanroom creates the SDL window Java-side, and SDL requires `SDL_WINDOW_VULKAN` to accept a Vulkan surface — which conflicts with `SDL_WINDOW_OPENGL`. Cleanest fix is a small Cleanroom patch: when a property is set, create the window with the Vulkan flag and skip GL context creation. Input stays untouched — Cleanroom already forwards SDL events into the LWJGL2 input path.

The plan covers: FFM instead of JNI (you're on Java 25), the batched world-mirror protocol, what Rust must reimplement (entity renderers are the schedule-eater), crate layout, mod-compat reality, and milestones — M1 is "mod loads native, takes SDL window, clears via Vulkan".

---

**Matthew:** yes start on it heres my instance for my mod testing for the mod use the cleanroom template
C:\Users\Matthew\AppData\Roaming\PrismLauncher\instances\1.12.2 Cleanroom-Rust-Vulkan Mod

**Devin:** Starting on M1: I'll find the Cleanroom mod template, scaffold the Rust native + Java shim, wire the SDL-window Vulkan patch, then check your PC's Prism instance for deployment.

*[Devin scaffolded the mod from CleanroomModTemplate into `C:\Users\Matthew\CascadeProjects\rustvulkan`, wrote the Rust cdylib (wgpu, Vulkan surface from the Win32 HWND, cycling clear colour), the FFM bridge `NativeRender`, the `swapBuffers` mixin, and the Gradle native bundling. Fixed: Cleanroom versioning needs a git repo (`git init` + commit); template licence check needs MIT; Rust compile errors (unused import, `depth_slice` not in wgpu 25); mixin AP needs `remap = false` for Cleanroom classes. First deploy: native loaded but the mixin never applied — the jar manifest lacked `MixinConfigs`. While debugging this Devin started reading the celeritas repo for how it registers mixins.]*

---

**Matthew:** stop looking at celeritas were making our own mod

**Devin:** Got it — no more celeritas digging. The manifest fix is nearly there: the raw jar has `MixinConfigs` but `reobfJar` (the artifact that gets deployed) rewrites the manifest and drops it. I'm wiring the attribute into reobfJar directly, then redeploying and relaunching.

*[Manifest fix landed in `build.gradle`. A stale jar was accidentally deployed once; caught by hash comparison. With the mixin finally applying, the first frame threw `WrongThreadException` — the FFM arena was confined to the client thread but `swapBuffers` first runs on the Forge splash thread. Fixed with `Arena.ofShared()`. Next launch the JVM crashed hard (`EXCEPTION_UNCAUGHT_CXX_EXCEPTION` inside `rustvulkan.dll` during `rv_init`) — a Rust panic crossing the FFI boundary.]*

---

**Matthew:** continue

**Devin:** Continuing — mixin now applies; I fixed an FFM thread-ownership crash (splash thread calls swap) and am relaunching to check the Vulkan attach.

*[Devin hardened the Rust side: `catch_unwind` around every export, numeric error codes, `rv_last_error`, wgpu uncaptured-error callback, validation scope around `surface.configure`. Java now logs the native error and stays on OpenGL instead of crashing.]*

**Devin:** Progress: the mixin now hooks the swap, the Rust lib loads, and the game no longer crashes. Native errors are caught and logged, and the game falls back to OpenGL if Vulkan fails. Vulkan isn't presenting yet: creating the swapchain fails with a wgpu "Validation Error". I'm adding the full error detail to the log to find out why. My guess is that the window is already claimed by the GL context.

*[Two more iterations: wgpu's `Display` only says "Validation Error" (the detail is in `description`, multi-line), and the true cause only appears via wgpu's `log` output — so Devin added a file logger (`logs/rustvulkan.log`). Result: `surface configuration failed: Native window is in use` = `VK_ERROR_NATIVE_WINDOW_IN_USE_KHR`.]*

**Devin:** I found the cause of the Vulkan failure: Windows/NVIDIA refuses to let Vulkan present to Cleanroom's window because the OpenGL context already owns it ("Native window is in use"). For now the game falls back to OpenGL and keeps running fine. Your PC checkout now writes a native log to `minecraft/logs/rustvulkan.log`.

Two ways to fix it:

A. Child window (my pick for M1). Rust creates a borderless child window that exactly covers the game window and presents Vulkan into it. Input passes through to SDL, and Cleanroom stays untouched. OpenGL keeps rendering as it does now, so `-Drustvulkan.disable=true` still works as an instant fallback. Cost: a little Win32 code and a dedicated thread for the child window's message loop.

B. Vulkan owns the real window. A mixin changes how Cleanroom creates the window so Vulkan gets the main window and OpenGL moves to a hidden window. The cleaner end state once Rust draws everything; riskier now because vanilla and the splash screen still rely on OpenGL.

---

**Matthew:** just patch cleanroom so we own the window

**Devin:** Going with B. I'll hook Cleanroom's SDL window creation from the mod (a mixin, so no separate Cleanroom build is needed) so the main window is created with the Vulkan flag and the GL context lives on a hidden window, then move the Vulkan surface to the real window and relaunch.

*[Devin disassembled the real Cleanroom 0.7.14 `Window$Builder.create()` and `Window` bytecode plus the lwjgl-sdl 3.4.3 descriptors to pin down exact mixin targets — recorded in STATUS.md under "The fix in progress".]*

---

**Matthew:** put what you have done so far and your chat history in a project folder in cascade projects on my machine

**Devin:** Will do. I'll put it in the existing project at `C:\Users\Matthew\CascadeProjects\rustvulkan` under a `docs\` folder: the architecture plan, a status/progress write-up of what's built and what failed and why, and the chat history. Then I'll go back to the window-ownership mixin.
