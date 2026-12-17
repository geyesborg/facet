# Facet PR #1197 — vulkan (macos-latest) CI失敗 一次分類材料

- 対象: PR #1197 `test(vulkan): convert Lane1NotStartedSummaryContractTest to execution tests` (https://github.com/souta-lab/facet/pull/1197)
- 対象run: 48819990788 (https://github.com/souta-lab/facet/actions/runs/48819990788)
- head: branch `pr/lane1-not-started-summary`, SHA `71f14c7bbf6723175315131f2539586b285dee94`, event `pull_request`, attempt 1
- run期間 (API実測): created `2026-12-11T16:00:24Z` / updated `2026-12-11T16:28:47Z`, run conclusion `failure` (内訳は下記の通り1ジョブのrunner未割当による cancelled)
- 取得コマンド: `gh run view 48819990788 --log-failed` / `gh run view 48819990788 --log --job=150106111277` / `gh api repos/souta-lab/facet/actions/runs/48819990788/jobs` / `gh api repos/souta-lab/facet/actions/jobs/150106111277`

## 結論

- **分類: フレーク (runner容量不足 / インフラ起因)。実失敗 (コンパイル失敗・テスト失敗) ではない。**
- 根拠の要点: macOSジョブはrunnerに一度も割り当てられず、ステップは1つも実行されていない。コードもテストもそのジョブ上では走っていないため、このrunからは「macOSで壊れている」とも「macOSで通った」とも言えない (未実行)。

## `gh run view --log-failed` の要約

- `--log-failed` の出力行数: **0行** (exit 0)。失敗ステップのログ自体が存在しない。
- ジョブ全体ログ (`--log --job=150106111277`) も `log not found: 150106111277` で取得不可 — ログが生成される段階に到達していないことと一致する。
- 失敗ジョブ: `vulkan (macos-latest)` のみ (job ID `150106111277`)。

## 失敗ステップ名

- **なし (実行されたステップが存在しない)。**
- API (`.../actions/jobs/150106111277`) の `steps` は空配列 `[]`。
- したがって「失敗ステップ名」に相当するものは無い: checkout / setup-java / コンパイル / テストのいずれのステップも開始されていない。

## エラーの性質 — runner / タイミング / コンパイル / テスト

- **runner (該当):**
  - annotation: `The job was not acquired by Runner of type hosted even after multiple attempts` (vulkan (macos-latest): .github#1)
  - annotation: `Due to capacity constraints, jobs targeting macOS arm64 runners may experience longer queue times.` (同ジョブに重複表示)
  - API実測: `runner_id: 0`, `runner_name: ""`, `runner_group_name: ""`, labels `["macos-latest"]` — runnerが割当られた記録が無い。
  - API実測のジョブconclusionは `cancelled` (started `2026-12-11T16:00:41Z` → completed `2026-12-11T16:28:47Z`、約28分6秒キューイング後に終了)。run全体の `failure` 表示は、このcancelledジョブを含むため。
- **タイミング (runner待ちの結果として該当):**
  - 所要28m6sは実行時間ではなく未割当のまま待機した時間。タイムアウト系のテスト失敗ではなく、キュー滞留。
- **コンパイル (該当なし):**
  - コンパイル行・コンパイラエラーはログに存在しない (ログ0行、steps空)。コンパイル失敗の証拠は無い。
- **テスト (該当なし):**
  - テスト実行行・assert失敗は存在しない。テスト失敗の証拠は無い。
- **同run内の対照 (同一SHA `71f14c7b...`):**
  - `vulkan (windows-latest)` (job `150106111239`): success — `Test facet-vulkan` ステップ含め全ステップsuccess (3m49s)。
  - `minecraft-1122`: success — `Test facet-vulkan` 含め全ステップsuccess。
  - `probe`: success — `Test GPU-independent Vulkan and GL compatibility contracts` 含め全ステップsuccess。
  - `changes`: success。
  - つまり当該変更のVulkanテストは他ジョブでは通っており、macOSジョブだけが未実行で落ちた形。
