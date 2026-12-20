#!/usr/bin/env bash
# JFR profile of one world leg's warm window, attached at FACET_WARM_WINDOW begin.
# Usage: scripts/warm-jfr.sh LEG STAGE_DIR [GPU=amd] [DURATION_SECONDS] [extra JVM args...]
#   FACET_LEG_MODE (default world) selects the gv-leg.sh mode; for the q-2399
#   E2EE scene use FACET_LEG_MODE=e2e with FACET_E2E_PACK=e2e, and set
#   renderDistance=12 in the staged instance facet-harness.properties
#   (per-leg variation lives in that file, per HarnessConfig).
#   Output: ${FACET_JFR_OUT:-/tmp/LEG.jfr} (default /tmp: the q-2393 leg showed the
#   PC root filesystem can be near-full, while /tmp tmpfs has headroom; the .jfr
#   path is also recorded in .gv-verify/LEG.jfr.txt).
# Why this exists (q-2399 pre-verification, 2026-12-21): the only JFR path in
# gv_leg.py is FACET_LEG_JFR with a fixed delay, which fires during mod loading
# on the E2EE pack (~6 min) and misses the flight window entirely. The
# facet-2393flytail-1220 RESULT therefore ordered a FACET_WARM_WINDOW watcher
# (the same trigger scripts/warm-profile.sh uses for async-profiler); this
# script is that watcher for JFR. Speed numbers from a JFR-attached run carry
# JFR overhead and must not be used as clean speed-gate numbers (PREREG).
set -u
leg=${1:?leg name}; stage=${2:?stage dir}; gpu=${3:-amd}; duration=${4:-35}; shift 4 2>/dev/null || shift $#
root=$(cd "$(dirname -- "$0")/.." && pwd); cd "$root"
out=${FACET_JFR_OUT:-/tmp/$leg.jfr}
jdk_home=${JAVA_HOME:-$HOME/jdks/eclipse_adoptium-25-amd64-linux.2}
jcmd=${JCMD:-$jdk_home/bin/jcmd}
[ -x "$jcmd" ] || jcmd=$(command -v jcmd || true)
[ -n "${jcmd:-}" ] && [ -x "$jcmd" ] || { echo "jcmd not found" >&2; exit 2; }
[ -e ".gv-verify/run-$leg" ] && { echo "run-$leg exists; use a fresh leg name" >&2; exit 2; }
scripts/gv-leg.sh "$leg" "$stage" "${FACET_LEG_MODE:-world}" "$gpu" 540 \
  -Dfacet.vulkan.validation=false -Dfacet.vulkan.presentReadback=false -Dfacet.vulkan.presentedDumpEvery=0 \
  -Dfacet.validation.warmFromTick=400 -Dfacet.validation.warmToTick=650 -Dfacet.validation.holdUntilTick=700 \
  "$@" > ".gv-verify/$leg.log" 2>&1 &
legpid=$!
log=".gv-verify/run-$leg/logs/latest.log"
for _ in $(seq 1 400); do grep -q 'FACET_WARM_WINDOW begin' "$log" 2>/dev/null && break; kill -0 $legpid 2>/dev/null || break; sleep 1; done
pid=""; best=0
for p in $(pgrep -x java); do
  case "$(readlink /proc/$p/cwd 2>/dev/null)" in *run-$leg*)
    rss=$(awk '/VmRSS/{print $2}' /proc/$p/status 2>/dev/null); [ "${rss:-0}" -gt "$best" ] && { best=$rss; pid=$p; };;
  esac
done
if [ -n "$pid" ] && grep -q 'FACET_WARM_WINDOW begin' "$log" 2>/dev/null; then
  "$jcmd" "$pid" JFR.start name="$leg" settings=profile duration="${duration}s" filename="$out" \
    > ".gv-verify/$leg.jfr.txt" 2>&1
  echo "jfr started pid=$pid duration=${duration}s out=$out jcmd=$? $(tail -1 ".gv-verify/$leg.jfr.txt")"
else
  echo "no warm window or no game JVM (pid=$pid); no JFR started" >&2
fi
wait $legpid; status=$?
echo "leg exit=$status $(grep -o '"fixtureStatus": "[A-Z_]*"' ".gv-verify/$leg.out" 2>/dev/null)"
exit $status
