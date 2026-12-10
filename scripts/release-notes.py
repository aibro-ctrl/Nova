#!/usr/bin/env python3
"""Собирает описание GitHub-релиза из «Что нового» этой версии.

Текст релиза больше не пишется руками в workflow: источником служат те же
Changelog.kt, что показываются в приложениях. Так на странице релиза всегда
видно именно то, что человек прочитает в «Что нового».

Использование:
    python3 scripts/release-notes.py 4.0.0 > release-notes.md
"""
from __future__ import annotations

import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOURCES = (
    ("Телефон", ROOT / "app/src/main/java/ai/nova/app/ui/Changelog.kt"),
    ("Компьютер", ROOT / "desktop/src/main/kotlin/ai/nova/desktop/ui/Changelog.kt"),
)


def parse(path: Path) -> dict[str, tuple[str, list[tuple[str, list[str]]]]]:
    """Версия → (название, [(раздел, [пункты])]).

    Формат Changelog.kt стабилен: Release("x", "title", listOf(ReleaseSection(...))).
    Разбираем по строкам, а не подключаем Kotlin: скрипт запускается в CI до сборки.
    """
    text = path.read_text(encoding="utf-8")
    result: dict[str, tuple[str, list[tuple[str, list[str]]]]] = {}
    # Блок одной версии заканчивается закрывающей скобкой Release на отступе 8 пробелов.
    for block in re.findall(r"^        Release\(\n(.*?)^        \),", text, re.S | re.M):
        head = re.match(r'\s*"([^"]+)",\s*"([^"]+)",\s*listOf\(', block)
        if not head:
            continue
        version, title = head.group(1), head.group(2)
        sections: list[tuple[str, list[str]]] = []
        for part in block.split("ReleaseSection(")[1:]:
            strings = re.findall(r'"([^"]*)"', part)
            if len(strings) >= 2:
                sections.append((strings[0], strings[1:]))
        result[version] = (title, sections)
    return result


def find(releases: dict[str, tuple[str, list[tuple[str, list[str]]]]], version: str):
    """Ищет версию, допуская пререлизные суффиксы: 4.1.0-beta → 4.1.0."""
    key = version.removeprefix("v").strip()
    if key in releases:
        return releases[key]
    base = key.split("-", 1)[0]
    if base in releases:
        return releases[base]
    for candidate, release in releases.items():
        if key.startswith(candidate):
            return release
    return None


def main() -> int:
    if len(sys.argv) != 2:
        print("Использование: release-notes.py <версия>", file=sys.stderr)
        return 2
    version = sys.argv[1].removeprefix("v")
    commit = os.environ.get("COMMIT", "").strip()
    repository = os.environ.get("GITHUB_REPOSITORY", "aibro-ctrl/Nova")

    lines: list[str] = []
    if commit:
        lines += [f"Сборка из коммита {commit}.", ""]
    lines.append(f"# Нова {version}")

    found = False
    for label, path in SOURCES:
        if not path.is_file():
            continue
        release = find(parse(path), version)
        if release is None:
            continue
        title, sections = release
        found = True
        lines += ["", f"## {label} — {title}"]
        for section, items in sections:
            lines += ["", f"### {section}"]
            lines += [f"- {item}" for item in items]

    if not found:
        print(f"::error::В Changelog.kt нет версии {version}", file=sys.stderr)
        return 1

    lines += [
        "",
        "---",
        "**Контрольные суммы SHA-256** — в приложенном `SHA256SUMS.txt`. "
        f"Отпечаток ключа подписи — в [docs/SIGNING.md](https://github.com/{repository}/blob/main/docs/SIGNING.md).",
    ]
    print("\n".join(lines))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
