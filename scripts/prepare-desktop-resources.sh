#!/usr/bin/env bash
# Ресурсы, которые вшиваются в установщики для Linux (desktop/resources/common):
#  - vosk-model-ru — распознавание русской речи без интернета;
#  - nova-voice/<id> — встроенный русский «Голос Нова» (Piper VITS для sherpa-onnx), тот же, что на телефоне.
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

VOICE="denis"
SHA="8bcfc5cea11b0d943d03f6b4d4da0eacf8b5ec2af5c35ff021a03c65b16c2138"
TARGET="$COMMON/nova-voice/$VOICE"
if [ ! -f "$TARGET/vits-piper-ru_RU-$VOICE-medium/tokens.txt" ]; then
  TMP="$(mktemp -d)"
  trap 'rm -rf "$TMP"' EXIT
  echo "Скачиваю голос $VOICE…"
  curl -fL --retry 5 --retry-delay 5 --connect-timeout 30 \
    -o "$TMP/voice.zip" "https://github.com/Lucky2356/loli_ai/releases/download/voices-v1/loli-voice-ru-$VOICE.zip"
  ACTUAL="$(sha256sum "$TMP/voice.zip" | cut -d' ' -f1)"
  if [ "$ACTUAL" != "$SHA" ]; then
    echo "Голос $VOICE повреждён: $ACTUAL" >&2
    exit 1
  fi
  mkdir -p "$TARGET"
  unzip -q "$TMP/voice.zip" -d "$TARGET"
  rm -rf "$TMP"
  trap - EXIT
fi

ls "$COMMON/vosk-model-ru/am/final.mdl"
ls "$TARGET/vits-piper-ru_RU-$VOICE-medium/tokens.txt"
