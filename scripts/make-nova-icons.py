#!/usr/bin/env python3
"""Рисует иконки Новы во все места приложения.

Основной ярлык — вариант B «Звезда Новы»: четырёхлучевая звезда с волной голоса
на глубоком бирюзовом фоне. Для новогоднего настроения у неё есть праздничная
версия: та же звезда в красной шапке Деда Мороза, со снежинками и тёплым
золотым свечением.

По умолчанию ставится новогодний набор (Android, Windows, macOS, иконка
установщика и картинка для Play Маркета). Чтобы вернуть обычную «Звезду Новы»:

    python scripts/make-nova-icons.py --theme classic

Для работы нужны Pillow и numpy: pip install pillow numpy
"""
from __future__ import annotations

import argparse
import io
import struct
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent

DESIGN = 256.0
MASTER = 2048
K = MASTER / DESIGN

# Палитра «Звезды Новы».
BG_START = (27, 75, 77)
BG_MID = (16, 47, 53)
BG_END = (10, 32, 38)
GLOW = (99, 205, 183)
STAR_STOPS = ((0.0, (169, 234, 217)), (0.55, (96, 199, 178)), (1.0, (240, 176, 106)))
INK = (14, 43, 48)
AMBER = (244, 179, 107)
MINT = (169, 234, 217)
SNOW = (255, 248, 236)
SNOW_SHADE = (217, 232, 224)

ANDROID_SIZES = {
    "mdpi": (48, 108),
    "hdpi": (72, 162),
    "xhdpi": (96, 216),
    "xxhdpi": (144, 324),
    "xxxhdpi": (192, 432),
}
FOREGROUND_SCALE = 0.82


def rgb_to_arr(color: tuple[int, int, int]) -> np.ndarray:
    return np.array(color, dtype=np.float64)


def linear_gradient(stops, p0, p1, size=MASTER) -> Image.Image:
    """Диагональный градиент по отрезку p0→p1 (координаты в долях 0..1)."""
    coords = np.linspace(0.0, 1.0, size)
    yy, xx = np.meshgrid(coords, coords, indexing="ij")
    dx, dy = p1[0] - p0[0], p1[1] - p0[1]
    t = np.clip(((xx - p0[0]) * dx + (yy - p0[1]) * dy) / (dx * dx + dy * dy), 0.0, 1.0)
    positions = [s[0] for s in stops]
    result = np.empty((size, size, 3), dtype=np.float64)
    for channel in range(3):
        values = [s[1][channel] for s in stops]
        result[..., channel] = np.interp(t, positions, values)
    return Image.fromarray(np.uint8(np.clip(result, 0, 255)), "RGB")


def radial_layer(size: int, cx: float, cy: float, radius: float, color, strength: float, power: float = 2.2) -> Image.Image:
    """Мягкое радиальное свечение в координатах дизайна 256×256."""
    coords = np.arange(size, dtype=np.float64) / size * DESIGN
    yy, xx = np.meshgrid(coords, coords, indexing="ij")
    d2 = ((xx - cx) ** 2 + (yy - cy) ** 2) / (radius * radius)
    alpha = np.clip(strength * np.exp(-d2 * power), 0.0, 1.0)
    layer = np.empty((size, size, 4), dtype=np.uint8)
    layer[..., 0] = color[0]
    layer[..., 1] = color[1]
    layer[..., 2] = color[2]
    layer[..., 3] = np.uint8(np.clip(alpha * 255.0, 0, 255))
    return Image.fromarray(layer, "RGBA")


def cubic(p0, p1, p2, p3, steps=32):
    points = []
    for i in range(steps + 1):
        t = i / steps
        mt = 1.0 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        points.append((x, y))
    return points


def star_points():
    """Контур звезды из исходного SVG: четыре кубических сегмента."""
    segments = [
        ((128, 38), (134, 90), (162, 118), (214, 124)),
        ((214, 124), (162, 130), (134, 158), (128, 210)),
        ((128, 210), (122, 158), (94, 130), (42, 124)),
        ((42, 124), (94, 118), (122, 90), (128, 38)),
    ]
    pts = []
    for seg in segments:
        part = cubic(*seg)
        pts.extend(part[:-1])
    return pts


