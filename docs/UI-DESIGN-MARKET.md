# UI Design System — Магазин / Инвентарь

> Актуальная сводка по всему интерфейсу (палитра B8, шрифты, состояния, звук,
> семантика для автоматизации) — [UI-STYLE.md](UI-STYLE.md). Этот документ остаётся
> детальным разбором слотов и тултипов магазина.

Дата: 2026-10-24
Статус: **дизайн-спецификация, код не начат**
Область: `:ui-desktop`, экраны `MarketScreen.kt`, `ShipScreen.kt`

> **Что уже есть в коде (проверено):** цвета размазаны литералами по файлам
> (`Color(0xFF0B1220)` в `MarketScreen.kt:103`, `Color(0xFFF0C674)` в 5 местах),
> темы нет, шрифтов нет, `Popup` не используется ни разу,
> `drawBehind`/`drawWithContent` — 2 вхождения. `HoverTooltip.kt` — логика
> сборки текста, не компонент рендера.
>
> Значит этот документ — **основание новой подсистемы**, а не рефакторинг.

---

## 1. Design System

### 1.1 Палитра

Основа — холодный космос с неоновым цианом. Числа подобраны так, чтобы
контраст текста к фону был **≥ 4.5:1** (WCAG AA) — иначе на тёмном фоне
мелкий текст 11–12sp нечитаем.

| Роль | HEX | Где |
|---|---|---|
| `void` — бездна | `#05080F` | подложка всего окна |
| `panel` — панель | `#0C1524` | карточки, сетка |
| `panelRaised` | `#131F33` | наведённый слот, вкладка |
| `line` — обычная граница | `#1E3048` | рамки по умолчанию |
| `lineStrong` | `#2A4363` | разделители секций |
| **`neon` — акцент** | **`#3FD8FF`** | рамка hover, активная вкладка, заголовки |
| `neonDim` | `#1A6E85` | акцент в покое (не мигает) |
| `amber` — деньги | `#F0C674` | цена, кредиты *(уже в коде)* |
| `textHi` — основной | `#D6E4F0` | названия, значения |
| `textMid` — вторичный | `#8FA6BF` | тип предмета, подписи |
| `textLo` — приглушённый | `#5A7089` | «пусто», неактивное |
| `danger` | `#E06C75` | не хватает денег, заблокировано *(уже в коде)* |
| `ok` | `#66BB6A` | доступно, достаточно средств *(уже в коде)* |

**Правило одного акцента.** Неон — только для *того, на что смотрит игрок
сейчас*: hover, выбор, активная вкладка. Если неон везде, он не акцент.

### 1.2 Типографика

Шрифт: **Canada 1500** (геометрический sans-serif с кириллицей, CC0/public domain).
Fallback — системный sans. Для новых UI-экранов использовать Regular/Bold; внешние шрифты с обязательными лицензионными файлами не добавлять.

| Роль | Размер | Вес | Трекинг |
|---|---:|---|---:|
| Заголовок экрана | 22sp | Bold | 1.5sp |
| Название секции | 15sp | Regular | 1.0sp |
| Название предмета | 13sp | Regular | 0.5sp |
| Значение стата | 12sp | Normal | 0.3sp |
| Подпись / тип | 11sp | Normal | 0.5sp |
| Мелкий служебный | 10sp | Normal | 0.3sp |

Межстрочный — **1.35**. Для многострочного описания — 1.5 (воздух).

**Цифры — моноширинные** (`FontFeatureSettings("tnum")`): цены в столбце
не должны «плясать» при смене значения.

---

## 2. Компонент `ItemSlot`

### 2.1 Состояния

| Состояние | Фон | Граница | Свечение |
|---|---|---|---|
| обычное | `panel` | 1dp `line` | нет |
| **hover** | `panelRaised` | 1dp `neon` | 6dp alpha .25 |
| **selected** | `panelRaised` | 2dp `neon` | 10dp alpha .40 |
| disabled (не хватает денег) | `panel` @ .5 alpha | 1dp `line` | нет, текст `danger` |
| locked (тир/репутация) | `panel` | 1dp `line` + замок | нет |

Отличие disabled от locked: **disabled — временно** (накопи кредиты),
**locked — по правилу** (нужен mk3). Разные причины требуют разной
визуальной подачи.

### 2.2 Скошенный угол + неон

Три подхода, по возрастанию контроля:

