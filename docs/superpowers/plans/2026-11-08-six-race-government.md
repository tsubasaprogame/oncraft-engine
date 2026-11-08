# Independent Six-Race Government Actors Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add an independent government actor pack for all six races with 18 new standing/seated sprites while leaving all 24 bartender resources and descriptors unchanged.

**Architecture:** Keep B8 as the only visual reference. Add a separate `b8GovernmentPacks` data source and feed its two actors per race into the existing four-place government renderer; never call the bartender pack or resolver. Generate only the nine missing actors, reuse the existing human actors and Tirk, and verify assets, placement, dialogue, fallback and regression behavior independently.

**Tech Stack:** standalone HTML/JavaScript B8 prototype, Playwright, PNG with alpha, Python/Pillow contact sheet, image_generation skill.

## Global Constraints

- Final government pack: **6 races × 2 actors × 2 poses = 24 active PNG**; mirrors use `scaleX(-1)`.
- Create exactly **9 actors and 18 new PNG**; do not replace the four human government PNG or the two Tirk PNG.
- Do not modify the visual identity or active resource paths of the 24 bartender sprites.
- Dors remains in the bar/bartender pool and must not appear in `b8GovernmentPacks`.
- New sprites are `1024 × 1536`, transparent, full-body, without text, furniture, room, bar counter, mugs or shakers.
- A seated sprite uses its accepted standing sprite as the mandatory identity reference.
- New files live under `ui-web/prototypes/assets/procedural/npc/government/<race>/` as `actor-a.png`, `actor-a-seated.png`, `actor-b.png`, `actor-b-seated.png`; Ksi creates only actor B.
- Two government actors occupy two different places from two standing and two seated places; pose and resource must match.
- Existing `archive` navigation, human delivery quest, Tirk dialogue, right-drag overrides and re-entry randomization remain working.
- Do not change interiors, cities, bars, quests, Save Format, Render API, live UI or deterministic game RNG.
- Spec: `docs/superpowers/specs/2026-11-08-six-race-government-design.md`.

## File Map

- Modify `ui-web/prototypes/city-command-center-v8.html`: independent government descriptors and race routing only.
- Create `ui-web/e2e/b8-race-government.spec.ts`: pack independence, asset, placement, dialogue and failure contracts.
- Create `ui-web/prototypes/assets/procedural/npc/government/{ksi,reglane,morn,tikhie,kovanye}/*.png`: 18 new actor sprites.
- Create `ui-web/prototypes/tools/build-government-contact-sheet.py`: validates and assembles all 24 active government sprites.
- Create `ui-web/prototypes/assets/procedural/npc/government-contact-sheet-v1.jpg`: visual review sheet.
- Modify `docs/PROCEDURAL-SCENES-ROADMAP.md`: record the separate completed government pack and correct resource totals.
- Modify `docs/PROCEDURAL-SCENES.md`: record government/bartender descriptor separation.

---

### Task 1: Independent Government Descriptors and Scene Behavior

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:909-989`
- Create: `ui-web/e2e/b8-race-government.spec.ts`

**Interfaces:**
- Consumes: existing `governmentPlaces`, `randomizeGovernmentNpcs(npcs)`, `socialScenes`, `selectedRaceId`, `scaleX(-1)` rendering.
- Produces: `b8GovernmentPack(raceId: string): Array<GovernmentActor>` available as a classic-script global for browser tests; each actor has `id`, `name`, `role`, `glyph`, `quote`, `standingSprite`, `seatedSprite`, `actions`, optional `scale`.
- Preserves: `b8BartenderPack(raceId)` and `resolveBartenderAppearance(raceId, seed)` without calls from government code.

- [ ] **Step 1: Write the failing government behavior tests**

Create `ui-web/e2e/b8-race-government.spec.ts`:

```ts
import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'
const races = ['human', 'ksi', 'reglane', 'morn', 'tikhie', 'kovanye'] as const

type Actor = {
  id: string
  name: string
  standingSprite: string
  seatedSprite: string
}

