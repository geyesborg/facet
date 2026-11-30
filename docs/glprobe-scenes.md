# glprobe 場面カタログ（正本）

glprobe 汎用テストモッド化の場面カタログ。設計は
`GLPROBE-EVOLUTION-DESIGN-2026-11-30.md`（移行段階 0: 宣言→生成のみ。
移行段階 1: 上限のプロパティ化＋到達マーカー＋署名照準。いずれも
Facet 本体・プローブ mod・判定基準の意味論は無変更で、バンドルと場面の
版が「どの形で生成されるか」を記録する）。

- **正本はこの文書と `docs/glprobe-scenes.json`**（機械可読形。内容は同一で、
  変更は同じコミットで両方へ入れる）。
- leg パックは場面名を1つ宣言する。`stage_leg.py --scene <場面 id>` が
  場面定義とバンドルからノブ集合を生成し、両 config
  （`config/relauncher.json` の args と `validation-command.json`）へ書く。
  ノブの手書き両書きはしない。
- 生成の合成順: プロファイルのノブ < 場面のノブ < バンドルのノブ <
  `--knob` 上書き。バンドルの `requires` は未設定のキーだけを埋める
  （バンドルが必要とする保証であり、上書きではない）。
- staging 記録（`.leg-stage.json`）には場面 id・版、カタログ版、バンドル一覧、
  生成ノブ集合の sha256 と件数が残る。場面名＋版＋この sha で
  「どの leg がどの集合で走ったか」が再現できる。
- `--scene` を付けない staging は従来形（手書きプロファイル）のまま動く。
  並行運用可能で、従来形を壊さない。
- カタログに無い計器が要る場面は作らない。先に計器登録手続き
  （設計 §3.4: 実装→`docs/instruments.md` 索引→KNOB_PROPS 登録→バンドル更新）を
  通す。バンドル→計器の対応の `docs/instruments.md` 索引への統合は
  移行段階 1 以後の作業で、本カタログが段階 0 での対応表の置き場である。

## バンドル定義

バンドルは「その場面で判定に必要な読み出しの集合」の宣言であり、
中身は既存計器の有効化フラグ・行予算の組である（計器そのものは新設しない）。

