# glprobe 場面カタログ（正本）

glprobe 汎用テストモッド化の場面カタログ。設計は
`GLPROBE-EVOLUTION-DESIGN-2026-11-30.md`（移行段階 0: 宣言→生成のみ。
移行段階 1: 上限のプロパティ化＋到達マーカー＋署名照準。いずれも
Facet 本体・プローブ mod・判定基準の意味論は無変更で、バンドルと場面の
版が「どの形で生成されるか」を記録する。移行段階 2: mod 側の場面定義
（glprobe 1.2.0 の `ProbeSceneDef`）。場面名が mod 内でも族集合を選び、
活性化時に場面名と族集合が申告行で出る。第1段の描画・アンカー・色は
バイト不変（ProbeScenes/ProbeState のクラスバイトが 1.1.0 と完全一致）。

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

### probe-core7（場面・版 2・較正済み）

第1段 7 族提示の主場面。全 glprobe leg の基準形。

- ハーネス場面: `terrain`。世界: seed 12345678、worldType default、
  セーブ `saves/facet-validation`、時刻固定 6000。解像度 1280×720。
- 姿勢: プレイヤー (0.5, 100.0, 0.5)、yaw 270、pitch 20。
- プローブ: glprobe-1.2.0.jar（sha256 `3eaf663d…`）。場面は mod 内でも
  定義され（`ProbeSceneDef`）、生成ノブ `glprobeScene=probe-core7` で選ぶ。
  族 0〜6 = イミディエイト赤／リスト緑／配列青／行列黄菱形／
  テクスチャ 2×2 チェッカー／プログラム マゼンタ／照会シアン＋glGet* 11 項目。
  凍結ピンの glprobe-1.0.0.jar（sha256 `cc90acba…`）は R-117 系の物差し
  として残る（再証明 leg は従来どおり 1.0.0 をピンする）。1.2.0 の
  第1段クラスは 1.1.0／1.0.0 とバイト完全一致を検証済み。
- 活性化: P キー、失敗時はチャット `/glprobe on`。成立確認は
  `[glprobe] scene ON` 行＋アンカー `base=(4.50, 101.00, 0.50) yaw=270.0` の一致
  ＋申告行 `[glprobe] scene declared: name=probe-core7 families=0,1,2,3,4,5,6`。
- 物差し: バニラ GL 基準画像 `glprobe-baseline-scene3fix-tick300.png`
  （sha256 `9361ede0…`）。生産場面は `probe-core7-baseline`。
  #3 不在形の旧基準は歴史証拠としてのみ残る。
- バンドル: `bundle-verify-core`。
- 判定軸: 族色 census（完全一致画素数。物差しへの適用で既知値を再現できた
  場合のみ有効）、照会 11 項目＋GL_ERROR、終端 VERIFY census、VUID、
  活性化・アンカー・提示フレームの identity 束縛。
- 生成ノブ（16 件）: validation / scene=terrain / worldType=default /
  keepGui / minWorldFrames=5 / pinSections=64 / screenshotAtTick=300 /
  dumpPresentedImage / renderDistance=12 / cameraY=100 / cameraYaw=270 /
  cameraPitch=20 / holdUntilTick=420 / logLinesPerTag=100000 /
  fml.readTimeout=120 / glprobeScene=probe-core7（版 2 で追加。
  frameDumpDir は stage_leg が run dir から自動設定）。

### probe-core7-baseline（場面・版 1・較正済み）

`probe-core7` のバニラ GL 側（Facet 製品 jar を入れない）。物差しの生産と
検疫が仕事。定義要素は `probe-core7` を継承し、製品 jar が無い点だけが違う。

### probe-checker-focus（判定軸プロファイル・版 2・較正済み）

**新場面ではない。** `probe-core7` に対する判定軸プロファイル。
チェッカー系 leg は一度も別場面を作っていないという実態を形にしたもの。
mirror 系の読み出しは本プロファイルには含まれない（mirror は
`probe-mirror-focus` 側が `bundle-mirror` で担う）。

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

### probe-mirror-focus（判定軸プロファイル・版 2・較正済み）

`probe-core7`＋`bundle-mirror`。bind 名違いと内容白化の分離専用。
較正の根拠: 段階0の実証 leg でチェッカー署名を完全再現し、段階1の
実証2走で mirror watch が申告チェッカー id=118 の署名行
（`watch=2x2:*`）を捕捉した（本体判断 2026-11-30、段階2の差分で転記）。
前提条件だった移行段階 1（設計 §4.1）は着地済み: 自 run のチェッカー行は
`bundle-mirror` 版 2 の署名照準（`2x2:*`）で狙い、16 行キャップに埋もれない。
判定軸: (1) 自 run のチェッカー id についての FACET_MIRROR_SOURCE 行
（`watch=2x2:*` を持ち、`id=` が `[glprobe] checker texture uploaded, id=N`
の N と一致する 2×2 fill 行）、(2) ミラーダンプの内容と提示パターンの対応。

