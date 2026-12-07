# 検証で踏んだ罠（症状 → 実例 → 規約）

`AGENTS.md` の短い規則集を補う詳細版。**同じ穴に落ちた実例つき**で書く。
新しい罠を踏んだら、症状・実例・規約の3点でここへ追記する（round 日記ではなくここ）。

---

## 1. 沈黙を結論にしない（0 行はまず計器のゲートを疑う）

**症状**: 計器が 0 行 ⇒ 「描かれていない」「呼ばれていない」と結論してしまう。

**実例（すべてこのセッションで実際に踏んだ）**
- `FACET_GROUP_BOUNDS` が 0 行 → 原因は計器側。`groupBoundsGuiOnly` は **HUD セクション限定**で、画面の quad は対象外だった。
- `FACET_DRAW_SITE` が 0 行 → `enqFormat=7` が **enqueue 行まで絞る**ため、draw-site のゲートも閉じていた。専用 switch（`drawSite` / `drawSiteFormat`）を足して解決。
- さらに 0 行 → `drawSiteMinFrame=800` に対し、その leg の frame 番号は最大 **774** だった（tick と frame は別物）。
- `facet.probe.texture=37` の 8 行上限が **main menu 中に消費**され、目当ての videoSettings 段が出なかった（caller で dedup して解決）。

**規約**: 0行なら有効条件（switch・format・frame/tick下限・行数上限・出力先）を読み、計器が有効な陽性対照を確認する。上限を変えても0だった、だけで呼出し不存在を証明したことにはならない。不足が残れば「未観測」と書く。

---

## 2. A/Bの固定条件と交絡を明示する

**症状**: 2 つの leg を比べて「A が原因」と結論する。

**実例**
- 雲: `mirrorPoisonFlat=35` の腕と素の腕を**別 run**で比較 → 雲は時間とともに動くので差の帰属不能。
- パノラマ: `GuiMainMenu` の回転は `panoramaTimer += partialTicks` で進むため、leg ごとに角度が違う。画素比較は**同一角度でなければ無意味**。
- tooltip: 「説明文が出た leg」と「出ていない leg」を比べて「修正で文字が出るようになった」と誤って結論（R27）。実際は**tooltip が出るかどうかの差**だった（R29 で訂正）。

**規約**: 同一run内対照が可能なら優先する。別JARを比べる場合は別runでよいが、scene・camera・時間/天候・panorama位相・GUI/tooltip・解像度等を揃え、残る交絡とノイズを明示する。「必ずfixtureノブを増設」ではなく、既存の固定条件・反復・記録で判別可能かを先に調べる。

---

## 3. poison の色は AARRGGBB（色指定を読み違えると無意味な測定になる）

**症状**: 「poison しても magenta にならない ⇒ その texture をサンプルしていない」と結論。

**実例**: `mirrorPoisonFlat=35=FF00FFFF` は **A=FF, R=00, G=FF, B=FF ＝ cyan**。magenta は `FFFF00FF`（R21 の実績値）。R38 の雲の結論はこの取り違えで無効になった。

**規約**: poison を張ったら**同じ leg で `mirrorDump` を取り、ダンプの平均色で適用を確認**してから解釈する（R39 で確立）。

---

## 4. 検出器を厳しくしすぎない（混色を見逃す）

**症状**: 「magenta 画素 0」で「サンプルしていない」と結論。

**過去記録**: 雲は色・alphaで混色され、`R>150 & G<110 & B>150`では拾えなかった。R39にはnear-white率1.064%→0.334%という記録がある。ただし領域統計の変化だけでは、samplingや最終画像一致を単独で証明しない。

**規約**: 単色判定に加え、適用dump・対応draw・固定した領域の差・対照を確認する。変化があることと、その原因の特定を区別する。

---

## 5. fixture 税を外してから性能を語る

**症状**: frame interval が 500〜1000 ms あるので「レンダラが遅い」と結論。

**訂正**: 旧手順の`facet.validation.presentedDumpEvery=0`は存在しないキーだった。旧`gv-notax-*`のeffective argsにも誤指定があり、p50 34.2msを「dump税除去後」とする説明は撤回する。生の観測値まで偽だったという意味ではない。

**規約**: 周期dump停止は **ハーネスファイルの `presentedDumpEvery=0`**、frameDumpDir経路は別の **`frameDumpEvery=0`**。要求capture/readback/validation等はなお残る。全frame intervalとrender bracketの測定区間を揃え、外側を自動的に「mods/fixture由来」と帰属させない。手順は [development.md](<development.md>)。

---

## 6. 既存の計器を先に読む（同じ情報を二度作らない）

**実例**
- GPU timestamp は**既に実装済み**で、消費先（F3 debug 行）も既存 → fixture の `rendererDebug` にそのまま出ていた（地形 GPU ≈2.6 ms）。新しい計器は不要だった。
- 逆に、multi-draw batch cache の hits/misses は**既存に無かった**ので追加した（R37）。

**規約**: 計器を足す前に `docs/instruments.md` を grep する（`grep <用途のキーワード> docs/instruments.md`）。足したら索引を再生成して同じ commit に含める。

---

## 7. 道具・手順まわりの罠（時間を溶かす順に）

| 症状 | 実例 | 規約 |
|---|---|---|
| buildが落ちる | remapで`ClosedFileSystemException`の旧記録 | 同じ一過性例外を確認した場合だけ1回再試行。反復/別例外ならログを保全し調べる |
| 編集が反映されない | python で一括編集 → `assert` 失敗時は**最後の write に到達せず**ファイル未変更 | 編集後は必ず `grep` で確認してから build |
| 自分のshellが死ぬ | `pgrep`/`pkill`のパターンが自分にも一致した旧記録 | 管理job/PIDと所有process groupを使う。スクリプト経由でも無差別killは安全にならない |
| 古いjarで検証 | build失敗後に旧jarが残る | build成功・今回の出力・full SHA256を紐づける。hashだけでもHEADからのbuildは証明しない |
| leg が沈黙 | 二重の facet jar（`facet-*pre-stub-changes.jar`）が instance mods に残っていた | leg 前に `<run>/mods/` の facet jar を数える |
| mixin が効かない | overloaded target は descriptor 必須／plugin の `shouldApplyMixin` は常に false（走査で登録） | 原典で descriptor を確認。config 経由の登録は当てにしない |
| `git checkout main` が失敗 | worktree が main を使用中 | `git diff origin/main --name-only` / detached で比較 |
| 環境の取り残し | java/lockを所有者不明のまま削除 | 自分のjobを回収・停止し、その終了を確認する。他人のjavaやgame-slot所有者を消さない |

---

## 8. 主張の書き方（証拠の形）

- GPU の主張には **jar hash・GPU 名・scene・camera・flags・leg 名**を添える。
- **Intel** は `FACET_NATIVE_DEVICE name="Intel(R) UHD Graphics 630 (CFL GT2)"` と
  `gpuRequirementMet=true` の**両方**で確定（render node だけでは選ばれない。`DRI_PRIME=pci-0000_00_02_0!`）。
- `validationClean=true` は成功ではない。**verdict の欠落は成功ではない。**
- 較正済み scene の床を割ったら**それは証拠**。上書きする前に仮説を分離する実験を取る。
- 棄却仮説には対象artifact・scene・前提と、再調査が必要になる条件を残す。過去の局所否定を永久の探索禁止にしない。
- 指示・観測・推論を混ぜない。歴史資料にある「最終指示」「現在」「確定」を現行の命令/受入へ昇格させない。
- 同じ失敗の再試行が続いたら、成功条件・不足証拠・次の判別条件を短く残す。印や自己評価の反復ではなく、検証可能な次の操作を選ぶ。

## 同じ状態を glGetBooleanv と glGetFloatv が別の答えで返す（2026-11-02 実測、Facetのみ）

