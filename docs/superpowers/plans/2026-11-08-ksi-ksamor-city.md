# Ksi Ksa-Mor City Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Добавить в B8 только новую уникальную панораму города Кси «Кса-Мор» с рабочими шестью кнопками и fallback на прежний город.

**Architecture:** Новый PNG регистрируется как отдельный `layoutId: ksi-ksamor-v1`; существующий `earth-capital-v1/ksi.png` остаётся fallback. Изменения ограничиваются одним browser-контрактом, resolver’ом изображения в B8 и roadmap; интерьеры, NPC и игровые правила не затрагиваются.

**Tech Stack:** статический HTML/CSS/JavaScript B8, Playwright, image_generation, Python Pillow для технического просмотра изображения.

## Global Constraints

- Спецификация: `docs/superpowers/specs/2026-11-08-ksi-ksamor-scenes-design.md`.
- Канонический UI: `ui-web/prototypes/city-command-center-v8.html`; новых макетов не создавать.
- Текущий пакет содержит только город; бар, правительство и персонажей не менять.
- Новый ресурс: `ui-web/prototypes/assets/procedural/planets/habitable/ksi-ksamor-v1/ksi.png`.
- Старый город `ui-web/prototypes/assets/procedural/planets/habitable/earth-capital-v1/ksi.png` не удалять и не перезаписывать.
- Изображение не содержит персонажей, читаемого текста, имён, логотипов и HUD.
- Не коммитить реализацию без отдельной просьбы владельца.

---

### Task 1: Browser-контракт нового города и fallback

**Files:**
- Modify: `ui-web/e2e/b8-race-packs.spec.ts:5-23`

**Interfaces:**
- Consumes: существующий URL `/prototypes/city-command-center-v8.html?layout=8V&race=ksi` и `.city-art-generated`.
- Produces: контракт нового `src`, работающей кнопки `market` и восстановления старого `src` при ошибке загрузки.

- [x] **Step 1: Заменить устаревший тест общей геометрии на контракт уникальной панорамы**

```ts
test('Ksi city uses the unique Ksa-Mor panorama and keeps building controls working', async ({ page }) => {
  await page.goto(prototype)
  await expect(page.locator('.city-art-generated')).toHaveAttribute('src', 'assets/b8-city-isometric.jpg')

  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await expect(page.locator('.city-art-generated')).toHaveAttribute('src', 'assets/procedural/planets/habitable/ksi-ksamor-v1/ksi.png')
  await expect.poll(() => page.locator('.city-art-generated').evaluate(image => (image as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)

  await page.locator('.building[data-building="market"]').hover()
  await expect(page.locator('.city-connector')).toBeVisible()
  await page.locator('.building[data-building="market"]').click()
  await expect(page.locator('#popover h2')).toHaveText('Товарный рынок')
})
```

- [x] **Step 2: Добавить failing-тест fallback**

```ts
test('Ksi city falls back to the previous panorama when Ksa-Mor cannot load', async ({ page }) => {
  await page.route('**/assets/procedural/planets/habitable/ksi-ksamor-v1/ksi.png', route => route.abort())
  await page.goto(`${prototype}?layout=8V&race=ksi`)

  await expect(page.locator('.city-art-generated')).toHaveAttribute('src', 'assets/procedural/planets/habitable/earth-capital-v1/ksi.png')
  await expect.poll(() => page.locator('.city-art-generated').evaluate(image => (image as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  await page.locator('.building[data-building="market"]').click()
  await expect(page.locator('#popover h2')).toHaveText('Товарный рынок')
})
```

- [x] **Step 3: Запустить тест и убедиться в ожидаемом failure**

Run: `npm run test:e2e -- e2e/b8-race-packs.spec.ts --grep "Ksa-Mor"`
Expected: FAIL, потому что B8 всё ещё назначает `earth-capital-v1/ksi.png` и не имеет обработчика ошибки нового ресурса.

---

### Task 2: Сгенерировать и подключить панораму Кса-Мор

**Files:**
- Create: `ui-web/prototypes/assets/procedural/planets/habitable/ksi-ksamor-v1/ksi.png`
- Modify: `ui-web/prototypes/city-command-center-v8.html:855-856`
- Test: `ui-web/e2e/b8-race-packs.spec.ts`

**Interfaces:**
- Consumes: failing-контракт Task 1 и одобренный composition block спецификации.
- Produces: `raceCityImages.ksi`, `raceCityFallbacks.ksi` и однократный error fallback без цикла.

- [x] **Step 1: Сгенерировать чистую панораму через image_generation**

Использовать landscape-кадр 3:2 или ближайший поддерживаемый широкий формат. Сохранить результат точно в `ui-web/prototypes/assets/procedural/planets/habitable/ksi-ksamor-v1/ksi.png`.

Prompt:

```text
Original science-fiction city panorama for a strategy RPG interface, no interface and no text. The insectoid Ksi hive-city Ksa-Mor is built as vast concentric inhabited terraces around a colossal glowing living amber-green resin core. Organic chitin ribs connect the tiers, suspended bridges link bazaar and residential sectors, translucent resin conduits carry luminous amber and emerald streams representing chains of debts. Six distinct functional districts visible in one coherent wide panorama: a spaceport with landing pads and docked alien ships, a technical equipment hangar, dense bazaar terraces, an open glowing gallery bar, a monumental translucent resin archive dome, and cellular residential tiers. Bright enough to read every building clearly, deep atmospheric scale, spectacular wow moment, elegant green and warm amber palette, original organic architecture, detailed realistic stylized concept art, wide elevated three-quarter view, clean city background only. No people, no insects in foreground, no letters, no numbers, no signs, no logos, no HUD, no borders, no interface panels, no blue human architecture, no gothic skyline copied from the previous version.
```

