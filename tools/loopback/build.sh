#!/bin/bash
# Build a separate Linux FreeRDP server and client for local integration tests.
set -eu
root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "${XDG_CACHE_HOME:-$HOME/.cache}/aurardp/3.35-r27c"
export PATH="$PWD/cmake/bin:$PATH:$PWD"
prefix="$PWD/host-install"
bash "$root/tools/loopback/openh264.sh"
export CMAKE_PREFIX_PATH="$prefix"
if test -x host-tools/host-clang; then
  export CC="$PWD/host-tools/host-clang" CXX="$PWD/host-tools/host-clang++"
  export CMAKE_PREFIX_PATH="$PWD/host-tools/usr:$prefix"
  export CMAKE_LIBRARY_PATH="$PWD/host-tools/usr/lib/x86_64-linux-gnu"
fi
build() {
  local src="$1"
  shift
  cmake -S "$src" -B "host-$src" -G Ninja -DCMAKE_BUILD_TYPE=Release \
        -DCMAKE_INSTALL_PREFIX="$prefix" -DCMAKE_INSTALL_LIBDIR=lib "$@"
  cmake --build "host-$src" -j 12
  cmake --install "host-$src"
}
build cjson -DENABLE_CJSON_TEST=OFF
build uri -DURIPARSER_BUILD_DOCS=OFF -DURIPARSER_BUILD_TESTS=OFF -DURIPARSER_BUILD_TOOLS=OFF
if ! test -e linux/CMakeLists.txt; then
  awk '$2=="freerdp.tar.gz" { print $1 "  " $2 }' "$root/tools/dependencies.txt" |
    (cd "$root/.deps" && sha256sum -c -)
  mkdir -p linux
  tar xzf "$root/.deps/freerdp.tar.gz" --strip-components=1 -C linux
fi
python3 "$root/tools/gfx.py" linux "$root/.deps/freerdp.tar.gz"
cp "$root/tools/loopback/gfx.h" linux/server/Sample/aura_gfx.h
# Sample server is reachable only via IPv4 loopback. Require synthetic NLA credentials.
python3 - <<'PY'
from pathlib import Path
p = Path("linux/server/Sample/sfreerdp.c")
s = p.read_text()
if 'FreeRDP_NtlmSamFile' not in s:
    s = s.replace('instance->Open(instance, nullptr,', 'instance->Open(instance, "127.0.0.1",')
    s = s.replace('FreeRDP_NlaSecurity, FALSE)', '''FreeRDP_NlaSecurity, TRUE) ||
        !freerdp_settings_set_string(settings, FreeRDP_NtlmSamFile, "test.sam")''')
    assert 'instance->Open(instance, "127.0.0.1",' in s and 'FreeRDP_NtlmSamFile' in s
    p.write_text(s)
assert 'instance->Open(instance, "127.0.0.1",' in s and 'FreeRDP_NtlmSamFile' in s
if "WTSVirtualChannelManagerCheckFileDescriptor(context->vcm)" not in s:
    marker = "/* Handle dynamic virtual channel initializations */"
    assert s.count(marker) == 1
    s = s.replace(marker, """#if !defined(WITH_RDPEUDP_SERVER)
        if (context->activated && !WTSVirtualChannelManagerCheckFileDescriptor(context->vcm))
            break;
#endif
        """ + marker)
    p.write_text(s)
header = p.with_suffix(".h")
h = header.read_text()
if "auraGfx" not in h:
    h = h.replace("struct test_peer_context\n{", '#include <freerdp/server/rdpgfx.h>\nstruct test_peer_context\n{')
    h = h.replace("HANDLE vcm;", "HANDLE vcm;\n    RdpgfxServerContext* auraGfx;")
    assert "auraGfx" in h
    header.write_text(h)
if "aura_gfx.h" not in s:
    s = s.replace('#include "sfreerdp.h"', '#include "sfreerdp.h"\n#include "aura_gfx.h"')
    s = s.replace('WTSCloseServer(context->vcm);',
                  'if (context->auraGfx) rdpgfx_server_context_free(context->auraGfx);\n        WTSCloseServer(context->vcm);')
    s = s.replace("case DRDYNVC_STATE_READY:", """case DRDYNVC_STATE_READY:
                    if (context->activated && !context->auraGfx && !aura_open_gfx(context))
                        goto fail;""")
    assert 'aura_open_gfx(context)' in s
    p.write_text(s)
