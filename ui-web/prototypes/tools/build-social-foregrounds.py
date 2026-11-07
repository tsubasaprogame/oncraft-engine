from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1] / "assets" / "procedural" / "venues" / "human"
MASKS = (
    ("bar/earth-capital-v1.png", "bar/counter-front.png",
     [(220, 440), (1535, 474), (1535, 812), (1210, 842), (1160, 740),
      (500, 720), (470, 790), (240, 705)]),
    ("government/earth-capital-v1.png", "government/table-front.png",
     [(530, 586), (1030, 612), (1228, 676), (1200, 735), (1020, 790),
      (825, 778), (610, 705)]),
)
for source_name, target_name, polygon in MASKS:
    source = ROOT / source_name
    target = ROOT / target_name
    image = Image.open(source).convert("RGBA")
    alpha = Image.new("L", image.size, 0)
    ImageDraw.Draw(alpha).polygon(polygon, fill=255)
    image.putalpha(alpha)
    target.parent.mkdir(parents=True, exist_ok=True)
    image.save(target)
