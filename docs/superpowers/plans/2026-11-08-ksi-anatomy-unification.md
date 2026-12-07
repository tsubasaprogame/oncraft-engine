# Ksi Anatomy Unification Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace all eight active Ksi bartender/government sprites with four newly designed characters whose two lower arms visibly originate from the abdomen, preserving green and brown racial variants in standing and seated poses.

**Architecture:** Produce two neutral anatomy references first, then derive four standing identities and four matching seated identities through visual acceptance gates. Stage generated images in the task workspace and copy only accepted results over the existing active PNG paths; B8 descriptors and runtime behavior remain unchanged.

**Tech Stack:** image_generation bundled launcher/watcher, transparent `1024 × 1536` PNG, Pillow, Python contact-sheet builders, Playwright.

## Global Constraints

- Exactly four active characters and eight replaced PNG: Shshein, `bartender-female`, Tirk and government `actor-b`, each standing and seated.
- Every image has exactly two shoulder arms, two arms originating from the front abdomen below ribs and above pelvis, and two legs.
- Shshein and Tirk are green-olive; `bartender-female` and `actor-b` are brown-bronze.
- Every active file is `1024 × 1536`, RGBA, transparent, full-body and free of furniture, room, floor, text, logo and HUD.
- Government characters have empty hands; bartender props cannot obscure arm attachment points.
- A seated image uses its own accepted standing image as the mandatory identity reference and has genuinely bent hips/knees and a different gesture.
- Existing image paths, descriptors, NPC names, actions, hotspots, anchors and all other races remain unchanged.
- Launch every image job once through `image_generation_launch.py`; monitor separately through `image_generation_watch.py`. Launch all parallel workers before starting watchers.
- On Windows use `C:/Users/User/AppData/Roaming/kimi-desktop/daimon-bundle/runtime/python/cpython-3.12/pythonw.exe` directly. Never substitute console Python for generation or watching.
- Plugin root: `C:/Users/User/AppData/Roaming/kimi-desktop/daimon-share/daimon/runtime/kimi-code/home/plugins/managed/image_generation`.
- Stage jobs under `C:/Users/User/Documents/kimi/tasks/2026-11-01/00-18-43-82db57cc/image-jobs/`; copy only visually accepted images into the repository.
- Spec: `docs/superpowers/specs/2026-11-08-ksi-anatomy-unification-design.md`.

## File Map

- Replace: `ui-web/prototypes/assets/procedural/npc/ksi/shshein.png` and `shshein-seated.png` — green bartender identity and pose pair.
- Replace: `ui-web/prototypes/assets/procedural/npc/ksi/bartender-female.png` and `bartender-female-seated.png` — brown bartender identity and pose pair.
- Replace: `ui-web/prototypes/assets/procedural/npc/ksi/tirk.png` and `tirk-seated.png` — green government identity and pose pair.
- Replace: `ui-web/prototypes/assets/procedural/npc/government/ksi/actor-b.png` and `actor-b-seated.png` — brown government identity and pose pair.
- Regenerate: `ui-web/prototypes/assets/procedural/npc/bartenders-contact-sheet-v1.jpg` — bartender comparison sheet.
- Regenerate: `ui-web/prototypes/assets/procedural/npc/government-contact-sheet-v1.jpg` — government comparison sheet.
- Modify if completion records are present: `docs/PROCEDURAL-SCENES-ROADMAP.md` — record the Ksi anatomy replacement and fresh verification only.

---

### Task 1: Accepted Green and Brown Anatomy References

**Files:**
- Read: `references/government-race-crops/ksi.png`
- Create outside repository: `image-jobs/ksi-unified-references/ksi-anatomy-green.png`
- Create outside repository: `image-jobs/ksi-unified-references/ksi-anatomy-brown.png`

**Interfaces:**
- Consumes: canonical Ksi racial crop and the image_generation workflow.
- Produces: two public reference URLs and two visually accepted neutral anatomy images used by Task 2.

- [ ] **Step 1: Upload the canonical racial crop**

Run with the validated `pythonw.exe`:

