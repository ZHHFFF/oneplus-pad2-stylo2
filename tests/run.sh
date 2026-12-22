#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
base=io/github/ardyln/stylo2
javac -d "$out" helper/src/$base/helper/Pen{Identity,Nodes}.java tests/IdentityTest.java
java -ea -cp "$out" io.github.ardyln.stylo2.helper.IdentityTest
lib=$(echo "${GRADLE_USER_HOME:-$HOME/.gradle}"/wrapper/dists/gradle-8.10.2-bin/*/gradle-8.10.2/lib)
java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
    -classpath "$lib/kotlin-stdlib-1.9.24.jar" -d "$out" app/src/main/java/$base/Pen{Protocol,Policy,Session}.kt app/src/main/java/$base/HidLease.kt tests/PolicyTest.kt
java -cp "$out:$lib/*" io.github.ardyln.stylo2.PolicyTestKt
for f in module/*.sh; do sh -n "$f"; done
# Exercise the sourced installer without Android, root or a package manager.
installer() (
    MODPATH="$out"
    getprop() { echo "$device"; }
    pm() { echo "$installed"; }
    abort() { exit 42; }
    ui_print() { :; }
    set_perm_recursive() { :; }
    set_perm() { :; }
    source module/customize.sh
)
device=caihong installed='' installer
if device=other installed='' installer; then exit 1; fi
if device=caihong installed=package:original installer; then exit 1; fi
echo 'Installer checks OK'
bash tests/boot.sh