def scaled(points, factor=K):
    return [(x * factor, y * factor) for x, y in points]


def draw_snowflake(draw: ImageDraw.ImageDraw, cx: float, cy: float, r: float, color, width: float, k: float = K):
    """Шестилучевая снежинка в координатах дизайна."""
    import math

    cx, cy, r, width = cx * k, cy * k, r * k, max(1, int(round(width * k)))
    for i in range(6):
        angle = math.radians(60 * i + 90)
        ex = cx + r * math.cos(angle)
        ey = cy + r * math.sin(angle)
        draw.line((cx, cy, ex, ey), fill=color, width=width)
        bx = cx + r * 0.58 * math.cos(angle)
        by = cy + r * 0.58 * math.sin(angle)
        for branch in (-45, 45):
            ba = angle + math.radians(branch)
            draw.line(
                (bx, by, bx + r * 0.34 * math.cos(ba), by + r * 0.34 * math.sin(ba)),
                fill=color,
                width=width,
            )


def content_layer(theme: str, monochrome: bool = False) -> Image.Image:
    """Звезда с волной и праздничными деталями на прозрачном холсте."""
    layer = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    newyear = theme == "newyear"

    # --- Звезда -----------------------------------------------------------
    star_mask = Image.new("L", (MASTER, MASTER), 0)
    ImageDraw.Draw(star_mask).polygon(scaled(star_points()), fill=255)

    if monochrome:
        # В монохромной теме волна — прозрачные «вырезы» внутри звезды.
        md = ImageDraw.Draw(star_mask)
        for x, y, w, h in ((109, 117, 7, 22), (120.5, 107, 7, 42), (132, 113, 7, 30), (143.5, 121, 7, 14)):
            md.rounded_rectangle(
                [x * K, y * K, (x + w) * K, (y + h) * K],
                radius=(w / 2) * K,
                fill=0,
            )
        snow_mask = Image.new("L", (MASTER, MASTER), 0)
        if newyear:
            sd = ImageDraw.Draw(snow_mask)
            for cx, cy, r in ((49, 61, 11.5), (208, 201, 9.5)):
                draw_snowflake(sd, cx, cy, r, 255, 2.3)
            for cx, cy, r in ((72, 35, 2.1), (219, 128, 2.0), (35, 188, 2.0), (182, 229, 1.7)):
                sd.ellipse([(cx - r) * K, (cy - r) * K, (cx + r) * K, (cy + r) * K], fill=255)
        combined = Image.new("L", (MASTER, MASTER), 0)
        combined.paste(255, (0, 0), star_mask)
        combined.paste(255, (0, 0), snow_mask)
        white = Image.new("RGBA", (MASTER, MASTER), (255, 255, 255, 0))
        white.putalpha(combined)
        return white

    star_grad = linear_gradient(STAR_STOPS, (0.24, 0.16), (0.78, 0.84))
    star = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    star.paste(star_grad, (0, 0), star_mask)

    # Мягкий блик в верхней левой части звезды.
    shine = radial_layer(MASTER, 98, 88, 62, (255, 255, 255), 0.22, 1.9)
    shine.putalpha(Image.composite(shine.getchannel("A"), Image.new("L", (MASTER, MASTER), 0), star_mask))
    star = Image.alpha_composite(star, shine)

    d = ImageDraw.Draw(star)
    for x, y, w, h in ((109, 117, 7, 22), (120.5, 107, 7, 42), (132, 113, 7, 30), (143.5, 121, 7, 14)):
        d.rounded_rectangle(
            [x * K, y * K, (x + w) * K, (y + h) * K],
            radius=(w / 2) * K,
            fill=INK + (255,),
        )

    layer = Image.alpha_composite(layer, star)

    # --- Акценты ----------------------------------------------------------
    acc = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    ad = ImageDraw.Draw(acc)
    if newyear:
        gold = (255, 232, 189, 255)
        ice = (207, 245, 234, 255)
        draw_snowflake(ad, 49, 61, 11.5, gold, 2.3)
        draw_snowflake(ad, 208, 201, 9.5, ice, 2.2)
        for cx, cy, r, color in (
            (72, 35, 2.1, gold),
            (35, 188, 2.0, ice),
            (182, 229, 1.7, gold),
            (28, 92, 1.4, gold),
            (224, 98, 1.5, gold),
        ):
            ad.ellipse(
                [(cx - r) * K, (cy - r) * K, (cx + r) * K, (cy + r) * K],
                fill=color,
            )
    else:
        ad.ellipse([(203 - 5) * K, (55 - 5) * K, (203 + 5) * K, (55 + 5) * K], fill=AMBER + (255,))
        ad.ellipse([(52 - 3.2) * K, (198 - 3.2) * K, (52 + 3.2) * K, (198 + 3.2) * K], fill=MINT + (185,))
    layer = Image.alpha_composite(layer, acc)

    if newyear:
        layer = Image.alpha_composite(layer, draw_hat())
    return layer


