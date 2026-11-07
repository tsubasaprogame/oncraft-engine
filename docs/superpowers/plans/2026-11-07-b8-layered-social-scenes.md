# B8 Layered Social Scenes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Добавить настоящую глубину в бар и Правительство B8, посадить гостей на стулья и разделить говорящего, реплику и ответы на самостоятельные карточки.

**Architecture:** Автономный B8 остаётся источником визуальной истины. Один renderer социальной сцены стабильно сортирует спрайты и PNG-маски мебели по числовой глубине, а hotspots всегда остаются отдельным интерактивным слоем. Сидячие NPC и маски мебели являются заменяемыми ресурсами; игровая логика не меняется.

**Tech Stack:** HTML, CSS, JavaScript в автономном макете, PNG с alpha-каналом, Pillow для воспроизводимых масок, Playwright для DOM- и визуальных проверок, Vitest для регрессий `ui-web`.

## Global Constraints

- Изменять только `ui-web/prototypes/city-command-center-v8.html`, новый focused Playwright-тест и ресурсы социальных сцен.
- Живые клиенты, игровые правила, Save Format v1, Render API v1, seeded RNG и палитры не меняются.
- Сохранить `archive`, `bar`, идентификаторы NPC и действий, `quiet-channel`, `escort-vega`, журнал, поиск, избранное и навигацию.
- Старые фоны и стоячие спрайты не удалять.
- Не включать в коммиты уже существующие посторонние изменения рабочего дерева.
- Работа выполняется в текущем linked worktree на `main`, без подагентов.
- Каждый новый PNG просмотреть после генерации; итоговые сцены просмотреть на 1440 и 1280, мобильную компоновку — на 390 px.

## File Structure

- Modify: `ui-web/prototypes/city-command-center-v8.html` — данные сцен, renderer, разметка и стили карточек.
- Create: `ui-web/e2e/b8-layered-social-scenes.spec.ts` — глубина, загрузка ресурсов, карточки, клики и responsive-проверки.
- Create: `ui-web/prototypes/tools/build-social-foregrounds.py` — воспроизводимое извлечение мебели из текущих фонов.
- Create: `ui-web/prototypes/assets/procedural/venues/human/bar/counter-front.png` — передняя стойка бара.
- Create: `ui-web/prototypes/assets/procedural/venues/human/government/table-front.png` — передний стол Правительства.
- Create: `ui-web/prototypes/assets/procedural/npc/ksi/tirk-seated.png` — сидящий Тирк.
- Create: `ui-web/prototypes/assets/procedural/npc/reglane/dors-seated.png` — сидящий Дорс.

---

