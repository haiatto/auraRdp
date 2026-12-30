#!/bin/bash
# Only the Linux test server/client use this encoder and decoder.
set -eu
root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "${XDG_CACHE_HOME:-$HOME/.cache}/aurardp/3.35-r27c"
prefix="$PWD/host-install"
archive="$root/.deps/openh264.tar.gz"
if ! test -e "$archive"; then
  curl -fsSL --retry 3 https://codeload.github.com/cisco/openh264/tar.gz/refs/tags/v2.6.0 -o "$archive.part"
  mv "$archive.part" "$archive"
fi
echo "558544AD358283A7AB2930D69A9CEDDF913F4A51EE9BF1BFB9E377322AF81A69  $archive" | sha256sum -c -
if test -s "$prefix/lib/libopenh264.so.2.6.0" && test -f "$prefix/include/wels/codec_api.h"; then exit 0; fi
if ! test -e openh264-2.6.0/Makefile; then tar xzf "$archive"; fi
if test -x host-tools/host-clang; then
  export CC="$PWD/host-tools/host-clang" CXX="$PWD/host-tools/host-clang++"
  export CPLUS_INCLUDE_PATH="$PWD/host-tools/usr/include/c++/13:$PWD/host-tools/usr/include/x86_64-linux-gnu/c++/13"
fi
android-ndk-r27c/prebuilt/linux-x86_64/bin/make -C openh264-2.6.0 -j12 USE_ASM=No \
  CC="${CC:-cc}" CXX="${CXX:-c++}" PREFIX="$prefix" install-shared