```bash
"C:/Users/User/AppData/Roaming/kimi-desktop/daimon-bundle/runtime/python/cpython-3.12/pythonw.exe" -u "C:/Users/User/AppData/Roaming/kimi-desktop/daimon-share/daimon/runtime/kimi-code/home/plugins/managed/image_generation/scripts/image_generation_tool.py" image-to-url --image-path "C:/Users/User/Documents/kimi/tasks/2026-11-01/00-18-43-82db57cc/oncraft-master-consolidate/references/government-race-crops/ksi.png" > "C:/Users/User/Documents/kimi/tasks/2026-11-01/00-18-43-82db57cc/image-jobs/ksi-unified-canonical-upload.log" 2>&1
```

Expected: one public `signed_url`; preserve it for both generation commands.

- [ ] **Step 2: Launch green and brown neutral references before watching either**

Use `1024x1536`, transparent background and the uploaded canonical URL. Both prompts contain this exact anatomy contract:

```text
Create a neutral front-facing full-body Ksi insectoid anatomy reference for a science-fiction game. Exactly six limbs: TWO upper arms originate at the shoulder girdle, TWO additional lower arms originate visibly and symmetrically from the LEFT AND RIGHT FRONT ABDOMEN below the rib cage and above the pelvis, and TWO legs originate at the pelvis. The lower arms must not originate from the neck, ribs, armpits, narrow waist or hips. Show all four complete arms and both complete feet without overlap hiding their origins. Slender segmented insectoid body, faceted eyes, antennae, clawed two-toed feet, consistent polished realistic painterly game art. Neutral relaxed standing pose with upper arms slightly away from torso and lower abdominal arms extended outward enough to expose their abdominal attachment. No clothing covering the limb origins, no props, no furniture, no floor, no room, no text, no logo, no HUD. Entire silhouette visible with transparent margins, transparent background.
```

Append to the green job: `Use vivid olive-green chitin with restrained golden-green joints and darker green segmented abdomen.` Append to the brown job: `Use unmistakably brown-bronze chitin with copper-brown joints and a dark umber segmented abdomen; no olive or green skin.`

Launch outputs to `image-jobs/ksi-unified-references/` with unique launch reports, logs and PID files. Start both workers first, then start two separate watchers with `--interval-seconds 20`.

- [ ] **Step 3: Inspect both references and reject anatomical failures**

Check each saved file's byte size before `ReadMediaFile`; resize a temporary copy if it exceeds 3 MiB. Accept only if both shoulder arms, both front-abdominal arms and both legs are visible and correctly attached, the silhouette is uncropped and the two colors are unmistakably different. If either fails, diagnose its completed log and regenerate only the rejected reference with a more explicit limb-origin prompt.

Expected: two accepted transparent PNG references; neither is copied into the active B8 asset tree.

---

### Task 2: Four New Standing Identities

**Files:**
- Create outside repository: `image-jobs/ksi-unified-standing/shshein.png`
- Create outside repository: `image-jobs/ksi-unified-standing/bartender-female.png`
- Create outside repository: `image-jobs/ksi-unified-standing/tirk.png`
- Create outside repository: `image-jobs/ksi-unified-standing/actor-b.png`
- Replace after acceptance: the four corresponding non-`seated` active PNG paths.

**Interfaces:**
- Consumes: accepted green reference for Shshein/Tirk, accepted brown reference for `bartender-female`/`actor-b`, plus the canonical racial crop.
- Produces: four accepted standing identities and their public URLs for Task 3.

- [ ] **Step 1: Launch all four standing jobs before starting watchers**

Use `1024x1536`, transparent background and two references per job: canonical Ksi crop and the appropriate accepted anatomy reference. Every prompt starts with:

```text
Using the supplied references for Ksi racial identity and exact six-limb anatomy, create an entirely new full-body standing character, not a repaint or pose copy of any old sprite. Preserve exactly TWO shoulder arms, TWO lower arms visibly originating from the left and right FRONT ABDOMEN below ribs and above pelvis, and TWO legs. All four arms and both feet must be visible; do not hide abdominal arm roots behind clothing or props. New composition and new gesture. Transparent background, transparent margins, no furniture, no room, no floor, no text, no logo, no HUD. Polished realistic painterly science-fiction game art.
```

Append these exact identity directions:

| Output | Identity direction |
|---|---|
| `shshein.png` | `Green-olive Ksi bartender, formal layered dark-green work vest with open abdominal sections, upper right hand raises a small plain glass while the other shoulder hand gestures welcome; both lower abdominal hands hold a small blank-cover ledger below chest level without covering their roots. Distinct poised hospitality stance.` |
| `bartender-female.png` | `Brown-bronze and copper Ksi bartender, different narrow crowned head silhouette and closed umber work attire with open abdominal sections, one shoulder hand holds a small plain cup and the other rests outward; the two lower abdominal hands perform separate measuring gestures with no large prop. Clearly brown, never green.` |
| `tirk.png` | `Green-olive Ksi government ledger keeper, severe asymmetric dark-olive official coat cut around exposed abdominal arm roots, upper arms held in a calm authoritative gesture, both lower abdominal arms extended slightly forward with empty palms. No objects, no book, no papers, no bartender clothing.` |
| `actor-b.png` | `Brown-bronze Ksi government registrar, broad formal high-collared charcoal-brown coat with abdominal openings, upper arms lowered in a composed diplomatic gesture and lower abdominal arms open at abdomen level with empty hands. Clearly brown, never olive; no objects, no book, no papers, no bartender clothing.` |

Use unique launch reports, logs and PID files under `image-jobs/ksi-unified-standing/`. Start all four workers, then monitor each with a separate watcher at 20-second intervals.

- [ ] **Step 2: Apply the four-way visual acceptance gate**

Check byte sizes and inspect every standing PNG. Reject and regenerate only a failed identity if any of these conditions holds: wrong limb count; lower arms not rooted in front abdomen; roots hidden by clothing/props; wrong color; copied old pose; cropped silhouette; furniture/text; government handheld prop.

Expected: four accepted standing images. Record their public URLs for seated generation.

- [ ] **Step 3: Replace only the four accepted active standing files**

Copy each accepted staged PNG over its exact active path. Verify dimensions, alpha and non-empty silhouette:

```bash
python -c "from pathlib import Path; from PIL import Image; paths=[Path('ui-web/prototypes/assets/procedural/npc/ksi/shshein.png'),Path('ui-web/prototypes/assets/procedural/npc/ksi/bartender-female.png'),Path('ui-web/prototypes/assets/procedural/npc/ksi/tirk.png'),Path('ui-web/prototypes/assets/procedural/npc/government/ksi/actor-b.png')]; [(lambda im,p: (print(p, im.size, im.mode, im.getchannel('A').getextrema()), (_ for _ in ()).throw(AssertionError(p)) if im.size!=(1024,1536) or im.mode!='RGBA' or im.getchannel('A').getextrema()[0]!=0 else None))(Image.open(p),p) for p in paths]"
```

Expected: four lines reporting `(1024, 1536) RGBA` with alpha minimum `0` and no assertion.

---

### Task 3: Four Matching Seated Poses

**Files:**
- Create outside repository: `image-jobs/ksi-unified-seated/shshein-seated.png`
- Create outside repository: `image-jobs/ksi-unified-seated/bartender-female-seated.png`
- Create outside repository: `image-jobs/ksi-unified-seated/tirk-seated.png`
- Create outside repository: `image-jobs/ksi-unified-seated/actor-b-seated.png`
- Replace after acceptance: the four corresponding active `-seated.png` paths.

**Interfaces:**
- Consumes: each accepted standing image's public identity URL and the same color/anatomy reference URL.
- Produces: four seated identities that complete the eight-PNG active Ksi set.

- [ ] **Step 1: Launch all four seated jobs before starting watchers**

For each job provide its own accepted standing image as the first reference and its accepted neutral anatomy reference as the second. Use this exact common prompt:

```text
Using the attached accepted standing character as the exact identity reference, create a genuinely new seated image of precisely the same Ksi, not a repaint of the standing pose. Preserve the same head, antennae, vivid chitin color, body proportions, clothing and all identifying details. Preserve exactly TWO shoulder arms, TWO additional lower arms visibly originating from the left and right FRONT ABDOMEN below ribs and above pelvis, and TWO legs. The pelvis rests naturally at invisible chair-seat height; hips and knees are unmistakably bent, both lower legs and both feet form a believable seated composition. Show all four arms and both feet, including visible abdominal arm roots. Entire body visible with transparent margins. Transparent background, no visible chair, no furniture, no room, no floor, no text, no logo, no HUD. Polished realistic painterly science-fiction game art.
```