### Task 1: Числовая глубина NPC и независимые визуальные слои

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:206-209,758-777`
- Test: `ui-web/e2e/b8-layered-social-scenes.spec.ts`

**Interfaces:**
- Consumes: существующие `socialScenes`, `selectSocialNpc(sceneId,npcId)`, `socialAction(sceneId,actionId)`.
- Produces: `socialRect(item)`, `renderSocialVisual(item)` и поля NPC `depth`, `pose`; слои сцены имеют `id`, `image`, `depth`, `x`, `y`, `w`, `h`.

- [ ] **Step 1: Написать failing-тест глубинных диапазонов**

Создать `ui-web/e2e/b8-layered-social-scenes.spec.ts`:

```ts
import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('NPC use explicit depth bands and keep hotspots above the composition', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-npc-sprite[data-npc-id="barkeeper"]')).toHaveCSS('z-index', '20')
  await expect(page.locator('.social-npc-sprite[data-npc-id="tirk"]')).toHaveCSS('z-index', '40')
  await expect(page.locator('.social-npc-sprite[data-npc-id="dors"]')).toHaveCSS('z-index', '40')
  await expect(page.locator('.social-hotspot').first()).toHaveCSS('z-index', '60')
  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  await expect(page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')).toHaveCSS('z-index', '20')
  await expect(page.locator('.social-npc-sprite[data-npc-id="mark-sollen"]')).toHaveCSS('z-index', '20')
})
```

- [ ] **Step 2: Запустить тест и убедиться в RED**

Run: `npm run test:e2e -- e2e/b8-layered-social-scenes.spec.ts`

Expected: FAIL — текущий `.social-npc-sprite` имеет `z-index: 1`, а `data-npc-id` отсутствует.

- [ ] **Step 3: Добавить глубину и renderer**

В `socialScenes` добавить `depth:20,pose:'standing'` бармену, Ирии и Марку; `depth:40,pose:'standing'` Тирку и Дорсу. Значения `pose` будут заменены на `seated` в Task 2.

Добавить перед `socialScenePanel`:

```js
function socialRect(item){return `left:${item.x??0}%;top:${item.y??0}%;width:${item.w??100}%;height:${item.h??100}%;z-index:${item.depth??20}`;}
function renderSocialVisual(item){
 const style=socialRect(item);
 if(item.kind==='npc')return `<img class="social-npc-sprite" src="${item.sprite}" alt="" draggable="false" data-npc-id="${item.id}" data-pose="${item.pose||'standing'}" style="${style}" onerror="this.hidden=true">`;
 return `<img class="social-scene-layer" src="${item.image}" alt="" draggable="false" data-layer-id="${item.id}" style="${style}" onerror="this.hidden=true">`;
}
```

В `socialScenePanel` перед `return` вычислить:

```js
const visuals=[
 ...(scene.layers||[]).map((layer,index)=>({...layer,kind:'layer',index})),
 ...scene.npcs.filter(item=>item.sprite).map((item,index)=>({...item,kind:'npc',depth:item.depth??20,index:(scene.layers||[]).length+index}))
].sort((a,b)=>a.depth-b.depth||a.index-b.index);
```

Заменить прежний `scene.npcs.filter(...).map(...)` внутри `.social-stage` на:

```js
${visuals.map(renderSocialVisual).join('')}
```

Hotspot-строку оставить после визуальных слоёв и заменить её CSS на:

```css
.social-npc-sprite,.social-scene-layer{position:absolute;object-fit:contain;object-position:center bottom;pointer-events:none;user-select:none}
.social-scene-layer{inset:0;width:100%;height:100%;object-fit:cover;object-position:center 48%}
.social-hotspot{z-index:60}
.social-stage-shade{z-index:0;pointer-events:none}
```

- [ ] **Step 4: Запустить focused-тесты и проверить GREEN**

Run: `npm run test:e2e -- e2e/b8-layered-social-scenes.spec.ts e2e/b8-adaptive-palettes.spec.ts`

Expected: 4 passed.

- [ ] **Step 5: Закоммитить глубинный renderer**

```bash
git add -- ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-layered-social-scenes.spec.ts
git commit -m "Add depth-aware B8 social scene renderer"
```

---

### Task 2: Мебель с alpha-масками и настоящая посадка гостей

**Files:**
- Create: `ui-web/prototypes/tools/build-social-foregrounds.py`
- Create: четыре PNG из File Structure
- Modify: `ui-web/prototypes/city-command-center-v8.html:758-772`
- Test: `ui-web/e2e/b8-layered-social-scenes.spec.ts`

**Interfaces:**
- Consumes: `renderSocialVisual(item)` и `scene.layers` из Task 1.
- Produces: слои `bar-counter-front` и `government-table-front` с `depth:30`; NPC Тирка и Дорса с `pose:'seated'` и `depth:40`.

- [ ] **Step 1: Добавить failing-тест ресурсов и порядка мебели**

Добавить в focused spec:

```ts
test('furniture occludes rear NPCs while seated guests remain in front', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('[data-layer-id="bar-counter-front"]')).toHaveCSS('z-index', '30')
  await expect(page.locator('.social-npc-sprite[data-npc-id="tirk"]')).toHaveAttribute('data-pose', 'seated')
  await expect(page.locator('.social-npc-sprite[data-npc-id="dors"]')).toHaveAttribute('data-pose', 'seated')
  await expect(page.locator('.social-npc-sprite[data-npc-id="tirk"]')).toHaveAttribute('src', /tirk-seated\.png$/)
  await expect(page.locator('.social-npc-sprite[data-npc-id="dors"]')).toHaveAttribute('src', /dors-seated\.png$/)
  expect(await page.locator('.social-stage img').evaluateAll(images => images.every(image => {
    const element = image as HTMLImageElement
    return element.complete && element.naturalWidth > 0 && !element.hidden
  }))).toBe(true)
  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  await expect(page.locator('[data-layer-id="government-table-front"]')).toHaveCSS('z-index', '30')
  await expect(page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')).toHaveCSS('z-index', '20')
  await expect(page.locator('.social-npc-sprite[data-npc-id="mark-sollen"]')).toHaveCSS('z-index', '20')
})
```

- [ ] **Step 2: Подтвердить RED**

Run: `npm run test:e2e -- e2e/b8-layered-social-scenes.spec.ts`

Expected: FAIL — слои мебели и `seated`-ресурсы отсутствуют.

- [ ] **Step 3: Создать воспроизводимые маски из существующих фонов**

Создать `ui-web/prototypes/tools/build-social-foregrounds.py`:

```py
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
```

Run: `python ui-web/prototypes/tools/build-social-foregrounds.py`

Expected: оба PNG созданы с исходными размерами `1536 × 1024` и прозрачностью вне мебели. Открыть оба через media viewer и проверить совпадение с фоном; при видимом срезе не той области скорректировать координаты полигона в скрипте и повторить команду, не редактируя исходные фоны.

- [ ] **Step 4: Сгенерировать и визуально проверить сидячих NPC**

Использовать `image_generation:image_generation`, прозрачный фон, портретную компоновку `1024 × 1536`, текущие спрайты Тирка и Дорса как reference.

Промпт Тирка:

```text
Use the referenced green four-armed insectoid Ksi character with exactly the same face, antennae, olive clothing, belts and ornaments. Full-body side three-quarter seated pose on a tall dark science-fiction bar stool, both feet supported naturally by the stool footrest, lower pair of hands resting on the lap, upper pair relaxed, torso upright and facing the viewer enough for dialogue. Keep all four arms visible. Isolated character only, transparent background, no stool, no room, no text, no extra limbs.
```

Промпт Дорса:

```text
Use the referenced short stocky Reglane clerk with exactly the same face, hairstyle, orange-and-charcoal formal clothing, book and belt instruments. Full-body side three-quarter seated pose on a tall science-fiction bar stool, short legs bent naturally and feet supported by the footrest, book held on the lap, torso upright and facing the viewer enough for dialogue. Clearly a halfling proportions, not a standing adult. Isolated character only, transparent background, no stool, no room, no text.
```

Сохранить как `tirk-seated.png` и `dors-seated.png`. Проверить размер файла перед просмотром; просмотреть оба. Отклонить и повторить генерацию при непрозрачном фоне, неверном числе рук, стоячей позе, запечённом стуле или тексте.

- [ ] **Step 5: Подключить ресурсы и координаты**

В `archive` добавить перед `npcs`:

```js
layers:[{id:'government-table-front',image:'assets/procedural/venues/human/government/table-front.png',depth:30,x:0,y:0,w:100,h:100}],
```

Ирию разместить как `x:39,y:20,w:17,h:57,depth:20`, Марка — `x:63,y:20,w:17,h:57,depth:20`, сохранив остальные поля.

В `bar` добавить:

```js
layers:[{id:'bar-counter-front',image:'assets/procedural/venues/human/bar/counter-front.png',depth:30,x:0,y:0,w:100,h:100}],
```

Обновить только визуальные поля:

```js
// Тирк
sprite:'assets/procedural/npc/ksi/tirk-seated.png',depth:40,pose:'seated',x:19,y:28,w:21,h:49
// Barkeeper
depth:20,pose:'standing',x:43,y:17,w:16,h:46
// Дорс
sprite:'assets/procedural/npc/reglane/dors-seated.png',depth:40,pose:'seated',x:68,y:27,w:22,h:50
```

Контактную тень не добавлять отдельным универсальным эллипсом: сначала оценить естественную тень и опору на совмещённом изображении, чтобы не получить светящиеся пятна.

- [ ] **Step 6: Проверить GREEN и визуальную посадку**

Run: `npm run test:e2e -- e2e/b8-layered-social-scenes.spec.ts e2e/b8-adaptive-palettes.spec.ts`

Expected: 5 passed.

Добавить в конец второго теста снимки:

```ts
await page.screenshot({ path: 'test-results/visual/b8-layered-government-1440.png', fullPage: true, animations: 'disabled' })
```

В баре перед закрытием панели добавить:

```ts
await page.screenshot({ path: 'test-results/visual/b8-layered-bar-1440.png', fullPage: true, animations: 'disabled' })
```

Повторно прогнать spec и просмотреть оба PNG. Настраивать только `x/y/w/h` и полигоны масок до видимой опоры и правильного перекрытия; действия и тексты не менять.

- [ ] **Step 7: Закоммитить ресурсы и композиции**

```bash
git add -- ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-layered-social-scenes.spec.ts ui-web/prototypes/tools/build-social-foregrounds.py ui-web/prototypes/assets/procedural/venues/human/bar/counter-front.png ui-web/prototypes/assets/procedural/venues/human/government/table-front.png ui-web/prototypes/assets/procedural/npc/ksi/tirk-seated.png ui-web/prototypes/assets/procedural/npc/reglane/dors-seated.png
git commit -m "Add layered furniture and seated B8 patrons"
```

---

### Task 3: Три приподнятые карточки диалога

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:99,777`
- Test: `ui-web/e2e/b8-layered-social-scenes.spec.ts`