fixture が **同じ frame・同じ raster mirror** から `glGetFloatv(GL_COLOR_WRITEMASK)` と
`glGetBooleanv(GL_COLOR_WRITEMASK)` を続けて読むと、Facet は `cm=1111` / `cmB=0000`、Celeritas 実GLは
`cm=1111` / `cmB=1111` を返した。`colorMaskHistogram` は全 group が `0xf` なので pipeline は 0xF で描いており、
**boolean 側の in-run 経路だけが答えていない**（CPUの dispatch テストでは両方正しい）。GL は boolean 状態を
どの glGet* 幅でも答えるので、mod の save/restore が boolean 形式を読むと 0 を得て「誤った状態を戻す」。
教訓: **状態の readback は、その経路が答えていることを先に確かめた query で取る**。この round の arm は
`glGetFloatv` に切り替え、`cmB=` を診断として併記して次回の計器にした（boolean 経路自体は未修理）。
落とし穴の一般形: 「マスクが 0000 だから probe が空振りした」と読む前に、*別の幅の同じ query* と
*renderer 自身の状態 key histogram* を突き合わせる。

## probe が「押した block で何も変えない」と restore の証拠にならない（2026-11-02）

`glPushAttrib`/`glPopAttrib` の復元を state readback で測るとき、push の**前**の値が偶然 0 だと
「書いた値 = 前の値」になり、inside と before が一致して**何も測っていない**のに「戻った」と読める。
Facet の最初の leg（`r30a`）はまさにこれで、`cm=0000`/`dm=0` が before と inside で同じだった。
正しい gate は3つ組: (1) inside が before と**全部違う**（probe が効いた）、(2) after が before と**全部同じ**
（mask が選んだ集団が戻った）、(3) mask 外の集団は **after でも書き換わったまま**（戻していない）。
画像側は、mask が選ぶ集団の quad が見え、選ばない集団の quad が**見えない**ことで同じ規則を別の計器で押さえる。

## `facet.vulkan.skipImmediateRecord`（旧スイッチ）は分離計測に使えない（2026-10-23 実測、スイッチ自体は項目396で削除）

terrain と flush を分離する目的でこのフラグを立てたところ、frame は **6.8ms → 28.0ms**、fps は **20.5/15.7** と
*悪化*した（leg `kpi-noimm`）。即時描画の記録を止めると別経路（GLスタブ側の処理）が走るためで、
**「即時経路を除いたコスト」を表さない**。分離にはこのフラグを使わないこと。
分離が必要なら `FramePassTimings` の bracket 内訳（terrain / flush）をそのまま読み、
または一時的に `flush` bracket の呼び出しを外した専用ビルドで測る（受入経路とは別jar）。

## 「groupsPerFrame=0」は計器未接続だった（2026-10-23）

pre-terrain flush の内部を調べるために入れた `DrawCounters.immediateGroups()` は、
**カウンタを加算する呼び出し（`noteImmediateGroup()`）をどこにも配線していなかった**。
そのため `preflush[groupsPerFrame=0]` は「グループが0」ではなく「**計器が動いていない**」を意味していた。
この0を根拠に「吐き出し対象がいない＝描画ではない」と結論したのは誤り（撤回）。

修正: 即時グループの記録ループ（`for (int groupIndex …) {` の直後）に `noteImmediateGroup()` を配線。
次回の計測で実際のグループ数が出る。**計器を追加したら、その値が動くこと（陽性対照）を確認してから
根拠に使う**という規約の再確認。

## 計器の「自己差」で0msを読む（2026-10-23）

delta を取る計器で、`last = current` を**先に**実行してから `current - last` を計算すると必ず0になる。
実際に variant 別ドロー時間が全部 0 と出た（修正後: item 129ms/14880回）。
delta はスナップショット更新**前**に計算し、更新は最後に行うこと。未配線カウンタ（0が「計器停止」を意味した件）と同類。

## `skipDrawCalls` は即時経路に効いていなかった（2026-10-23）

`-Dfacet.debug.skipDrawCalls=true` は `VulkanDynamicMesh.draw()` だけを見ており、
即時フラッシュが実際に使う `bindAndDraw` の **drawForm インライン `vkCmdDrawIndexed` を見ていなかった**。
そのため以前の「ドローを止めても時間が変わらない」という測定は**無効**。修正後に測ると
frame 7.0→5.3ms、winRecord 2.5→1.5ms と、ドローコマンドが1.0ms/frameを占めることが分かった。

## 計器が受入スイッチで有効になっていた（2026-10-23）

`FramePassTimings.enabled()` が `VulkanDiagnostics.enabled()` に連動し、それが `facet.vulkan.validation=true`
で有効化されていた。受入legは必ず validation を渡すので、**判定されるフレームが計器のコスト（group毎に8 bracket）を
払っていた**。bracket は `passSplit` / `facet.vulkan.brackets` の時だけ有効に変更。
教訓: 計測フラグの既定値が「受入で必ず付くスイッチ」に連動していないか確認する。

## 結合censusのキーに per-group オブジェクトを使うと「結合不能」に見える（2026-10-23）

`System.identityHashCode(prepared)` を素材キーにすると、`prepared` はグループ毎に作られるため
全グループが distinct になる（24828グループ / distinctKeys=24828 / largestBucket=1）。
「連続グループは決して同じ状態を共有しない」という以前の結論は、この**キー設計ミス**に基づいていた。
正しいキー（pipeline identity + descriptor ハンドル）では **69キー / 194〜238グループ** で、
ソートすれば3倍以上に畳める。censusで largestBucket が1なら、まずキー設計を疑うこと。

## 罠: `matrixMirrorDelta` は自己差分で0になる

`matrixMirrorDelta=proj:0.0,view:0.0` を「GL照会とミラーが一致している証拠」と読んだが、
GL照会（`glGetFloatv(GL_MODELVIEW_MATRIX)` 等）自体が **ミラー（VulkanGlState）から答えている**
（`facet$mirroredModelView()` を返す実装）。したがってこの差分は**ミラーとミラーの比較**で、
ミラーが完全に間違っていても 0.0 になる。

⇒ 「matrixMirrorDelta=0」を**ミラーの正しさの証拠に使わない**。
独立した証拠は「同じフレームのドロー間に、期待どおり異なる行列が捕捉されているか」で取る
（例: パノラマの64並進×6面＝384種になるはずが172種、という観測）。

## KPIの数値と同じ土俵で leg を走らせずに比べる（2026-10-24）

KPI harness は計測用に次の3つを**明示的に切る**（`scripts/gv_kpi.py` の common/window リスト。gv_leg がハーネスファイルへ翻訳する）:
`vulkanValidation=false`・`presentReadback=false`・`presentedDumpEvery=0`。
素の `gv-leg.sh` はこれらを切らないので、**同じJARでも frame が数倍違う**。実測（同JAR `fa32e6e9…`, AMD, world）:

| 走らせ方 | warm p50 | upload submit wait |
|---|---|---|
| KPI flags あり | 1.17–1.35ms | 0 |
| `gv-leg.sh` そのまま（validation ON ほか） | **5.25ms** | 1376ms/1198frames |

差は validation layer・present readback・周期 dump の計測税で、レンダラの退行ではない。
**この2つを同じ表に入れない。** 「30秒後に5倍遅くなる」と読める観測が出たら、まず KPI flags の有無を確認する。

## 旧 GL bridge を対照に使わない（2026-10-30・モード削除）

旧プロパティ `facet.vulkan.glless` と GL bridge（実OpenGL）の leg は**削除された**。渡しても無視され、ウィンドウは常に
`GLFW_NO_API` で作られ、GL は常に stub が答える。したがって:

- 「bridge leg と比べて差が出た」という形の A/B はもう成立しない。比較の対照は Celeritas 参照JARか、同一JAR内の
  lab switch（`-Dfacet.vulkan.*` の測定用スイッチ）に限る。
- ログで経路を確認するときは `FACET_GLSTUB` 行（旧 `FACET_GLLESS`）を見る。旧タグを grep しても 0 行になる。
- 旧手順・旧レシピに残る `facet.vulkan.glless=true` は無害だが、**フラグを渡したこと自体を「GL-lessで走った証拠」
  にしない**。証拠は `FACET_GLSTUB` 行、window の `GLFW_NO_API`、present のカウンタで取る。

