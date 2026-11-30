#!/usr/bin/env bash
# CPU check: transform real LWJGL native declarations with the GL-less transformer and let the JVM verifier load the
# result. Catches route bytecode that would fail a GL class at runtime - the crash class a build cannot see.
#
# Requires: a completed build (forge122/facet-vulkan/common classes), JDK 21+, the LWJGL 3.4.3 jars, ASM,
# launchwrapper, and a Sponge Mixin + log4j-api jar (from the Prism library directory by default).
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="$root/.facet-work/cpu-contract/transformer-route-verify"
mkdir -p "$out"

find_one() { { find "$1" -name "$2" -type f 2>/dev/null | grep -v sources | sort -V | tail -1; } || true; }
have() { [ -f "$1" ] || { echo "missing dependency: $1" >&2; exit 2; }; }

classes="$root/forge122/build/classes/java/main:$root/facet-vulkan/build/classes/java/main:$root/common/build/classes/java/main"
for dir in forge122 facet-vulkan common; do
    [ -d "$root/$dir/build/classes/java/main" ] || { echo "build the modules first: $dir classes are missing" >&2; exit 2; }
done

modules="$HOME/.gradle/caches/modules-2"
lwjgl_opengl="$(find_one "$modules" 'lwjgl-opengl-3.4.3.jar')"
lwjgl_core="$(find_one "$modules" 'lwjgl-3.4.3.jar')"
asm="$(find_one "$modules" 'asm-9.*.jar')"
asm_tree="$(find_one "$modules" 'asm-tree-9.*.jar')"
fastutil="$(find_one "$modules" 'fastutil-8.*.jar')"
launchwrapper="$(find_one "$modules" 'launchwrapper-*.jar')"
mixin="$(find_one "$root/.gv-verify/lib" 'mixin-*.jar')"
log4j="$(find_one "$root/.gv-verify/lib" 'log4j-api-*.jar')"
# The query phase drives the stub's own dispatch entry, and the stub's static initialiser builds libffi trampolines -
# so the LWJGL natives have to be loadable. They are LWJGL's own library (no GL context and no driver is touched); the
# alternative was a check that skips itself on the machines that need it least.
lwjgl_natives="$(find_one "$modules" 'lwjgl-3.4.3-natives-linux.jar')"
for jar in "$lwjgl_opengl" "$lwjgl_core" "$asm" "$asm_tree" "$fastutil" "$launchwrapper" "$mixin" "$log4j" "$lwjgl_natives"; do
    have "$jar"
done
classpath="$classes:$lwjgl_core:$lwjgl_opengl:$lwjgl_natives:$asm:$asm_tree:$fastutil:$launchwrapper:$mixin:$log4j"

rm -rf "$out/classes"
javac -proc:none -cp "$classpath" -d "$out/classes" "$root/scripts/cpu-contract/TransformerRouteVerifierCheck.java"
# The legacy immediate-mode routes are unconditional (item 396 removed the switch), so this single run
# transforms and loads the whole surface including the glBegin geometry routes, and checks the
# "no route fails the JVM verifier" property for all of them.
java -cp "$out/classes:$classpath" TransformerRouteVerifierCheck "$lwjgl_opengl"