**Interfaces:**
- Consumes: текущий `npc`, `quote`, `state.notice`, `npc.actions` и depth-aware renderer.
- Produces: `.social-dialogue-card` для `.social-person`, `.social-conversation`, `.social-actions`; портрет `.social-portrait-image`; заголовки «Говорящий», «Реплика», «Ответы».

- [ ] **Step 1: Написать failing-тест карточек и мобильного потока**

Добавить:

```ts
test('dialogue cards stay separate on desktop and flow below the scene on mobile', async ({ page }) => {
  await page.goto(prototype)
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-dialogue-card')).toHaveCount(3)
  await expect(page.locator('.social-dialogue')).toHaveCSS('position', 'absolute')
  await expect(page.locator('.social-card-label')).toHaveText(['Говорящий', 'Реплика', 'Ответы'])
  const panel = (await page.locator('#popover').boundingBox())!
  const cards = await page.locator('.social-dialogue-card').evaluateAll(elements => elements.map(element => {
    const rect = element.getBoundingClientRect()
    return { left: rect.left, right: rect.right, top: rect.top, bottom: rect.bottom }
  }))
  for (const card of cards) {
    expect(card.left).toBeGreaterThanOrEqual(panel.x)
    expect(card.right).toBeLessThanOrEqual(panel.x + panel.width)
    expect(card.bottom).toBeLessThanOrEqual(panel.y + panel.height)
  }
  expect(cards[0].right).toBeLessThan(cards[1].left)
  expect(cards[1].right).toBeLessThan(cards[2].left)
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(page.locator('.social-dialogue')).toHaveCSS('position', 'static')
  await expect(page.locator('.social-actions button')).toHaveCount(3)
  await page.locator('[data-social-action="greeting"]').click()
  await expect(page.locator('.social-quote')).toContainText('Ну, заходи ещё')
})
```