def draw_hat() -> Image.Image:
    """Красная шапка Деда Мороза с меховой опушкой и помпоном на верхушке звезды."""
    hat = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))

    # Тень под шапкой, чтобы она не сливалась со звездой.
    shadow = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow)
    sd.rounded_rectangle([88 * K, 67 * K, 166 * K, 88 * K], radius=11 * K, fill=(4, 20, 24, 95))
    shadow = shadow.filter(ImageFilter.GaussianBlur(4.0 * K))
    hat = Image.alpha_composite(hat, shadow)

    # Колпак: изгиб от опушки вверх и вправо, к помпону.
    cap_outline = []
    cap_segments = [
        ((100, 74), (99, 56), (108, 39), (127, 31)),
        ((127, 31), (146, 23), (168, 26), (180, 38)),
        ((180, 38), (185, 43), (188, 48), (189, 51)),
        ((189, 51), (176, 51), (165, 58), (157, 68)),
    ]
    for seg in cap_segments:
        cap_outline.extend(cubic(*seg)[:-1])
    cap_outline.append((157, 68))

    cap_mask = Image.new("L", (MASTER, MASTER), 0)
    ImageDraw.Draw(cap_mask).polygon(scaled(cap_outline), fill=255)
    cap_grad = linear_gradient(
        ((0.0, (255, 138, 115)), (0.48, (232, 76, 72)), (1.0, (178, 38, 50))),
        (0.36, 0.10),
        (0.74, 0.30),
    )
    cap = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    cap.paste(cap_grad, (0, 0), cap_mask)
    hat = Image.alpha_composite(hat, cap)

    # Мягкая складка на колпаке.
    fold = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    fd = ImageDraw.Draw(fold)
    fd.line(scaled([(118, 47), (132, 42), (148, 40), (164, 42)]), fill=(150, 28, 44, 95), width=int(3.2 * K), joint="curve")
    fold = fold.filter(ImageFilter.GaussianBlur(1.4 * K))
    fold.putalpha(Image.composite(fold.getchannel("A"), Image.new("L", (MASTER, MASTER), 0), cap_mask))
    hat = Image.alpha_composite(hat, fold)

    # Помпон.
    pom = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    pd = ImageDraw.Draw(pom)
    cx, cy, r = 191.0, 51.0, 10.6
    pd.ellipse([(cx - r) * K, (cy - r) * K, (cx + r) * K, (cy + r) * K], fill=SNOW_SHADE + (255,))
    pd.ellipse([(cx - r + 1.0) * K, (cy - r + 0.4) * K, (cx + r - 0.8) * K, (cy + r - 1.4) * K], fill=SNOW + (255,))
    pd.ellipse([(cx - 5.2) * K, (cy - 6.2) * K, (cx + 2.2) * K, (cy + 1.2) * K], fill=(255, 255, 255, 150))
    hat = Image.alpha_composite(hat, pom)

    # Меховая опушка: пушистая полоса с мягкими краями.
    brim = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    bd = ImageDraw.Draw(brim)
    p0, p1 = (89.0, 77.0), (163.0, 66.0)
    bd.line(scaled([p0, p1]), fill=SNOW_SHADE + (255,), width=int(17.5 * K))
    for i in range(7):
        t = i / 6
        cx = p0[0] + (p1[0] - p0[0]) * t
        cy = p0[1] + (p1[1] - p0[1]) * t
        rr = 9.1 + (0.6 if i % 2 == 0 else -0.4)
        bd.ellipse([(cx - rr) * K, (cy - rr) * K, (cx + rr) * K, (cy + rr) * K], fill=SNOW_SHADE + (255,))
    bd.line(scaled([(p0[0] - 0.8, p0[1] - 1.2), (p1[0] - 0.8, p1[1] - 1.2)]), fill=SNOW + (255,), width=int(13.0 * K))
    for i in range(7):
        t = i / 6
        cx = p0[0] + (p1[0] - p0[0]) * t - 0.6
        cy = p0[1] + (p1[1] - p0[1]) * t - 1.2
        rr = 7.0 + (0.5 if i % 2 == 0 else -0.4)
        bd.ellipse([(cx - rr) * K, (cy - rr) * K, (cx + rr) * K, (cy + rr) * K], fill=SNOW + (255,))
    hat = Image.alpha_composite(hat, brim)
    return hat