| バンドル id | 計器 | 生成ノブ | requires | 備考 |
|---|---|---|---|---|
| `bundle-verify-core` | 終端 FACET_VERIFY census（恒常）・VUID・ハーネス JSON | なし | なし | 全場面の土台 |
| `bundle-drawuv`（版 2） | `facet.debug.glprobeDrawUv`（GlProbeDrawUvLog） | `glprobeDrawUv=true`・`glprobeDrawUvLimit=4096` | `logLinesPerTag=100000` | 段階 1 形: 行上限は `facet.debug.glprobeDrawUvLimit`（既定 512＝段階 1 以前の上限）で、初回の抑制行が `FACET_GLPROBE_DRAW_UV_CAP` を出す。総数が上限と同数でも「到達」と「偶然」を判別できる（設計 §4.2。段階 0 証明 run の 512 行が判別不能だった実例への処分）。バンドルは上限を 4096 へ上げる |
| `bundle-discriminator`（版 2） | `facet.debug.glprobeDiscriminator`・`facet.debug.ffpMatrixDump` | `glprobeDiscriminator=true`・`ffpMatrixDump=true`・`glprobeDiscriminatorCompileLimit=128`・`glprobeDiscriminatorPlaybackLimit=128`・`ffpMatrixDumpLimit=256` | `logLinesPerTag=100000` | 段階 1 形: 3つの内部上限（既定 32/32/64）は全てプロパティ化され、到達マーカー（`FACET_GLPROBE_LIST_COMPILE_CAP`／`FACET_GLPROBE_LIST_PLAYBACK_CAP`／`FACET_GLPROBE_FFP_MATRIX_CAP`）を持つ。窓ノブは依然として持たない。窓つき形は別バンドル `bundle-discriminator-window`（段階 0 §5-1 の裁定: 版上げバリアントとして登録し、土台を黙って書き換えない） |
| `bundle-discriminator-window`（版 1） | `facet.debug.ffpMatrixDumpFrame`・`facet.debug.ffpMatrixDumpFrames` | `ffpMatrixDumpFrame=0`・`ffpMatrixDumpFrames=1000000` | なし | `bundle-discriminator` の後に適用する窓つきバリアント。窓を実質全 run（フレーム 0〜1000000）に開き、行列ダンプは行上限だけで縛られる形にする。捕捉 tick から窓を導出する形が要る leg は、このバリアントの後の版で2ノブを狭める |
| `bundle-mirror`（版 2） | FACET_MIRROR_SOURCE 行・`facet.vulkan.mirrorDump`・`facet.debug.mirrorSourceWatch` | `mirrorDumpDir={run}/mirrordump`・`mirrorSourceLogLimit=4096`・`mirrorSourceWatch=2x2:*` | `logLinesPerTag=100000` | 段階 1 形: 上限は `facet.debug.mirrorSourceLogLimit`（既定 16＝目的行を埋もれさせた旧上限）＋到達マーカー `FACET_MIRROR_SOURCE_CAP`。照準は署名ベース: `mirrorSourceWatch=2x2:*` の fill は上限と dedup を越えて常時印字され、自 run のチェッカー id は読み側で `[glprobe] checker texture uploaded, id=N` とクロスチェックして束縛する。`mirrorDumpIds` は生成しない。GL 名は run ごとに非決定的で staging 時点では照準不能（設計 §4.1）であり、署名照準がその代替である |
| `bundle-fn-census` | `facet.debug.fnCensus` | `fnCensus=true` | なし | 段階 0 で KNOB_PROPS へ登録済み（設計 §3.4 手順 3） |

`{run}` は生成時に run dir の絶対パスへ展開される（frameDumpDir の自動導出と同型）。

## 場面定義

### probe-core7（場面・版 1・較正済み）

第1段 7 族提示の主場面。全 glprobe leg の基準形。

- ハーネス場面: `terrain`。世界: seed 12345678、worldType default、
  セーブ `saves/facet-validation`、時刻固定 6000。解像度 1280×720。
- 姿勢: プレイヤー (0.5, 100.0, 0.5)、yaw 270、pitch 20。
- プローブ: glprobe-1.0.0.jar（sha256 `cc90acba…`、ピン凍結）。
  族 0〜6 = イミディエイト赤／リスト緑／配列青／行列黄菱形／
  テクスチャ 2×2 チェッカー／プログラム マゼンタ／照会シアン＋glGet* 11 項目。
- 活性化: P キー、失敗時はチャット `/glprobe on`。成立確認は
  `[glprobe] scene ON` 行＋アンカー `base=(4.50, 101.00, 0.50) yaw=270.0` の一致。
- 物差し: バニラ GL 基準画像 `glprobe-baseline-scene3fix-tick300.png`
  （sha256 `9361ede0…`）。生産場面は `probe-core7-baseline`。
  #3 不在形の旧基準は歴史証拠としてのみ残る。
- バンドル: `bundle-verify-core`。
- 判定軸: 族色 census（完全一致画素数。物差しへの適用で既知値を再現できた
  場合のみ有効）、照会 11 項目＋GL_ERROR、終端 VERIFY census、VUID、
  活性化・アンカー・提示フレームの identity 束縛。
- 生成ノブ（15 件）: validation / scene=terrain / worldType=default /
  keepGui / minWorldFrames=5 / pinSections=64 / screenshotAtTick=300 /
  dumpPresentedImage / renderDistance=12 / cameraY=100 / cameraYaw=270 /
  cameraPitch=20 / holdUntilTick=420 / logLinesPerTag=100000 /
  fml.readTimeout=120（frameDumpDir は stage_leg が run dir から自動設定）。