- [ ] **Step 2: Подтвердить RED**

Run: `npm run test:e2e -- e2e/b8-layered-social-scenes.spec.ts -g "dialogue cards"`

Expected: FAIL — `.social-dialogue-card` отсутствует.

- [ ] **Step 3: Заменить разметку диалога**

В `socialScenePanel` заменить только `.social-dialogue` на:

```js
<div class="social-dialogue">
 <section class="social-person social-dialogue-card" aria-label="Говорящий">
  <span class="social-card-label">Говорящий</span>
  <div class="social-person-main"><span class="social-portrait">${npc.glyph}${npc.sprite?`<img class="social-portrait-image" src="${npc.sprite}" alt="" onerror="this.remove()">`:''}</span><div><div class="eyebrow">${npc.role}</div><h3 class="social-speaker">${npc.name}</h3></div></div>
 </section>
 <section class="social-conversation social-dialogue-card" aria-label="Реплика">
  <span class="social-card-label">Реплика</span><blockquote class="quote social-quote">${quote}</blockquote>${state.notice?`<p class="social-notice">${state.notice}</p>`:''}
 </section>
 <section class="dialogue-choices social-actions social-dialogue-card" aria-label="Ответы">
  <span class="social-card-label">Ответы</span><div class="social-answer-list">${npc.actions.map(action=>`<button data-social-action="${action.id}" onclick="socialAction('${sceneId}','${action.id}')">${action.label}</button>`).join('')}</div>
 </section>
</div>
```