**A. `Modifier.clip` + кастомный `Shape` (простой, статичный)**

```kotlin
private class CornerCutShape(private val cut: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val c = with(density) { cut.toPx() }
        return Outline.Generic(Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width - c, 0f)
            lineTo(size.width, c)          // скошенный правый верх
            lineTo(size.width, size.height)
            lineTo(c, size.height)
            lineTo(0f, size.height - c)    // скошенный левый низ
            close()
        })
    }
}
```

**B. `drawBehind` — неон без артефактов клипа (рекомендую)**

Свечение рисуется **до** контента, поэтому обрезается фигурой самого слота:

```kotlin
Modifier.drawBehind {
    val stroke = 1.dp.toPx()
    val glow = if (hovered) 6.dp.toPx() else 0f
    val shape = CornerCutShape(8.dp)
    val outline = shape.createOutline(size, layoutDirection, this)

    if (glow > 0f) {
        // три прохода с падающей альфой — дешевле настоящего blur
        listOf(0.12f, 0.20f, 0.32f).forEachIndexed { i, a ->
            drawOutline(
                outline,
                color = Neon.copy(alpha = a),
                style = Stroke(stroke + glow * (1f - i / 3f)),
            )
        }
    }
    drawOutline(outline, color = if (hovered) Neon else Line, style = Stroke(stroke))
}
```

**Почему не `Modifier.shadow`**: на Desktop он даёт прямоугольную тень и
дорог при 20+ слотах в сетке.

**C. `Canvas` целиком** — только если нужны анимации (бегущая линия по
периметру). Для 24 слотов избыточно.

**Verdict: A + B.** `clip(CornerCutShape)` для контента, `drawBehind` для
рамки и свечения. Никаких `border()` — они не умеют кастомную форму.

---

## 3. Компонент `ItemTooltip`

### 3.1 Структура

```
┌────────────────────────────────┐
│ Laser Mk II              ← 15sp neon
│ Оружие · Энергия         ← 11sp textMid
├────────────────────────────────┤  ← divider lineStrong
│ Компактный лучевой                     ← 12sp textHi, lineHeight 1.5
│ излучатель. Бьёт по корпусу.           │
├────────────────────────────────┤
│ ⚡ Урон        14        ← сетка 2 колонки
│ ⛃ Масса       5         ← label textMid, value textHi (tnum)
│ ◈ Энергия     2         │
│ ◎ Дальность   260       │
│ ✦ Тип         Энергия   │
├────────────────────────────────┤
│ 🔒 Требуется корпус mk2  ← 11sp danger (если заблокировано)
└────────────────────────────────┘
```

### 3.2 Позиционирование — не перекрывать предмет

`Popup` с `PopupPositionProvider`, который считает позицию от якоря:

```kotlin
Popup(
    popupPositionProvider = object : PopupPositionProvider {
        override fun calculatePosition(
            anchorBounds: IntRect, windowSize: IntSize,
            layoutDirection: LayoutDirection, popupContentSize: IntSize,
        ): IntOffset {
            val gap = 12
            val right = anchorBounds.right + gap
            // влезает справа — ставим справа, иначе слева
            val x = if (right + popupContentSize.width <= windowSize.width) {
                right
            } else {
                (anchorBounds.left - gap - popupContentSize.width).coerceAtLeast(0)
            }
            val y = (anchorBounds.top + popupContentSize.height / 2 -
                anchorBounds.height / 2)
                .coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0))
            return IntOffset(x, y)
        }
    },
    focusable = false,        // не забирает клики
    onDismissRequest = {},
) { ... }
```

`focusable = false` критично: иначе тултип съест клик по слоту.

### 3.3 Появление — fade без рекомпозиции списка

```kotlin
val alpha = remember { Animatable(0f) }
LaunchedEffect(Unit) { alpha.animateTo(1f, tween(120)) }
Popup(...) {
    Box(Modifier.graphicsLayer { this.alpha = alpha.value }) { TooltipBody(...) }
}
```

Задержка появления — **300 мс**, чтобы не мигало при быстром проносе мыши:

```kotlin
var visible by remember { mutableStateOf(false) }
LaunchedEffect(hoveredId) {
    if (hoveredId != null) { delay(300); visible = true } else visible = false
}
```

### 3.4 Тень

