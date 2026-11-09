import json
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1] / "assets" / "procedural" / "references" / "base-poses" / "v1"
RACES = (
    ("human", "HUMAN", (("actor-a", "average adult"), ("actor-b", "average adult"))),
    ("ksi", "KSI", (("actor-a", "green six-limb anatomy"), ("actor-b", "brown six-limb anatomy"))),
    ("reglane", "REGLANE", (("actor-a", "massive short female"), ("actor-b", "smaller short male"))),
    ("morn", "MORN", (("actor-a", "blue-violet budding adult"),)),
    ("tikhie", "TIKHIE", (("actor-a", "round sealed helmet"), ("actor-b", "angular sealed helmet"))),
    ("kovanye", "KOVANYE", (("actor-a", "large mineral male"), ("actor-b", "horned tailed female"))),
)
VIEWS = ("front", "right", "left", "back")
entries = []
for race, title, variants in RACES:
    for variant, note in variants:
        for view in VIEWS:
            suffix = "" if view == "front" else f"-{view}"
            relative = f"{race}/{variant}{suffix}.png"
            path = ROOT / relative
            with Image.open(path) as image:
                assert image.size == (1024, 1536), (path, image.size)
                assert image.mode == "RGBA", (path, image.mode)
                alpha = image.getchannel("A")
                assert alpha.getextrema()[0] == 0, f"no transparency: {path}"
                if view != "front":
                    padding = 32
                    borders = (
                        alpha.crop((0, 0, padding, 1536)),
                        alpha.crop((1024 - padding, 0, 1024, 1536)),
                        alpha.crop((0, 0, 1024, padding)),
                        alpha.crop((0, 1536 - padding, 1024, 1536)),
                    )
                    assert all(border.getextrema()[1] == 0 for border in borders), f"clipped view: {path}"
            entries.append({"race": race, "variant": variant, "view": view, "path": relative, "width": 1024, "height": 1536, "anatomy": note})
(ROOT / "manifest.json").write_text(json.dumps({"version": 1, "runtime": False, "references": entries}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
TILE_W, TILE_H, HEADER = 256, 420, 46
row_count = sum(len(variants) for _race, _title, variants in RACES)
sheet = Image.new("RGB", (TILE_W * len(VIEWS), (TILE_H + HEADER) * row_count), "#0b121b")
draw = ImageDraw.Draw(sheet)
font = ImageFont.load_default(size=17)
small = ImageFont.load_default(size=13)
row = 0
for race, title, variants in RACES:
    for variant, note in variants:
        top = row * (TILE_H + HEADER)
        draw.rectangle((0, top, sheet.width, top + HEADER), fill="#111e2a")
        draw.text((16, top + 13), f"{title} · {variant.upper()} · {note}", font=font, fill="#d6e4ee")
        for column, view in enumerate(VIEWS):
            left = column * TILE_W
            draw.text((left + 12, top + HEADER + 8), view.upper(), font=small, fill="#93a9b8")
            suffix = "" if view == "front" else f"-{view}"
            with Image.open(ROOT / race / f"{variant}{suffix}.png") as source:
                source = source.convert("RGBA")
                source.thumbnail((240, 360), Image.Resampling.LANCZOS)
                x = left + (TILE_W - source.width) // 2
                y = top + HEADER + 30 + (360 - source.height)
                sheet.paste(source, (x, y), source)
            draw.rectangle((left, top + HEADER, left + TILE_W - 1, top + HEADER + TILE_H - 1), outline="#263744")
        row += 1
output = ROOT / "base-pose-contact-sheet-v1.jpg"
sheet.save(output, quality=92, optimize=True)
print(f"validated {len(entries)} references across {row_count} characters")
print(ROOT / "manifest.json")
print(output)
