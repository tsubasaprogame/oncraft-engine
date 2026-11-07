# B8 Social Scenes, Market and Inventory Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Добавить в единый эталонный макет B8 рейтинг и кооператив, множественное отслеживание, модель 96/96 с бесконечными стаками, двусторонний рынок и лорные сцены архива и бара.

**Architecture:** Сохраняем автономный HTML и существующее демонстрационное состояние, но выделяем небольшие чистые функции для вместимости, стаков и торговых операций. Панели рендерятся из состояния через существующий `openBuilding(...)`; сцены архива и бара используют общий data-driven рендерер с процентными хотспотами. Проверки Playwright сначала фиксируют новые правила, затем существующие регрессионные проверки защищают город, галактику и оружие.

**Tech Stack:** HTML, CSS, JavaScript без зависимостей, Node.js, Playwright, локальные JPEG/PNG assets.

## Global Constraints

- Изменять только `ui-web/prototypes/city-command-center-v8.html`, его локальные assets, проверки B8 и этот согласованный spec/plan.
- Живой UI, Kotlin, игровые контракты, Save Format и render contract не изменять.
- Не создавать параллельный макет и не использовать субагентов.
- Не делать git commit без отдельной просьбы владельца, поэтому шаги commit из общего шаблона здесь не применяются.
- Количество внутри стака не ограничено игровым лимитом; независимые пределы: 96 уникальных `itemId` на корабле и 96 на планете.
- Масса трюма равна максимальному HP корпуса с бонусами, для демонстрационного MK II ровно 300; текущие повреждения предел не меняют.
- Покупка размещается целиком на корабле либо целиком на планете; если места нет в обеих локациях, состояние и кредиты не меняются.
- NPC, реплики и внешний вид опираются на `docs/WORLD-BIBLE.md` и `content/dialogues/*.json`.
- Для игровых текстов действуют правила §12 World Bible; каноническая исходная реплика бармена: «Привет, пилот. Что будешь?».

## File Structure

- Modify: `ui-web/prototypes/city-command-center-v8.html` — состояние, функции, рендеринг и стили B8.
- Create: `ui-web/prototypes/assets/b8-archive-interior.png` — широкая сцена Главного Архива без текста и HUD.
- Create: `ui-web/prototypes/assets/b8-bar-interior.png` — широкая сцена бара без текста и HUD.
- Create: `ui-web/build/b8-social-scenes-market-verify.cjs` — новые функциональные проверки и снимки.
- Modify: `ui-web/build/b8-city-galaxy-verify.cjs` — обновление старых ожиданий инвентаря и пилотов.
- Preserve: `ui-web/build/b8-weapon-verify.cjs` — существующая регрессия оружия без изменений.

---