- [ ] **Step 4: Заменить плоский блок стилями карточек**

Добавить после существующих social-стилей, чтобы переопределить прежний блок без переписывания остального B8:

```css
.social-scene{position:relative}
.social-stage{min-height:0}
.social-stage-shade{background:linear-gradient(180deg,transparent 42%,rgb(3 8 14/.28) 64%,rgb(3 8 14/.9) 100%)}
.social-dialogue{position:absolute;z-index:70;right:14px;bottom:14px;left:14px;display:grid;grid-template-columns:190px minmax(0,1fr) 250px;gap:10px;padding:0;border:0;background:transparent;pointer-events:none}
.social-dialogue-card{position:relative;min-width:0;max-height:174px;padding:12px 14px;border:1px solid rgb(var(--accent-rgb)/.28);background:linear-gradient(145deg,rgb(13 25 39/.94),rgb(7 14 23/.9));box-shadow:0 12px 32px rgb(0 0 0/.34),inset 0 1px rgb(255 255 255/.035);backdrop-filter:blur(10px);pointer-events:auto}
.social-card-label{display:block;margin-bottom:9px;color:var(--accent);font-size:8px;line-height:1.2;letter-spacing:.14em;text-transform:uppercase}
.social-person{display:block;overflow:hidden}
.social-person-main{display:flex;min-width:0;align-items:center;gap:11px}
.social-portrait{position:relative;width:46px;height:58px;overflow:hidden}
.social-portrait-image{position:absolute;inset:0;width:100%;height:100%;object-fit:cover;object-position:center top}
.social-person .eyebrow{margin-top:0}
.social-conversation{overflow-y:auto}
.social-quote{margin:0;font-size:11px;line-height:1.65}
.social-actions{display:block;overflow:hidden}
.social-answer-list{display:grid;max-height:121px;gap:7px;overflow-y:auto;scrollbar-width:thin}
.social-answer-list button{padding:8px 10px;line-height:1.4}
@media(max-width:1100px){.social-dialogue{grid-template-columns:160px minmax(0,1fr) 220px;gap:8px}.social-dialogue-card{padding:11px}}
@media(max-width:700px){.social-scene{overflow-y:auto}.social-stage{min-height:240px;flex:0 0 48%}.social-dialogue{position:static;display:flex;flex:0 0 auto;padding:10px;overflow:visible;flex-direction:column;gap:8px;pointer-events:auto}.social-dialogue-card{max-height:none}.social-conversation{overflow:visible}.social-answer-list{max-height:none;overflow:visible}.social-person-main{align-items:center}}
@media(prefers-reduced-motion:reduce){.social-dialogue-card{backdrop-filter:none}}
```