async function readGovernmentPacks(page: import('@playwright/test').Page) {
  return page.evaluate((raceIds) => Object.fromEntries(raceIds.map(raceId => [
    raceId,
    (window as unknown as { b8GovernmentPack: (race: string) => Actor[] }).b8GovernmentPack(raceId),
  ])), races)
}

test('government packs are complete and share no sprite with bartender packs', async ({ page }) => {
  await page.goto(prototype)
  const packs = await readGovernmentPacks(page)
  const bartenderSprites = await page.evaluate((raceIds) => raceIds.flatMap(raceId => {
    const pack = (window as unknown as {
      b8BartenderPack: (race: string) => Record<string, { standingSprite: string; seatedSprite: string }>
    }).b8BartenderPack(raceId)
    return Object.values(pack).flatMap(actor => [actor.standingSprite, actor.seatedSprite])
  }), races)
  const governmentSprites = races.flatMap(race => {
    const actors = packs[race]
    expect(actors).toHaveLength(2)
    expect(new Set(actors.map(actor => actor.id)).size).toBe(2)
    return actors.flatMap(actor => [actor.standingSprite, actor.seatedSprite])
  })
  expect(new Set(governmentSprites).size).toBe(24)
  expect(governmentSprites.filter(sprite => bartenderSprites.includes(sprite))).toEqual([])
  expect(governmentSprites.filter(sprite => /bartender|barkeeper|dors/i.test(sprite))).toEqual([])
  expect(packs.reglane.flatMap(actor => [actor.standingSprite, actor.seatedSprite]))
    .toEqual([
      'assets/procedural/npc/government/reglane/actor-a.png',
      'assets/procedural/npc/government/reglane/actor-a-seated.png',
      'assets/procedural/npc/government/reglane/actor-b.png',
      'assets/procedural/npc/government/reglane/actor-b-seated.png',
    ])
})

test('all races use separate matching places and remain fixed during dialogue', async ({ page }) => {
  for (const race of races) {
    await page.addInitScript(() => { Math.random = () => 0 })
    await page.goto(`${prototype}?layout=8V&race=${race}&npcSeed=first-seed`)
    await page.locator('[data-building="archive"]').click()
    const sprites = page.locator('.social-npc-sprite')
    await expect(sprites).toHaveCount(2)
    await expect(sprites.nth(0)).toHaveAttribute('data-placement', 'standing-left')
    await expect(sprites.nth(0)).toHaveAttribute('data-pose', 'standing')
    await expect(sprites.nth(0)).toHaveAttribute('src', /(?<!-seated)\.png$/)
    await expect(sprites.nth(1)).toHaveAttribute('data-placement', 'seated-left')
    await expect(sprites.nth(1)).toHaveAttribute('data-pose', 'seated')
    await expect(sprites.nth(1)).toHaveAttribute('src', /-seated\.png$/)
    const before = await sprites.evaluateAll(elements => elements.map(element => ({
      id: element.getAttribute('data-npc-id'),
      src: element.getAttribute('src'),
      place: element.getAttribute('data-placement'),
      mirror: element.getAttribute('data-mirrored'),
    })))
    await page.locator('.social-hotspot').nth(1).click()
    await page.locator('[data-social-action]').first().click()
    expect(await sprites.evaluateAll(elements => elements.map(element => ({
      id: element.getAttribute('data-npc-id'),
      src: element.getAttribute('src'),
      place: element.getAttribute('data-placement'),
      mirror: element.getAttribute('data-mirrored'),
    })))).toEqual(before)
    await page.screenshot({ path: `test-results/visual/b8-government-${race}-1440.png`, fullPage: true, animations: 'disabled' })
  }
})

