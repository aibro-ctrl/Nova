#!/usr/bin/env bash
# Быстрая проверка перед коммитом и релизом.
#
# Ловит то, что чаще всего краснеет уже после публикации:
#   • мёртвый код (detekt) — те же проверки, что в job «Dead code check»;
#   • тесты ядра и телефона;
#   • lint Android;
#   • тесты компьютерной версии.
#
# Запуск: ./scripts/preflight.sh
set -euo pipefail
cd "$(dirname "$0")/.."

echo "== Мёртвый код =="
./scripts/detekt.sh

echo "== Текст релиза =="
VERSION="$(sed -nE 's/^val APP_VERSION = "([^"]+)".*/\1/p' app/build.gradle.kts | head -1)"
python3 scripts/release-notes.py "$VERSION" >/dev/null

echo "== Тесты ядра =="
./gradlew --no-daemon -Pnova.skipAndroid=true :core:test :core-model:test :core-qr:test

echo "== Тесты и lint телефона =="
./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug

echo "== Тесты компьютера =="
./gradlew --no-daemon :desktop:test

echo "Готово: проверки прошли."
