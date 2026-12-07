# baseline に採らない案（却下表）

理由つきで却下された案の一覧。同じ案が再提案されたときの一次回答として置く。却下理由は実測・契約
ベースで書かれているものだけを載せる。再入には、理由側の前提が崩れたことを示す実測が要る。

出典は 0.3 以前に削除された `docs/performance_plan.md` §7（2026-10-28 削除）。現行の棄却済み項目
（実装単位のもの）は [plan.md](<plan.md>) の「棄却済み」が正本で、ここは設計・方針単位の却下を扱う。

| 案 | 理由 / 扱い |
|---|---|
| mesh shader 経路を baseline より先行させる | baseline の draw / transfer / allocator が先。mesh shader の参照実装は Nvidium（NVIDIA 専用・GL）ではなく **Meshelium**（Vulkan・cross-vendor `VK_EXT_mesh_shader`・LGPL-3.0）を採る（2026-10-25 利用者指示）。UHD 630 は mesh shader を持たないため、採る場合も RX 6400 等での任意経路に留め、indirect baseline を残す。mesh shader を必須にしないのは [minimum-capabilities.md](<minimum-capabilities.md>) の契約でもある |
| 現行 Sodium source を rename / 翻訳して取り込む | license 境界を消せない。固定 Celeritas と独立実装を基準にする |
| 汎用 GL→VK、Zink 組込み、Angelica の FFP / GLSM を丸ごと移植 | native semantic pass の目標と異なる（Zink の扱いは [mod-compatibility.md](<mod-compatibility.md>) の「Not supported, and why」にもある） |
| 共存のため旧 renderer / bridge を製品経路に残す | 他レンダリング最適化 mod の共存を捨てる方針に反する |
| HUD 全体を 20 Hz 更新、entity / particle の tick skip、particle spawn 間引き | responsiveness / event / animation / ゲーム動作が変わる |
| 葉の hollow 化、雲 / 天候 / fog / glint / lighting の省略、距離減少 | 同じ画の性能改善ではない |
| 全 opaque / translucent / GUI を material 順へ一括 sort | 透明順、overlay、event、GUI paint 順を壊す |
| greedy meshing を全 mod quad に適用 | UV repetition、AO / light / color variation、custom model の同一性を証明できない。将来検討は限定材料の独立研究としてのみ |
| depth prepass / OIT / Hi-Z / async compute の無条件既定化 | extra passes、VRAM、bandwidth、同期の費用が弱い GPU で逆効果になり得る |
| あらゆる model loader / Forge callback の off-thread 化 | thread affinity / event 順 / mod side effect を破壊する |
| 描画が欠けている fixture、stub identity、60 Hz の表示周期から倍率を算出する | workload・GPU・render cost の証拠にならない |
| budget 延長 / timeout 延長 / 定数変更の反復を性能進捗とすること | 正味の費用や根因を減らした証拠がない |
| pipeline 数 / cache size / frames in flight を増やせるだけ増やす | memory pressure、compile hitch、input latency と引換えになる |
