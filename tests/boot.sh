#!/usr/bin/env bash
# Exercise the boot entry point with a temporary filesystem and package manager.
set -euo pipefail
cd "$(dirname "$0")/.."
t=$(mktemp -d)
trap 'rm -rf "$t"' EXIT
export t
mkdir -p "$t/bin" "$t/data/local/tmp" "$t/dev"
sed -e "s|/data/|$t/data/|g" -e "s|/dev/pad2|$t/dev/pad2|g" \
    -e 's|/system/bin/log|true|' module/service.sh > "$t/service.sh"
echo 'echo bridge >> "$t/trace"' > "$t/stylus-bridge.sh"
echo new > "$t/Stylo2.apk"
cat > "$t/bin/getprop" <<'SH'
#!/bin/sh
case "$1" in sys.boot_completed) echo 1;; *) echo true;; esac
SH
cat > "$t/bin/pm" <<'SH'
#!/bin/sh
[ "$*" = "path io.github.zhhfff.caihongpen" ] && echo "package:$t/current"
SH
cat > "$t/bin/cmd" <<'SH'
#!/bin/sh
if [ "$1" = package ]; then
    [ "$2 $3" = "install -r" ] || exit 1
    echo install >> "$t/trace"
    [ "$deny" = yes ] || cp "$4" "$t/current"
fi
SH
cat > "$t/bin/am" <<'SH'
#!/bin/sh
echo "$*" >> "$t/trace"
SH
chmod +x "$t"/bin/*
export PATH="$t/bin:$PATH"
for mode in upgrade current denied; do
    export deny=no
    : > "$t/trace"
    echo old > "$t/current"
    if [ "$mode" = current ]; then cp "$t/Stylo2.apk" "$t/current"; fi
    if [ "$mode" = denied ]; then
        export deny=yes
        if timeout 5 sh "$t/service.sh"; then exit 1; fi
        test "$(cat "$t/trace")" = install
    else
        timeout 5 sh "$t/service.sh"
        for i in {1..20}; do grep -qx bridge "$t/trace" && break; sleep 0.05; done
        grep -qx bridge "$t/trace"
        grep -Fxq 'broadcast -n io.github.zhhfff.caihongpen/io.github.ardyln.stylo2.BootReceiver' "$t/trace"
        cmp "$t/Stylo2.apk" "$t/current"
        if [ "$mode" = current ]; then ! grep -qx install "$t/trace" || exit 1
        else grep -qx install "$t/trace"; fi
    fi
done
echo 'Boot update, current package, and failed install guards OK'