- [x] **Step 2: Проверить технический формат и визуально просмотреть ресурс**

Run: `python -c "from PIL import Image; im=Image.open('ui-web/prototypes/assets/procedural/planets/habitable/ksi-ksamor-v1/ksi.png'); print(im.size, im.mode)"`
Expected: файл открывается, имеет landscape-размеры и RGB/RGBA-режим.

Если PNG больше 3 MB, создать облегчённую копию только для просмотра в `.tmp/`, не изменяя оригинал. Визуально проверить шесть районов, смоляное ядро, читаемость архитектуры и отсутствие текста/HUD. При нарушении повторить генерацию с усилением нарушенного ограничения, сохраняя удачные кандидаты отдельно от production-пути.

- [x] **Step 3: Подключить новый resolver и старый fallback**

Заменить текущие две строки `raceCityImages` и прямого назначения `src` на:

```js
const raceCityImages={human:'assets/b8-city-isometric.jpg',ksi:'assets/procedural/planets/habitable/ksi-ksamor-v1/ksi.png'};
const raceCityFallbacks={human:'assets/b8-city-isometric.jpg',ksi:'assets/procedural/planets/habitable/earth-capital-v1/ksi.png'};
const cityArtImage=document.querySelector('.city-art-generated');
cityArtImage.addEventListener('error',()=>{
 const fallback=raceCityFallbacks[selectedRaceId]||raceCityFallbacks.human;
 if(cityArtImage.getAttribute('src')!==fallback)cityArtImage.src=fallback;
});
cityArtImage.src=raceCityImages[selectedRaceId]||raceCityImages.human;
```

- [x] **Step 4: Запустить узкие проверки**

Run: `npm run test:e2e -- e2e/b8-race-packs.spec.ts`
Expected: все проверки файла PASS; новые город и fallback загружаются, старые бар/правительство и действия NPC остаются рабочими.

- [x] **Step 5: Просмотреть B8 на двух ширинах**

Открыть `/prototypes/city-command-center-v8.html?layout=8V&race=ksi` на 1440 × 900 и 1280 × 800. Проверить, что интерфейс не закрывает смоляное ядро и основные районы; не назначать окончательные anchors до ручной привязки владельцем.

---

### Task 3: Обновить roadmap без завышения готовности

**Files:**
- Modify: `docs/PROCEDURAL-SCENES-ROADMAP.md:100-149`
- Modify: `docs/PROCEDURAL-SCENES-ROADMAP.md:215-221`

**Interfaces:**
- Consumes: фактически подключённый город Task 2.
- Produces: отдельный статус города Кси и следующий незавершённый пакет; бар и правительство не засчитываются.

- [x] **Step 1: Обновить строку Кси в таблице этапа 3**

```markdown
| Кси | Новый город `ksi-ksamor-v1` подключён с fallback; новые бар и властная локация остаются отдельными пакетами | город `[x]`, интерьеры `[ ]` |
```

- [x] **Step 2: Зафиксировать ограничение текущего результата**

Добавить после таблицы:

```markdown
- [x] Для Кси создана отдельная панорама `ksi-ksamor-v1`; прежний `earth-capital-v1` сохранён fallback, а бар и властная локация не заменялись.
```

- [x] **Step 3: Обновить ближайший исполняемый пакет**

Указать, что следующий визуальный шаг — ручная привязка шести зданий на принятой панораме Кса-Мор; новые бар и властная локация Кси идут отдельными последующими пакетами. Не объявлять пару «город + бар» завершённой.

- [x] **Step 4: Проверить diff**

Run: `git diff --check`
Expected: нет ошибок пробелов; допустимы только уже существующие предупреждения о LF/CRLF.

---

### Task 4: Полный регресс и итоговая сверка

**Files:**
- Verify: все изменённые файлы Tasks 1–3; неизменённые интерьеры и NPC по контрактным тестам.

**Interfaces:**
- Consumes: завершённые Tasks 1–3.
- Produces: проверенный рабочий diff без коммита.

- [x] **Step 1: Запустить полный browser-регресс**

Run: `npm run test:e2e` из `ui-web`
Expected: все тесты PASS; после добавления одного нового теста к прежнему набору ожидается 105 проверок, но фактическим результатом считается только вывод текущего прогона.

- [x] **Step 2: Проверить состав изменений**

Run: `git status --short` и `git diff --stat` из корня репозитория
Expected: новый город, browser-тест, B8, roadmap и этот план; никаких новых баров, правительств или NPC-спрайтов.

- [x] **Step 3: Сверить итог со спецификацией**

Проверить по исходнику и тестам: новый путь, отсутствие перезаписи старого ресурса, fallback, шесть прежних действий, неизменённые интерьеры, отсутствие live-UI и Save Format изменений. Сообщить владельцу фактический результат тестов и дать preview новой панорамы для ручной привязки.
