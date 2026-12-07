from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1] / "assets" / "procedural" / "npc"
RACES = (
    ("human", "HUMAN", "barkeeper.png", "barkeeper-seated.png", "bartender-female.png", "bartender-female-seated.png"),
    ("ksi", "KSI", "shshein.png", "shshein-seated.png", "bartender-female.png", "bartender-female-seated.png"),
    ("reglane", "REGLANE", "bartender-male.png", "bartender-male-seated.png", "dors.png", "dors-seated.png"),
    ("morn", "MORN", "bartender-male.png", "bartender-male-seated.png", "bartender-female.png", "bartender-female-seated.png"),
    ("tikhie", "TIKHIE", "bartender-male.png", "bartender-male-seated.png", "bartender-female.png", "bartender-female-seated.png"),
    ("kovanye", "KOVANYE", "bartender-male.png", "bartender-male-seated.png", "bartender-female.png", "bartender-female-seated.png"),
)
LABELS = ("A · STANDING", "A · SEATED", "B · STANDING", "B · SEATED")
TILE_W, TILE_H, HEADER = 256, 420, 46
sheet = Image.new("RGB", (TILE_W * 4, (TILE_H + HEADER) * len(RACES)), "#0b121b")
draw = ImageDraw.Draw(sheet)
font = ImageFont.load_default(size=17)
small = ImageFont.load_default(size=13)
for row, (race_id, title, *files) in enumerate(RACES):
    top = row * (TILE_H + HEADER)
    draw.rectangle((0, top, sheet.width, top + HEADER), fill="#111e2a")
    draw.text((16, top + 13), title, font=font, fill="#d6e4ee")
    for column, (filename, label) in enumerate(zip(files, LABELS)):
        left = column * TILE_W
        draw.text((left + 12, top + HEADER + 8), label, font=small, fill="#93a9b8")
        source = Image.open(ROOT / race_id / filename).convert("RGBA")
        source.thumbnail((240, 360), Image.Resampling.LANCZOS)
        x = left + (TILE_W - source.width) // 2
        y = top + HEADER + 30 + (360 - source.height)
        sheet.paste(source, (x, y), source)
        draw.rectangle((left, top + HEADER, left + TILE_W - 1, top + HEADER + TILE_H - 1), outline="#263744")
output = ROOT / "bartenders-contact-sheet-v1.jpg"
sheet.save(output, quality=92, optimize=True)
print(output)