Append seated gestures:

| Output | Seated gesture |
|---|---|
| `shshein-seated.png` | `Green bartender sits relaxed with knees apart; one shoulder hand raises the plain glass, the other gestures in conversation; lower abdominal hands hold the small blank ledger low without hiding their roots.` |
| `bartender-female-seated.png` | `Brown bartender sits with a different asymmetrical knee arrangement; one shoulder hand holds the small cup, other shoulder hand rests openly; two lower abdominal hands make separate relaxed measuring gestures.` |
| `tirk-seated.png` | `Green government keeper sits upright; upper shoulder hands make a restrained explanatory gesture, lower abdominal hands rest open near the lap with visibly empty palms and no objects.` |
| `actor-b-seated.png` | `Brown government registrar sits formally with both knees bent; upper shoulder hands rest in a diplomatic configuration, lower abdominal hands are open and empty near the abdomen and lap.` |

Start all four workers, then monitor each with its own watcher at 20-second intervals.

- [ ] **Step 2: Inspect seated identity, anatomy and pose**

Check byte sizes and view all four images. Reject wrong colors, identity drift, extra/missing limbs, non-abdominal lower-arm roots, straight standing legs, invisible feet, furniture and props that obscure anatomy. Compare each seated image directly with its accepted standing identity.

Expected: four accepted seated images with the same six-limb anatomy and visibly different seated geometry.

- [ ] **Step 3: Replace the four active seated files and verify all eight**

Copy accepted staged seated PNG files over their active paths. Run:

```bash
python -c "from pathlib import Path; from PIL import Image; files=list(Path('ui-web/prototypes/assets/procedural/npc/ksi').glob('*.png'))+list(Path('ui-web/prototypes/assets/procedural/npc/government/ksi').glob('*.png')); [(lambda im,p: (print(p, im.size, im.mode, im.getchannel('A').getextrema()), (_ for _ in ()).throw(AssertionError(p)) if im.size!=(1024,1536) or im.mode!='RGBA' or im.getchannel('A').getextrema()[0]!=0 else None))(Image.open(p),p) for p in files]"
```

Expected: all eight active Ksi files report `(1024, 1536) RGBA`, alpha minimum `0`, with no assertion.

---

### Task 4: Comparison Sheets and Regression

**Files:**
- Regenerate: `ui-web/prototypes/assets/procedural/npc/bartenders-contact-sheet-v1.jpg`
- Regenerate: `ui-web/prototypes/assets/procedural/npc/government-contact-sheet-v1.jpg`
- Modify only with observed results: `docs/PROCEDURAL-SCENES-ROADMAP.md`

**Interfaces:**
- Consumes: eight accepted active PNG files and existing B8 descriptors.
- Produces: visual comparison evidence and fresh automated verification.

- [ ] **Step 1: Rebuild and inspect both contact sheets**

Run from repository root:

```bash
python ui-web/prototypes/tools/build-bartender-contact-sheet.py
python ui-web/prototypes/tools/build-government-contact-sheet.py
```

Expected: both scripts print their saved JPEG paths without assertions. Check JPEG sizes, open both with `ReadMediaFile`, and compare Shshein against `bartender-female`, then Tirk against `actor-b`. Confirm green versus brown identity, identical abdominal anatomy across roles, distinct standing/seated poses and no cropped limbs.

- [ ] **Step 2: Run focused B8 contracts**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-race-bartenders.spec.ts e2e/b8-race-government.spec.ts
```

Expected: all selected tests PASS, with all Ksi assets loading through their unchanged descriptors.

- [ ] **Step 3: Run the complete browser regression**

Run from `ui-web`:

```bash
npm run test:e2e
```

Expected: every discovered test PASS. Report the fresh observed total; do not assume a historical count.

- [ ] **Step 4: Review the final diff and working tree**

Run from repository root:

```bash
git diff --check
git status --short
```

Expected: no whitespace errors; only the eight intended PNG files, two contact sheets and any factual completion documentation are modified. Do not commit or push the art package unless the owner explicitly requests it.
