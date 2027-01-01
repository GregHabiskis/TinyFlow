#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
cd "$(dirname "$0")"
target=x86_64-pc-windows-gnu
test "$(git -C ../../build/tinyasr rev-parse HEAD)" = c2e03f26442ab2e4b9e14c3919a85eede2f86d84
mkdir -p target/bundle
cargo metadata --locked --format-version 1 --filter-platform "$target" >target/metadata.json
python3 - <<'PY'
import json, os, shutil, hashlib
from pathlib import Path
catalog=json.loads(Path('../linux/catalog.json').read_text())
default=Path.home()/'.local/share/tinyflow/models'/catalog['revision']
root=Path(os.getenv('TINYFLOW_MODELS', default))
for name, expected in json.loads(Path('english.json').read_text()).items():
    dest=Path('target/bundle')/name
    shutil.copyfile(root/name,dest)
    if hashlib.sha256(dest.read_bytes()).hexdigest()!=expected:
        raise SystemExit(f'Unexpected SHA-256 for {name}')
with open('target/dependency-licenses.txt','w') as notices:
    for pkg in json.loads(Path('target/metadata.json').read_text())['packages']:
        if not pkg['source']: continue
        print(pkg['name'],pkg['version'],pkg['license'],file=notices)
        for path in sorted(Path(pkg['manifest_path']).parent.iterdir()):
            if path.name.lower().startswith(('license','copyright','notice')) and path.is_file():
                print(path.read_text(errors='replace'),file=notices)
PY
x86_64-w64-mingw32-windres app.rc -O coff -o target/app.o
# Older GNU ld versions can misrelocate Rust's Windows thread-local storage.
# Use Rust's bundled LLD for the last link while keeping MinGW's CRT.
lld="$(rustc --print sysroot)/lib/rustlib/$(rustc -vV | sed -n 's/^host: //p')/bin/gcc-ld/ld.lld"
test -x "$lld"
mkdir -p target/linker
ln -sf "$lld" target/linker/ld
cargo rustc --locked --release --target "$target" --bin TinyFlow -- \
    -C "link-arg=-B$PWD/target/linker/" -C "link-arg=$PWD/target/app.o"
makensis -V2 setup.nsi
sha256sum TinyFlow-Setup.exe