### Task 1: Стаки, масса и перемещение 96/96

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:192-223,289-292,477-479`
- Create: `ui-web/build/b8-social-scenes-market-verify.cjs`
- Modify: `ui-web/build/b8-city-galaxy-verify.cjs:78-140`

**Interfaces:**
- Consumes: существующие `shipInventory`, `planetStorage`, `portState`, `viewMode`, `openBuilding(id)`, `showToast(text)`.
- Produces: `STORAGE_LIMIT = 96`, `SHIP_MASS_LIMIT = 300`, `inventoryMass(items)`, `canAddToStorage(location, item)`, `addToStorage(location, item)`, `purchaseDestination(item)`, `moveStorageItem(location, index)`. Элемент имеет `{ id, name, glyph, count, mass, desc, equipmentId? }`, где `mass` является массой единицы.

- [x] **Step 1: Write the failing inventory tests**

```js
await page.goto('http://localhost:3000/city-command-center-v8.html');
const limits = await page.evaluate(() => ({ cells: STORAGE_LIMIT, mass: SHIP_MASS_LIMIT }));
assert.deepEqual(limits, { cells: 96, mass: 300 });
const stacking = await page.evaluate(() => {
  const before = shipInventory.length;
  const added = addToStorage('ship', { id: 'food', name: 'Продовольствие', glyph: '▱', count: 1000000, mass: 0, desc: 'Проверка стака' });
  return { added, before, after: shipInventory.length, count: shipInventory.find(item => item.id === 'food').count };
});
assert.equal(stacking.added, true);
assert.equal(stacking.after, stacking.before, 'Существующий itemId не занимает ячейку');
assert.ok(stacking.count >= 1000000, 'Количество внутри стака не имеет игрового потолка');
const fullPlanet = await page.evaluate(() => {
  const snapshot = JSON.stringify({ ship: shipInventory, planet: planetStorage, credits: portState.credits });
  planetStorage.splice(0, planetStorage.length, ...Array.from({ length: 96 }, (_, i) => ({ id: `planet-${i}`, name: `Груз ${i}`, glyph: '·', count: 1, mass: 1, desc: '' })));
  const accepted = canAddToStorage('planet', { id: 'new-stack', name: 'Новый стак', count: 1, mass: 1 });
  const merged = canAddToStorage('planet', { id: 'planet-0', name: 'Груз 0', count: 1000000, mass: 1 });
  const result = { accepted, merged, unchanged: JSON.stringify({ ship: shipInventory, planet: planetStorage, credits: portState.credits }) === snapshot.replace('"planet":[]', `"planet":${JSON.stringify(planetStorage)}`) };
  return result;
});
assert.equal(fullPlanet.accepted, false);
assert.equal(fullPlanet.merged, true, 'На планете нет предела массы');
```

- [x] **Step 2: Run tests to verify they fail**

Run: `cd ui-web && node build/b8-social-scenes-market-verify.cjs`
Expected: FAIL с `STORAGE_LIMIT is not defined` или старое значение `24`.

- [x] **Step 3: Implement the inventory model**

```js
const STORAGE_LIMIT = 96;
const SHIP_MASS_LIMIT = 300;
const planetStorage = [];
const shipInventoryLimit = STORAGE_LIMIT;
function inventoryMass(items) {
  return items.reduce((total, item) => total + item.count * item.mass, 0);
}
function canAddToStorage(location, incoming) {
  if (!incoming || !incoming.id || !Number.isInteger(incoming.count) || incoming.count <= 0) return false;
  const items = location === 'ship' ? shipInventory : planetStorage;
  const existing = items.find(item => item.id === incoming.id);
  if (!existing && items.length >= STORAGE_LIMIT) return false;
  return location !== 'ship' || inventoryMass(items) + incoming.count * incoming.mass <= SHIP_MASS_LIMIT;
}
function addToStorage(location, incoming) {
  if (!canAddToStorage(location, incoming)) return false;
  const items = location === 'ship' ? shipInventory : planetStorage;
  const existing = items.find(item => item.id === incoming.id);
  if (existing) existing.count += incoming.count;
  else items.push({ ...incoming });
  return true;
}
function purchaseDestination(item) {
  if (canAddToStorage('ship', item)) return 'ship';
  if (viewMode === 'city' && canAddToStorage('planet', item)) return 'planet';
  return null;
}
```

Перевести все начальные предметы на стабильные `id` и числовую `mass`. `moveStorageItem` должен проверять всю перемещаемую партию через `purchaseDestination` для направления, вызывать `addToStorage` и удалять исходный стак только после успеха. При переносе одинакового `itemId` объединять количество. Показывать `${shipInventory.length} / 96`, `${planetStorage.length} / 96` и `${inventoryMass(shipInventory)} / 300` в трюме, хранилище и сводке корабля. Предел массы не вычислять из `portState.hull` или `shipParts.hull.hp`.

- [x] **Step 4: Route equipment purchases through the same rules**

```js
function confirmEquipmentPurchase() {
  const stock = equipmentStock.find(candidate => candidate.id === pendingEquipmentId);
  if (!stock || !equipmentAffordable(stock)) return;
  const item = { id: stock.id, equipmentId: stock.id, name: stock.name, glyph: '▧', count: 1, mass: stock.size, desc: `Модуль корабля · урон ${stock.damage} · дальность ${stock.range} · размер ${stock.size}` };
  const destination = purchaseDestination(item);
  if (!destination) { showToast('Нет места на корабле и на планете · кредиты не списаны'); return; }
  if (!addToStorage(destination, item)) return;
  portState.credits -= stock.price;
  syncCredits();
  closePurchaseConfirmation();
  openBuilding('equipment');
  showToast(`${item.name} · куплено → ${destination === 'ship' ? 'трюм корабля' : 'хранилище планеты'}`);
}
function syncCredits() {
  document.querySelector('.resources span:first-child b').textContent = portState.credits.toLocaleString('ru-RU');
}
```

- [x] **Step 5: Run inventory tests and update legacy expectations**

Run: `cd ui-web && node build/b8-social-scenes-market-verify.cjs`
Expected: PASS для 96/96, массы 300, объединения стаков и покупки без места. В `b8-city-galaxy-verify.cjs` заменить начальный `22 / 24` на вычисленное `${shipInventory.length} / 96`, а сценарий полного трюма заполнять уникальными `id` до 96 и проверять `purchase.ship === 96`.

---

### Task 2: Двусторонний товарный рынок

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:174-175,467-492`
- Test: `ui-web/build/b8-social-scenes-market-verify.cjs`

