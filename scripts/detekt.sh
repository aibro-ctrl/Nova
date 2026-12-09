#!/usr/bin/env bash
# Проверка мёртвого кода: неиспользуемые импорты, приватные классы, функции и свойства.
# Версия и контрольная сумма закреплены: подменённый detekt в CI не запустится.
set -euo pipefail

VERSION="1.23.8"
SHA256="2ce2ff952e150baf28a29cda70a363b0340b3e81a55f43e51ec5edffc3d066c1"
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/nova-detekt"
JAR="$CACHE/detekt-cli-$VERSION-all.jar"

hash_file() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    else
        shasum -a 256 "$1" | awk '{print $1}'
    fi
}

mkdir -p "$CACHE"
if [ ! -f "$JAR" ] || [ "$(hash_file "$JAR")" != "$SHA256" ]; then
    echo "Скачиваю detekt ${VERSION}..."
    TMP="$JAR.part"
    curl -fsSL --retry 3 -o "$TMP" \
        "https://github.com/detekt/detekt/releases/download/v$VERSION/detekt-cli-$VERSION-all.jar"
    ACTUAL="$(hash_file "$TMP")"
    if [ "$ACTUAL" != "$SHA256" ]; then
        rm -f "$TMP"
        echo "Неверная контрольная сумма detekt: $ACTUAL" >&2
        exit 1
    fi
    mv "$TMP" "$JAR"
fi

cd "$(dirname "$0")/.."
mkdir -p build/reports
exec java -jar "$JAR" \
    --input core/src/main/kotlin,app/src/main/java,wear/src/main/java,desktop/src/main/kotlin,shared-ui/src/main/kotlin \
    --config detekt.yml \
    --report "txt:build/reports/detekt.txt"
