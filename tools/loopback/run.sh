#!/bin/bash
set -euo pipefail
umask 077
root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "${XDG_CACHE_HOME:-$HOME/.cache}/aurardp/3.35-r27c"
work=$PWD
prefix="$work/host-install"
cc="${CC:-cc}"
if test -x host-tools/host-clang; then cc="$work/host-tools/host-clang"; fi
export LD_LIBRARY_PATH="$prefix/lib"
mkdir -p host-test
cd host-test
cp "$work/android-ndk-r27c/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/include/jni.h" .
"$cc" -std=gnu11 -fPIC -shared -g -I. -I"$root/tools/loopback" -I"$prefix/include/freerdp3" \
  -I"$prefix/include/winpr3" "$root/app/src/main/cpp/aura.c" -L"$prefix/lib" \
  "$root/tools/loopback/decoder_failure.c" -Wl,--wrap=h264_context_reset \
  -lfreerdp-client3 -lfreerdp3 -lwinpr3 -pthread -Wl,--no-undefined -o libaura.so
if test -x "$work/jre/bin/java"; then export PATH="$work/jre/bin:$PATH"; fi
export HOME="$PWD"
port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
openssl req -new -x509 -newkey rsa:2048 -nodes -days 1 -keyout server.key -out server.crt \
        -subj '/CN=localhost' -addext 'subjectAltName=IP:127.0.0.1' 2>/dev/null
openssl x509 -in server.crt -fingerprint -sha256 -noout | cut -d= -f2 > fingerprint
# Create one isolated fixture for the sample server. Never reuse Windows account information.
openssl rand -hex 18 | tr -d '\n' > secret
printf 'auratest:::%s:\n' "$(iconv -f UTF-8 -t UTF-16LE secret | openssl dgst -provider legacy -md4 -binary | od -An -tx1 | tr -d ' \n')" > test.sam
if [[ ${1:-} == --compare ]]; then export AURA_COMPARE=1; fi
if [[ -z ${1:-} ]]; then export AURA_CACHE_TEST=1; fi
WLOG_LEVEL=INFO WLOG_FILTER='com.freerdp.server.sample:DEBUG' stdbuf -oL -eL "$prefix/bin/sfreerdp-server" --port="$port" > server.log 2>&1 &
server=$!
trap 'kill "$server" 2>/dev/null || true; wait "$server" 2>/dev/null || true; rm -f secret test.sam server.key' EXIT
sleep 0.4
kill -0 "$server"
if [[ ${1:-} == --compare ]]; then
  python3 "$root/tools/loopback/compare.py" "$port" "$2" "${3:-}" "${4:-}"
  exit 0
fi
if [[ ${1:-} == --device ]]; then
  # Scope this reverse mapping to the selected Aura and remove only our port.
  adb="$(wslpath -u "$2")"
  serial="${3:?Specify a device serial}"
  remote=$("$adb" -s "$serial" reverse tcp:0 "tcp:$port" | tr -d '\r')
  [[ "$remote" =~ ^[0-9]+$ ]]
  trap '"$adb" -s "$serial" reverse --remove "tcp:$remote" || true; kill "$server" 2>/dev/null || true; wait "$server" 2>/dev/null || true; rm -f secret test.sam server.key' EXIT
  timeout 55s "$adb" -s "$serial" shell am instrument -w \
    -e testport "$remote" -e testfp "$(cat fingerprint)" -e testtoken "$(cat secret)" \
    dev.aurardp.test/dev.aurardp.DecoderProbe | tee device.log
  grep -q 'PASS transport' device.log
  test "$(grep -c 'Client minimized and suppress output' server.log)" -ge 2
  test "$(grep -c 'Client restore output' server.log)" -ge 2
  test "$(grep -c 'AURA_LAYOUT 800x600 scale=150' server.log)" -eq 2
  for event in 'keyboard event.*flags:0x0000 code:0x001E' 'keyboard event.*flags:0x8000 code:0x001E' \
    'unicode keyboard event.*code:0x65E5' 'mouse event.*flags:0x9000 pos:300,200' \
    'mouse event.*flags:0x1000 pos:300,200' 'mouse event.*flags:0x0278 pos:300,200'; do
    test "$(grep -ic "$event" server.log)" -ge 2
  done
  echo 'Device transport and server input passed'
  exit 0
fi
timeout 45s java -Djava.library.path=. -cp "$root/.deps/loopback" dev.aurardp.Session "$port" > client.log 2>&1 || {
  tail -n 22 client.log
  tail -n 14 server.log
  exit 1
}
grep 'Certificate rejection OK' client.log
grep -m1 'FRAME_RGB_OK 1024 x 768' client.log
grep -m1 'FRAME_RGB_OK 800 x 600' client.log
grep 'DesktopResize and surface recreation OK' client.log
grep 'AURA_LAYOUT 800x600 scale=150' server.log
grep 'Client minimized and suppress output' server.log
grep 'Client restore output' server.log
grep 'AURA_IMPORT key=123456 count=1' server.log
grep 'CACHE_PIXELS_OK' client.log
grep 'AURA_DVC_OK' server.log
grep 'AURA_REGION_OK' server.log
grep 'AURA_RECOVERY_OK' server.log
grep 'Classic bitmap' client.log
grep 'AURA_CLASSIC depth=16 scale=125 flags=10f' server.log
grep 'AURA_CLASSIC depth=24 scale=125 flags=180' server.log
grep 'framebuffer OK' client.log
grep 'AVC codec' client.log
grep 'Automatic non-AVC fallback OK' client.log
grep 'AURA_CAPS' server.log
test "$(grep -c 'AURA_CAPS 420=0 444=0' server.log)" -eq 2
for flags in "420=0 444=0" "420=1 444=0" "420=1 444=1"; do
  grep -q "AURA_CAPS $flags" server.log
done
awk '/^VIDEO / { mode=$2 } /^PATTERN / { seq[mode]=seq[mode] $2 " " }
END {
    for (m=1;m<=2;m++) {
        print "AVC mode " m ": " seq[m]
        if (seq[m] != "red-green green-red red-green green-red ") exit 1
    }
}' client.log
python3 - <<'PY'
import re
from pathlib import Path
events = re.findall(r'(?:keyboard|mouse) event \(flags:0x(\w+) (?:code:0x|pos:)([\w,]+)\)',
                    Path("server.log").read_text(errors="replace"))
actual = [(flag.upper(), value.upper()) for flag, value in events
          if value.upper() in {"005B", "005C", "004B", "001D", "001E", "65E5", "0079", "300,200", "301,201"}]
expected = [
    ("0100","005B"), ("8100","005B"),
    ("0100","005C"), ("0100","004B"), ("8100","004B"), ("8100","005C"),
    ("0000","001D"), ("0000","001E"), ("8000","001E"), ("8000","001D"),
    ("0000","65E5"), ("8000","65E5"),
    *((flag, "300,200") for flag in ("0800","9000","1000","0278","0478","0388")),
    ("0100","001D"), ("0000","0079"), ("8000","0079"),
    *((flag, "301,201") for flag in ("0800","A000","C000","2000","4000")),
    ("8100","001D"),
]
if actual != expected:
    raise SystemExit(f"Unexpected input sequence: {actual}")
print(f"Remote cursor position and {len(actual)} ordered input events OK")
PY
echo 'Loopback integration passed'