**Interfaces:**
- Consumes: `addToStorage`, `purchaseDestination`, `inventoryMass`, `syncCredits`.
- Produces: `goods` как объекты `{ id, name, stock, price, salePrice, mass, glyph, desc }`; `marketState`; `selectMarketGood(id, side)`, `changeMarketQuantity(side, delta)`, `buyMarket()`, `sellMarket()`, `marketPanel()`.

- [x] **Step 1: Write failing market tests**

```js
const trade = await page.evaluate(() => {
  const good = goods[0], before = { credits: portState.credits, stock: good.stock };
  marketState.buyId = good.id; marketState.buyQty = 3;
  buyMarket();
  const afterBuy = { credits: portState.credits, stock: good.stock, count: shipInventory.find(item => item.id === good.id)?.count };
  marketState.sellLocation = 'ship'; marketState.sellId = good.id; marketState.sellQty = 2;
  sellMarket();
  return { before, afterBuy, afterSell: { credits: portState.credits, stock: good.stock }, price: good.price, salePrice: good.salePrice };
});
assert.equal(trade.afterBuy.credits, trade.before.credits - trade.price * 3);
assert.equal(trade.afterBuy.stock, trade.before.stock - 3);
assert.equal(trade.afterSell.credits, trade.before.credits - trade.price * 3 + trade.salePrice * 2);
const rejected = await page.evaluate(() => {
  const snapshot = JSON.stringify({ goods, shipInventory, planetStorage, credits: portState.credits });
  marketState.buyId = goods[0].id; marketState.buyQty = goods[0].stock + 1; buyMarket();
  return JSON.stringify({ goods, shipInventory, planetStorage, credits: portState.credits }) === snapshot;
});
assert.equal(rejected, true);
```

- [x] **Step 2: Run tests to verify they fail**

Run: `cd ui-web && node build/b8-social-scenes-market-verify.cjs`
Expected: FAIL, потому что `marketState` и `buyMarket` ещё не определены.

- [x] **Step 3: Implement atomic market operations**

```js
const marketState = { buyId: 'food', buyQty: 1, sellLocation: 'ship', sellId: 'industrial-parts', sellQty: 1 };
function buyMarket() {
  const good = goods.find(item => item.id === marketState.buyId);
  const count = marketState.buyQty;
  if (!good || !Number.isInteger(count) || count < 1 || count > good.stock) return showToast('Недопустимое количество товара');
  const total = good.price * count;
  if (portState.credits < total) return showToast('Недостаточно кредитов');
  const item = { id: good.id, name: good.name, glyph: good.glyph, count, mass: good.mass, desc: good.desc };
  const destination = purchaseDestination(item);
  if (!destination) return showToast('Нет места на корабле и на планете · кредиты не списаны');
  if (!addToStorage(destination, item)) return;
  good.stock -= count; portState.credits -= total; syncCredits(); openBuilding('market');
  showToast(`${good.name} · ${count} шт. → ${destination === 'ship' ? 'трюм' : 'хранилище планеты'}`);
}
function sellMarket() {
  const items = marketState.sellLocation === 'ship' ? shipInventory : planetStorage;
  const item = items.find(candidate => candidate.id === marketState.sellId), count = marketState.sellQty;
  const good = goods.find(candidate => candidate.id === item?.id);
  if (!item || !good || !Number.isInteger(count) || count < 1 || count > item.count) return showToast('Недопустимое количество для продажи');
  item.count -= count; if (!item.count) items.splice(items.indexOf(item), 1);
  good.stock += count; portState.credits += good.salePrice * count; syncCredits(); openBuilding('market');
}
```

