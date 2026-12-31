#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
cd "$(dirname "$0")"
TINYASR="${TINYASR:-../../build/tinyasr}"
TOOLS="${TOOLS:-${XDG_CACHE_HOME:-$HOME/.cache}/tinyflow-tools}"
mkdir -p "$TOOLS"
for item in appimagetool runtime; do
    if [[ $item == runtime ]]; then
        src=type2-runtime/releases/download/continuous/runtime-x86_64
        digest=617aa77314d57c8b8e4fae9c3f0b35af7b30d5529cb69e98f64f92510ed98a46
    else
        src=appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage
        digest=e8c1169c4af66c3184d7ee110713d4be04befe671fa358e2c1591ee840553b03
    fi
    [[ -e "$TOOLS/$item" ]] || curl -fsSL "https://github.com/AppImage/$src" -o "$TOOLS/$item"
    echo "$digest  $TOOLS/$item" | sha256sum -c -
done
chmod +x "$TOOLS/appimagetool"
test "$(git -C "$TINYASR" rev-parse HEAD)" = c2e03f26442ab2e4b9e14c3919a85eede2f86d84
if [[ ! -f libtinyasr.so ]] || [[ -n $(find "$TINYASR/src" -newer libtinyasr.so -print -quit) ]]; then
    rustc --edition=2024 --crate-type=cdylib --crate-name tinyasr \
        --cfg 'feature="std"' --cfg 'feature="c-api"' -C opt-level=3 \
        -C panic=abort -C strip=symbols "$TINYASR/src/lib.rs" -o libtinyasr.so
fi
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
app="$stage/TinyFlow.AppDir"
lib="$app/usr/lib"
data="$app/usr/share/tinyflow"
py=$(python3 -c 'import sysconfig;print(sysconfig.get_path("stdlib"))')
mkdir -p "$data/licenses" "$app/usr/bin" "$lib/girepository-1.0"
cc -Wall -Wextra -Wno-unused-parameter -Os -s launcher.c tray.c -o "$app/usr/bin/tinyflow" \
    $(pkg-config --cflags --libs gio-2.0)
cc -shared -O3 -fPIC -o libpcm.so pcm.c -lm
cp main.py ui.py engine.py catalog.json libtinyasr.so libpcm.so tinyflow.svg "$data"
cp AppRun org.tinyflow.Linux.desktop tinyflow.svg "$app/"
python3 - "$app/tinyflow.png" <<'PY'
import sys,gi
gi.require_version("GdkPixbuf","2.0")
from gi.repository import GdkPixbuf
GdkPixbuf.Pixbuf.new_from_file_at_scale("tinyflow.svg",256,256,True).savev(sys.argv[1],"png",[],[])
PY
chmod +x "$app/AppRun"
cp -L /usr/bin/{python3,wtype,parec} "$app/usr/bin/"
# Use desktop GTK, audio and Wayland drivers; ship Python, GI bindings and overlay support.
python3 - "$py" "$lib" <<'PY'
from pathlib import Path
import py_compile,shutil,sys
src,lib=map(Path,sys.argv[1:])
dst=lib/src.name
skip=shutil.ignore_patterns('__pycache__','*.pyc','site-packages','config-*','idlelib',
    'ensurepip','tkinter','turtledemo','test','_test*','*_test.*','unittest','pydoc_data',
    '_pyrepl','Tools','_tkinter.*','turtle.py','distutils','venv')
shutil.copytree(src,dst,ignore=skip)
for module in ('gi','cairo'):
    shutil.copytree(src/'site-packages'/module,dst/'site-packages'/module,ignore=skip)
# Compile the hot import path once, not every time a cold worker starts.
import ctypes,hashlib,json,signal,socket,subprocess,threading,gi
gi.require_version('Gtk','3.0')
gi.require_version('GtkLayerShell','0.1')
from gi.repository import GLibUnix,Gtk,GtkLayerShell
for module in list(sys.modules.values()):
    path=Path(getattr(module,'__file__','') or '')
    if path.suffix=='.py' and path.is_relative_to(src):
        target=dst/path.relative_to(src)
        if target.exists():
            py_compile.compile(str(target),dfile=str(path),doraise=True,
                invalidation_mode=py_compile.PycInvalidationMode.UNCHECKED_HASH)
PY
cp -L /usr/lib/libgtk-layer-shell.so.0 "$lib"
cp /usr/lib/girepository-1.0/{GtkLayerShell-0.1,Gtk-3.0,Gdk-3.0,Atk-1.0,GdkPixbuf-2.0,Pango-1.0,PangoCairo-1.0,cairo-1.0}.typelib "$lib/girepository-1.0/"
cp ../../LICENSE "$data/licenses/TinyFlow.txt"
cp "$TINYASR/LICENSE" "$data/licenses/TinyASR.txt"
cp /usr/share/licenses/wtype/LICENSE "$data/licenses/wtype.txt"
cp "$py/LICENSE.txt" "$data/licenses/Python.txt"
cp /usr/share/licenses/spdx/{LGPL-2.1-only,LGPL-3.0-only,MPL-1.1}.txt "$data/licenses/"
ARCH=x86_64 "$TOOLS/appimagetool" -n --runtime-file "$TOOLS/runtime" \
    --mksquashfs-opt=-processors --mksquashfs-opt=2 \
    --mksquashfs-opt=-b --mksquashfs-opt=16384 "$app" "$stage/TinyFlow-x86_64.AppImage"
# Never truncate the backing file of a mounted AppImage.
mv "$stage/TinyFlow-x86_64.AppImage" TinyFlow-x86_64.AppImage