## bind時のflush延期（2026-10-31 に2回試作し、2回ともドライバを落とした）

前提: bindでターゲットが変わる時の「旧ターゲットのqueueをflush」を、サンプリング・削除・境界の3点だけで行えばwindow数が減る（flush源の実測: bind 11–14%、raw write 8–11%）。

結果: どちらも `vkCmdBeginRenderPass` でSIGSEGV（`libvulkan_radeon.so`）。1回目は境界drainが削除済みpairへ描画。2回目は境界drainを生存pairのみに限定し、フレームバッファ削除時にもflushを足したが同じだった。したがって原因は「pairが既に無い」ことではなく、延期したwindowのrender pass/framebufferが、記録時点のpair generationと一致していないこと。

再入条件: 延期groupをpair generationに固定して記録し、generationが変わったら**記録せずに破棄して計数する**設計を先に用意する。それが無い状態で再試行しない。計測用のflush源カウンタ（`FACET_FLUSH_SITES`, `FACET_FLUSH_SOURCES`）は残してある。

## 較正キーは `guiScale` で落ちる（2026-10-31 に復旧）

clone プロファイル（0.7.11/0.7.12・Supersymmetry）で `gv_leg.py plain` を回すと、床値は定義済みなのに
`sceneGateFloorsEnforced=false`・`UNCALIBRATED` になることがある。原因はシーンではなく options で、参照は
`guiScale=3` で測られ、clone の `options.txt` は `guiScale:2` だった（`sceneCalibrationKey` と
`sceneReferenceCalibrationKey` を比べれば1行で分かる）。

復旧: `guiScale:3` にした options を `FACET_LEG_SEED_OPTIONS` で渡す。

```bash
cp <instance>/minecraft/options.txt .facet-work/options/guiScale3.txt
sed -i 's/^guiScale:.*/guiScale:3/' .facet-work/options/guiScale3.txt
FACET_INSTANCE_COHORT=<0.7.11 instance> \
FACET_LEG_SEED_OPTIONS=$PWD/.facet-work/options/guiScale3.txt \
python3 scripts/gv_leg.py <leg> .gv-verify/jars/release-0.1.4-rc10 plain amd 200
```

実測（2026-10-31, rc.10, AMD RX 6400）: `verdict=PASSED`・`sceneCalibrationKeyMatches=true`・
`sceneGateFloorsEnforced=true`・画像付き。`world` モードは引き続き `facet-world-accept`（較正済み clone）が
必要で、Supersymmetry を `FACET_INSTANCE_WORLD` にしても world 段の画像要求は発火しない（world ステージの
capture 条件が満たされない）。

## material順ソートは効かなかった（2026-10-31 A/B）

material順ソートのABBA A/B（Susy world、同一JAR・交互2legずつ）: **ON 2.538ms / OFF 2.508ms** = ONが1.2%悪化。理由は構造的で、並べ替えてもgroupごとの**push定数（行列）が異なる**ためbind/pushの削減に繋がらず、ソート自体のコストだけ増える。reorderable母集団は約2割ある（depth-write OFFが最大の非対象）が、それでも効果なし。再入条件は「records方式でpushをレコード化し、array setでtextureを外した状態」で並べ替えること（その時点で初めて並べ替えがrun形成に効く）。
**2026-11-07: スイッチと実装（`facet$buildDrawOrder`・reorderable判定・sortOrder census）を削除した。** 既定OFFで
測って悪化した実験を残す理由が無く、group loop は到着順を直接読む（挙動不変）。再入するなら indirect/records の
run 形成と同時に、新しい形で入れる。

## ATM3 leg の `--duration` は起動込みの実時間上限（2026-10-31）

ATM3（約250 mods）は relauncher のステージング＋world load に 250-400s かかる。`--duration 300` は
**ゲーム起動から数えた実時間の上限**なので、world に入る前に打ち切られ `fixtureStatus=MISSING`
（`endedBy=time-limit`, `elapsedSeconds≈300`）になる。検証では 400-500s の leg も同様に走り切らない
ことがあった。ATM3 の計測は **`--duration >= 700`・harness timeout >= 1800s** で行い、ABBA を回すなら
1.5-2 時間の枠を確保する。Susy（軽量）は `--duration 300` で足りる。

## Wayland の leg を回す（sway headless、2026-10-31 確立）

`prism_validation.py` の leg は既定でX11（`--force-x11`）だったが、テスターの事象がWayland固有かを切り分けるには
Wayland の leg が要る。ヘッドレス環境でも **sway の headless backend** で実際の Wayland 経路を走らせられる:

```
mkdir -p /tmp/sway-celt
WLR_BACKENDS=headless WLR_LIBINPUT_NO_DEVICES=1 WLR_RENDERER=pixman \
  XDG_RUNTIME_DIR=/tmp/sway-celt nohup sway -c /dev/null > /tmp/sway-celt/sway.log 2>&1 &
# ソケットは XDG_RUNTIME_DIR 配下に wayland-1 等で出る（WAYLAND_DISPLAY の指定名ではない）
XDG_RUNTIME_DIR=/tmp/sway-celt WAYLAND_DISPLAY=wayland-1 SDL_VIDEODRIVER=wayland \
  python3 scripts/prism_validation.py <instance> ... --headless --render-node <node> --window-size 1920x1080
```

確認は `FACET_SWAPCHAIN surface-offer` の `currentExtent=unspecified(0xFFFFFFFF)`（Wayland の署名）。
`--headless` は `--run` と `--render-node` を要求する。`sway` は「Could not find config for output HEADLESS-1」を
出しても動作しており、ソケット名は `wayland-1` を実ファイルで確認する。

## bind flush の延期は3度目も失敗（2026-11-01）

bind flush 延期のフラグ（`facet.vulkan.deferBindFlushes`）を、境界drainと「pairが消えたtargetのgroup破棄」を備えた v3 として再実装し、
世界legで測った。結果: **windows/frame は 33（基準~30）で削減なし、P50 31ms（基準2.45ms）、破棄 966 groups**。
理由は構造的で、1フレームに現れる target はほぼ毎回異なる（A→B→C…）ため、延期しても drain は target ごとに
1 window ずつ必要で、window 数は変わらない。破棄は内容の欠落そのもの（FBOが消えたもの）。以後この方向は再入しない。

## begin/end が全経路に無い bracket は、値を「0」でも「大きい」でもなく**消す**（2026-11-02）

**症状**: pass-split の1項目が、実際には別の処理を測っている、または同じ名前が frame 内で一度も加算されない。
値が小さいので「ホットスポット無し」と結論してしまう。

**実例**: `submitGeometryBatch` の `offMerge` は `begin` が全バッチで呼ばれる一方、`end` が**slow path の末尾にしか
無かった**。fast-merge したバッチ（大半）は depth を 1 のまま残し、`insideDepth` が 0 に戻らないので**どの加算も起きない**。
次に slow path が閉じたとき、最初の未回収 begin からの全時間が「merge 判定」として加算される。`docs/development.md` の
「offMerge 0.5ms・1バッチ約0.43µs・目立つホットスポットは無い」はこの形から読まれており、実際に入っていたのは
slow path（prepareImmediate・group open・mirror supply）だった。同じ形が `offPrepare` にもあり、shader program 拒否の
`return false` が bracket を開いたまま抜けていた（spider scene では 1 run 1470 バッチ）。

**規約**: bracket は**全経路**（成功・拒否・早期 return の全て）で閉じる。片方の経路にしか `end` が無い計器の値は、
「その区間のコスト」ではなく**別の区間の残差**として読む。修正後は `offMerge` が判定だけを、slow path は
offer stage 10→12 のマーク（`BATCH_TIMINGS`）と `acceptPreflightNanos` が持つ。

## 静的 final の宣言順は設定値を黙って 0 にする（2026-11-02 実測）

**症状**: ワールドの地形だけが黒く、空・TESR（チェスト）・HUD は正しく点灯する。同じ fixture・同じ scene の
rc26 JAR は通るので「renderer の回帰」に見える。`presentedBlackFraction=0.200206`（scene 上限 0.05）。

