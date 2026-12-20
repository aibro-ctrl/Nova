#!/usr/bin/env python3
"""Собирает вшитый голос «Алёна» (новое поколение, словарь с ударениями) для установщиков ПК.

Структура каталога та же, что получается при скачивании голоса в приложении:
  <target>/model.onnx            — модель с дописанными метаданными sherpa-onnx
  <target>/model.onnx.json       — параметры модели (inference)
  <target>/tokens.txt            — карта фонем из .onnx.json
  <target>/espeak-ng-data/...    — словарь произношения и базовые файлы espeak
  <target>/espeak-ng-data/.nova-dict — метка версии словаря
Ничего секретного: адреса закреплены за коммитами, все файлы проверяются по sha256.
"""
import hashlib
import json
import os
import shutil
import sys
import urllib.request

DICT_VERSION = "342474b"
DICT_BASE = "https://raw.githubusercontent.com/mitrokun/espeak-ng-data/342474b9fb6291085e10648ac0f9b84dcf68f028/espeak-ng-data"
HF = "https://huggingface.co/rraaww/ru_piper/resolve/ba4a8c784ff536f71e4dd48bd6815092fb02cd65"
MODEL_MAIN = "https://huggingface.co/rraaww/ru_piper/resolve/ba4a8c784ff536f71e4dd48bd6815092fb02cd65/ru_RU-sova200-medium.onnx"
MODEL_SHA = "f8f16aa1f69ea7086d5fb65b3028ec17542099475f8103f30c0b0a6fb8b8ac2f"
MODEL_BYTES = 63_516_201
JSON_SHA = "dd8369fc866268211807d119215033a4189113bc7384df34075e03c8bed1bb01"
JSON_BYTES = 5074
DICT_FILES = {
    "ru_dict": "61f53c8d9f8d418688a5278fb2aa7def1bd96ba9c4695500ad93a0363e6a8391",
    "phondata": "74f2f4f74e2e4fa2ff0848c9b183eb0cc105fac45634d2813e61e08a92872d1f",
    "phontab": "1bca6ff15224faf125a3545d7c991cca512150ba936eb2f92cecf23951d5f101",
    "phonindex": "5b11175c3e8a0063dbf9ce2fb7f72e8a525b0d53223193b1485e606d9e0e4ad7",
    "phondata-manifest": "d692a0f9fa209dfd1e82baf5a096046074bdbd7992732d0c8130401dd3dcc22a",
}
BASE_FILES = ["intonations", "en_dict", "lang/zle/ru"]


def fetch(url: str, expected_sha: str, dest: str) -> None:
    tmp = dest + ".part"
    urllib.request.urlretrieve(url, tmp)
    digest = hashlib.sha256(open(tmp, "rb").read()).hexdigest()
    if digest != expected_sha:
        os.remove(tmp)
        raise SystemExit(f"{os.path.basename(dest)} повреждён: {digest}")
    os.replace(tmp, dest)


def varint(n: int) -> bytes:
    out = bytearray()
    while n >= 0x80:
        out.append((n & 0x7F) | 0x80)
        n >>= 7
    out.append(n)
    return bytes(out)


def field(number: int, text: str) -> bytes:
    data = text.encode("utf-8")
    return varint((number << 3) | 2) + varint(len(data)) + data


def metadata(sample_rate: int) -> bytes:
    entries = {
        "model_type": "vits",
        "comment": "piper",
        "language": "Russian",
        "voice": "ru",
        "version": "1",
        "has_espeak": "1",
        "has_g2pw": "0",
        "n_speakers": "1",
        "sample_rate": str(sample_rate),
    }
    out = bytearray()
    for key, value in entries.items():
        entry = field(1, key) + field(2, value)
        out += varint((14 << 3) | 2) + varint(len(entry)) + entry
    return bytes(out)


def main() -> None:
    # В Windows-консоли GitHub Actions stdout может быть в cp1251/cp1252, и символы вроде «…»
    # роняют печать с UnicodeEncodeError. Явно переводим вывод в UTF-8.
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="replace")
    if len(sys.argv) < 2:
        raise SystemExit("usage: prepare-nova-voice.py <target-dir>")
    target = sys.argv[1]
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    base_src = os.path.join(root, "desktop", "src", "main", "resources", "espeak-base")
    model = os.path.join(target, "model.onnx")
    if os.path.isfile(model) and os.path.isfile(os.path.join(target, "tokens.txt")):
        print(f"Голос уже подготовлен: {target}")
        return
    if os.path.isdir(target):
        shutil.rmtree(target)
    data = os.path.join(target, "espeak-ng-data")
    os.makedirs(data, exist_ok=True)
    os.makedirs(os.path.join(data, "lang", "zle"), exist_ok=True)

    print("Скачиваю модель Алёны (63 МБ)…")
    fetch(MODEL_MAIN, MODEL_SHA, model)
    cfg_path = os.path.join(target, "model.onnx.json")
    fetch(f"{HF}/ru_RU-sova200-medium.onnx.json", JSON_SHA, cfg_path)
    cfg = json.load(open(cfg_path, encoding="utf-8"))

    # Метаданные sherpa-onnx дописываются в конец protobuf-модели (как в OnnxMetadata.kt).
    with open(model, "ab") as f:
        f.write(metadata(int(cfg["audio"]["sample_rate"])))

    with open(os.path.join(target, "tokens.txt"), "w", encoding="utf-8") as f:
        for sym, ids in cfg["phoneme_id_map"].items():
            if len(sym) == 1:
                f.write(f"{sym} {ids[0]}\n")

    print("Скачиваю словарь произношения…")
    for name, sha in DICT_FILES.items():
        fetch(f"{DICT_BASE}/{name}", sha, os.path.join(data, name))
    for name in BASE_FILES:
        src = os.path.join(base_src, name.replace("/", os.sep))
        dst = os.path.join(data, name.replace("/", os.sep))
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copyfile(src, dst)
    with open(os.path.join(data, ".nova-dict"), "w", encoding="utf-8") as f:
        f.write(DICT_VERSION)
    print(f"Готово: {target}")


if __name__ == "__main__":
    main()
