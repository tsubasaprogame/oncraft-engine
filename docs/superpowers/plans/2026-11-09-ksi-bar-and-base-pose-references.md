# Ksi Bar and Base Pose References Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a unique layered Ksi bar to B8 and a separate twelve-image base-pose library for future clothing production.

**Architecture:** The existing `ksiRacePack.bar` descriptor receives a new scene id, clean background, aligned foreground and previous-scene fallback, while actor resolution and race-scoped placement storage remain unchanged. Base poses live under a production-only asset directory with a manifest and contact-sheet builder; B8 never imports them.

**Tech Stack:** static HTML/JavaScript B8 descriptor, Playwright, image_generation launcher/watcher, transparent PNG, Python Pillow, JSON manifest.

## Global Constraints

- Only B8 changes; no government interior, live UI, game rules, Save Format, Render API or active NPC replacement.
- Bar background is `1536 × 1024` RGB; foreground is same-size RGBA with transparent unused pixels.
- Base-pose library has exactly twelve `1024 × 1536` RGBA PNG files, two per race; ten are new and two accepted Ksi references are copied without repainting.
- Base poses contain no room, furniture, floor, text, logo, HUD, weapon or story prop. Organic characters wear an opaque neutral technical layer; Tikhie remain fully helmeted.
- Existing actor ids, actions, seeded pose/mirroring and race-scoped override keys remain intact.
- Every generated or edited image is visually inspected before acceptance. Images over 3 MiB are resized only in a temporary workspace copy before `ReadMediaFile`; originals are not overwritten for inspection.
- Generation jobs are staged under `C:/Users/User/Documents/kimi/tasks/2026-11-01/00-18-43-82db57cc/image-jobs/`; only accepted images enter the repository.
- Execute inline without subagents. Do not leave a development server running after verification.
- Spec: `docs/superpowers/specs/2026-11-09-ksi-bar-and-base-pose-references-design.md`.

## File Map

- Create: `ui-web/prototypes/assets/procedural/venues/ksi/bar/ksamor-small-favor-v1.png` — clean Ksi bar plate.
- Create: `ui-web/prototypes/assets/procedural/venues/ksi/bar/ksamor-small-favor-counter-front-v1.png` — aligned foreground occluder.
- Modify: `ui-web/prototypes/city-command-center-v8.html:1290-1337` — Ksi descriptor and social-image fallback.
- Test: `ui-web/e2e/b8-race-packs.spec.ts` — new paths, fallback and stable interaction contract.
- Create: `ui-web/prototypes/assets/procedural/references/base-poses/v1/<race>/actor-{a,b}.png` — twelve production references.
- Create: `ui-web/prototypes/assets/procedural/references/base-poses/v1/manifest.json` — non-runtime asset catalogue.
- Create: `ui-web/prototypes/tools/build-base-pose-contact-sheet.py` — validates images, writes manifest and comparison sheet.
- Create: `ui-web/prototypes/assets/procedural/references/base-poses/v1/base-pose-contact-sheet-v1.jpg` — visual review sheet.
- Modify: `docs/PROCEDURAL-SCENES-ROADMAP.md` — observed completion and fresh verification only.

---

### Task 1: Unique Ksi Bar with Layering and Fallback

**Files:**
- Create: the two Ksi bar images listed above.
- Modify: `ui-web/prototypes/city-command-center-v8.html`.
- Test: `ui-web/e2e/b8-race-packs.spec.ts`.

**Interfaces:**
- Consumes: existing `socialScenes`, `ksiRacePack.bar`, `socialGridPoint(x,y)`, `renderSocialVisual(item)` and `socialScenePanel(sceneId)`.
- Produces: `ksiRacePack.bar.sceneId === 'ksi-small-favor-v1'`; optional `fallbackImage` on scenes/layers; global `socialImageFallback(element)` for image error recovery.

- [ ] **Step 1: Write the failing Ksi scene and fallback contracts**

Replace the two old Ksi bar path expectations in `b8-race-packs.spec.ts` with:

```ts
await expect(page.locator('.social-art')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/ksamor-small-favor-v1.png')
await expect(page.locator('.social-scene[data-scene="bar"]')).toHaveAttribute('data-scene-id', 'ksi-small-favor-v1')
await expect(page.locator('[data-layer-id="bar-counter-front"]')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/ksamor-small-favor-counter-front-v1.png')
```

Add these tests to the same file:

```ts
test('Ksi small-favor bar falls back to the previous layered interior', async ({ page }) => {
  await page.route('**/assets/procedural/venues/ksi/bar/ksamor-small-favor-*.png', route => route.abort())
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-art')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/earth-capital-v1.png')
  await expect.poll(() => page.locator('.social-art').evaluate(image => (image as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  await expect(page.locator('[data-layer-id="bar-counter-front"]')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/counter-front.png')
  await expect.poll(() => page.locator('[data-layer-id="bar-counter-front"]').evaluate(image => (image as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  await page.locator('[data-social-action="accept-work"]').click()
  await expect(page.locator('.social-notice')).toContainText('Сопровождение до Веги')
})

test('Ksi bar keeps NPC anchors fixed during dialogue and remains usable on mobile', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await page.locator('[data-building="bar"]').click()
  const positions = () => page.locator('.social-npc-sprite').evaluateAll(images => images.map(image => ({
    id: image.getAttribute('data-npc-id'), left: (image as HTMLElement).style.left, top: (image as HTMLElement).style.top,
  })))
  const initial = await positions()
  for (const id of ['tirk', 'dors', 'barkeeper']) {
    await page.locator(`[data-social-npc="${id}"]`).click()
    expect(await positions()).toEqual(initial)
  }
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.locator('[data-social-npc="barkeeper"]').click()
  await expect(page.locator('.social-speaker')).toHaveText('Шшеин')
})
```

