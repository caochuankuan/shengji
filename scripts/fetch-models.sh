#!/usr/bin/env bash
# Downloads the models bundled in the APK (pinned to the same upstream commit as native/tinyasr).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REV=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
DIR="$ROOT/app/src/main/assets/models"
mkdir -p "$DIR"
for f in zh.tzf silero_vad.onnx tinylid.bin tinypar.tpar; do
  [ -s "$DIR/$f" ] && continue
  echo "downloading $f"
  ok=0
  for base in "https://raw.githubusercontent.com/dkaraush/tinyasr/$REV/models" \
              "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models" \
              "https://hf-mirror.com/TelegramMessenger/TinyASR/resolve/main/models"; do
    if curl -fL --retry 2 -o "$DIR/$f.gz" "$base/$f.gz" && gunzip -c "$DIR/$f.gz" > "$DIR/$f.part"; then
      mv "$DIR/$f.part" "$DIR/$f"; ok=1; break
    fi
  done
  rm -f "$DIR/$f.gz" "$DIR/$f.part"
  [ "$ok" = 1 ] || { echo "failed to download $f" >&2; exit 1; }
done
