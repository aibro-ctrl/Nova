#!/usr/bin/env bash
# Ресурсы, которые вшиваются в установщики для Linux (desktop/resources/common):
#  - vosk-model-ru — распознавание русской речи без интернета;
#  - nova-voice/alena — встроенный русский «Голос Нова» (Piper VITS + словарь с ударениями), как на телефоне.
# Тот же набор, что для Windows (scripts/prepare-desktop-resources.ps1): пакет ставится — и всё работает,
# без скачивания моделей при первом запуске.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
COMMON="$ROOT/desktop/resources/common"
mkdir -p "$COMMON"

if [ ! -f "$COMMON/vosk-model-ru/am/final.mdl" ]; then
  TMP="$(mktemp -d)"
  trap 'rm -rf "$TMP"' EXIT
  echo "Скачиваю модель речи vosk-model-small-ru-0.22…"
  curl -fL --retry 5 --retry-delay 5 --connect-timeout 30 \
    -o "$TMP/vosk.zip" "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"
  unzip -q "$TMP/vosk.zip" -d "$TMP"
  rm -rf "$COMMON/vosk-model-ru"
  mv "$TMP/vosk-model-small-ru-0.22" "$COMMON/vosk-model-ru"
  rm -rf "$TMP"
  trap - EXIT
fi

VOICE="alena"
TARGET="$COMMON/nova-voice/$VOICE"
if [ ! -f "$TARGET/model.onnx" ] || [ ! -f "$TARGET/tokens.txt" ]; then
  python3 "$ROOT/scripts/prepare-nova-voice.py" "$TARGET"
fi

ls "$COMMON/vosk-model-ru/am/final.mdl"
ls "$TARGET/model.onnx"
ls "$TARGET/espeak-ng-data/.nova-dict"
