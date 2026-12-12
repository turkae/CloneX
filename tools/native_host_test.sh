#!/usr/bin/env bash
# Native katmanin host (x86-64 Linux) testleri: yol kurallari + gercek PLT/GOT hook entegrasyonu.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/native-hook/src/main/cpp"
T="$ROOT/native-hook/src/test"
W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
g++ -std=c++17 -Wall -I"$SRC" "$SRC/path_rules.cpp" "$T/path_rules_test.cpp" -o "$W/prt"
"$W/prt"
mkdir -p /tmp/vspace_host_test
gcc -shared -fPIC -O2 -Wl,-z,relro,-z,now "$T/host_hook/user.c" -o /tmp/vspace_host_test/libuser.so
g++ -std=c++17 -O1 -w -I"$T/host_hook/fake" -I"$SRC" "$SRC/path_rules.cpp" "$SRC/elf_hook.cpp" "$SRC/io_hooks.cpp" \
    "$T/host_hook/main.cpp" -o "$W/hooktest" -ldl
"$W/hooktest"
g++ -std=c++17 -Wall -I"$SRC" "$SRC/crash_handler.cpp" "$T/crash_handler_test.cpp" -I"$T/host_hook/fake" -o "$W/crashtest"
"$W/crashtest"
echo "native host testleri: OK"