test('government mirrors both poses and a missing sprite does not block dialogue', async ({ page }) => {
  await page.addInitScript(() => { Math.random = () => 0.999999 })
  await page.route('**/assets/procedural/npc/government/reglane/actor-b.png', route => route.abort())
  await page.goto(`${prototype}?layout=8V&race=reglane&npcSeed=another-seed`)
  await page.locator('[data-building="archive"]').click()
  const sprites = page.locator('.social-npc-sprite')
  await expect(sprites.nth(0)).toHaveAttribute('data-placement', 'seated-right')
  await expect(sprites.nth(0)).toHaveAttribute('data-pose', 'seated')
  await expect(sprites.nth(0)).toHaveAttribute('data-mirrored', 'true')
  await expect(sprites.nth(1)).toHaveAttribute('data-placement', 'standing-right')
  await expect(sprites.nth(1)).toHaveAttribute('data-pose', 'standing')
  await expect(sprites.nth(1)).toHaveAttribute('data-mirrored', 'true')
  await expect(sprites.nth(1)).toBeHidden()
  await page.locator('.social-hotspot').nth(1).click()
  await expect(page.locator('.social-speaker')).toHaveText('Кел-Ор')
  await page.locator('[data-social-action]').first().click()
  await expect(page.locator('.social-quote')).toContainText('документ')
})
```

- [ ] **Step 2: Run the tests and confirm the missing interface failure**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-race-government.spec.ts
```

Expected: FAIL in the first test with `b8GovernmentPack is not a function`; no image-generation work has started yet.

- [ ] **Step 3: Add independent descriptors and route all races through them**

In `city-command-center-v8.html`, add this block after `resolveBartenderAppearance` and before `socialScenes`. Government code must not reference either bartender function:

```js
const b8GovernmentPacks={
 human:[
  {id:'iria-veres',name:'Ирия Верес',role:'Дом Верес · хранительница слова',glyph:'И',standingSprite:'assets/procedural/npc/human/iria-veres.png',seatedSprite:'assets/procedural/npc/human/iria-veres-seated.png',depth:20,quote:'«Дом выслушает. Но помни: обещание становится общим для всех, кто за тебя отвечает»',actions:[{id:'deliver-package',label:'Передать пакет →'}]},
  {id:'mark-sollen',name:'Марк Соллен',role:'Дом Соллен · переговорщик',glyph:'М',standingSprite:'assets/procedural/npc/human/mark-sollen.png',seatedSprite:'assets/procedural/npc/human/mark-sollen-seated.png',depth:20,quote:'«Новая сделка возможна, если обе стороны согласны. Односторонний отказ — уже нарушение»',actions:[{id:'word',label:'Спросить о слове Дома',reply:'«Слово не цепь. Это цена, по которой с тобой соглашаются иметь дело»'}]}
 ],
 ksi:[
  {id:'tirk-ledger',name:'Тирк',role:'Кси · хранитель долговой книги',glyph:'Т',standingSprite:'assets/procedural/npc/ksi/tirk.png',seatedSprite:'assets/procedural/npc/ksi/tirk-seated.png',depth:20,quote:'«Твой долг уже имеет цену. Твоя цена — отдельный вопрос»',actions:[{id:'ledger-terms',label:'Уточнить условия долга',reply:'«Долг будет записан честно. Цену обсудим отдельно»'}]},
  {id:'ksi-ledger-keeper',name:'Вирр',role:'Кси · счётчик обязательств',glyph:'В',standingSprite:'assets/procedural/npc/government/ksi/actor-b.png',seatedSprite:'assets/procedural/npc/government/ksi/actor-b-seated.png',depth:20,quote:'«Каждое обязательство имеет владельца. Даже то, которое ты предпочёл забыть»',actions:[{id:'ledger-balance',label:'Спросить об обязательствах',reply:'«Сначала назовём, кому ты должен. Потом — что именно»'}]}
 ],
 reglane:[
  {id:'reglane-matriarch',name:'Начальница Кел-Ан',role:'Регланы · право печати и подписи',glyph:'К',standingSprite:'assets/procedural/npc/government/reglane/actor-a.png',seatedSprite:'assets/procedural/npc/government/reglane/actor-a-seated.png',depth:20,quote:'«Прошение будет рассмотрено. Срок зависит от полноты формы»',actions:[{id:'reglane-permit',label:'Спросить о разрешении',reply:'«Сначала документ, подтверждающий твоё право просить документ»'}]},
  {id:'reglane-clerk',name:'Кел-Ор',role:'Регланы · подготовка документов',glyph:'К',scale:.82,standingSprite:'assets/procedural/npc/government/reglane/actor-b.png',seatedSprite:'assets/procedural/npc/government/reglane/actor-b-seated.png',depth:20,quote:'«Я подготовлю документ. Подписывает начальница»',actions:[{id:'reglane-form',label:'Уточнить форму',reply:'«Этот документ требует форму 4-В и отдельный бланк её получения»'}]}
 ],
 morn:[
  {id:'morn-judge',name:'Сев',role:'Морн · судья по измеримым фактам',glyph:'С',standingSprite:'assets/procedural/npc/government/morn/actor-a.png',seatedSprite:'assets/procedural/npc/government/morn/actor-a-seated.png',depth:20,quote:'«Назови факт. Затем назови, что ты хочешь из него получить»',actions:[{id:'morn-evidence',label:'Представить факты',reply:'«Вывод возможен после данных. Уверенность данными не является»'}]},
  {id:'morn-analyst',name:'Инн',role:'Морн · аналитик последствий',glyph:'И',standingSprite:'assets/procedural/npc/government/morn/actor-b.png',seatedSprite:'assets/procedural/npc/government/morn/actor-b-seated.png',depth:20,quote:'«Ты просишь решение. Сначала определи допустимую цену ошибки»',actions:[{id:'morn-analysis',label:'Запросить оценку',reply:'«Текущие данные неполны. Это единственный точный вывод»'}]}
 ],
 tikhie:[
  {id:'tikhie-elder',name:'Сомн-старший',role:'Тихие · Совет Мудрых',glyph:'С',standingSprite:'assets/procedural/npc/government/tikhie/actor-a.png',seatedSprite:'assets/procedural/npc/government/tikhie/actor-a-seated.png',depth:20,quote:'«Ты пришёл за ответом или за вопросом, который изменит ответ?»',actions:[{id:'tikhie-question',label:'Задать вопрос Совету',reply:'«Сначала выслушаем. Ответ без понимания вопроса был бы неточен»'}]},
  {id:'tikhie-councilor',name:'Аэль',role:'Тихие · хранитель дебатов',glyph:'А',standingSprite:'assets/procedural/npc/government/tikhie/actor-b.png',seatedSprite:'assets/procedural/npc/government/tikhie/actor-b-seated.png',depth:20,quote:'«Мы подождём, пока ты закончишь мысль. Всю мысль»',actions:[{id:'tikhie-debate',label:'Начать дебаты',reply:'«Побеждает не громкость. Побеждает вопрос, после которого позиция изменилась»'}]}
 ],
 kovanye:[
  {id:'kovanye-elder',name:'Гарн из кузни Дорн',role:'Кованые · старейшина материального следа',glyph:'Г',standingSprite:'assets/procedural/npc/government/kovanye/actor-a.png',seatedSprite:'assets/procedural/npc/government/kovanye/actor-a-seated.png',depth:20,quote:'«Не рассказывай о решении. Покажи, что изменилось после него»',actions:[{id:'kovanye-proof',label:'Показать след',reply:'«След читается. Теперь можно говорить о деле»'}]},
  {id:'kovanye-witness',name:'Рагна из кузни Брек',role:'Кованые · свидетельница кузни',glyph:'Р',scale:.94,standingSprite:'assets/procedural/npc/government/kovanye/actor-b.png',seatedSprite:'assets/procedural/npc/government/kovanye/actor-b-seated.png',depth:20,quote:'«Бумагу можно переписать. Трещину придётся признать»',actions:[{id:'kovanye-material',label:'Спросить о доказательстве',reply:'«Дай предмет. Слова подождут, материя уже ответила»'}]}
 ]
};
function b8GovernmentPack(raceId){return b8GovernmentPacks[raceId]||b8GovernmentPacks.human;}
```