Синий остаётся локальным оттенком карточек, а границы и текст продолжают использовать текущую палитру.

- [ ] **Step 5: Запустить focused-тесты и визуальную приёмку**

Run: `npm run test:e2e -- e2e/b8-layered-social-scenes.spec.ts e2e/b8-adaptive-palettes.spec.ts`

Expected: 6 passed.

В desktop-части третьего теста перед мобильным resize добавить:

```ts
await page.screenshot({ path: 'test-results/visual/b8-dialogue-cards-bar-1440.png', fullPage: true, animations: 'disabled' })
```

После мобильного действия добавить:

```ts
await page.screenshot({ path: 'test-results/visual/b8-dialogue-cards-bar-390.png', fullPage: true, animations: 'disabled' })
```

Повторить тест и просмотреть снимки. Проверить, что сцена остаётся главным содержимым, три области различимы, ответы читаемы, а на 390 px страница не получает горизонтальную прокрутку.

- [ ] **Step 6: Закоммитить диалоговые карточки**

```bash
git add -- ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-layered-social-scenes.spec.ts
git commit -m "Separate B8 dialogue into floating cards"
```

---

### Task 4: Полная регрессия и визуальная приёмка

**Files:**
- Verify: `ui-web/prototypes/city-command-center-v8.html`
- Verify: `ui-web/e2e/b8-layered-social-scenes.spec.ts`
- Verify: `ui-web/e2e/b8-adaptive-palettes.spec.ts`

**Interfaces:**
- Consumes: все предыдущие задачи.
- Produces: проверенный B8 без изменений живого UI и игрового состояния.

- [ ] **Step 1: Проверить модульные тесты палитр**

Run из корня репозитория: `node --test ui-web/prototypes/tests/b8-palette.test.cjs`

Expected: 6 passed, 0 failed.

- [ ] **Step 2: Запустить оба B8 browser spec**

Run из `ui-web`: `npm run test:e2e -- e2e/b8-layered-social-scenes.spec.ts e2e/b8-adaptive-palettes.spec.ts`

Expected: 6 passed.

- [ ] **Step 3: Запустить полный набор тестов HUD**

Run из `ui-web`: `npm test`

Expected: 45 test files passed, 317 tests passed. Существующие stderr-сообщения `csstree-match BREAK after 15000 iterations` не считать новым дефектом, если итог Vitest зелёный.

- [ ] **Step 4: Проверить diff и визуальные доказательства**

Run из корня:

```bash
git diff --check -- ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-layered-social-scenes.spec.ts ui-web/prototypes/tools/build-social-foregrounds.py
git status --short
```

Просмотреть:

- `ui-web/test-results/visual/b8-layered-bar-1440.png`
- `ui-web/test-results/visual/b8-layered-government-1440.png`
- `ui-web/test-results/visual/b8-dialogue-cards-bar-1440.png`
- `ui-web/test-results/visual/b8-dialogue-cards-bar-390.png`
- `ui-web/test-results/visual/b8-earth-bar-1280.png`
- `ui-web/test-results/visual/b8-earth-government.png`

Подтвердить: бармен и представители за мебелью, гости действительно сидят, hotspots доступны, карточки не перекрываются, 1280 и 390 не обрезают ответы. Если визуальная проверка выявляет дефект, вернуться к соответствующей задаче и повторить её тестовый цикл; не объявлять приёмку по одним зелёным DOM-тестам.

- [ ] **Step 5: Зафиксировать только исправления приёмки, если они потребовались**

Если Step 4 не потребовал изменений, новый коммит не создавать. Иначе:

```bash
git add -- ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-layered-social-scenes.spec.ts ui-web/prototypes/tools/build-social-foregrounds.py
git commit -m "Polish B8 social scene acceptance"
```

Оставить linked worktree и ветку `main` на месте. Сообщить фактические числа тестов, коммиты и путь к B8; отдельно перечислить любые невыполненные проверки.