**原因**: 2026-11-01 の「startup property を1回だけ読む」変更で `COLOUR_ATTR_OFFSET` を static final にしたが、
宣言が**それを読む配列より後**に置かれた。`VANILLA_ATTRIBUTE_OFFSETS = { 0, colourAttributeOffset(), ... }` は
クラス初期化の宣言順で評価されるため、この時点の `COLOUR_ATTR_OFFSET` は既定値 0。地形の `a_Color` が
byte 12 ではなく byte 0（position の float の下位バイト）を読み、地形が黒くなった。

**判別**: `FACET_TERRAIN_LAYOUT` の `colorOffset` が rc26 の 12 に対し 0。ログ1行で決まる。同じ変更群の他の
static final は、初期化時点で読まれない（実行時にしか読まれない）ため無事だった。

**規約**: 設定値を static final にする時は、**その値を初期化時に読む static 初期化子より前**に宣言する。
配列やレイアウトのように初期化時に確定する値は、static 配列ではなく**呼び出し時に組み立てるメソッド**にすると
順序依存が構造的に消える。`TerrainVertexLayoutTest` が offset 12 を固定する（配列を先に戻すと
`expected: <12> but was: <0>` で赤）。

## pack の内容ディレクトリを運ばない leg は、無い texture を描いた絵を renderer の欠陥に見せる（2026-11-02 実測）

**症状**: `scene=videoSettings` の GUI frame の背景が全面ミッシングテクスチャの市松（48px セル、magenta/黒）で、
`presentedBlackFraction=0.325654`（上限 0.118）で落ちる。widget 自体は正しく描けている。

**原因**: Supersymmetry の `CustomBackgrounds` が `GuiScreen.OPTIONS_BACKGROUND` を config の
`supersymmetry:menu_background/gui.png` に差し替えている。そのファイルは instance の
`minecraft/resources/supersymmetry/...` にあり、`resources/` は ResourceLoader mod がリソースパックとして読む
フォルダ。leg harness の隔離copyは既定で `resources/` を運ばない（`recipe` だけが運ぶ）ため、**ゲームは実在する
リソースを見つけられず**、`SimpleTexture` が missingno を upload した。run の log は
`Failed to load texture: supersymmetry:menu_background/gui.png` を1行残していた（VintageFix の
`FastFileNotFoundException`）。GL で同じ条件なら同じ市松になる＝renderer の拒否ではない。

**判別**: log の `Failed to load texture` の有無と、その名前のリソースが instance のどこにあるか（`resources/` /
`resourcepacks/` / mod jar）。`FACET_LEG_COPY_PACK_DIRS=resources` で運ぶと失敗行が消え、背景が
40,40,40（`GuiScreen.drawBackground` の 64/255 tint で 10,10,10）になる。**この時も gate は通らない**:
背景が pack 自身のほぼ黒い画像なので `presentedBlackFraction=0.314154`（pack の widgets は (19,19,19) 面＋
(33,34,36) 枠＋(0,93,112) アクセントで、frame の画素値は `widgets.png` と一致する）。つまり floor 側が
vanilla 風 widget で測られており、pack の画面にはそのまま使えない。

**規約**: pack の scene を判定する時は、その scene が読むコンテンツディレクトリを leg に明示的に運び、run が実際に
運んだ数（`result.copyPackDirs`）を確認する。運んでいない run の「背景が変」「色数が少ない」を renderer の欠陥に
しない。pack 固有の見た目は pack と同じ instance の GL 参照で測る。

## menu の presented dump は「要求した」だけでは撮れない（2026-11-02 実測）

**症状**: ハーネスファイルに `dumpPresentedMenuTick=20`・`menuHoldTicks=40` を書いた leg が
`menuHeldTicks=40` を報告するのに `facet-presented-menu-*.png` も `menuDumpClientTick` も無い。

**原因は3つ重なっていた**。(1) 要求条件が `mc.currentScreen instanceof GuiMainMenu` で、受け入れ instance の
title screen は CustomMainMenu の `lumien.custommainmenu.gui.GuiCustom` なので一度も要求されない。
(2) 要求が通っても同じ tick の launch 処理が screen を dismiss するので、次の present は menu ではなく world の
最初の frame になる。(3) 同じ `menu` stage に書いた GL screenshot の evidence（`presentedFrame=-1`）が presented
dump の evidence を上書きし、`completed` を見る hold が presented を待たずに解放される。

**規約**: title screen を撮る時は (a) 画面クラスを限定しない、(b) 要求した present が書くまで launch を hold する、
(c) screenshot と presented dump を別 stage にする、(d) hold に上限を置き、未完了なら pending request を破棄して
理由を report に残す（world frame を menu の絵として完了させない）。GL arm は presented dump を要求できないので、
そこで hold を待たせない。実測は [menu撮影の証拠](evidence/menu-capture-2026-11-02.md)。

## 上限付きの計器の「行が無い」を「出来事が無い」と読まない（2026-11-02 実測）

**症状**: r12b-menu の menu hold 中、`FACET_UNIT_BIND` は font atlas 510 と 513 の96行だけ、
`FACET_ANNOUNCE_EXTENT` は12行だけだった。これを「menu 画像は bind も upload もされていない」と読み、
根因を mod 側へ寄せた。実際は menu 画像の quad が legacy 経路の既定OFFで捨てられていただけで、
**bind の記録上限（非panorama 96行・panorama帯 40行）に既に達していた**ため、後から来た bind は1行も出ない。
`FACET_ANNOUNCE_EXTENT` は32行、`FACET_LEGACY_REFUSED` は4行で同じく打ち切られる（`VulkanGlState` /
`VulkanTextureRegistry` / `FacetGlStub` の定数）。

**規約**: 上限のある tag で「無い」を根拠にする時は、(a) 行数が上限に達していないこと、(b) 同じ tag に陽性対照
（別の名前・別の時刻）があること、(c) 上限を超える名前は summary/census の数値側で確認すること、を先に満たす。
r12b の「menu 画像経路に到達していない」は取消し（[legacy 既定ONの証拠](evidence/legacy-immediate-default-2026-11-02.md)）。

## 拒否理由の「count=」が実頂点数ではなかった（2026-11-02 修正）

`unrecorded (format=2 stride=24 mode=7 count=5)` の count は `immediateOfferCount` で、この1つのフィールドを
「offer の形（頂点数）」と「offer 回数」に兼用し、頂点数を代入した直後に `++` していた。そのため拒否理由は常に
**実頂点数+1** を表示し、4頂点の run が5と見えた（「5頂点の run がある」と誤読した）。フィールドを
`immediateOfferVertices`（形）と `immediateOfferCount`（回数）に分離した。

**規約**: 拒否理由の数値を根因に使う前に、そのフィールドが単一の意味だけを持つことを代入箇所で確かめる。

## `GlStateManager.color` のキャッシュは、mod の raw `glColor*` で黙って desync する（2026-11-02 実測・修正）

**症状**: Supersymmetry の title screen（CustomMainMenu `GuiCustom`）で、背景（1920x1080 のスライド）と
banner（10000x450）が presented frame に出ない。quad は `taken=true`・texture は `full=true`・座標は画面内・
target は main。font のラベルと右下の icon だけが出る。r13 はこれを「画像quadは描かれている」と読んだが、
実際の menu frame は font と icon だけだった（根拠 PNG が loading stage の bytes だった）。

**原因**: 1.12.2 の `GlStateManager.color` は自前の `ColorState` と同じ値なら GL 呼び出しを**省略**する。
`GuiCustom` は panorama 無しの構成で黒の全面 quad を `GL11.glColor3f(0,0,0)`（生の GL）で描き、その後
`GlStateManager.color(1,1,1,1)` で白に戻して画像を描く。生の GL 呼び出しはキャッシュを通らないので、
キャッシュは白のまま → `color(1,1,1,1)` は省略 → GL の current colour は黒のまま → 背景と banner は黒で描かれ、
黒地に黒で消える。`FACET_LEGACY_RUN ... colour=0.0,0.0,0.0,1.0` がそのまま出る。
button/icon が白いのは、button 経路がキャッシュに無い色を一度通すため。