Replace the hardcoded `socialScenes.archive.npcs` array with `npcs:[]`. Remove `npcs` from `ksiRacePack.archive`, leaving its existing image, alt and furniture layer. Replace the Ksi archive merge so it cannot reintroduce the old single-actor array:

```js
if(selectedRaceId==='ksi'){
 socialScenes.archive={...socialScenes.archive,...ksiRacePack.archive};
 socialScenes.bar={...socialScenes.bar,...ksiRacePack.bar,npcs:socialScenes.bar.npcs};
}
socialScenes.archive.npcs=randomizeGovernmentNpcs(b8GovernmentPack(selectedRaceId));
```

Keep the rest of the Ksi caption assignments already present in the `if` block; the comment above marks their location and is not a request to delete them. Do not change `selectedBartender` or the subsequent bartender mapping.

- [ ] **Step 4: Run focused behavior and compatibility tests**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-race-government.spec.ts e2e/b8-layered-social-scenes.spec.ts e2e/b8-race-packs.spec.ts e2e/b8-race-bartenders.spec.ts
```

Expected: all selected tests PASS. New race images may be hidden by the existing `onerror` fallback at this stage; no test in this task requires those missing files to load.

- [ ] **Step 5: Commit the independently testable descriptor layer**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-race-government.spec.ts
git commit -m "Add independent government actor descriptors"
```

---

### Task 2: Generate and Validate the 18 Missing Government Sprites

**Files:**
- Modify: `ui-web/e2e/b8-race-government.spec.ts`
- Create: `ui-web/prototypes/assets/procedural/npc/government/ksi/actor-b.png`
- Create: `ui-web/prototypes/assets/procedural/npc/government/ksi/actor-b-seated.png`
- Create: `ui-web/prototypes/assets/procedural/npc/government/{reglane,morn,tikhie,kovanye}/actor-{a,b}.png`
- Create: `ui-web/prototypes/assets/procedural/npc/government/{reglane,morn,tikhie,kovanye}/actor-{a,b}-seated.png`

**Interfaces:**
- Consumes: exact `standingSprite`/`seatedSprite` paths produced by Task 1 and the image_generation skill.
- Produces: 18 transparent `1024 × 1536` PNG files loadable by B8 and the contact-sheet builder.

- [ ] **Step 1: Append the failing asset contract test**

Append to `b8-race-government.spec.ts`:

```ts
test('all 24 government sprites exist as full-size transparent PNG files', async ({ page }) => {
  await page.goto(prototype)
  const packs = await readGovernmentPacks(page)
  const sprites = races.flatMap(race => packs[race].flatMap(actor => [actor.standingSprite, actor.seatedSprite]))
  expect(new Set(sprites).size).toBe(24)
  for (const sprite of sprites) {
    const response = await page.request.get(`/prototypes/${sprite}`)
    expect(response.ok(), sprite).toBe(true)
    expect(response.headers()['content-type'], sprite).toContain('image/png')
  }
  const checks = await page.evaluate(async paths => {
    const results = []
    const canvas = document.createElement('canvas')
    canvas.width = 64
    canvas.height = 96
    const context = canvas.getContext('2d', { willReadFrequently: true })!
    for (const path of paths) {
      const image = new Image()
      image.src = `/prototypes/${path}`
      await image.decode()
      context.clearRect(0, 0, 64, 96)
      context.drawImage(image, 0, 0, 64, 96)
      const pixels = context.getImageData(0, 0, 64, 96).data
      let transparent = false
      let opaque = false
      for (let index = 3; index < pixels.length; index += 4) {
        if (pixels[index] === 0) transparent = true
        if (pixels[index] > 240) opaque = true
      }
      results.push({ path, width: image.naturalWidth, height: image.naturalHeight, transparent, opaque })
    }
    return results
  }, sprites)
  for (const check of checks) {
    expect([check.width, check.height], check.path).toEqual([1024, 1536])
    expect(check.transparent, check.path).toBe(true)
    expect(check.opaque, check.path).toBe(true)
  }
})
```

