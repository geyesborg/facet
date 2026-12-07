#!/usr/bin/env bash
# Same fixture, same flags, same GPU, one after the other: the pinned upstream Celeritas (OpenGL) as the reference and
# the current Facet jar as the candidate. The two must not run at the same time - concurrent runs starve each other
# and the slower one hits the harness duration cap, which was misread as an Intel regression once already.
set -euo pipefail
case "${1:?usage: run-gl-comparison.sh amd|intel SUFFIX}" in
  amd) node=/dev/dri/by-path/pci-0000:03:00.0-render; gpu='RX 6400' ;;
  intel) node=/dev/dri/by-path/pci-0000:00:02.0-render; gpu='UHD Graphics 630' ;;
  *) exit 2 ;;
esac
suffix="${2:?a suffix naming this comparison is required}"
[[ "$suffix" =~ ^[A-Za-z0-9._-]+$ ]] || exit 2
reference=.facet-work/upstream-baseline/build-1122/build/libs/2.5.12-upstream.989ebf2e/celeritas-forge-mc12.2-2.5.12-upstream.989ebf2e.jar
candidate=build-1122/build/libs/2.5.12-facet.0.1.0-dev.1/facet-forge-mc1.12.2-2.5.12-facet.0.1.0-dev.1.jar
# Jar resolution follows the D-18 rule (see scripts/format5_verify_run.sh): never pin a versioned path -
# the pre-rebrand name (2.5.12-facet.0.1.0-dev.1) sorts after the current one, so a pinned or glob-last
# path silently picks pre-rename bytes. Resolve by name family + mtime from the build output, excluding
# pre-rebrand names and intermediates, and print every candidate.
PRE_REBRAND="2.5.12-facet.0.1.0-dev.1"
resolve_jar() {
    local family=$1 jar
    local candidates=()
    while IFS= read -r jar; do candidates+=("$jar"); done < <(
        ls -t forge122/build/libs/$family 2>/dev/null)
    local usable=() c
    for c in "${candidates[@]}"; do
        case "$c" in
            *"$PRE_REBRAND"*|*-reobf.jar|*-dev-dev.jar)
                echo "    ignored (pre-rebrand or intermediate): $c" ;;
            *) usable+=("$c") ;;
        esac
    done
    if [ "${#usable[@]}" -eq 0 ]; then
        echo "refusing to start: no usable jar matching $family in forge122/build/libs (rebuild first)" >&2
        exit 3
    fi
    echo "jar under test: ${usable[0]}"
    local o
    for o in "${usable[@]:1}"; do echo "    also present, older: $o"; done
    printf '%s' "${usable[0]}"
}
fixture=$(resolve_jar 'facet-validation-client-*.jar' | tail -1)
bindings=.facet-work/runtime/facet-headless-interop/test-libraries/lwjgl-vulkan-3.4.1.jar
[[ -f "$reference" ]] || { echo "missing pinned upstream jar: $reference" >&2; exit 2; }

export VK_LAYER_PATH="$PWD/.facet-work/gpu-tools/extracted/usr/share/vulkan/explicit_layer.d"
export VK_LAYER_ENABLES=VK_VALIDATION_FEATURE_ENABLE_SYNCHRONIZATION_VALIDATION_EXT
export LD_LIBRARY_PATH="$PWD/.facet-work/gpu-tools/extracted/usr/lib/x86_64-linux-gnu"

harness_glref=.facet-work/p32-glref-$suffix-harness.properties
printf '%s\n' 'weather=true' 'particles=true' > "$harness_glref"

python3 scripts/prism_validation.py "${FACET_PRISM_INSTANCE:-$HOME/.local/share/PrismLauncher/instances/cleanroom-0.6.13-alpha}" \
  --output ".facet-work/p32-glref-$suffix-lock.json" --game-dir ".facet-work/runtime/p32-glref-$suffix" \
  --mod "$reference" --mod "$fixture" --library "$bindings" \
  --harness-file "$harness_glref" \
  --run --validate --duration 150 --headless --force-x11 --render-node "$node" --require-gpu "$gpu"

harness_facet=.facet-work/p32-facet-$suffix-harness.properties
printf '%s\n' \
  'vulkanValidation=true' \
  'expectVulkan=true' \
  'expectVulkanTerrain=true' \
  'weather=true' \
  'particles=true' \
  > "$harness_facet"

python3 scripts/prism_validation.py "${FACET_PRISM_INSTANCE:-$HOME/.local/share/PrismLauncher/instances/cleanroom-0.6.13-alpha}" \
  --output ".facet-work/p32-facet-$suffix-lock.json" --game-dir ".facet-work/runtime/p32-facet-$suffix" \
  --mod "$candidate" --mod "$fixture" --library "$bindings" \
  --harness-file "$harness_facet" \
  --run --validate --duration 150 --headless --force-x11 --render-node "$node" --require-gpu "$gpu"

python3 scripts/compare_validation.py \
  ".facet-work/runtime/p32-glref-$suffix" ".facet-work/runtime/p32-facet-$suffix" \
  --reference-label upstream-989ebf2e --candidate-label facet-current \
  --tolerance 0 --max-diff-ratio 0.0 \
  --output ".facet-work/p32-comparison-$suffix.json" || true
python3 - "$suffix" <<'PY'
import hashlib, json, sys
from pathlib import Path
suffix = sys.argv[1]
for label in (f"p32-glref-{suffix}", f"p32-facet-{suffix}"):
    root = Path(".facet-work/runtime") / label
    process = json.loads((root / "validation-process.json").read_text())
    shot = root / "screenshots/facet-validation.png"
    print(label, "| exit", process.get("validationExitCode"), "| clean", process.get("validationClean"),
          "| msgs", process.get("validationMessageCount"), "| fixture", process.get("fixtureStatus"),
          "| png", hashlib.sha256(shot.read_bytes()).hexdigest()[:16] if shot.exists() else None)
report = json.loads(Path(f".facet-work/p32-comparison-{suffix}.json").read_text())
print("comparison:", json.dumps({k: report.get(k) for k in
      ("status", "problems", "diffPixels", "diffRatio", "maxChannelDifference", "tolerance", "maxDiffRatio")},
      ensure_ascii=False)[:900])
PY