def background_layer(theme: str) -> Image.Image:
    bg = linear_gradient(
        ((0.0, BG_START), (0.52, BG_MID), (1.0, BG_END)),
        (0.08, 0.04),
        (0.94, 0.98),
    ).convert("RGBA")
    bg = Image.alpha_composite(bg, radial_layer(MASTER, 128, 126, 98, GLOW, 0.27))
    if theme == "newyear":
        # Тёплый праздничный отсвет от шапки и снежинок.
        bg = Image.alpha_composite(bg, radial_layer(MASTER, 176, 48, 86, (244, 179, 107), 0.17, 2.0))
        bg = Image.alpha_composite(bg, radial_layer(MASTER, 54, 206, 72, (207, 245, 234), 0.08, 2.0))
    return bg


def border_layer(shape: str) -> Image.Image:
    overlay = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    d = ImageDraw.Draw(overlay)
    if shape == "circle":
        inset = 1.6
        d.ellipse(
            [inset * K, inset * K, (DESIGN - inset) * K, (DESIGN - inset) * K],
            outline=(158, 224, 207, 44),
            width=max(1, int(1.3 * K)),
        )
    elif shape == "rounded":
        inset = 1.6
        d.rounded_rectangle(
            [inset * K, inset * K, (DESIGN - inset) * K, (DESIGN - inset) * K],
            radius=(56 - inset) * K,
            outline=(158, 224, 207, 44),
            width=max(1, int(1.3 * K)),
        )
    return overlay


def render_master(theme: str, variant: str) -> Image.Image:
    """variant: rounded | square | circle | foreground | monochrome."""
    if variant == "monochrome":
        layer = content_layer(theme, monochrome=True)
        return shrink_content(layer, FOREGROUND_SCALE)

    if variant == "foreground":
        layer = radial_layer(MASTER, 128, 128, 100, GLOW, 0.22)
        layer = Image.alpha_composite(layer, shrink_content(content_layer(theme), FOREGROUND_SCALE))
        return layer

    bg = background_layer(theme)
    content = content_layer(theme)
    img = Image.alpha_composite(bg, content)

    if variant == "rounded":
        mask = Image.new("L", (MASTER, MASTER), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, MASTER - 1, MASTER - 1], radius=56 * K, fill=255)
        img.putalpha(mask)
        img = Image.alpha_composite(img, border_layer("rounded"))
    elif variant == "circle":
        img = Image.alpha_composite(img, border_layer("circle"))
        mask = Image.new("L", (MASTER, MASTER), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, MASTER - 1, MASTER - 1], fill=255)
        img.putalpha(mask)
    elif variant == "square":
        pass
    else:
        raise ValueError(variant)
    return img