- [ ] **Step 2: Run the focused tests and confirm RED**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-race-packs.spec.ts
```

Expected: the updated scene-path test fails on `earth-capital-v1.png`; the fallback test fails because `data-scene-id`, new paths and fallback handling are not implemented. The mobile test may pass independently; this does not make the contract green.

- [ ] **Step 3: Generate the clean bar background**

Load `image_generation:image_generation` and use its required launcher/watcher. Generate `image-jobs/ksi-small-favor-bar/background.png` at `1536x1024`, without transparency, with this prompt:

```text
Create an entirely new wide science-fiction game interior background for the Ksi bar "Small Favor" in Ksa-Mor. This is a new composition, not a recolor of an existing human bar. A spacious organic chitin hospitality hall built around reciprocal favors and a four-armed bartender. Central multi-level curved chitin work counter with four distinct reachable work surfaces, two separate guest seating niches at left and right with clearly visible empty seats, unique ribbed window geometry, organic structural supports and ceiling, olive-green chitin, restrained antique gold and amber details, small plain vessels and closed blank ledgers without symbols. Leave the central rear work area empty for a runtime bartender and both seats empty for runtime guests. Keep the lower 28 percent visually calm and darker for three overlaid dialogue cards. Realistic polished painterly game art, rich materials, readable depth, wide establishing view. Absolutely no people, aliens, characters, bodies, readable text, letters, logos, HUD or dialogue UI. Empty clean plate only.
```

Inspect the saved image. Accept only a new Ksi-specific composition with an empty bartender zone, two usable guest zones and no characters or text. Copy the accepted RGB `1536 × 1024` PNG to `ksamor-small-favor-v1.png`.

- [ ] **Step 4: Generate and verify the aligned foreground**

Use the accepted background as the mandatory image reference and generate `foreground.png` at `1536x1024` with transparency:

```text
Using the attached accepted Ksi bar background as exact pixel-aligned composition reference, isolate only the nearest front face and near rim of the central organic chitin bar counter as a transparent foreground occlusion layer for a game. Preserve the same camera, scale, perspective, lighting and exact coordinates as the reference on a 1536 by 1024 canvas. The rear wall, windows, shelves, seats, floor and distant counter work surfaces must be fully transparent. No characters, no text, no logos, no additional objects. The layer must align over the original counter and hide only the lower torso of a bartender standing behind it, without covering guest seats or the lower dialogue-safe region.
```

Check RGBA, canvas size and transparent extrema. Composite it over the accepted background in a temporary Pillow preview and inspect alignment. Copy only the accepted layer to `ksamor-small-favor-counter-front-v1.png`.

- [ ] **Step 5: Implement descriptor, scene identity and fallback**

Add this helper before `renderSocialVisual`:

```js
function socialImageFallback(element){
 const fallback=element.dataset.fallbackSrc;
 if(fallback&&element.dataset.fallbackApplied!=='true'){
  element.dataset.fallbackApplied='true';
  element.src=fallback;
  return;
 }
 element.hidden=true;
}
```

Replace `ksiRacePack.bar` with:

```js
bar:{
 sceneId:'ksi-small-favor-v1',
 image:'assets/procedural/venues/ksi/bar/ksamor-small-favor-v1.png',
 fallbackImage:'assets/procedural/venues/ksi/bar/earth-capital-v1.png',
 alt:'Бар «Малое Одолжение» · Кса-Мор',
 layers:[{
  id:'bar-counter-front',
  image:'assets/procedural/venues/ksi/bar/ksamor-small-favor-counter-front-v1.png',
  fallbackImage:'assets/procedural/venues/ksi/bar/counter-front.png',
  depth:30,x:0,y:0,w:100,h:100
 }],
 bartender:{name:'Шшеин',role:'Кси · бармен долговой книги',glyph:'Ш',sprite:'assets/procedural/npc/ksi/shshein.png',standingSprite:'assets/procedural/npc/ksi/shshein.png',seatedSprite:'assets/procedural/npc/ksi/shshein-seated.png',quote:'«Выпивка не долг. Но одолжение может им стать»'}
}
```

In `renderSocialVisual`, render layers with error recovery:

```js
return `<img class="social-scene-layer" src="${item.image}" data-fallback-src="${item.fallbackImage||''}" alt="" draggable="false" data-layer-id="${item.id}" style="${style}" onerror="socialImageFallback(this)">`;
```

In `socialScenePanel`, use the same helper for the background and expose scene identity:

```js
return `<div class="social-scene" data-scene="${sceneId}" data-scene-id="${scene.sceneId||sceneId}">
 <div class="social-stage"><img class="social-art" src="${scene.image}" data-fallback-src="${scene.fallbackImage||''}" alt="${scene.alt}" onerror="socialImageFallback(this)"><div class="social-stage-shade"></div>${visuals.map(renderSocialVisual).join('')}${scene.npcs.map(item=>`<button class="social-hotspot ${item.id===npc.id?'selected':''}" style="left:${item.x}%;top:${item.y}%;width:${item.w}%;height:${item.h}%" data-social-npc="${item.id}" ${['archive','bar'].includes(sceneId)?`onpointerdown="startSocialPlacementDrag(event,'${sceneId}','${item.id}')" oncontextmenu="return false"`:''} aria-label="${item.name}" onclick="selectSocialNpc('${sceneId}','${item.id}')"></button>`).join('')}${scene.npcs.map(item=>`<span class="social-npc-label ${item.id===npc.id?'selected':''}" data-npc-label="${item.id}" style="left:${item.x+item.w/2}%;top:${item.y}%">${item.name}</span>`).join('')}</div>
```

Retain the remainder of `socialScenePanel` unchanged.

- [ ] **Step 6: Fit Ksi anchors to the accepted composition**

Give Ksi its own initial anchor map immediately after the race-pack merge, before `barDefaultPositions` is captured:

```js
if(selectedRaceId==='ksi'){
 const ksiBarAnchors={tirk:[170,150],barkeeper:[450,100],dors:[730,150]};
 socialScenes.bar.npcs=socialScenes.bar.npcs.map(npc=>{
  const point=ksiBarAnchors[npc.id];
  return point?{...npc,...socialGridPoint(point[0],point[1])}:npc;
 });
}
```

