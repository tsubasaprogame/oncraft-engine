from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1] / "assets" / "procedural" / "npc"
RACES = (
    ("human", "HUMAN", "../../human/iria-veres.png", "../../human/iria-veres-seated.png", "../../human/mark-sollen.png", "../../human/mark-sollen-seated.png"),
    ("ksi", "KSI", "../../ksi/tirk.png", "../../ksi/tirk-seated.png", "actor-b.png", "actor-b-seated.png"),
    ("reglane", "REGLANE", "actor-a.png", "actor-a-seated.png", "actor-b.png", "actor-b-seated.png"),
    ("morn", "MORN", "actor-a.png", "actor-a-seated.png", "actor-b.png", "actor-b-seated.png"),
    ("tikhie", "TIKHIE", "actor-a.png", "actor-a-seated.png", "actor-b.png", "actor-b-seated.png"),
    ("kovanye", "KOVANYE", "actor-a.png", "actor-a-seated.png", "actor-b.png", "actor-b-seated.png"),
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
        path = (ROOT / "government" / race_id / filename).resolve()
        with Image.open(path) as raw:
            assert raw.size == (1024, 1536), (path, raw.size)
            source = raw.convert("RGBA")
        alpha = source.getchannel("A")
        assert alpha.getextrema()[0] == 0, (path, "missing transparent pixels")
        source.thumbnail((240, 360), Image.Resampling.LANCZOS)
        x = left + (TILE_W - source.width) // 2
        y = top + HEADER + 30 + (360 - source.height)
        sheet.paste(source, (x, y), source)
        draw.rectangle((left, top + HEADER, left + TILE_W - 1, top + HEADER + TILE_H - 1), outline="#263744")
output = ROOT / "government-contact-sheet-v1.jpg"
sheet.save(output, quality=92, optimize=True)
print(output)