def shrink_content(layer: Image.Image, factor: float) -> Image.Image:
    """Уменьшает содержимое к центру — запас под маску адаптивной иконки."""
    size = int(round(MASTER * factor))
    small = layer.resize((size, size), Image.LANCZOS)
    out = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    out.paste(small, ((MASTER - size) // 2, (MASTER - size) // 2))
    return out


def save_png(img: Image.Image, size: int, path: Path, opaque: bool = False, opaque_bg=(16, 47, 53)):
    path.parent.mkdir(parents=True, exist_ok=True)
    resized = img.resize((size, size), Image.LANCZOS)
    if opaque:
        flat = Image.new("RGB", (size, size), opaque_bg)
        flat.paste(resized, (0, 0), resized)
        flat.save(path, "PNG", optimize=True)
    else:
        resized.save(path, "PNG", optimize=True)


def write_icns(img: Image.Image, path: Path):
    """ICNS из PNG-чанков: 16…1024 px, включая @2x."""
    chunks = [
        (b"icp4", 16), (b"icp5", 32), (b"icp6", 64),
        (b"ic07", 128), (b"ic08", 256), (b"ic09", 512), (b"ic10", 1024),
        (b"ic11", 32), (b"ic12", 64), (b"ic13", 256), (b"ic14", 512),
    ]
    body = bytearray()
    for kind, size in chunks:
        buf = io.BytesIO()
        img.resize((size, size), Image.LANCZOS).save(buf, "PNG", optimize=True)
        data = buf.getvalue()
        body += kind + struct.pack(">I", len(data) + 8) + data
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"icns" + struct.pack(">I", len(body) + 8) + bytes(body))


def write_ico(img: Image.Image, path: Path):
    path.parent.mkdir(parents=True, exist_ok=True)
    img.resize((256, 256), Image.LANCZOS).save(
        path,
        format="ICO",
        sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)],
    )


def install(theme: str, previews: Path | None = None):
    rounded = render_master(theme, "rounded")
    circle = render_master(theme, "circle")
    square = render_master(theme, "square")
    foreground = render_master(theme, "foreground")
    mono = render_master(theme, "monochrome")

    # Android: адаптивная иконка (фон — цвет ic_launcher_background), круглая и запасные PNG.
    for density, (legacy, fg) in ANDROID_SIZES.items():
        folder = ROOT / "app" / "src" / "main" / "res" / f"mipmap-{density}"
        save_png(square, legacy, folder / "ic_launcher.png", opaque=True, opaque_bg=BG_MID)
        save_png(circle, legacy, folder / "ic_launcher_round.png")
        save_png(foreground, fg, folder / "ic_launcher_foreground.png")
        save_png(mono, fg, folder / "ic_launcher_monochrome.png", opaque=False)
    save_png(square, 512, ROOT / "app" / "src" / "main" / "ic_launcher-playstore.png")

    # Windows / Linux / macOS.
    icons = ROOT / "desktop" / "src" / "main" / "resources" / "icons"
    save_png(rounded, 256, icons / "nova.png")
    write_ico(rounded, icons / "nova.ico")
    write_icns(rounded, icons / "nova.icns")

    if previews is not None:
        previews.mkdir(parents=True, exist_ok=True)
        save_png(rounded, 512, previews / f"{theme}-512.png")
        save_png(circle, 512, previews / f"{theme}-round-512.png")
        save_png(foreground, 432, previews / f"{theme}-fg-432.png")
        save_png(mono, 432, previews / f"{theme}-mono-432.png")
        # Мокап ярлыка Windows: иконка на светлом «рабочем столе» и в тёмной панели задач.
        save_png(rounded, 256, previews / f"{theme}-256.png")

    print(f"icons installed: theme={theme}")


def main():
    parser = argparse.ArgumentParser(description="Иконки Новы: классическая «Звезда Новы» или новогодняя.")
    parser.add_argument("--theme", choices=("newyear", "classic"), default="newyear")
    parser.add_argument("--previews", type=Path, default=None, help="куда дополнительно сохранить крупные PNG для превью")
    args = parser.parse_args()
    install(args.theme, args.previews)


if __name__ == "__main__":
    main()