if 'auraDisp' not in h:
    h = h.replace('#include <freerdp/server/rdpgfx.h>', '#include <freerdp/server/rdpgfx.h>\n#include <freerdp/server/disp.h>')
    h = h.replace('RdpgfxServerContext* auraGfx;', 'RdpgfxServerContext* auraGfx;\n    DispServerContext* auraDisp;')
    assert 'auraDisp' in h
    header.write_text(h)
if 'HANDLE auraProbe;' not in h:
    h = h.replace('HANDLE vcm;', 'HANDLE vcm;\n    HANDLE auraProbe;\n    UINT32 probeStep;')
    assert 'HANDLE auraProbe;' in h
    header.write_text(h)
if 'aura_pump_probe(context)' not in s:
    marker='case DRDYNVC_STATE_READY:'
    s=s.replace(marker,marker+'\n                    if (!aura_pump_probe(context)) goto fail;')
    s=s.replace('WTSCloseServer(context->vcm);','if (context->auraProbe) WTSVirtualChannelClose(context->auraProbe);\n        WTSCloseServer(context->vcm);')
    s=s.replace('const DWORD timeout = INFINITE;', 'const DWORD timeout = context->auraProbe ? 20 : INFINITE;')
    assert 'aura_pump_probe(context)' in s
    p.write_text(s)
if 'aura_bitmap(client)' not in s:
    marker = 'context->activated = TRUE;'
    assert s.count(marker) == 1
    s = s.replace(marker,marker + '\n    if (freerdp_settings_get_uint32(settings,FreeRDP_ColorDepth)<32) return aura_bitmap(client);')
    p.write_text(s)
if 'if (!test_peer_load_icon(client))' in s:
    s = s.replace('if (!test_peer_load_icon(client))',
                  'if (freerdp_settings_get_uint32(settings,FreeRDP_ColorDepth)==32 && !test_peer_load_icon(client))')
    p.write_text(s)
if 'context->auraDisp' not in s:
    s = s.replace('if (context->auraGfx) rdpgfx_server_context_free',
                  'if (context->auraDisp) disp_server_context_free(context->auraDisp);\n        if (context->auraGfx) rdpgfx_server_context_free')
    assert 'context->auraDisp' in s
    p.write_text(s)
PY
build linux -DWITH_SERVER=ON -DWITH_SAMPLE=ON -DWITH_CLIENT_SDL=OFF -DWITH_X11=OFF \
  -DWITH_WAYLAND=OFF -DWITH_MANPAGES=OFF -DWITH_SYSTEMD=OFF -DWITH_INTERNAL_RC4=ON \
  -DWITH_INTERNAL_MD4=ON -DWITH_INTERNAL_MD5=ON -DWITH_OPENSSL=ON -DWITH_FFMPEG=OFF \
  -DWITH_OPENH264=ON -DOPENH264_ROOT="$prefix" -DWITH_SWSCALE=OFF -DWITH_OPUS=OFF -DWINPR_UTILS_IMAGE_PNG=OFF \
  -DWINPR_UTILS_IMAGE_JPEG=OFF -DWINPR_UTILS_IMAGE_WEBP=OFF -DWITH_CJSON_REQUIRED=ON \
  -DWITH_URIPARSER=ON -DWITH_VERBOSE_WINPR_ASSERT=OFF -DWITHOUT_FREERDP_3x_DEPRECATED=ON \
  -DWITHOUT_WINPR_3x_DEPRECATED=ON -DWITH_ALSA=OFF -DWITH_PULSE=OFF -DWITH_CUPS=OFF \
  -DWITH_KRB5=OFF -DWITH_FUSE=OFF -DWITH_PCSC=OFF -DWITH_SHADOW=OFF -DWITH_PROXY=OFF \
  -DCHANNEL_URBDRC=OFF -DCHANNEL_URBDRC_CLIENT=OFF -DWITH_UNICODE_BUILTIN=ON
