# Agent guide: rustvulkan

Cleanroom 1.12.2 mod (Java 25, FFM) + Rust/wgpu Vulkan renderer (`native/`). Read
`docs/STATUS.md` first (current state, gotchas), `docs/PLAN.md` for milestones.

- Shell: the default bash is WSL; use PowerShell for Windows tooling (gradle, cargo, Prism).
- Build + deploy + launch + print logs: `.\dev-run.ps1` (`-NoLaunch`, `-WaitSeconds N`,
  `-Instance wide-ids|stock`). Test on the wide-IDs build (default); stock Cleanroom is not a
  target for now (Matthew, 2026-11-02), but keep the code layout-agnostic where it's free.
- Prism runs one copy of an instance at a time; `-l` is silently ignored while it's open.
- Rust tests / lint: `cd native; cargo test --release; cargo clippy --release --all-targets`.
- Screenshots of the running game + debug window: `powershell.exe -File tools\screenshot.ps1`
  (Windows PowerShell 5.1), output in `%TEMP%\rv-game.png` / `rv-debug.png`.
- Game stderr is only in the Prism console (dev-run prints it); native logs in
  `<instance>\minecraft\logs\rustvulkan.log`.
- Use the latest stable toolchain, edition and crate versions (Matthew's preference); no betas.
- Cross-language contracts — change both sides together: block packing bits (`WorldFeed.java` ↔
  `world.rs`), feed record format/tags (`FeedBuffer.java` ↔ `protocol.rs`), camera struct layout
  (`NativeRender.CAMERA_LAYOUT` ↔ `camera.rs`).
- Keep FFI crossings coarse: shared memory for per-frame state, batched records for events.