**修正**: `FacetGllessHint.glColor4f`（raw 色の入口）で `GlStateManager.color(...)` を呼び、キャッシュを GL の
実際の current colour に合わせる。同値なら本体は省略され、再帰もしない。GL の無い probe では classpath に
`GlStateManager` が無いので try/catch で無視する。

**規約**: 「quad は accepted で texture も full」を「絵に出る」の証拠にしない。presented frame の実画素と、
run の **現在色**（census の `colour=`）を合わせて読む。mod が生の `glColor*` を使う画面では、
`GlStateManager` の色キャッシュが GL の current colour と一致している保証がない。

## presented dump の「completed=false」は「絵が無い」ではない（2026-11-02 実測）

**症状**: display-list scene の leg `r29a` で `displayListDump_displaylist-f41-b` が
`completed=false presentedFrame=-1` なのに、同じ stage の `-kept.png`・identity file（`presentedFrame=43`,
`completedAtTick=258`）は存在した。checker が「dump file is missing」で落ちる。

**原因**: 要求が draw frame 40/41 にあり、presented には 2 present 遅れて 42/43 に着地する。この scene の leg は
tick 境界（下記）で終わるため、2枚目が *run の最後の presented frame* になり、report の行が完了前に直列化された。

**規約**: presented dump は「要求 frame + 2」で presented に載る。run の終わり際に要求しない（この scene は 8/9 に
移動した）。checker は report の行を信じる前に `-kept` コピーを探す。`completed=false` を「計器の故障」とも
「絵の欠落」とも読まない。判別は identity file の `completedAtTick` と実ファイル。

## この scene の leg は tick 境界で終わる（200s では足りないことがある・2026-11-02 実測）

**症状**: 同じ `plain` / `displaylist` / 同 flags の leg が 187s・195s・213s とばらつき、`--duration 200` の
`r29c` は tick 300 で kill され `facet-validation.json` が **1つも書かれなかった**（`harnessExitCode=124`）。

**原因**: terrain scene の capture は「pinned で安定した section 集合」を待つので tick で決まる。実測の
`captureStartTick` は Facet 287（`r29d`）・Celeritas 400（`r29e`）、round 8 の leg は 358。1 tick の実時間は
validation と dump の stall（`submitToFenceMs worst≈10s`）で伸びるので、遅い leg は 200s で capture に届かない。

**規約**: この scene は `--duration 300` を既定にする。frame 数（`displayListDrawnFrames` 51 vs 172）を FPS と
して読まない — run の終端が tick で決まるので frame 数は run 長の関数であり、round 8 の同じ Facet の leg は
`frameIntervalP50Ms=73.7`、今回の `r29d` は 1710 で、window の定義が違う。性能は専用 leg で測る。

## 送っていないルートは bytecode 検証を通過する（2026-11-02 実測・修正）

**症状**: `glGetBooleanv(GL_COLOR_WRITEMASK)` が同じ frame の `glGetFloatv` の `1111` に対して `0000`、
`glGetTexParameteriv(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER)` が scene の設定した `GL_LINEAR` に対して `0`。
in-process の dispatch テスト（stub の table 経由）は両方正しく答える。route verify も `called=241 failed=0`、
class 87/0 で緑。

**原因**: transformer の2つの route が `"(IJ)".equals(descriptor)` / `"(IIJ)".equals(descriptor)` で比較していた。
descriptor は戻り値型を含む（`(IJ)V`）ので**一度も一致しない**。一致しない native は汎用の zero-writer
（`glGetZero` が1個の0を書く）に落ち、呼び手の buffer は「それらしい0」になる。class は正常にロードされ、
呼び出しも例外を出さないので、ロード/bytecode 検証からは見えない。直前の round で同じ穴を `startsWith` に
直した箇所があり、コメントにも「`(IJ)` との一致は実 native に決して一致しない」と書いてあった隣で、
2箇所が同じ書き方のまま残っていた。

**規約**: route の検証は (a) 変換後の実 class の method body が**専用の hint を呼んでいる**こと（`glGetZero` で
ないこと）と、(b) その route を**実行して答えを読む**ことの両方で行う
（`scripts/cpu-contract/TransformerRouteVerifierCheck.java` の phase 5/6）。descriptor の比較は戻り値型まで含めるか
`startsWith` を使う。「ロードできた」「例外が出ない」「0 が返った」は route が生きている証拠ではない。
陽性対照は route を旧実装に戻して phase 5/6 が FAIL すること（実測: `query natives routed=3/8`,
`boolean=0111 float=1010 texFilter=0x0`）。

## 平文レポートの key 分割が小文字だけだと `cmB` は「無い」と読める（2026-11-02 実測）

**症状**: fixture は `attribBefore=cm=1111,cmB=1111,...` と印字しているのに、checker は
`attribBefore has no cmB= readback` で落ちた。

**原因**: `parse_attrib_state` の分割が `re.split(r",(?=[a-z]+=)", text)` で、key の文字クラスが小文字だけ。
`cmB` は大文字を含むので分割されず、`cm` の値が `1111,cmB=1111` になった。**「key が無い」は計器の欠落では
なく parser の欠落**であり、そのまま「測っていない」と読むと存在する測定を捨てる。

**規約**: 平文 key=value を足すときは、その parser の key 文法（大文字・数字・`_`）を先に確認する。
checker の test は「key を消したとき」と「key があるのに読めないとき」を別々に持つ。

## 状態クエリが正しく答えていても、描画側が読んでいなければ絵は嘘をつく（2026-11-03 実測）

**症状**: `glGetIntegerv(GL_CULL_FACE_MODE)` は同じ frame で `1028`（`GL_FRONT`）と正しく答えるのに、
`glCullFace(GL_FRONT)` の下で描いた quad は **cull-back の pipeline** で描かれ、残るべき back-facing の quad が消え、
消えるべき front-facing の quad が残った。

**原因**: cull の状態モデルは **enable の真偽値1個**だけを持ち、面と winding は全 pipeline に固定で焼かれていた
（`state[5]` は boolean、`SIGNATURE_CULL` は enable のみ）。ミラー・保存/復元・`glGet*` はすべて一致していたので、
状態の readback を見る限りどこにも欠落が無い。time をかけたのは「状態が正しい」＝「描画がその状態を使っている」と
読んだこと。

**規約**: 状態を1つ描画へ通すときは、(a) その状態を**読む**コード（pipeline の state key と raster state）と、
(b) その状態を**変えたとき絵が変わる** fixture の両方を同じ変更に含める。fixture は同じ frame に「片方だけが残る」
2つの quad を置き、実 GL 参照（`FACET_LEG_REFERENCE_RENDERER`）で期待値を先に取る。cull の場合は
`armF`（back-facing・`GL_FRONT` で残る）と `armG`（front-facing・消える）で、旧実装はこの2つが**逆転**する。
renderer 側の変更が「新しい pipeline を作る」だけで終わっていないことも確かめる: 間接描画の record-reading twin は
`facet$culls()` の真偽値だけを受けていたので、符号化した state を渡すよう直した（渡し忘れると run の中だけ
cull-back に戻る）。

## 「状態を戻す」を集団の数で数えると、戻っていない集団を見落とす（2026-11-03 実測）

**症状**: `facet/attrib[... restoredGroups= selectedUnrestoredGroups=]` は「何集団を戻したか」を数えるが、
その数は**マスクが選んだ集団の数**であって、その集団の中身が実際に変わったかは言わない。plain leg の
`selectedUnrestoredGroups=105` は fixture 自身の `GL_LIGHTING_BIT` push 105回で、パックの mod の push は
その scene では一度も走っていなかった。集団の対応表を作るには、まず**誰がどのマスクで push しているか**を
数える必要がある。