- [ ] **Step 2: Verify that the asset contract fails only on missing resources**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-race-government.spec.ts -g "full-size transparent"
```

Expected: FAIL on the first requested `assets/procedural/npc/government/...` path with `response.ok()` false.

- [ ] **Step 3: Generate the nine standing sprites**

Invoke the `image_generation:image_generation` skill and follow its local-save workflow. Generate at `1024 × 1536` with transparent background. Use this exact common prefix for every prompt:

```text
Full-body isolated science-fiction government official character sprite for OnCraft, polished realistic painterly game art, consistent proportions and restrained dramatic lighting, entire body visible, transparent background, no floor, no chair, no furniture, no room, no text, no logo, no HUD, no weapon, no bar counter, no mug, no shaker, non-erotic closed practical clothing.
```

Append the corresponding exact character description:

| Output | Character description |
|---|---|
| `government/ksi/actor-b.png` | `Adult Ksi insectoid obligation counter, brown-olive chitin distinct from the green bartender, faceted eyes, alien head and crest, exactly four clearly visible arms and exactly two legs, formal resin ledger and counting tool, slender official silhouette, no human face.` |
| `government/reglane/actor-a.png` | `Adult Reglane female chief archivist, short broad heavy halfling proportions, visibly more massive than a male clerk, closed copper-orange official uniform, personal seal and signing authority, folders, stern intelligent expression, not a tall human.` |
| `government/reglane/actor-b.png` | `Adult Reglane male records clerk, shorter and lighter than the female chief, adult halfling proportions, closed copper-orange clerical uniform, stacks of paper forms, no official seal, intelligent careful posture, not a child and not a tall human.` |
| `government/morn/actor-a.png` | `Adult Morn judge, tall thin gray-skinned humanoid, matte neutral-gray skin, smooth head, restrained expression, closed severe judicial clothing, data tablet and measuring instrument, minimal gesture, analytical rather than threatening.` |
| `government/morn/actor-b.png` | `Adult Morn consequence analyst, tall thin gray-skinned humanoid, matte slightly cooler neutral-gray skin, smooth head, different closed formal clothing cut, compact data slate, restrained analytical posture, no human sexual dimorphism.` |
| `government/tikhie/actor-a.png` | `Elder Tikhie council member inside a massive old hermetic yellow-sand exosuit, rounded blank helmet, heavy old shoulder armor, filters and soft status lights, aged formal fabric layers, body completely enclosed, no visible creature or face.` |
| `government/tikhie/actor-b.png` | `Elder Tikhie debate keeper in a different massive old hermetic yellow-sand exosuit, narrower slightly angular blank helmet, distinct filters and shoulder plates, soft alternate status lights, formal aged fabric, completely enclosed, no visible creature or face, no weapon.` |
| `government/kovanye/actor-a.png` | `Large adult Kovanye forge elder, dark mineral-gray skin with subtle rust-red undertones and crystalline scars, closed heavy formal work clothing, damaged mechanical sample used as physical evidence, broad solemn silhouette, not a bartender.` |
| `government/kovanye/actor-b.png` | `Adult Kovanye female forge witness, slightly smaller than the male elder, dark mineral-gray skin with subtle rust-red undertones, clearly curled ram horns and a visible tail, different closed practical formal clothing, physical measuring tool and material sample, non-erotic design.` |

Inspect every generated standing image with `ReadMediaFile` after checking its byte size. Reject and regenerate images with cropped limbs, furniture, text, wrong limb count, bar props or missing racial features before producing seated variants.

- [ ] **Step 4: Generate the nine matching seated sprites**

For each accepted standing PNG, invoke image generation with that PNG as the mandatory reference and save to the matching `-seated.png` path. Use this exact prompt plus the character description from Step 3:

```text
Using the attached standing sprite as the exact identity reference, depict precisely the same character seated naturally on an invisible chair. Preserve the same face or helmet, chitin or skin, body proportions, clothing, official props and all racial features. Clearly bend the hips, knees and legs and place the pelvis at a believable chair-seat contact height. Full body visible, transparent background, no visible chair, no furniture, no room, no text, no bar props, no change of identity.
```

For Ksi verify exactly four arms and two legs; for Reglane actor B preserve the smaller clerk; for Tikhie make the seated geometry unmistakably different from standing; for Kovanye actor B keep both ram horns and tail visible. Inspect all nine seated images before continuing.

- [ ] **Step 5: Run the asset and behavior contracts**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-race-government.spec.ts e2e/b8-race-bartenders.spec.ts
```

