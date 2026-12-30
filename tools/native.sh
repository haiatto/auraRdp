#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
deps="$root/.deps"
work="${XDG_CACHE_HOME:-$HOME/.cache}/aurardp/3.35-r27c"
mkdir -p "$work" "$deps"
cd "$work"
while read -r hash file url; do
  archive="$deps/$file"
  if [[ ! -f "$archive" ]]; then
    curl -fsSL --retry 3 "$url" -o "$archive.part"
    mv "$archive.part" "$archive"
  fi
  echo "$hash  $archive" | sha256sum -c -
  if [[ ! -e ".$hash" ]]; then
    if [[ $file == *.zip ]]; then
      python3 "$root/tools/unzip.py" "$archive"
    else
      mkdir -p "${file%%.*}"
      tar xzf "$archive" --strip-components=1 -C "${file%%.*}"
    fi
    touch ".$hash"
  fi
done < "$root/tools/dependencies.txt"
export ANDROID_NDK_ROOT="$work/android-ndk-r27c"
export PATH="$work:$work/cmake/bin:$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin:$ANDROID_NDK_ROOT/prebuilt/linux-x86_64/bin:$PATH"
prefix="$work/install"
jobs="${JOBS:-12}"
if [[ ! -f "$prefix/lib/libssl.a" ]]; then
  (cd openssl
   perl Configure android-arm64 -D__ANDROID_API__=31 no-shared no-tests no-apps no-docs --prefix="$prefix" --libdir=lib
   make -j"$jobs" build_libs
   make install_sw)
fi
build_lib(){
  local name=$1
  shift
  cmake -S "$name" -B "b-$name" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-31 -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$prefix" -DCMAKE_INSTALL_LIBDIR=lib \
    -DCMAKE_FIND_ROOT_PATH="$prefix" -DCMAKE_PREFIX_PATH="$prefix" -DBUILD_SHARED_LIBS=OFF "$@"
  cmake --build "b-$name" --parallel "$jobs"
  cmake --install "b-$name"
}
build_lib cjson -DENABLE_CJSON_TEST=OFF
build_lib uri -DURIPARSER_BUILD_DOCS=OFF -DURIPARSER_BUILD_TESTS=OFF -DURIPARSER_BUILD_TOOLS=OFF
# Choose a specific Android hardware decoder when one matches the requested size.
python3 "$root/tools/codec.py" freerdp/libfreerdp/codec/h264_mediacodec.c "$deps/freerdp.tar.gz"
python3 "$root/tools/gfx.py" freerdp "$deps/freerdp.tar.gz"
build_lib freerdp -DBUILD_SHARED_LIBS=ON -DWITH_SERVER=OFF -DWITH_SAMPLE=OFF -DWITH_CLIENT_SDL=OFF \
  -DWITH_MANPAGES=OFF -DWITH_SYSTEMD=OFF -DWITH_INTERNAL_RC4=ON -DWITH_INTERNAL_MD4=ON -DWITH_INTERNAL_MD5=ON \
  -DWITH_OPENSSL=ON -DOPENSSL_ROOT_DIR="$prefix" -DWITH_MEDIACODEC=ON -DWITH_FFMPEG=OFF -DWITH_OPENH264=OFF \
  -DWITH_SWSCALE=OFF -DWITH_OPUS=OFF -DWINPR_UTILS_IMAGE_PNG=OFF -DWINPR_UTILS_IMAGE_JPEG=OFF \
  -DWINPR_UTILS_IMAGE_WEBP=OFF -DWITH_CJSON_REQUIRED=ON -DWITH_URIPARSER=ON -DWITH_VERBOSE_WINPR_ASSERT=OFF \
  -DWITHOUT_FREERDP_3x_DEPRECATED=ON -DWITHOUT_WINPR_3x_DEPRECATED=ON -DWITH_AAUDIO=ON \
  -DCHANNEL_RDPECAM_CLIENT=OFF -DCHANNEL_PRINTER_CLIENT=OFF -DCHANNEL_URBDRC_CLIENT=OFF
dest="$root/app/src/main"
out="$dest/jniLibs/arm64-v8a"
mkdir -p "$out" "$dest/assets/licenses" "$deps/include"
cp -r "$prefix/include"/{freerdp3,winpr3} "$deps/include/"
for lib in winpr3 freerdp3 freerdp-client3; do
  llvm-strip --strip-unneeded -o "$out/lib$lib.so" "$prefix/lib/lib$lib.so"
  llvm-readelf -d "$out/lib$lib.so" | grep -E 'NEEDED|SONAME'
done
cp openssl/LICENSE.txt "$dest/assets/licenses/OpenSSL.txt"
cp freerdp/LICENSE "$dest/assets/licenses/FreeRDP.txt"
cp cjson/LICENSE "$dest/assets/licenses/cJSON.txt"
cp uri/COPYING.BSD-3-Clause "$dest/assets/licenses/uriparser.txt"