Open the bar at `1440 × 900` with `npcSeed=stable-seed`, inspect standing/seated actors and move only these three Ksi defaults if the accepted artwork requires it. Keep values on the 10 px reference grid and do not change human anchors or race-scoped storage. Save desktop and mobile screenshots after all images load.

- [ ] **Step 7: Run focused tests and confirm GREEN**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-race-packs.spec.ts e2e/b8-layered-social-scenes.spec.ts e2e/b8-race-bartenders.spec.ts
```

Expected: every selected test passes, including old fallback and all Ksi actions. Any actor-image abort must hide only that sprite while its hotspot and dialogue remain usable.

- [ ] **Step 8: Commit the independently testable bar package**

```bash
git add ui-web/e2e/b8-race-packs.spec.ts ui-web/prototypes/city-command-center-v8.html ui-web/prototypes/assets/procedural/venues/ksi/bar/ksamor-small-favor-v1.png ui-web/prototypes/assets/procedural/venues/ksi/bar/ksamor-small-favor-counter-front-v1.png
git commit -m "Add unique layered Ksi small-favor bar"
```

---

### Task 2: Twelve-Image Base-Pose Production Library

**Files:**
- Create: twelve PNG files and `manifest.json` under `ui-web/prototypes/assets/procedural/references/base-poses/v1/`.
- Create: `ui-web/prototypes/tools/build-base-pose-contact-sheet.py`.
- Create: `base-pose-contact-sheet-v1.jpg` in the library root.

**Interfaces:**
- Consumes: canonical `assets/characters/v3/<race>.png`, accepted staged Ksi `ksi-anatomy-green.png` and `ksi-anatomy-brown.png`.
- Produces: `build-base-pose-contact-sheet.py` validates twelve paths and emits deterministic `manifest.json` plus a six-row contact sheet. No runtime interface consumes these files.

- [ ] **Step 1: Preserve the two accepted Ksi references**

Copy the staged green reference to `ksi/actor-a.png` and brown reference to `ksi/actor-b.png`. Do not repaint them. Verify both are `1024 × 1536` RGBA with transparent pixels and inspect the copied files.

- [ ] **Step 2: Generate ten missing base references**

For each race, use its canonical V3 image as the mandatory identity reference. Launch independent jobs through the image-generation workflow and inspect every result. Common prompt:

```text
Using the supplied canonical racial image only for species identity and palette, create an entirely new full-body front-facing neutral A-pose production reference for future clothing design. Feet planted, relaxed torso, arms held 30 to 45 degrees away from the torso, all joints, hands and feet visible and uncropped. Wear a fully opaque plain dark-charcoal technical base layer: sleeveless fitted top and closed knee-length shorts or an equivalent modest one-piece layer. No sexualization, no transparency in clothing, no fashion costume, no props, no furniture, no room, no floor, no text, no logo, no HUD, no weapon. Entire silhouette visible with transparent margins, transparent background, polished realistic painterly science-fiction game art, 1024 by 1536.
```

Append these exact variant directions:

| Output | Direction |
|---|---|
| `human/actor-a.png` | `Adult human man, average build, neutral short hair, ordinary adult proportions.` |
| `human/actor-b.png` | `Adult human woman, average non-sexualized build, neutral tied-back hair, ordinary adult proportions.` |
| `reglane/actor-a.png` | `Adult Reglane woman, short halfling stature, visibly massive broad dense body, copper-neutral skin, mature face.` |
| `reglane/actor-b.png` | `Adult Reglane man, short halfling stature, visibly smaller and lighter than the female variant, mature adult face, never an ordinary tall human.` |
| `morn/actor-a.png` | `Tall slender Morn with pale blue-violet skin, large smooth head and dark eyes, budding-based adult without human sexual characteristics.` |
| `morn/actor-b.png` | `Same Morn anatomy with slightly cooler lilac-blue skin and one small abstract budding mark without text; no human sexual characteristics.` |
| `kovanye/actor-a.png` | `Large muscular Kovanye man with red mineral skin, no horns or tail, practical modest technical layer.` |
| `kovanye/actor-b.png` | `Slightly smaller adult Kovanye woman with red mineral skin, curved ram horns and a clearly visible tail through a neat clothing opening, non-sexualized modest technical layer.` |

For Tikhie replace the clothing paragraph in the common prompt with:

```text
The body is completely concealed by a hermetic yellow-sand environmental suit; the suit itself is the base layer. No face, skin or creature inside is visible. Remove ceremonial robes, weapons and story props while preserving believable sealed gloves and boots.
```

Use `tikhie/actor-a.png` direction `Round helmet and canonical suit joints.` and `tikhie/actor-b.png` direction `Different narrower slightly angular helmet, altered filters and shoulder pieces, same yellow racial palette.` Keep both in neutral A-pose.

Reject wrong limb counts, cropped silhouettes, humanized aliens, missing Reglane size difference, visible Tikhie faces, missing Kovanye horns/tail, transparent or erotic clothing, props, furniture, text and nontransparent backgrounds. Regenerate only rejected images with a narrower correction prompt.

- [ ] **Step 3: Add the manifest/contact-sheet builder**

Create `ui-web/prototypes/tools/build-base-pose-contact-sheet.py` with this complete implementation:

```python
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
```

Run from repository root:

```bash
python ui-web/prototypes/tools/build-base-pose-contact-sheet.py
```

Expected: `validated 12 references`, followed by manifest and contact-sheet paths, with no assertion.

- [ ] **Step 4: Visually inspect the complete library**

Check JPEG size and open the contact sheet. Compare both variants of every race at once; inspect full-resolution individual files for any questionable anatomy or clothing. Confirm the contact sheet contains all twelve accepted references and that no B8 source references `assets/procedural/references/base-poses`.

Run:

```bash
git grep -n "references/base-poses" -- ui-web/prototypes/city-command-center-v8.html ui-web/src || true
```

Expected: no matches.

- [ ] **Step 5: Commit the independent reference library**

```bash
git add ui-web/prototypes/assets/procedural/references/base-poses/v1 ui-web/prototypes/tools/build-base-pose-contact-sheet.py
git commit -m "Add six-race base pose reference library"
```

---

### Task 3: Documentation, Full Regression and Final Review

**Files:**
- Modify: `docs/PROCEDURAL-SCENES-ROADMAP.md`.
- Review: all files produced by Tasks 1–2.

**Interfaces:**
- Consumes: accepted bar and reference packages.
- Produces: factual roadmap status and verified commit-ready tree; no new runtime behavior.

- [ ] **Step 1: Record only observed completion**

Update Ksi interiors to city `[x]`, bar `[x]`, government `[ ]`. Record `ksi-small-favor-v1`, previous-interior fallback, twelve base references and the fact that the library is production-only. Do not mark government or other races complete.

- [ ] **Step 2: Run the complete regression**

Run from `ui-web`:

```bash
node --test prototypes/tests/*.test.cjs && npm run test:e2e
```

Expected: all discovered unit and Playwright tests pass. Report fresh totals rather than copying historical counts. If a render-bridge test has a cold-start timeout, inspect the failure and rerun only after confirming no code regression; do not hide a repeatable failure.

- [ ] **Step 3: Verify the final diff and asset inventory**

Run from repository root:

```bash
git diff --check
git status --short
python ui-web/prototypes/tools/build-base-pose-contact-sheet.py
```

Expected: no whitespace errors; builder still validates twelve references; only intended B8, tests, art, manifest, contact sheet, builder and factual roadmap changes are present. Confirm no generated job logs, temporary previews or dev-server processes are included.

- [ ] **Step 4: Commit documentation and any final verified corrections**

```bash
git add docs/PROCEDURAL-SCENES-ROADMAP.md
git commit -m "Record Ksi bar and base pose completion"
```

If earlier package commits already contain every other file, `git status --short` must finish empty. Do not merge or push.
