#!/bin/sh
# Descarga de TUL las fuentes de la PYNQ-Z2 que cita boards/pynq-z2.yaml y comprueba su SHA-256.
# No se distribuyen con el proyecto porque TUL no indica una licencia que lo permita.
set -eu
DEST="$(cd "$(dirname "$0")" && pwd)/pynq-z2"
BASE=https://dpoauwgwqsy2x.cloudfront.net/Download
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

verificar() { echo "$2  $1" | sha256sum -c --quiet - || { echo "SHA-256 distinto: $1" >&2; exit 1; }; }

curl -fsSL --max-time 120 -o "$TMP/xdc.zip" "$BASE/pynq-z2_v1.0.xdc.zip"
curl -fsSL --max-time 120 -o "$TMP/board.zip" "$BASE/pynq-z2.zip"
verificar "$TMP/xdc.zip" 60e6d72e3fd9d8771da60567e038be2e69baf9a95290b627a4955aa89c3048f3
verificar "$TMP/board.zip" 6fba4c40db5a0c480ca96b2f41719f57e83728a54ac9823578ac21667b2e4e7f

mkdir -p "$DEST/board-files-A.0"
unzip -p "$TMP/xdc.zip" '*PYNQ-Z2 v1.0.xdc' > "$DEST/PYNQ-Z2_v1.0.xdc"
unzip -p "$TMP/board.zip" '*A.0/board.xml' > "$DEST/board-files-A.0/board.xml"
unzip -p "$TMP/board.zip" '*A.0/part0_pins.xml' > "$DEST/board-files-A.0/part0_pins.xml"
verificar "$DEST/PYNQ-Z2_v1.0.xdc" 07441e999bac956c77e78091c782cade278efc5a78affc51e5b12b4800b1fe73
verificar "$DEST/board-files-A.0/board.xml" a565dcb39737d551cbbbb73c0053b973c40bb3dce2274943370d3032c0fea9ae
verificar "$DEST/board-files-A.0/part0_pins.xml" 3c809473938e135a925b563b5371c8687ee05c4089376e7318c0c56524cc8a0f
echo "Fuentes de TUL en $DEST"