### probe-forge-stage2（場面・版 4・較正済み）

第2段 6 族（TESR／Entity／IBakedModel／Hand／Item／GUI）。
glprobe-1.3.0.jar（sha256 `b0101a60…`）。場面は mod 内でも定義され
（`ProbeSceneDef`）、生成ノブ `glprobeScene=probe-forge-stage2` で選ぶ。
第2段の族は場面定義で個別にゲートされる（配置は族ごと・10 は描画時・
12 は `/glprobe gui` の可否）。2026-11-29 に実装・ビルドされ、
移行段階 2（2026-11-30）で初回実走した: 族 7／9／10 は提示あり、
族 8 は不提示（座は未帰属）、族 12 は開いたが捕捉に無し
（遅延オープンの修正は 1.2.1 入り）、族 11 は手持ち描画と分離不能。
再判定 leg（2026-12-05、GLPROBE-REJUDGE-VERDICT-2026-12-05、
agera HD 620、facet main `2b3e5bd7e` の CI jar）で: **族 8 は提示**
（受理前提充足: nonPlayerEntitiesRemoved=0／captureRemovedEntities=0／
keepEntitiesKept=true／VUID 0、chartreuse tick300=8,092 px／
world=5,957 px）、**族 12 は提示**（GUI 捕捉に四隅パネル＋白内枠＋
中央レジェンド。遅延オープン修正は現行形で有効）、**族 11 は pose2
でも分離不能のまま（場面構成の限界であり欠陥ではない）**。
これにより版 4 で calibrated=true とした。

- 自己申告（1.3.0 の汎用化仕上げ）: 活性化の 100 tick 後に
  `[glprobe] status:` 行（配置数・クライアント側の探査エンティティ
  census・レンダラ登録の有無）が自動で 1 回出る。材料束
  （assemble_bundle）はこれを `probeStatus` として常時抽出する。
  族 8 の座は、この行で「配置されなかった／届かなかった／描画で
  落ちた」に三分できる。較正（calibrated=true）は 1.3.0 ピンでの
  再判定 leg（2026-12-05）が族 8／12 を合格・族 11 を場面限界と
  裁いたため、版 4 で true へ上げた。

- 継承: `probe-core7` の全定義（世界・物差し・バンドル）に、
  ノブ `glprobeScene=probe-forge-stage2` を上書き。版 4 で
  ノブ `keepEntities=true` を追加（ハーネスのエンティティ掃引が
  族 8／11 の実体を捕捉前に除去しないための必須ノブ）。
- 姿勢: 第1姿勢は core7 と同一（pitch 20。第1段の列＋族 10 が画角）。
  **第2姿勢 = 同位置・同 yaw で pitch 40**（第2段の列は第1段の 2.4 下、
  4 ブロック先で視線の約 37° 下が列中心。生成器の複数姿勢対応までは
  `--knob cameraPitch=40` の上書きで適用する）。
- 活性化: P キーまたは `/glprobe on`。成立確認は申告行
  `[glprobe] scene declared: name=probe-forge-stage2 families=0,1,2,3,4,5,6,7,8,9,10,11,12`
  ＋ `[glprobe] stage placed` 行。族 12 は活性化後にチャット
  `/glprobe gui` を追加で送る。
- 判定軸: 族 7 = 純橙の四角形がブロック上に在る／族 8 = チャートリューズの
  四角形（時刻依存: 在・形・色のみ。2026-12-05 再判定で提示を確認）／
  族 9 = **半サイズ**の紫キューブ
  （通常サイズなら bake 差し替え不発）／族 10 = 画面右下のブロンズ小四角形／
  族 11 = **pose2 の画素では判定しない**（版 4 で読み替え: 世界側アイテム
  実体のスロットは一人称の手持ち描画（同色の大スラブ）に遮蔽され分離
  不能。これは場面構成の限界であり欠陥ではない。判定は自己申告行の
  stageEntities とホットバー／インベントリ提示による存在確認で行う）／
  族 12 = 四隅パネル＋白枠＋中央凡例テキスト（2026-12-05 再判定で提示を
  確認。GUI 画面が開いた状態でハーネス提示捕捉に写ること。ドライバの
  F2 捕捉は白フラッシュフレームのことがあり判定に使わない）。
  追加の判定軸（版 3）: 自己申告行の stageEntities／clientProbeEntities／
  rendererRegistered で族 8 の不提示を三分する（JSON 側 judgmentAxes と同一）。
- staging 前提（版 4 で明記）: ハーネスはプレイヤーをテレポートしない。
  ポーズ (0.5,100,0.5) rot(270,20) は **save 側のプレイヤー NBT** に宿る。
  run dir の `saves/facet-validation` がこのポーズを持つこと（実績のある
  glprobe run dir からの複写が確実）。現行テンプレート run-demonica-amd
  の save は地上ポーズ (0.5,12,0.5) rot(180,20) に変わっており、そのまま
  回すと anchor が地上になり stage-2 列がチェッカーボード面の下へ埋まる。
  stage_leg は staging 時に save 内 Pos/Rot の実測値を WARN 表示する
  （q-facet-v040-0211 の機械対策）。

