#!/usr/bin/env python3
"""Рисует фоны страниц установщика Windows в стиле Нова (Quiet Utility).

Картинки нужны WiX-мастеру: 587x387 пикселей — это окно 440x290 единиц диалога.
Запуск из корня репозитория: python3 scripts/make-windows-installer-art.py
"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "desktop" / "packaging" / "windows"
ICON = ROOT / "desktop" / "src" / "main" / "resources" / "icons" / "nova.png"
FONTS = ROOT / "desktop" / "src" / "main" / "resources" / "fonts"

W, H = 587, 387
S = 3  # рисуем в три раза крупнее и уменьшаем — буквы и круги без «лесенки»

PAPER = (247, 245, 240)
INK = (36, 33, 28)
MUTED = (111, 107, 100)
FAINT = (154, 149, 140)
MINT = (221, 235, 227)
SAGE = (201, 221, 211)
DEEP_SAGE = (184, 211, 200)
LINE = (201, 221, 211)
ACCENT = (35, 143, 131)


def font(name: str, size: float) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(str(FONTS / name), int(round(size * S)))


REGULAR = "manrope_regular.ttf"
MEDIUM = "manrope_medium.ttf"
SEMIBOLD = "manrope_semibold.ttf"
BOLD = "manrope_bold.ttf"


def rgb_layer(size, color, alpha):
    layer = Image.new("RGBA", size, (0, 0, 0, 0))
    return layer


def blob(canvas: Image.Image, cx: float, cy: float, r: float, color, alpha: int, blur: float):
    layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    box = [(cx - r) * S, (cy - r) * S, (cx + r) * S, (cy + r) * S]
    d.ellipse(box, fill=color + (alpha,))
    layer = layer.filter(ImageFilter.GaussianBlur(blur * S))
    canvas.alpha_composite(layer)


def arc(canvas: Image.Image, cx: float, cy: float, r: float, start: float, end: float, alpha: int):
    layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.arc(
        [(cx - r) * S, (cy - r) * S, (cx + r) * S, (cy + r) * S],
        start, end, fill=DEEP_SAGE + (alpha,), width=max(1, int(1.4 * S)),
    )
    canvas.alpha_composite(layer)


def base_canvas() -> Image.Image:
    canvas = Image.new("RGBA", (W * S, H * S), PAPER + (255,))
    # Тёплые органические пятна справа — как фон приложения, только тише.
    blob(canvas, W + 18, H - 42, 150, SAGE, 105, 22)
    blob(canvas, W - 78, H + 34, 125, MINT, 165, 18)
    blob(canvas, W + 42, 26, 120, MINT, 85, 26)

    # Нижняя волна: начинается у нижнего края, чтобы слева не было видно стыка.
    layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    pts = []
    for i in range(0, 61):
        t = i / 60
        x = 230 + (W - 230) * t
        y = H - 58 * (t ** 1.7)
        pts.append((x * S, y * S))
    pts += [(W * S, H * S), (230 * S, H * S)]
    d.polygon(pts, fill=SAGE + (95,))
    canvas.alpha_composite(layer)

    # Тонкие дуги вместо теней и градиентов.
    arc(canvas, W - 44, 48, 96, 80, 215, 105)
    arc(canvas, W - 86, H - 30, 118, 195, 330, 85)

    # Знак и название.
    size = int(50 * S)
    icon = Image.open(ICON).convert("RGBA").resize((size, size), Image.LANCZOS)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, size - 1, size - 1], radius=int(size * 0.19), fill=255)
    canvas.paste(icon, (int(44 * S), int(34 * S)), mask)

    d = ImageDraw.Draw(canvas)
    d.text((104 * S, 32 * S), "Нова", font=font(BOLD, 30), fill=INK + (255,), anchor="lt")
    d.rounded_rectangle([106 * S, 77 * S, 124 * S, 80 * S], radius=2 * S, fill=ACCENT + (255,))
    return canvas


def put(canvas: Image.Image, xy, text: str, font_name: str, size: float, color, anchor="lt"):
    ImageDraw.Draw(canvas).text(
        (xy[0] * S, xy[1] * S), text, font=font(font_name, size), fill=color + (255,), anchor=anchor,
    )


def finish(canvas: Image.Image, name: str):
    image = canvas.convert("RGB").resize((W, H), Image.LANCZOS)
    image.save(OUT / name, "BMP", quality=95)
    print("готово:", OUT / name)


def page(headline: str, subtitle: str, name: str, lines=()):
    canvas = base_canvas()
    put(canvas, (44, 110), headline, SEMIBOLD, 29, INK)
    put(canvas, (44, 153), subtitle, REGULAR, 14, MUTED)
    for (x, y), text, fname, fsize, color in lines:
        put(canvas, (x, y), text, fname, fsize, color)
    finish(canvas, name)


def main():
    OUT.mkdir(parents=True, exist_ok=True)

    page(
        "Установка", "Личный помощник для вашего компьютера", "nova-welcome.bmp",
        lines=(
            ((44, 192), "Папка установки", MEDIUM, 12, MUTED),
            ((44, 266), "Ярлыки появятся в меню «Пуск» и на рабочем столе.", REGULAR, 11.5, FAINT),
        ),
    )
    page(
        "Выбор папки", "Выберите папку, куда установить Нову.", "nova-browse.bmp",
        lines=(
            ((44, 289), "Папка", MEDIUM, 11.5, MUTED),
            ((44, 190), "Вложенные папки", MEDIUM, 11.5, MUTED),
        ),
    )
    page(
        "Минуту…", "Аккуратно раскладываю файлы и ярлыки.", "nova-progress.bmp",
    )
    page(
        "Нова установлена", "Программа готова к работе. Записи и настройки сохранятся.", "nova-exit-install.bmp",
    )
    page(
        "Готово", "Мастер установки завершил работу.", "nova-exit-done.bmp",
    )
    page(
        "Нова уже установлена", "Можно восстановить программу или удалить её.", "nova-maintenance.bmp",
        lines=(((44, 179), "Записи и настройки останутся на месте.", REGULAR, 14, MUTED),),
    )


if __name__ == "__main__":
    main()
