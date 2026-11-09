import json
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1] / "assets" / "procedural" / "references" / "base-poses" / "v1"
RACES = (
    ("human", "HUMAN", "average adult", "average adult"),
    ("ksi", "KSI", "green six-limb anatomy", "brown six-limb anatomy"),
    ("reglane", "REGLANE", "massive short female", "smaller short male"),
    ("morn", "MORN", "blue-violet budding adult", "cool lilac budding adult"),
    ("tikhie", "TIKHIE", "round sealed helmet", "angular sealed helmet"),
    ("kovanye", "KOVANYE", "large mineral male", "horned tailed female"),
)
entries = []
for race, title, note_a, note_b in RACES:
    for variant, note in (("actor-a", note_a), ("actor-b", note_b)):
        relative = f"{race}/{variant}.png"
        path = ROOT / relative
        with Image.open(path) as image:
            assert image.size == (1024, 1536), (path, image.size)
            assert image.mode == "RGBA", (path, image.mode)
            assert image.getchannel("A").getextrema()[0] == 0, f"no transparency: {path}"
        entries.append({"race": race, "variant": variant, "path": relative, "width": 1024, "height": 1536, "anatomy": note})
(ROOT / "manifest.json").write_text(json.dumps({"version": 1, "runtime": False, "references": entries}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
TILE_W, TILE_H, HEADER = 256, 420, 46
sheet = Image.new("RGB", (TILE_W * 4, (TILE_H + HEADER) * len(RACES)), "#0b121b")
draw = ImageDraw.Draw(sheet)
font = ImageFont.load_default(size=17)
small = ImageFont.load_default(size=13)
for row, (race, title, *_notes) in enumerate(RACES):
    top = row * (TILE_H + HEADER)
    draw.rectangle((0, top, sheet.width, top + HEADER), fill="#111e2a")
    draw.text((16, top + 13), title, font=font, fill="#d6e4ee")
    for column, variant in enumerate(("actor-a", "actor-b")):
        left = column * TILE_W * 2
        draw.text((left + 12, top + HEADER + 8), variant.upper(), font=small, fill="#93a9b8")
        with Image.open(ROOT / race / f"{variant}.png") as source:
            source = source.convert("RGBA")
            source.thumbnail((480, 360), Image.Resampling.LANCZOS)
            x = left + (TILE_W * 2 - source.width) // 2
            y = top + HEADER + 30 + (360 - source.height)
            sheet.paste(source, (x, y), source)
        draw.rectangle((left, top + HEADER, left + TILE_W * 2 - 1, top + HEADER + TILE_H - 1), outline="#263744")
output = ROOT / "base-pose-contact-sheet-v1.jpg"
sheet.save(output, quality=92, optimize=True)
print(f"validated {len(entries)} references")
print(ROOT / "manifest.json")
print(output)
