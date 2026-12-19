#!/bin/sh
# Issue #1878 instrument 3 — kernel-log recovery for the leg driver.
#
# Call immediately after a leg run ends, on the VM, with the run's start
# timestamp and evidence directory:
#
#   RUN_START="2026-12-19 19:00:00" EVIDENCE_DIR=<leg evidence dir> sh scripts/collect-kernel-log.sh
#
# It pulls fixture-pc's kernel journal since the run started (via ~/bin/pc)
# and keeps the RADV / amdgpu fault, ring-timeout and GPU-reset lines in
# evidence/kernel.log, plus the unfiltered slice in evidence/kernel-full.log.
# The graphics-ring vs compute-ring distinction and the line timestamps in
# those files are the discrimination originals for the #1878 PREREGs.
#
# Why sudo: journalctl -k requires journal privileges on fixture-pc. Without
# them it prints "-- No entries --" and exits successfully, so the previous
# version of this script silently produced an empty kernel.log for the
# PREREG-1878-SUBMITSEAT run (recovered afterwards by hand with sudo).
# fixture-pc has passwordless sudo, so use `sudo -n` (non-interactive: fail
# loudly instead of hanging on a password prompt).
#
# A run whose kernel slice was not actually collected does not count as
# consumed: if the unfiltered slice is empty or is the "-- No entries --"
# placeholder, this script exits non-zero and writes
# evidence/kernel-collection-failed.txt. The leg driver must treat that as
# an invalid run, never as "no kernel faults".
set -eu
: "${RUN_START:?set RUN_START to the leg run start time (journalctl --since format)}"
: "${EVIDENCE_DIR:?set EVIDENCE_DIR to the leg evidence directory}"
mkdir -p "$EVIDENCE_DIR"

fail() {
  echo "collect-kernel-log: $1" | tee "$EVIDENCE_DIR/kernel-collection-failed.txt" >&2
  exit 1
}

# Unfiltered slice first: it is the ground truth for "collection happened".
if ! ~/bin/pc "sudo -n journalctl -k --since '$RUN_START' --no-pager" 2>/dev/null \
    > "$EVIDENCE_DIR/kernel-full.log"; then
  fail "sudo journalctl -k failed on fixture-pc (check passwordless sudo / morsh)"
fi
if [ ! -s "$EVIDENCE_DIR/kernel-full.log" ] \
    || grep -q -- "-- No entries --" "$EVIDENCE_DIR/kernel-full.log"; then
  fail "kernel slice is empty / '-- No entries --': journal not readable, collection did not happen"
fi

grep -Ei 'radv|amdgpu' "$EVIDENCE_DIR/kernel-full.log" \
  | grep -Ei 'fault|ring.*timeout|timeout.*ring|gpu reset|device lost|vm fault|page fault' \
  > "$EVIDENCE_DIR/kernel.log" || true
wc -l "$EVIDENCE_DIR/kernel.log" "$EVIDENCE_DIR/kernel-full.log"
