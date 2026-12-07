#!/usr/bin/env bash
# One GL-less allBlocks verification for the format-5 particle fix.
#
# Refuses to start when another game instance is running (the rule is one instance at a time: pgrep -f matches
# waiting shells and deadlocks everyone, so this asks /proc/<pid>/cmdline instead), refuses when the patch is
# not in the source or the jars are older than it, and then prints exactly the counters the mission asks for.
#
#   scripts/format5_verify_run.sh [run-name]
#
# Run name defaults to "particles". Outputs, as the mission's run shape asks:
#   .facet-work/runtime/<run-name>/            the game directory and its logs
#   .facet-work/<run-name>.json                the validation output copy
set -uo pipefail

cd "$(dirname "$0")/.." || exit 1
ROOT=$PWD
NAME=${1:-particles}
GD="$ROOT/.facet-work/runtime/$NAME"
BACKEND="facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java"
# Jar resolution follows the D-18 rule (see scripts/benchmark_facet.py resolve_facet_jar): never pin a
# versioned path - the pre-rebrand name (2.5.12-facet.0.1.0-dev.1) sorts after the current one, so a pinned
# or glob-last path silently picks pre-rename bytes. Resolve by name family + mtime from the build output,
# excluding pre-rebrand names and intermediates, and print every candidate.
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
MOD_JAR=$(resolve_jar 'facet-forge-mc1.12.2-*.jar' | tail -1)
CLIENT_JAR=$(resolve_jar 'facet-validation-client-*.jar' | tail -1)

for pid in $(pgrep -x java); do
    if tr '\0' '\n' < "/proc/$pid/cmdline" 2>/dev/null | grep -q foundation.boot.Foundation; then
        echo "refusing to start: a game instance is running (pid $pid)" >&2
        exit 2
    fi
done

if ! grep -q "the particle descriptor probe needs a pass and none has run yet" "$BACKEND"; then
    echo "refusing to start: $BACKEND does not carry the format-5 probe fix" >&2
    exit 3
fi
if [ ! -f "$MOD_JAR" ] || [ "$MOD_JAR" -ot "$BACKEND" ]; then
    echo "refusing to start: $MOD_JAR is missing or older than the patched source (rebuild first)" >&2
    exit 3
fi

export VK_LAYER_PATH="$ROOT/.facet-work/gpu-tools/extracted/usr/share/vulkan/explicit_layer.d"
export LD_LIBRARY_PATH="$ROOT/.facet-work/gpu-tools/extracted/usr/lib/x86_64-linux-gnu"

HARNESS="$ROOT/.facet-work/$NAME-harness.properties"
printf '%s\n' \
  'vulkanValidation=true' \
  'presentReadback=true' \
  'dumpPresentedImage=true' \
  'minWorldFrames=5' \
  'allBlocks=true' \
  > "$HARNESS"

timeout 300 python3 scripts/prism_validation.py "${FACET_PRISM_INSTANCE:-$HOME/.local/share/PrismLauncher/instances/cleanroom-0.6.13-alpha}" \
  --output ".facet-work/$NAME.json" --game-dir "$GD" \
  --mod "$MOD_JAR" \
  --mod "$CLIENT_JAR" \
  --library .facet-work/runtime/facet-headless-interop/test-libraries/lwjgl-vulkan-3.4.1.jar \
  --harness-file "$HARNESS" \
  --run --validate --duration 110 --headless --force-x11 \
  --render-node /dev/dri/by-path/pci-0000:03:00.0-render

status=$?
echo "prism_validation exit=$status"
python3 scripts/format5_particle_report.py "$GD" || true
exit $status