**やったこと**: パックの193 JARを `javap -c` で全数走査し、`glPushAttrib` の呼び出しの直前に積まれる
mask 定数を取った。結果は `0xFFFFF`（Susy-Core の space renderer 3種・OpenComputers の MFU・Commons0815・
LagGoggles）、`0x41040`（SGCraft/architecturecraft の render target: `TEXTURE|TRANSFORM|LIGHTING`）、
`0x40B71`（BetterQuesting）、`0x40`（GregTech の `useLightMap`/central monitor）、`0x80000`（MrTJPCore）。
この一覧と「その block の中で実際に何を変えているか」（同じく全数走査）を突き合わせると、未対応集団のうち
**中身が変わるのは `GL_VIEWPORT_BIT` だけ**だった（Susy-Core の `SunGlowRenderer` は block 内で
`glViewport(0,0,displayWidth,displayHeight)` を呼び pop に戻させる）。`glLightfv`/`glLightModelfv`/
`glMaterialfv`/`glColorMaterial` を呼ぶ mod はゼロ、`glFog` は BiomesOPlenty のみ。

**規約**: 集団の実装順は「マスクの出現数」ではなく「**その集団の中身を block 内で書く呼び出しの数**」で決める。
集団を対応済みに移すときは、(a) fixture が block 内でその状態を設定し、(b) クエリで前後を報告し、
(c) マスク外の push では**戻らない**ことも同じ frame で主張する（`vw=17,13..` と `vw=31,37..` の対）。

## 「集団を戻した」は「戻す値が変わった」ではない（2026-11-03 実測）

**症状**: `GL_LIGHTING_BIT` を実装した較正済み world leg の census は
`restoredGroups=1317 selectedUnrestoredGroups=0 selectedPartialGroups=1317 lightingRestores=1317
lightingRestoresChanged=0` だった。集団は毎回戻っているのに、**戻す値が1回も動いていない**。これを
「修正が効いていない」と読むと、動いている restore を壊しに行くことになる。

**原因**: GregTech の `RenderUtil.useLightMap` は `glPushAttrib(64)` の block の**最後に**
`RenderHelper.enableStandardItemLighting()` を呼ぶ。この helper は vanilla の標準ライト（light0/1 の
position/diffuse と light model ambient）を設定する。block に入る前の値も、直前の同じ block が同じ
modelview の下で設定した同じ値なので、push 時の snapshot と pop 時の mirror が一致する。つまり
「block が値を変えていない」のではなく「**block が元の値に戻してから pop している**」。

**規約**: 集団の復元を実装したら、`restoredGroups` だけでなく **`...Changed`**（実際に値を書いた回数）も
同じ census に出す。`restored > 0 && changed == 0` は「意味論は直ったが、この scene の絵は変わらない」の
証拠であり、次の round が同じ集団を追わないための情報になる。fixture 側は block 内で**必ず違う値**を
設定して `attribInside != attribBefore` を主張し、`attribAfter == attribBefore` と
`attribOutsideAfter == attribInside` を対で取る（この3つが揃って初めて「戻した」と言える）。

## 同じ夜の legs を並べるときの罠（2026-11-05/06）

- **KPI/A-B の最中に build・test を走らせない**。`gv_kpi.py` は busy cores > 2.0 を測ると
  `KPI unusable (loaded machine …)` で**拒否**する（l9batch、自分の Gradle で 2.44）。拒否は正しい挙動で、
  `FACET_KPI_FORCE=1` で通すのは記録目的の時だけ。速度legの間は読むだけにする。
- **legの順番待ちを game slot に任せない**。`gv-leg.sh` の slot 待ちは `SLOT_WAIT=120` 秒で、超えると
  `--slot-wait … expired` で失敗する（l13xaero-ref）。前のjob/scriptの終了を `pgrep` で待ってから起動する。
- **world-accept のタイトル画面は CustomMainMenu**（`lumien.custommainmenu.gui.GuiCustom`）。`GuiMainMenu` を
  前提にした fixture の分岐は通らない（world switch が tick 100 で止まった、l8/l11）。title 判定は
  `facet$isTitleScreen` を使う。
- **素の `world` legは warm窓（tick 400–600）を持たない**: `warmTickP50Ms=-1`。warm の値やprofileが要るなら
  KPI と同じ `warmFromTick/warmToTick/holdUntilTick` を付ける（`scripts/warm-profile.sh` は付けている）。
- **KPI/A-B の run は終わるまで pack のコピー（~0.9 GB/leg）を抱える**。10 legの A/B 2本を続けると数十GB
  になり、`No space left on device` で途中終了する（l9bbatch）。leg の結果JSONが出たrunから `mods/` `cache/` を消す
  （`gv_kpi.py` が各legの報告を読んだ直後に消す、e10ecb397。残すなら `FACET_KPI_KEEP_PACK=1`）。ディスクの空きはleg開始前に確認する。

## 打ち切り付き・1回だけの計器の数値を、回数や挙動として引用しない（2026-11-18、原典確認）

**症状**: 計器が出した**行数**や**1回のサンプル**を、そのまま対象の挙動として書く。実例は 2 つで、どちらも
「計器の定数」を「測定結果」に昇格させていた（`~/workspace/facet-plan/ITEM343-DIAGNOSIS-2026-11-18.md` の §5-R1/R2）。

**実例（どちらも原典の条件式で確認した）**
- **`terrain passes to bound target` を「4 frame 連続」と読む。** ログは
  `VulkanTerrainGpuBackend.java:15276-15279` で、カウンタを `++` した直後に `if (this.terrainPassesToBoundTarget <= 4)`
  で印字するだけ。カウンタ本体（`:3057`、`long`）は run 中リセットされず、要約行にも出ない。よって印字される
  `frame=` の 4 行は**最初の 4 回**であって、5 回目以降があったかは記録から言えない（毎フレームの可能性を排除できない）。
  「4 行だから 4 フレームで止まった」は、コードの定数 4 を挙動の限界として読み直しただけになる。
- **`FACET_LAYER_GEOMETRY` の 1 行を層の恒常状態として読む。** `CeleritasWorldRenderer.java:57`
  `LAYER_GEOMETRY_REPORT_DRAW = 120`、`:210-253` は layer 名ごとに draw 呼び出しを数え、`if (draws < 120)` が
  偽になった最初の呼び出しで 1 回だけ印字し、`facet$layerGeometryReported` に入れて二度と出さない（switch は無く、
  この打ち切り自体が唯一のゲート）。しかも印字するのは `lists.hasPass(pass)`、つまり**その時点の可視 region の
  upload 済み pass set** であって build の有無ではない。1 回の `false` は「その draw の時点で可視 region に
  その pass の geometry が無い」であり、「build されない」「通常は空」ではない。

**原因**: 2 つの形がある。(a) **累積カウンタの印字上限** — 出た行数はコードの定数で決まり、期間や連続性の情報を
持たない。(b) **閾値での一発報告** — 1 サンプルを状態の代表として提示し、そのサンプルを生んだカウンタ
（何回目か・分母）は要約に出ないので、`1/120` と `1/10000` を記録から区別できない。どちらも「計器が黙った／
1 回だけ話した」を「対象がそう振る舞った」と読むところで誤る。

**規約**: 数値を引用する前に、その行を出した**条件式と定数**を原典で読み、次のどれに当たるかを決める。
- 打ち切り（`<= n`・`< n`・行数上限）なら、書けるのは「少なくとも n 回」「n 行で切れた」までで、
  回数・連続性・停止の主張には使わない。回数が要るならカウンタ本体を要約行に出す（未実装なら「不明」と書く）。
- 一発報告なら「frame X の時点の 1 サンプル」と時点つきで書き、期間・頻度・恒常性の主張に使わない。
  層・tag ごとの dedup（`Set` による再報告禁止）は「再報告されない」の証拠であって「変化が無い」の証拠ではない。
- 判別を強めるのは、打ち切りの外側を 1 本測る leg（上限を超えて回す、変化時に再報告させる）か、summary/census 側の
  数値。それ無しで「n 回で止まった」＝「n 回だけ起きた」と書かない。
- 新しい計器を足すときは、打ち切りの定数と再報告条件を `docs/instruments.md` 側で読めるようにし、要約にカウンタを
  出すかどうかをその場で決める（出さないなら、その計器は回数を主張できない計器として扱う）。

