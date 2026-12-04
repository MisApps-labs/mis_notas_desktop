#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ferlagod
# Mis Notas — https://github.com/MisApps-labs/mis_notas_desktop
#
# Formatos de Linux que no genera jpackage, a partir de `./gradlew createDistributable`:
#   - mis-notas-<versión>-linux-x64.tar.gz  (portátil; lo usa el paquete de Arch)
#   - Mis_Notas-<versión>-x86_64.AppImage   (cualquier distribución)
#   - PKGBUILD                              (paquete mis-notas-bin para Arch/AUR, con su suma)
# Todos llevan su propio Java, como los .deb y .rpm.
#
# Uso: tools/linux-portable.sh /ruta/a/appimagetool
set -euo pipefail

APPIMAGETOOL="${1:?Falta la ruta de appimagetool}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="$(sed -n 's/^val appVersion = "\(.*\)"$/\1/p' "$ROOT/app/build.gradle.kts")"
[ -n "$VERSION" ] || { echo "No se encuentra appVersion en app/build.gradle.kts" >&2; exit 1; }

# Aplicación ya montada por Compose (con su Java): app/build/compose/binaries/main/app/<nombre>/
APPS="$ROOT/app/build/compose/binaries/main/app"
SRC="$(find "$APPS" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
[ -n "$SRC" ] || { echo "Ejecuta antes ./gradlew createDistributable" >&2; exit 1; }
LAUNCHER="$(find "$SRC/bin" -maxdepth 1 -type f -perm -u+x | head -n 1)"
[ -n "$LAUNCHER" ] || { echo "No hay lanzador en $SRC/bin" >&2; exit 1; }
LAUNCHER_NAME="$(basename "$LAUNCHER")"

OUT="$ROOT/app/build/compose/binaries/main/portable"
STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT
rm -rf "$OUT" && mkdir -p "$OUT"

# Carpeta portátil: la app, un lanzador sin espacios en el nombre, el .desktop y el icono.
APP="$STAGE/mis-notas"
cp -a "$SRC" "$APP"
cat > "$APP/mis-notas" <<LAUNCH
#!/bin/sh
exec "\$(dirname "\$(readlink -f "\$0")")/bin/$LAUNCHER_NAME" "\$@"
LAUNCH
chmod 755 "$APP/mis-notas"
install -Dm644 "$ROOT/packaging/linux/mis-notas.desktop" "$APP/share/applications/mis-notas.desktop"
install -Dm644 "$ROOT/app/icons/icon.png" "$APP/share/icons/hicolor/512x512/apps/mis-notas.png"

TARBALL="mis-notas-$VERSION-linux-x64.tar.gz"
tar -C "$STAGE" -czf "$OUT/$TARBALL" mis-notas

# AppImage.
APPDIR="$STAGE/MisNotas.AppDir"
mkdir -p "$APPDIR/opt"
cp -a "$APP" "$APPDIR/opt/mis-notas"
cat > "$APPDIR/AppRun" <<'RUN'
#!/bin/sh
HERE="$(dirname "$(readlink -f "$0")")"
exec "$HERE/opt/mis-notas/mis-notas" "$@"
RUN
chmod 755 "$APPDIR/AppRun"
cp "$ROOT/packaging/linux/mis-notas.desktop" "$APPDIR/mis-notas.desktop"
cp "$ROOT/app/icons/icon.png" "$APPDIR/mis-notas.png"
ln -s mis-notas.png "$APPDIR/.DirIcon"
# Sin FUSE (p. ej. en GitHub Actions) appimagetool se ejecuta extrayéndose.
ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 "$APPIMAGETOOL" --no-appstream "$APPDIR" "$OUT/Mis_Notas-$VERSION-x86_64.AppImage"

# PKGBUILD para Arch con la versión y la suma de este tarball.
SHA="$(sha256sum "$OUT/$TARBALL" | cut -d' ' -f1)"
sed -e "s/@VERSION@/$VERSION/g" -e "s/@SHA256@/$SHA/g" "$ROOT/packaging/aur/PKGBUILD.in" > "$OUT/PKGBUILD"

ls -l "$OUT"
