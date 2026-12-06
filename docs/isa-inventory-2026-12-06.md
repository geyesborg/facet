# ISA 棚卸し R2 — ドライバ env 配線＋リリース単位棚卸し記録（q-facet-v040-0303）

レーン: r2-isa-env-1206 / 2026-12-06
原典: `INSTRUMENTS-1206-2026-12-06.md` §3・残件 R2、`ISA-LEVER-INVENTORY-BY-NEON-2026-12-05.md`（前回棚卸し）、Facet main tip `7308cc6093171c8a64cf2d99a4f6717d5443fa70`（git ls-remote 実測、本レーン開始時）

## 配線（実装済み）

- 対象: `~/workspace/lane-tools/leg-run` に `--isa` を追加した。lane-tools は git 管理外のため、成果物は本ファイル＋同ツールの実ファイル＋単体テストが正本。
- 形: leg-run が fixture 側ドライバ（PC: `run_leg_once.py` / agera: `run_leg.py`）の起動コマンドへ env 接頭辞を付ける。JVM 引数（relauncher args）ではドライバ env は渡せない（INSTRUMENTS-1206 §3）ため、ドライバプロセスの env として渡し、子 JVM が継承する形が唯一の配線。
  - RX 6400（`--gpu rx` または radeon ICD）: `RADV_DEBUG=shaders`、`RADV_DEBUG_FILE=<instance>/isa-dump/radv-shaders.log`
  - Intel ANV（`--gpu uhd` / intel ICD / agera=HD 620）: `INTEL_DEBUG=fs`、`INTEL_DEBUG_FILE=<instance>/isa-dump/intel-fs.log`
  - GPU 種別を判定できない場合は黙って env 無しで走らせず、起動前にエラーで止める（棚卸しの顔をした通常 leg を防ぐ）。ctm ドライバは未対応として明示エラー。
- 回収: run 後に `<instance>/isa-dump/` のファイル一覧（名前・bytes）を summary.json の `isa_dump_files` へ記録し、tar を evidence dir の `isa-dump.tar` として保存する。summary.json の `isa` 節に driver・env・`speed_valid: false` を明記する（ダンプが提示経路と速度を変えるため、その run の速度数値は判定に使わない。LEG-PROTOCOL の速度純度と同型）。
- 検証: `python3 -m py_compile leg-run` 合格、`tests/test_isa_env.py`（新規: RADV/ANV 判定・ICD 経由判定・判定不能=None・接頭辞形）合格、既存 `tests/test_preserved_guard.py` 合格、`leg-run --help` に `--isa` 表示を確認。実走での env 到達確認は初回棚卸し leg（後継項目）で行う — fixture 両スロットは G4 再測チェーン占有中のため本レーンでは回していない。

## リリース単位棚卸し（v0.4.0・初回記録）

前回棚卸し（2026-12-05、Neon 実機計測）の確定値を、本リリースの棚卸しベースラインとして転記する。新規実測ではない（出所は下記のとおり明記する）。

| GPU / ドライバ | 手段 | 結果（原典: ISA-LEVER-INVENTORY-BY-NEON-2026-12-05.md） |
|---|---|---|
| UHD 630 / Intel ANV | `INTEL_DEBUG=fs`、Complementary | 主要 FS が軒並み SIMD8。スピル実測: 478 spills:1198 fills（17,126 insns）、827:357（15,862 insns）、46:56（5,709 insns）。GRF 128 |
| RX 6400 / RADV ACO | `RADV_DEBUG=shaders`、Complementary | 全 303 シェーダで scratch 0（スピル皆無）・Wave64。例: terrain MAIN_SOLID FS 11,145 insns / max_v=95 / scr=0、MAIN_CUTOUT FS 11,092 / 127 / 0、gbuffers_water FS 4,265 / 167 / 0 |
| 両 GPU | vulkaninfo | shaderFloat16 = true（両方） |

読み: スピル／SIMD 幅の座は UHD 側 FS のレジスタ圧迫に集中し、RX 側にスピル座は無い（FP16-PACK-2026-12-06 の前提と一致）。

## リリースごとの手順（恒常形）

1. リリース単位で棚卸し leg を GPU ごとに1本: `leg-run --via pc --gpu uhd|rx --isa ...`（agera は `--via agera --isa` で ANV 形）。場面は Complementary を正とする（前回と同条件で比較可能にする）。
2. summary.json の `isa_dump_files` と `isa-dump.tar` を証拠とし、本ファイル形式でリリースごとに記録を残す（スピル回数・SIMD 幅・scratch 有無の表）。
3. 速度 leg とは分ける（`--isa` の run は速度判定に使わない）。

## 残件

- 初回棚卸し leg の実走（env 到達＋ダンプ回収の実証、UHD/RX 各1本）: fixture 空き待ちの後継項目として起票する。