### probe-core7-baseline（場面・版 1・較正済み）

`probe-core7` のバニラ GL 側（Facet 製品 jar を入れない）。物差しの生産と
検疫が仕事。定義要素は `probe-core7` を継承し、製品 jar が無い点だけが違う。

### probe-checker-focus（判定軸プロファイル・版 2・較正済み）

**新場面ではない。** `probe-core7` に対する判定軸プロファイル。
チェッカー系 leg は一度も別場面を作っていないという実態を形にしたもの。

- 継承: `probe-core7` の全定義。
- 追加バンドル: `bundle-drawuv`・`bundle-discriminator`。
- 判定軸: (1) DRAW_UV のチェッカー署名行すべてで bind0 が自 run の
  チェッカー id N（`[glprobe] checker texture uploaded, id=N`）と一致、
  (2) 正立提示フレームのチェッカー quad に純黒画素があり 2×2
  （白・黒・黒・白）の構造が見える、(3) NEAREST の硬いセル境界
  （中間グレーのランプが無い）、(4) 終端 VERIFY census（拒否 0）＋VUID 0。
- 段階 0 の出口証明（版 1 形）: 生成ノブ集合は、チェッカー再受理3
  （2026-11-30、agera）の手書き集合と完全一致した（論理 19 件、
  両 config へ各 37 エントリ）。版 2 形は段階 1 のバンドル版を解決する:
  追加は上限ノブのみ（glprobeDrawUvLimit=4096、
  glprobeDiscriminatorCompileLimit=128、glprobeDiscriminatorPlaybackLimit=128、
  ffpMatrixDumpLimit=256）で、上限を引き上げるだけで読み出しの意味論は
  変えない。

### probe-mirror-focus（判定軸プロファイル・版 2・未較正）

`probe-core7`＋`bundle-mirror`。bind 名違いと内容白化の分離専用。
前提条件だった移行段階 1（設計 §4.1）は着地済み: 自 run のチェッカー行は
`bundle-mirror` 版 2 の署名照準（`2x2:*`）で狙い、16 行キャップに埋もれない。
判定軸: (1) 自 run のチェッカー id についての FACET_MIRROR_SOURCE 行
（`watch=2x2:*` を持ち、`id=` が `[glprobe] checker texture uploaded, id=N`
の N と一致する 2×2 fill 行）、(2) ミラーダンプの内容と提示パターンの対応。

### probe-forge-stage2（場面・版 1・未較正・未実走）

第2段 6 族（TESR／Entity／IBakedModel／Hand／Item／GUI）。
glprobe-1.1.0.jar（sha256 `8b024e8b…`）。2026-11-29 に実装・ビルド済みだが
実走 leg は一度も無い。第2姿勢（第2段の列が画角に入る姿勢）は未確定で、
初回実走と較正は移行段階 2 の仕事。族 8・11 は時刻依存のため
判定軸は「在るか・形・色」で、画素完全一致にしない。

### probe-present-diag（判別バリアント・版 1）

提示像の喪失判別（frameDump 系列＋camera sweep）に一度だけ使われた
構成（2026-11-30）。定常場面とは区別して登録する。2回目の使用になったら
定常化か廃棄かを本体が裁定する（設計 §2.3 手順 5）。

## 新規場面の追加手続き（要約）

1. 本カタログ（MD＋JSON の両方）へ場面定義を追記する。定義に無い計器が
   必要なら、先に計器登録手続きを通す。
2. 基準捕捉を行い物差しを登録する。基準が取れない場面は「未較正」と
   明示して登録し、判定には使わない。
3. 同一条件の再走1回で、場面宣言だけで（手編集なしに）再現できることを
   確認する。
4. LEG-EVIDENCE-INDEX に場面の初出として行を残す。以後の leg は場面名で引く。