`Modifier.shadow(12.dp, shape, ambientColor = Neon.copy(alpha=.3f), spotColor = ...)`
на Desktop работает, но для тёмного фона достаточно **слоя `drawBehind`
с чёрной заливкой alpha .55 + 1dp рамка `lineStrong`**. Дешевле и не «светится»
вокруг панели там, где не нужно.

---

## 4. Архитектура состояния

### 4.1 Проблема, которую надо решить сразу

Список из 24 слотов. Если `hoveredItemId` поднять в состояние **экрана**,
каждое движение мыши пересоберёт весь список. Это классическая ошибка,
и на Desktop она видна как подёргивание.

### 4.2 Решение: два уровня состояния

```kotlin
// Уровень экрана — меняется редко.
@Immutable
data class MarketUiState(
    val tabs: List<TabUi>,
    val activeTabId: String,
    val credits: Long,
    val selectedItemId: String? = null,   // выбор по клику
)

@Immutable
data class ItemUi(
    val templateId: String,
    val kind: MarketKind,
    val displayName: String,
    val abbr: String,
    val price: Long,
    val stats: ItemStats,                 // масса, энергия, урон, броня
    val availability: Availability,       // Available | Locked(reason) | TooExpensive
)
```

**Hover живёт в ячейке**, не на экране:

```kotlin
@Composable
fun ItemSlot(item: ItemUi, onSelect: () -> Unit) {
    var hovered by remember { mutableStateOf(false) }
    Box(
        Modifier
            .pointerMoveFilter(
                onEnter = { hovered = true; false },
                onExit = { hovered = false; false },
            )
            .clickable { onSelect() }
    ) {
        SlotBody(item, hovered)
        if (hovered) ItemTooltip(item, anchorProvider = ...)
    }
}
```

Тогда `hovered` меняет только эту ячейку. Список не трогается.

### 4.3 Стабильные ключи

`LazyVerticalGrid` с `key = { it.templateId }` — иначе при смене вкладки
Compose переиспользует ячейки и hover «переезжает» на другой предмет.

### 4.4 Мгновенность тултипа

Тултип читает **готовый `ItemUi`**, а не резолвит blueprint из реестра.
Резолв (`modules[templateId]`, `moduleAbbr`, форматирование статов) делается
**один раз** при сборке `MarketUiState`, а не на каждом hover.

---

## 5. Чего не делать

1. **Не красить всё неоном.** Акцент один.
2. **Не использовать `Button`** — стандартные формы ломают атмосферу.
   `SoundButton` в проекте уже есть, его и расширять.
3. **Не делать тултип `focusable`** — съест клики.
4. **Не пересобирать список на hover** — см. §4.2.
5. **Не хардкодить цвета в экранах.** Сейчас `Color(0xFF0B1220)` живёт
   в `MarketScreen.kt` литералом; при появлении темы — все экраны через неё.
6. **Не брать `Arial`/дефолт.** Использовать Canada 1500 Regular/Bold.

---

## 6. Порядок работ

| Шаг | Что | Оценка |
|---|---|---|
| 1 | `OnCraftTheme`: палитра + типографика + `LocalColors` | 0.5 дня |
| 2 | `CornerCutShape` + `NeonBorder` (drawBehind) | 0.5 дня |
| 3 | `ItemSlot` со всеми состояниями + `pointerMoveFilter` | 0.5 дня |
| 4 | `ItemTooltip` с `PopupPositionProvider` и fade | 1 день |
| 5 | Перевести `MarketScreen` на компоненты | 1 день |
| 6 | Перевести `ShipScreen` (гексы — своя логика, но цвета общие) | 1 день |

**Итого ~4 дня** до единого визуального языка на двух экранах.

---

## 7. Открытые вопросы

1. **Шрифт** — выбран Canada 1500 Regular/Bold (CC0, public domain) с кириллицей; обязательный лицензионный файл не требуется. Сторонние шрифты в поставку не входят.
2. **Иконки статов** — эмодзи (быстро, криво) или SVG (дольше, правильно)?
   Предлагаю SVG-контуры 16×16 в `res/drawable`.
3. **Сетка или список?** В КР2 — сетка. Но у модулей разная ширина контента;
   сетка 6×N слотов с фиксированной ячейкой 96×96 решит это.
4. **Тултип для корпуса** отличается от модуля — у него нет урона, но есть
   сопротивления по типам. Отдельная секция или универсальная сетка статов?
