#!/usr/bin/env bash
# Сборка тестовых пакетов Нова на macOS/Linux.
#
# Готовит в папку dist:
#   * Nova-<версия>-portable-<платформа>.zip — портативная версия для текущей системы;
#   * Nova-watch-debug.apk                  — приложение для часов.
#
# Windows-пакет здесь собрать нельзя: jpackage делает пакет только под свою систему.
# Для Windows есть scripts/build-test-packages.ps1 — он собирает MSI и ZIP на Windows.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p dist

./gradlew --no-daemon :wear:assembleDebug
cp wear/build/outputs/apk/debug/wear-debug.apk dist/Nova-watch-debug.apk

./gradlew --no-daemon :desktop:portableZip

ls -lh dist