### probe-declared-tesr（場面・版 1・未較正）

宣言的場面の初号（glprobe 1.4.0 の `ProbeSceneFiles`）。場面は mod に
コンパイルされておらず、instance の `config/glprobe-scenes.json`
（mod 側の宣言ファイル。本カタログとは別物）に
`{"scenes": {"probe-declared-tesr": {"families": [7]}}}` と宣言して
活性化時に解決する。ピンは glprobe-1.4.0.jar（sha256 `126d2cd8…`）。
既存ピン（1.0.0 凍結物差し／probe-core7 の 1.2.0／probe-forge-stage2 の
1.3.0）は無変更で、1.4.0 は本場面のピンとして併存する
（q-facet-v041-0088、2026-12-05 登録）。

- staging する宣言ファイルの内容は JSON 側 `declaredFile` に固定した。
  TESR 宣言のほかに、物差し保護と濾過の読み出しを同じ run で取るため:
  組み込み `probe-core7` の再定義試行（警告して無視されること）、
  `families` を持たないエントリ（読み飛ばし）、範囲外・非数値の族 id を
  混ぜたエントリ（濾過されて [3, 10] だけが残ること）を含む。
- 継承: `probe-core7` の全定義に、ノブ `glprobeScene=probe-declared-tesr`
  と `cameraPitch=40`（第2姿勢。第2段の列＝族 7 の画角）を上書き。
- 活性化: P キーまたは `/glprobe on`。成立確認は
  `[glprobe] declarative scenes loaded from …: names=[…]` に
  probe-declared-tesr と probe-mixed が含まれ、probe-core7 と
  leg-catalog-like が含まれないこと。再定義警告
  `[glprobe] scene file may not redefine built-in scene 'probe-core7'; ignored`。
  申告行 `[glprobe] scene declared: name=probe-declared-tesr families=7`。
- 判定軸: 族 7 = 純橙 (255,128,0) の四角形が第2姿勢の捕捉に在ること／
  第1段の族色（赤・緑・青の列）が提示に無いこと／終端 FACET_VERIFY
  census／VUID 0。劣化動作の確認は別 run で行う: 宣言ファイルを壊れた
  JSON に差し替えて組み込み probe-core7 を選ぶと、警告
  `[glprobe] scene file is not valid JSON …; ignoring it` の上で、
  組み込み場面だけで通常提示になること。

### probe-present-diag（判別バリアント・版 1）

提示像の喪失判別（frameDump 系列＋camera sweep）に一度だけ使われた
構成（2026-11-30）。定常場面とは区別して登録する。2回目の使用になったら
定常化か廃棄かを本体が裁定する（設計 §2.3 手順 5）。

## 場面外計器の棚卸し（移行段階 4、2026-12-03）

設計 §5 段階 4 の処分として、場面の外で生まれた判別計器の所属を固定する。
いずれも「バンドルには入れない」が確定形で、必要なら場面定義に
バリアントとして明記して使う（LEG-PROTOCOL §4 の一回限りフラグ禁止と同線）:

- atlas poison 系（`facet.debug.atlasPoisonCells`／`atlasPoisonRepeat`）:
  ポータル判別専用。glprobe の計器ではない。バリアント側に残置。
- `PortalRingTrace`／`lane1SinkTrace`／`sampledTexelCapture` 等の判別トレース:
  座の判別専用として残置。2 回目の使用で定常化か廃棄かを本体が裁定する
  （§2.3 手順 5 と同じ規律）。`sampledTexelCapture` は提示を変えるため、
  判定フレームには付けない（従来の規律どおり）。
- ハーネス（validation）内の一回性プローブ（CameraEventProbe 等）:
  本カタログの対象外（本体裁定 2026-11-30）。ハーネスの内部計器として残置し、
  ここには存在の注記のみを置く。
- 計器の新規追加・バンドルへの昇格は計器登録手続き（設計 §3.4）を通す:
  実装→`docs/instruments.md` 索引→KNOB_PROPS 登録→バンドル更新、の順で
  1 回だけ行い、leg ごとの作業にはしない。

## 新規場面の追加手続き（要約）

1. 本カタログ（MD＋JSON の両方）へ場面定義を追記する。定義に無い計器が
   必要なら、先に計器登録手続きを通す。
2. 基準捕捉を行い物差しを登録する。基準が取れない場面は「未較正」と
   明示して登録し、判定には使わない。
3. 同一条件の再走1回で、場面宣言だけで（手編集なしに）再現できることを
   確認する。
4. LEG-EVIDENCE-INDEX に場面の初出として行を残す。以後の leg は場面名で引く。
