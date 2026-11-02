# Agent guide: rustvulkan

Cleanroom 1.12.2 mod (Java 25, FFM) + Rust/wgpu Vulkan renderer (`native/`). Read
`docs/STATUS.md` first (current state, gotchas), `docs/PLAN.md` for milestones.

- Shell: the default bash is WSL; use PowerShell for Windows tooling (gradle, cargo, Prism).
- Build + deploy + launch + print logs: `.\dev-run.ps1` (`-NoLaunch`, `-WaitSeconds N`,
  `-Instance stock|wide-ids`). Must keep working on both stock Cleanroom and the wide-IDs build.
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