関連: 前述の節「上限付きの計器の『行が無い』を『出来事が無い』と読まない」は同じ族の逆向き
（あちらは行が**無い**側、こちらは行が**出た**側の読み違い）。

## 到達しない分岐を「配線済み」と読まない（2026-11-18、項目397 の訂正）

**症状**: コード上に分岐と定数が揃っているのを見て、その経路が生きていると読む。項目397 の batch cache の
view キーが実例で、着地形は「影パスの view 分離が配線された」形をしているが、現行ツリーでは分岐の片側に
到達する経路が無い。

**原典（どちらも grep と定義で確認した一次事実）**
- `RenderSectionManager.isInShadowPass()` は `return false;` の固定実装で、この木に override は無い。
  view の供給点は `renderLayer` のこの分岐だけなので、`BatchCacheParams.SHADOW_VIEW` はどの経路でもキーに
  入らない。`FACET_BATCH_CACHE` の `views=` は 1 のまま、`keyMismatch=` は 0 のままになる。
- `updateForShadowPass` の in-tree 呼び出し元は `SimpleWorldRenderer.setupShadowTerrain`（:205）経由だけ
  で、その `setupShadowTerrain` 自体の in-tree 呼び出し元は 0 件。実際の呼び出し元は shader pack 経路
  （Demonica）側にある。
- `views=` は**キーの多様性**であって絵の違いではない。バッチの内容は view に依存しない:
  `BatchAssembler.createCachedBatch` の引数（`VulkanTerrainGpuBackend.java:15419-15420`）にも
  `CachedBatch.isValidFor`（同 :15406）の照合にも view は入っていない。

**規約**
- `views=1` を「影の分離が効いていない欠陥」と読まない。到達不能な分岐の未使用は、配線の欠陥ではなく
  有効化条件（項目332/399 の影配線）がまだ来ていないという事実である。
- 逆に、将来 `views=2` が出ても「影が正しく描けている」とは読まない。言えるのは「2 種類のキーが生きた」
  までで、絵の判定は影パス自体の計器と presented image で別に取る。
- 分岐の到達可能性を主張する前に、条件式の定義と override の有無、呼び出し元の有無を原典で確認する。
  「配線済み」「対応済み」と書けるのは、到達する経路が 1 本でも実在する時だけ。
- この分岐の判別（view 分離がヒット率を変えるか）は、有効化条件が着地した後の leg で取る。それまでは
  項目406 の記録どおり「到達不能な仮配線」と明記した状態が正しい記述である。

## 棄却済み arm を消すときは再入条件をここへ移す（2026-11-18、項目396）

**症状**: 判断済み A/B や棄却済みの実験スイッチを削除すると、その javadoc にしか書かれていない
再入条件（どんな条件が揃えば再挑戦してよいか）まで一緒に消え、将来の試行が同じ失敗を再発見する。

**原典（項目396 で移した1件）**
- font run の行列 bake（旧 `facet.vulkan.fontBake` スイッチ、plan.md 棄却節「94 run 中 8」）の再入条件は
  実装 javadoc にだけあった。arm ごと削除したので、条件をここへ移す:
  "a scene where the font runs are not interleaved with other draws, or a change that lets a run be
  reordered past a non-overlapping draw" — このどちらかが成立するまで bake を再実装しない。

**規約**
- スイッチ削除の差分では、消える javadoc のうち「測定の履歴」と「再入条件」を分ける。履歴は
  plan.md 棄却節と証拠 doc が持つが、再入条件がコード内にしか無い場合は、このファイルへ移してから消す。

---

## パッチ群ゲートの罠（2026-11-19、項目356 設計 §7 を実行可能な形で）

**症状**: パッチ群の隔離（quarantine）が「配線したはずなのに1件も断れない」「ゲートの例外で
全パッチが静かに消える」「証明のつもりの注入で何も起きない」の形で壊れる。機構の原典は
`org.soutalab.facet.patch`（`PatchGroups` / `PatchLedger` / `PatchGate`）と
forge122 の mixin プラグインで、設計は ITEM356-DESIGN-2026-11-18.md §7。

**実例（設計時に原典の行つきで確定したもの。実走で踏んだ罠ではないので区別する）**
- companion list はプラグインの適用判定を通らない（CleanMix の `MixinConfig.postInitialise` が
  `ignorePlugin = true` で準備する）。判定メソッドの `false` だけを写すと dead code になり、
  1件も断れない。facet のゲートは `getMixins()` の濾過側に置いてある。
- `getMixins()` が例外を投げると、Mixin 側はエラーを記録して **mixin 0件** で登録を続行する。
  ゲームは起動するが全パッチが静かに消える。→ ゲートは `catch (Throwable)` で全件返す
  fail-open が規約（`FACET_PATCH_TABLE gate=fail-open` の行がその記録）。
- 群のキーを mixin の単純名にすると衝突する組が実在する（`RenderItemMixin`、`TextureUtilMixin`、
  `TextureAtlasSpriteMixin` はそれぞれ2箇所）。キーはパッケージ相対名
  （`core.RenderItemMixin` の形）。単純名キーへの変更は `scripts/check_patch_groups.py` と
  `PatchGroupsTest` が止める。
- 群表にクラスリテラルを書くと、その mixin クラスがロードされて濾過自体が無意味になる。
  群表は文字列のみ。同じ理由で台帳（`PatchLedger`）は mixin クラスも設定機構も読まない。
- 証明用の故障注入に `require = 0` の probe 系 mixin を選ぶと、アンカーが外れても警告だけで
  続行し「隔離が働かない」ように見える。注入先は required な mixin（項目402 の第一候補は
  tweaks 群の `core.MixinDirection` 相当の required anchor）。
- essential 群（mechanism / terrain_geometry / entities / textures）は隔離も off もできない。
  失敗は fatal のままで、`FACET_PATCH_ESSENTIAL` の1行が「切れない」ことを言う。
  essential へ向けたスイッチや台帳行は黙って捨てず `FACET_PATCH_IGNORED` で見える形にする。

**規約**
- ゲートまわりを触ったら、既定（全部 on）で APPLY 数が不変なことと、1群だけ切ったときに
  その群の APPLY だけが消えることを、起動1回の census で確認する（項目356-B の受入そのもの）。
- 隔離の証明は「落とした → 台帳に1行 → 次回起動で名指し skip（`FACET_PATCH_SKIPPED`）→
  台帳行を消すと再び落ちる → 戻すと正常」の4起動で取る（項目402）。途中の起動だけで
  「働いた」と書かない。

## entity を残す免除は2箇所ある／較正キーに A/B フラグを入れると leg が永久に未較正になる／A/B の off は毎フレーム代入で作る（項目358 readiness、2026-11-18 特定）

- 症状: entity 場面の leg で、mob が capture に写らない／A/B の3フレームが全部 on になる／
  `sceneCalibrationKeyMatches=false` のまま `UNCALIBRATED`（exit 2）から抜けられない。
- 実例（コード上の確定事項、項目358 readiness §0 の P1–P3）:
  (1) 非プレイヤー entity の削除は tick 150 の一括削除だけではない。capture 本体にもう1箇所あり
  （`captureEntities` が無いと削除＋40フレーム延期の末に「空の場面」を撮る）。`keepEntities` 側だけ
  免除してもう1箇所を漏らすと、場面は空になる。免除は両方に入れ、report の
  `captureEntityKeepReason` でどちらで残したか分かる形にする。
  (2) 較正キーの entity token に、capture より後に走る A/B の tick フラグ（`entityHurtAbTick` 等）まで
  入れると、run 側キーと定数側の参照キーが永久に一致しない。token に入れるのは「captured frame を
  変えるフラグ」だけ（`entityEffectPair` と hold 系）。入れる/入れないの判断はフラグ追加のたびに
  「このフラグは capture の絵を変えるか」で行う。
  (3) `hurtTime` は tick で減衰する。窓の最初に1回立てただけでは off フレームが作れず、tick 駆動の
  トグルは1フレーム内の tick バッチで往復する（`glowAbTick` 型の失敗）。A/B の状態は render tick で
  step ごとに代入し直す（`signTextAbTick` 型）。
