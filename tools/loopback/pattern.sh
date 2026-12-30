#!/bin/bash
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "${XDG_CACHE_HOME:-$HOME/.cache}/aurardp/3.35-r27c"
prefix="$PWD/host-install"
if ! test -e "$prefix/lib/libfreerdp3.so"; then
  echo 'First run tools/loopback/test.ps1 -Build' >&2
  exit 1
fi
cc="${CC:-cc}"
if test -x host-tools/host-clang; then cc="$PWD/host-tools/host-clang"; fi
export LD_LIBRARY_PATH="$prefix/lib"
flags=(-std=gnu11 -O2 -I"$prefix/include/freerdp3" -I"$prefix/include/winpr3" -L"$prefix/lib" -lfreerdp3 -lwinpr3)
"$cc" "$root/tools/loopback/pattern.c" "${flags[@]}" -o pattern
./pattern > fixture.h
"$cc" -I. "$root/app/src/androidTest/cpp/probe.c" "${flags[@]}" -o probe
./probe
cp fixture.h "$root/.deps/fixture.h"