`marketPanel()` должен одновременно рисовать две секции: `data-market-side="buy"` слева и `data-market-side="sell"` справа. У каждой строки вывести название, остаток и цену; в каждой секции добавить `−`, количество, `+`, итог и кнопку операции. Продаваемые строки содержат `data-market-location` и `data-market-item`. На узком экране использовать `grid-template-columns:1fr` и внутреннюю прокрутку. Старые `selectedGood`, `quantity`, `selectGood`, `changeQuantity`, `updateOrder` удалить после переноса всех вызовов.

- [x] **Step 4: Run market tests and capture both sides**

Run: `cd ui-web && node build/b8-social-scenes-market-verify.cjs`
Expected: PASS; снимок `market.png` содержит видимые покупку и продажу, кредиты и остатки меняются ровно один раз.

---

### Task 3: Несколько отслеживаемых заданий, рейтинг и кооператив

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:264-272,293-309,341-377,467-480`
- Test: `ui-web/build/b8-social-scenes-market-verify.cjs`
- Modify: `ui-web/build/b8-city-galaxy-verify.cjs:62-75`

**Interfaces:**
- Consumes: `journalQuests`, `galaxySystems`, `galaxyHitPoints`, `openBuilding`.
- Produces: `journalState.tracked: Set<string>`, `toggleJournalTracking(id)`, `completeJournalQuest(id)`, `activateJournalQuest(id)`, `pilotState.tab`, `pilotRatings`, `coopContracts`, `pilotsPanel()`.

- [x] **Step 1: Write failing journal and pilots tests**

```js
const journal = await page.evaluate(() => {
  journalState.tracked.clear(); toggleJournalTracking('quiet-channel'); toggleJournalTracking('vega-signal');
  const two = journalState.tracked.size; toggleJournalTracking('quiet-channel');
  return { two, remaining: [...journalState.tracked] };
});
assert.deepEqual(journal, { two: 2, remaining: ['vega-signal'] });
await page.evaluate(() => openBuilding('journal'));
assert.equal(await page.locator('.journal-quest[data-tracked="true"]').count(), 1);
assert.match(await page.locator('.journal-toolbar').textContent(), /1 отслеживаем/);
await page.evaluate(() => openBuilding('pilots'));
await page.click('[data-pilot-tab="rating"]');
assert.ok(await page.locator('[data-pilot-rank]').count() >= 5);
await page.click('[data-pilot-tab="coop"]');
assert.ok(await page.locator('[data-coop-contract]').count() >= 2);
assert.equal(await page.locator('[data-coop-action="create"]').count(), 1);
```

- [x] **Step 2: Run tests to verify they fail**

Run: `cd ui-web && node build/b8-social-scenes-market-verify.cjs`
Expected: FAIL на `journalState.tracked.clear is not a function` или отсутствующих вкладках.

- [x] **Step 3: Implement independent tracking and map markers**

```js
const journalState = { selected: 'quiet-channel', tracked: new Set(['quiet-channel']), hideCompleted: false, collapsed: { main: false, side: false, work: false, done: false } };
function toggleJournalTracking(id) {
  const quest = journalQuests.find(candidate => candidate.id === id);
  if (!quest || quest.completed) return;
  if (journalState.tracked.has(id)) journalState.tracked.delete(id); else journalState.tracked.add(id);
  openBuilding('journal');
}
function completeJournalQuest(id) {
  const quest = journalQuests.find(candidate => candidate.id === id);
  if (!quest) return;
  quest.completed = true; quest.category = 'done'; journalState.tracked.delete(id);
}
function activateJournalQuest(id) {
  const quest = journalQuests.find(candidate => candidate.id === id);
  if (!quest || quest.completed) return false;
  quest.steps[0][1] = true;
  return true;
}
```

В списке использовать `journalState.tracked.has(quest.id)` и `data-tracked`. В toolbar выводить активные ветки и размер набора. `renderGalaxyMissionMarker()` заменить на `renderGalaxyMissionMarkers()`, создающий по одному маркеру на систему для каждой системы из `new Set([...journalState.tracked].map(id => galaxyMissionSystem(...)))`; tooltip помечает отслеживаемые через `.has`, а `data-quest-id` содержит список идентификаторов через запятую. Сохранить вызов под старым именем как адаптер, чтобы не менять анимацию галактики.

- [x] **Step 4: Implement rating and cooperative tabs**

```js
const pilotState = { tab: 'rating' };
const pilotRatings = [
  { rank: 1, callsign: 'Страж-7', ship: 'Патрульный корвет', rating: 2840, contracts: 47, status: 'на связи', target: 'spaceport' },
  { rank: 2, callsign: '«Меридиан»', ship: 'Торговое судно', rating: 2615, contracts: 39, status: 'в рейсе', target: 'bar' },
  { rank: 3, callsign: '«Заводной»', ship: 'MK II', rating: 1980, contracts: 18, status: 'вы', target: 'ship' },
  { rank: 4, callsign: 'Тирк', ship: 'Торговый корабль Кси', rating: 1740, contracts: 22, status: 'в баре', target: 'bar' },
  { rank: 5, callsign: 'Дорс', ship: 'Архивный челнок', rating: 1510, contracts: 16, status: 'в архиве', target: 'archive' }
];
const coopContracts = [
  { id: 'coop-patrol', title: 'Патруль Sol–Sirius', progress: '1 / 2 системы', members: '1 / 3 пилота' },
  { id: 'coop-escort', title: 'Общее сопровождение до Веги', progress: 'встреча у конвоя', members: '1 / 4 пилота' }
];
```

`pilotsPanel()` рендерит `[data-pilot-tab="rating"]` и `[data-pilot-tab="coop"]`. Рейтинг выводит место, позывной, корабль, очки, контракты и статус. Кооператив выводит участников, обе общие цели, прогресс и кнопки создания/поиска группы. `switchPilotTab(tab)` меняет только вкладку и перерисовывает панель. Демонстрационные записи не создают новых предысторий.

- [x] **Step 5: Run tests and update the old pilots regression**

Run: `cd ui-web && node build/b8-social-scenes-market-verify.cjs && node build/b8-city-galaxy-verify.cjs`
Expected: PASS; старый тест сначала проверяет 5 строк рейтинга, затем открывает вкладку кооператива и кнопку создания. Возврат к рейтингу перед кликом по пилоту обязателен.

---

### Task 4: Лорные интерактивные сцены архива и бара

**Files:**
- Create: `ui-web/prototypes/assets/b8-archive-interior.png`
- Create: `ui-web/prototypes/assets/b8-bar-interior.png`
- Modify: `ui-web/prototypes/city-command-center-v8.html:467-473` и CSS B8
- Test: `ui-web/build/b8-social-scenes-market-verify.cjs`

**Interfaces:**
- Consumes: `completeJournalQuest`, `activateJournalQuest`, `shipInventory`, лорные имена Кел-Ан, Дорс, Тирк и роль `Barkeeper`.
- Produces: `socialScenes`, `socialState`, `selectSocialNpc(sceneId, npcId)`, `socialAction(sceneId, actionId)`, `socialScenePanel(sceneId)`, `deliverArchivePackage()`.

- [x] **Step 1: Write failing scene tests**

```js
for (const scene of ['archive', 'bar']) {
  await page.evaluate(id => openBuilding(id), scene);
  assert.equal(await page.locator(`.social-scene[data-scene="${scene}"]`).count(), 1);
  assert.equal(await page.locator('.social-art').evaluate(img => img.complete && img.naturalWidth >= 1600), true);
  assert.ok(await page.locator('.social-hotspot').count() >= 3);
}
await page.evaluate(() => openBuilding('archive'));
assert.match(await page.locator('.social-quote').textContent(), /основание для приветствия/);
await page.click('[data-social-action="deliver-package"]');
assert.equal(await page.evaluate(() => journalQuests.find(q => q.id === 'quiet-channel').completed), true);
await page.evaluate(() => openBuilding('bar'));
assert.match(await page.locator('.social-quote').textContent(), /Привет, пилот\. Что будешь\?/);
await page.click('[data-social-npc="tirk"]');
assert.match(await page.locator('.social-speaker').textContent(), /Тирк/);
const before = await page.evaluate(() => journalQuests.length);
await page.click('[data-social-action="accept-work"]');
assert.equal(await page.evaluate(() => journalQuests.length), before);
```

- [x] **Step 2: Run tests to verify they fail**

Run: `cd ui-web && node build/b8-social-scenes-market-verify.cjs`
Expected: FAIL на отсутствующих `.social-scene` и assets.

- [x] **Step 3: Generate and inspect local wide illustrations**

Вызвать `image_generation:image_generation`. Создать два широких изображения не меньше 1792 × 1024, без текста и HUD, в тёмной зелёной гамме B8. Архив: монументальный зал бумажных форм, стеллажи, печати, панорамные окна, массивная регланка за столом и клерк у картотеки. Бар: тесный космопортовый бар, стойка, бармен, четырёхрукий Кси и регланский клерк. Проверить файлы через `ReadMediaFile`, не перезаписывать `b8-city-isometric.jpg`.

- [x] **Step 4: Implement the shared data-driven scene renderer**

```js
const socialState = { archive: { selected: 'kel-an', quote: '' }, bar: { selected: 'barkeeper', quote: '' } };
function socialScenePanel(sceneId) {
  const scene = socialScenes[sceneId], state = socialState[sceneId], npc = scene.npcs.find(item => item.id === state.selected);
  const quote = state.quote || npc.quote;
  return `<div class="social-scene" data-scene="${sceneId}"><div class="social-stage"><img class="social-art" src="${scene.image}" alt="${scene.alt}">${scene.npcs.map(item => `<button class="social-hotspot ${item.id === state.selected ? 'selected' : ''}" style="left:${item.x}%;top:${item.y}%" data-social-npc="${item.id}" onclick="selectSocialNpc('${sceneId}','${item.id}')">${item.name}</button>`).join('')}</div><div class="social-dialogue"><div class="eyebrow">${npc.role}</div><h3 class="social-speaker">${npc.name}</h3><blockquote class="quote social-quote">${quote}</blockquote><div class="dialogue-choices">${npc.actions.map(action => `<button data-social-action="${action.id}" onclick="socialAction('${sceneId}','${action.id}')">${action.label}</button>`).join('')}</div></div></div>`;
}
function selectSocialNpc(sceneId, npcId) {
  if (!socialScenes[sceneId].npcs.some(npc => npc.id === npcId)) return;
  socialState[sceneId] = { selected: npcId, quote: '' }; openBuilding(sceneId);
}
```

Определить архив с Кел-Ан, Дорсом и точкой Зала Форм; бар с Barkeeper, Тирком и Дорсом. Исходная реплика Кел-Ан: «Приветствую, предъявите основание для приветствия». Исходная реплика бармена берётся дословно из `barkeeper_greeting.json`. Тирк говорит вопросами и считает обязательства, Дорс ссылается на начальницу и формы. Действие `accept-work` вызывает `activateJournalQuest('escort-vega')`, не создаёт новую запись и показывает реплику результата.

```js
function deliverArchivePackage() {
  const item = shipInventory.find(candidate => candidate.id === 'data-package');
  if (!item) { socialState.archive.quote = '«Пакет не предъявлен. Основание для приёма отсутствует».'; openBuilding('archive'); return; }
  item.count -= 1; if (!item.count) shipInventory.splice(shipInventory.indexOf(item), 1);
  completeJournalQuest('quiet-channel');
  socialState.archive.quote = '«Пакет принят. Основание для благодарности оформлено».';
  openBuilding('archive');
}
function socialAction(sceneId, actionId) {
  if (sceneId === 'archive' && actionId === 'deliver-package') { deliverArchivePackage(); return; }
  const scene = socialScenes[sceneId], state = socialState[sceneId];
  const npc = scene.npcs.find(item => item.id === state.selected);
  const action = npc.actions.find(item => item.id === actionId);
  if (!action) return;
  if (actionId === 'accept-work') activateJournalQuest('escort-vega');
  state.quote = action.reply;
  openBuilding(sceneId);
}
```

- [x] **Step 5: Style fixed-size scenes and run visual checks**

`.popover.archive-pos` и `.popover.bar-pos` должны иметь одинаковые `width:min(1040px,calc(100% - 30px))`, `height:min(650px,calc(100% - 40px))`, центрирование и `overflow:hidden`. `.social-stage` занимает верхнюю гибкую часть, `.social-art` использует `width:100%;height:100%;object-fit:cover`. Нижняя панель имеет фиксированную минимальную высоту и внутреннюю прокрутку вариантов. На мобильном ширина `calc(100% - 30px)`, левая координата 15 px, margin 0.

Run: `cd ui-web && node build/b8-social-scenes-market-verify.cjs`
Expected: PASS; снимки `archive.png`, `bar.png`, `bar-tirk.png`; размеры окна не меняются при выборе NPC.

---

### Task 5: Полная регрессия и предпросмотр

**Files:**
- Modify only if a regression requires it: `ui-web/prototypes/city-command-center-v8.html`
- Verify: `ui-web/build/b8-social-scenes-market-verify.cjs`, `b8-city-galaxy-verify.cjs`, `b8-weapon-verify.cjs`
- Synchronize: `.superpowers/brainstorm/1812-1793917219/content/city-command-center-v8.html` и `assets/`

**Interfaces:**
- Consumes: все функции Tasks 1–4.
- Produces: успешные JSON-отчёты, снимки панелей и обновлённый единственный B8 preview.

- [x] **Step 1: Run all focused and legacy checks**

Run:

```bash
cd ui-web
node build/b8-social-scenes-market-verify.cjs
node build/b8-city-galaxy-verify.cjs
node build/b8-weapon-verify.cjs
```

Expected: все команды завершаются кодом 0, отчёты содержат `errors: []`, мобильные проверки показывают `document === viewport`.

- [x] **Step 2: Synchronize the canonical preview and assets**

```bash
cp prototypes/city-command-center-v8.html ../.superpowers/brainstorm/1812-1793917219/content/city-command-center-v8.html
cp prototypes/assets/b8-archive-interior.png ../.superpowers/brainstorm/1812-1793917219/content/assets/b8-archive-interior.png
cp prototypes/assets/b8-bar-interior.png ../.superpowers/brainstorm/1812-1793917219/content/assets/b8-bar-interior.png
```

Expected: `http://localhost:3000/city-command-center-v8.html` отдаёт обновлённый HTML, оба изображения возвращают HTTP 200.

- [x] **Step 3: Inspect desktop and mobile panels**

Через свежий `InAppBrowser.list_tabs` открыть обновлённый URL. Осмотреть рейтинг, кооператив, журнал с 2 отслеживаемыми заданиями, инвентарь 96/96, рынок, архив и бар. Проверить клики NPC, покупку, продажу, перенос стака и отсутствие выхода панелей за HUD на 1440 × 1000 и 390 × 844. Не оставлять запущенный дополнительный dev server.

- [x] **Step 4: Review the final diff and report evidence**

Run: `git diff --check -- ui-web/prototypes/city-command-center-v8.html ui-web/build/b8-city-galaxy-verify.cjs ui-web/build/b8-social-scenes-market-verify.cjs docs/superpowers/specs/2026-11-07-b8-social-scenes-market-design.md docs/superpowers/plans/2026-11-07-b8-social-scenes-market.md`
Expected: пустой вывод. Сообщить владельцу только фактически выполненные проверки и дать ссылку на B8. Не коммитить и не пушить без отдельной просьбы.