- 規約: entity を残す新フラグを足したら、削除側の全箇所を grep して免除を揃える。較正キーに
  フラグを足す前に、その leg の期待 verdict 表（どの arm が PASSED でどれが INCONCLUSIVE か）を
  先に書く。A/B は render tick 駆動＋毎フレーム代入が既定形。

## 状態が効かないときは「未ミラー」を先に疑う（BH-09/10/11、2026-10-11 実測）

- 症状: UI の clip が効かない、depth-only のはずの pass が色を書く、といった状態系の欠陥。
- 実例: scissor / colour mask / polygon offset は当時、フックも状態フィールドも存在せず、
  「ミラー済みだが未使用」ではなく**未ミラー**が原典で確定した。backend の scissor は
  描画先全面＋viewport 矩形の流用だったため、game の `glScissor` は原理的に届いていなかった。
- 規約: 状態が効かないときは適用側の前に、ミラー自体の存在（フック・フィールド・状態キーへの
  混入）を先に確認する。colour mask のように pipeline を分ける状態は状態キーに載せないと、
  depth-only pass と後続の可視 pass が pipeline を共有する同型のバグになる。scissor の処方は
  「game の clip と target 矩形の intersection を取る箇所は、group 矩形が Vulkan の
  viewport/scissor になる1箇所だけ」。

## 放棄経路の semaphore と、記録先の身元（device-lost の2機構、2026-10-11/12 実測）

- 放棄された GL-less フレームが signal した `waitSemaphore` を誰も消費しないまま次の
  `beginFrame` が再 signal し、`VUID-vkQueueSubmit-pSignalSemaphores-00067` →
  `VK_ERROR_DEVICE_LOST` になった。**放棄経路は、signal 済み・未消費の semaphore を
  消費するか作り直すところまでが仕事**で、数えて終わりにしない。
- target-driven drain は、コマンドバッファが開かれた身元と違う target に対して barrier と
  pass を記録したため device-lost になった（実測 3/3 失敗、巻き戻しで 2/2 合格）。
  フィールドを `finally` で復元しても**記録済みの内容は戻らない**。対象ごとに pass を
  開き直し、その対象の状態を再発行するのが正しい形。

## 同期と資源の作法（BH-27 / BH-24 / buffer 成長）

- upload / present 経路に whole-queue idle を置かない。提出ごとのフェンス待ちにし、
  bound を付け（当時は5秒）、timeout 時は command buffer を解放せず quarantine する。
  device-lost は完了同等として扱う。
- buffer / uniform buffer の成長は「置換を完全に作ってから publish し、旧を壊すのは最後」。
  途中で失敗したら旧バッファが無傷で残るのが契約（半分 publish した handle を持つ状態が欠陥）。
- 旧 buffer の破棄前には queue drain かフェンスによる完了証明が要る。使用中破棄は
  `VUID-vkDestroyBuffer-buffer-00922` の use-after-free ハザード。

## カリングと並べ替えの不変条件（旧 new_architecture.md §3.5/§8/§9 から復元）

- **偽陰性（本来見えるものを消す）は許容しない。不明は visible。** per-frame の可視性再利用は
  object / camera / target / resource の epoch で失効させ、CPU と GPU の view epoch を一致させる。
- 前フレームの Hi-Z を無条件に信頼しない。camera motion / scene dirty と保守的な screen bounds
  を扱う。GPU culling は depth prepass + Hi-Z build + compute + compaction + barriers の
  全費用を見て、数十 draw しかない軽い scene では省く。
- 透明 / GUI / Forge event を機械的に並べ替えない。性能のための違う画像は不合格。
- MDI 化・descriptor 配列化だけでは最速化を証明しない。実測反例: descriptor 配列単独の悪化、
  viewport を run key に入れた場合の run 分断、CPU 頂点結合の悪化。
- section graph の「見えた」は描画の完成ではない。GPU visible / indirect commands /
  presented image まで追跡して初めて言う。

## indirect の実測反例（コマンドは正しい、呼び出しがずれる、2026-10 実測）

- RX 6400 で、indirect コマンドの**内容を読み戻して direct draw で発行すると参照フレームと
  完全一致（mean 6.86）**するのに、`vkCmdDrawIndexedIndirect` で発行すると 11.4〜12.4 に
  ずれた（4構成すべて）。コマンド内容・slot 算術・run 分割は正しいと分離できた。
- 規約: indirect の画がずれる系では、まず readback + direct で「内容は正しいか」を分離し、
  次の一手は全体 fixture ではなく 1 region・1 command の最小シーンで indirect だけを
  分離すること。途中で見つかった実欠陥（device limit チェックが 256B block を扱える
  device で pipeline 作成を拒否していた）もこの分離の産物。

## 受入ゲートが欠落を捕捉できない形（旧 vanilla-acceptance.md の方法論）

- 最頻色からの差分率（nonBg 型）のゲートは、「世界が描かれている」と「平らな空に HUD が
  描かれている」を区別できない。空だけのフレーム（mode は空色、HUD 画素だけが非背景）でも
  `PASSED` が複数出た。地形の有無は HUD 画素では満たせないカウンタ（`passes`、layer 別
  section 数）で見る。
- ディスク方針で証拠（run のレポート・スクリーンショット）が削除され数値だけが残った行は、
  「再検証済み」と読まない。数値は残っても測定の再導出はできない。再取得には再走が要る。

## compact 頂点の未解決欠陥は「経路消滅で moot、解消証拠なし」（旧 optimizations.md §8、2026-12-07 照合）

- 旧記録: 24B compact 頂点（帯域 −25%）は Vulkan backend で破綻したまま未解決だった
  （同一シーンで参照 6.86 に対し mean difference 76.8、空と暗い楔形）。pipeline の頂点入力・
  使用モジュール・shader decode は参照と一致を確認済みで、単一項の除去でも直らなかった。
  指定されていた次の一手は「既知ブロック1セクションについて `CompactChunkVertex` の
  encoder と packed fields を直接突き合わせる」。
- 現行照合（2026-12-07、main `20939b24`）: その encoder クラスは現行ツリーに存在せず、
  実地形経路は lane1 の vertex-pulling 設計（`PackedAxisQuad`、quad あたり 16B）に
  置き換わった。`terrain_solid.vert` の 24B 契約は shader 側に残るが、本番ローダから
  呼ばれている形跡は grep で確認できない（テストがソース形状だけを pin している）。
  0.2.5 期に compact 24B が既定化された記録（D23）はあるが、§8 の欠陥の根因特定・修正・
  再検証を記録した文書は現行のどこにもない。**「直った」とも「現行で再発する」とも言わない。
  座の経路が消えた、が正確な言い方。**
- 検証手段の死→処分済み (2026-12-07、D-13 残件処分): fixture スイッチ `compactVertexFormat` の
  読み手は `ValidationClient` に残っていたが、宛先フィールド
  `FacetConfig.PerformanceSettings.useCompactVertexFormat` が現行に無く、立てても `unavailable` と
  記録されるだけで何も切り替わらなかった。現行の lane1 vertex-pulling 経路には 24B/32B の
  頂点フォーマット選択機構そのものが無いため繋ぎ直す宛先は存在せず、読み手は削除した。
  terrain_solid 系を将来復活させるなら、§8 の切り分け範囲と次の一手が再挑戦の出発点であり、
  その時に選択機構と fixture スイッチを対で新設すること。

## 測定の自己訂正（撤回された主張と理由、2026-10-21）

| 当時の主張 | 撤回理由 | 規律 |
|---|---|---|
| 1フレーム 6〜9 draw / multi-draw は無効 | 計数点が2箇所だけの部分計数だった（地形の逐次 draw と terrain/shadow の indirect を数えていない） | 全面の draw 数は全発行点を数えてから語る |
| pre-transform の bake は KPI 2.28x で効果なし | 変更後でない固定 JAR を測っていた | 変更後の JAR で測る（jar の同一性は [development.md](<development.md>) の固定手順で） |
| 3.20ms の内訳は steady state | cold window（worldTicks 120..200）の数字だった | warm 区間の数字を使う |
