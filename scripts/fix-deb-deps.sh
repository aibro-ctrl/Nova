#!/usr/bin/env bash
# Приводит deb-пакет к виду, который ставится и на новых, и на старых системах.
#
# 1. Зависимости. Ubuntu 24.04 перешла на 64-битный time_t и переименовала часть библиотек:
#    libasound2 → libasound2t64, libpng16-16 → libpng16-16t64. jpackage берёт зависимости со
#    сборочной машины, поэтому в deb попадают имена *t64 — на Debian 12 и Ubuntu 22.04 таких
#    пакетов нет, и установка падает на неразрешённых зависимостях. Заменяем их на альтернативы:
#    «libasound2t64 | libasound2» ставится везде.
#
# 2. Пункт меню. postinst вызывает xdg-desktop-menu и падает с кодом 3, если системы XDG нет
#    или каталог меню недоступен (установка в контейнер, в CI). Приложение при этом полностью
#    работоспособно, поэтому неудачная регистрация в меню не должна срывать установку пакета.
#
# Использование: scripts/fix-deb-deps.sh path/to/nova-3.10.0-linux-x64.deb
set -euo pipefail

DEB="${1:?укажите путь к deb-пакету}"
DEB="$(cd "$(dirname "$DEB")" && pwd)/$(basename "$DEB")"
[ -f "$DEB" ] || { echo "Нет файла: $DEB" >&2; exit 1; }
command -v dpkg-deb >/dev/null || { echo "Нужен dpkg-deb (Debian/Ubuntu)" >&2; exit 1; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

dpkg-deb -R "$DEB" "$WORK/root"
CONTROL="$WORK/root/DEBIAN/control"
[ -f "$CONTROL" ] || { echo "В пакете нет DEBIAN/control" >&2; exit 1; }

python3 - "$CONTROL" "$WORK/root/DEBIAN/postinst" "$WORK/root/DEBIAN/prerm" <<'PY'
import os
import re
import sys

control, postinst, prerm = sys.argv[1], sys.argv[2], sys.argv[3]

with open(control, encoding="utf-8") as handle:
    lines = handle.read().split("\n")
patched = []
for line in lines:
    if line.startswith("Depends:"):
        deps = []
        for dep in line[len("Depends:"):].split(","):
            dep = dep.strip()
            renamed = re.fullmatch(r"([a-z0-9][a-z0-9.+-]*?)t64", dep)
            deps.append("{} | {}".format(dep, renamed.group(1)) if renamed else dep)
        line = "Depends: " + ", ".join(deps)
        print(line)
    patched.append(line)
with open(control, "w", encoding="utf-8") as handle:
    handle.write("\n".join(patched))

# xdg-desktop-menu не критичен для работы приложения и падает там, где нет системы XDG
# (контейнер, CI, минимальная установка). Тогда кладём пункт меню файлом — он там же, где его
# ищут оболочки, — а установку в любом случае не срываем.
MENU = "/usr/share/applications/nova-Nova.desktop"
FALLBACK = {
    "install": "mkdir -p /usr/share/applications && cp /opt/nova/lib/nova-Nova.desktop {}".format(MENU),
    "uninstall": "rm -f {}".format(MENU),
}
for path in (postinst, prerm):
    if not os.path.exists(path):
        continue
    with open(path, encoding="utf-8") as handle:
        script = handle.read()

    def replace(match):
        command = match.group(0).strip()
        action = match.group(1)
        return '{} || {{ {} || echo "nova: не удалось обновить меню приложений" >&2; }}'.format(
            command, FALLBACK[action]
        )

    fixed = re.sub(
        r"(?m)^xdg-desktop-menu\s+(install|uninstall)\s+(\S+)\s*$",
        replace,
        script,
    )
    if fixed != script:
        with open(path, "w", encoding="utf-8") as handle:
            handle.write(fixed)
        os.chmod(path, 0o755)
        print("Скрипт обновлён:", os.path.basename(path))
PY

# --root-owner-group: файлы принадлежат root, хотя сборка идёт без fakeroot.
dpkg-deb --root-owner-group -b "$WORK/root" "$WORK/nova.deb" >/dev/null
mv "$WORK/nova.deb" "$DEB"

# Проверка, что пакет читается: dpkg-deb разбирает структуру и печатает поля.
dpkg-deb -I "$DEB" | sed -n '1,12p'
dpkg-deb -c "$DEB" >/dev/null
echo "Пакет пересобран и проверен: $(basename "$DEB")"