Expected: all selected tests PASS; 24 government images and 24 bartender images load independently.

- [ ] **Step 6: Commit the validated art package**

```bash
git add ui-web/e2e/b8-race-government.spec.ts ui-web/prototypes/assets/procedural/npc/government
git commit -m "Add six-race government actor sprites"
```

---

### Task 3: Visual Review Sheet, Documentation and Full Regression

**Files:**
- Create: `ui-web/prototypes/tools/build-government-contact-sheet.py`
- Create: `ui-web/prototypes/assets/procedural/npc/government-contact-sheet-v1.jpg`
- Modify: `docs/PROCEDURAL-SCENES-ROADMAP.md`
- Modify: `docs/PROCEDURAL-SCENES.md`

**Interfaces:**
- Consumes: all 24 paths returned by `b8GovernmentPack` and the completed B8 scenes.
- Produces: a reproducible contact-sheet command and documentation that counts bartender and government packs separately.

- [ ] **Step 1: Create the deterministic contact-sheet builder**

Create `ui-web/prototypes/tools/build-government-contact-sheet.py`:

```python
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
```

Run from the repository root:

```bash
python ui-web/prototypes/tools/build-government-contact-sheet.py
```

Expected: prints the absolute path to `government-contact-sheet-v1.jpg`; assertions do not fail. Check the JPEG byte size, then open it with `ReadMediaFile` and review all 24 poses. Compare it with `bartenders-contact-sheet-v1.jpg` and confirm no shared identity or bar props.

- [ ] **Step 2: Update the active production documentation**

In `docs/PROCEDURAL-SCENES-ROADMAP.md`:

- Keep the bartender checklist unchanged.
- Add a completed government subsection stating: 12 independent government actors, 24 active PNG, 18 newly created, separate `b8GovernmentPacks`, two standing/two seated places, mirrors and failure fallback.
- Change the full static matrix base total from **150** to **174**: 60 cities + 60 bars + 6 government interiors + 24 bartender sprites + 24 government sprites.
- Keep Ksa-Mor and unique venue production priorities unchanged; do not claim unique government interiors are complete.
- Record the exact fresh full-regression result only after Step 3.

In `docs/PROCEDURAL-SCENES.md`, add that `b8BartenderPacks` and `b8GovernmentPacks` are independent descriptors, `npcSeed` controls only bartenders, and government re-entry randomization remains a B8 prototype behavior rather than game RNG.

- [ ] **Step 3: Run the complete browser regression and diff checks**

Run from `ui-web`:

```bash
npm run test:e2e
```

Expected: **110/110 tests PASS** — the pre-existing 106 plus four tests added by this plan. If the repository gained unrelated tests before execution, require all tests to pass and use the observed total instead of forcing 110.

Run from the repository root:

```bash
git diff --check
git status --short
```

Expected: no whitespace errors; only the intended contact sheet, builder and documentation modifications remain.

- [ ] **Step 4: Commit the reviewed package and documentation**

```bash
git add ui-web/prototypes/tools/build-government-contact-sheet.py ui-web/prototypes/assets/procedural/npc/government-contact-sheet-v1.jpg docs/PROCEDURAL-SCENES-ROADMAP.md docs/PROCEDURAL-SCENES.md
git commit -m "Document and verify government actor packs"
```
