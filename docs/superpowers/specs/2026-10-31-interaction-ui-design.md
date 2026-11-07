# Диалог и Activity UI в LWJGL: современный SR2-стиль и две темы

- **Дата:** 2026-10-31
- **Статус:** следующий UI-срез после InteractionSession
- **Референсы:** SR2 диалоги, портретная колонка, нижние варианты и синие рамки

## 1. Цель

Сделать удобный, лаконичный и свежий UI, узнаваемый по Space Rangers 2, но не копирующий мелкую перегруженную подачу старого интерфейса. Пользователь должен читать длинный русский текст, понимать текущее задание и выбирать действие мышью или клавиатурой без инструкции.

Первый срез — hub-диалог и Activity summary. Чат, социальные действия, мини-игры, `Step.input`, полный quest runner, LLM, станции и полный TasksList не входят.

## 2. Что сохранить из референсов и что модернизировать

| Сохраняем | Модернизируем |
|---|---|
| Синие технологичные рамки и угловатые панели | Тонкие границы и один cyan-акцент вместо тяжёлого неона |
| Основной текст слева, портрет/summary справа | Больше воздуха: 24 px panel padding, 18 px body, line-height 1.45 |
| Варианты действий в нижней полосе | Полноценные кнопки 44 px с явным hover/focus и номерами |
| Квестовая карточка и награда | Короткие подписи статуса, цели и награды без перегрузки |
| Тёмная бортовая тема | Отдельная светлая керамическая тема, а не инверсия |

Не используем scanlines, тяжёлые metallic-текстуры, мелкий monospaced текст или фиолетовый акцент подряд. Портрет NPC в контенте отсутствует: рисуем аккуратный placeholder с монограммой, не выдумываем asset path.

## 3. Компоновка

### Общий каркас

- Верхняя строка: название hub/Activity и состояние. `F2` — тема, `Tab` — диалог/задания, `Esc` — закрыть.
- Основная область: 68–72% текста слева и 28–32% справа для placeholder/summary.
- Нижняя полоса: choices с собственным scroll. Высота не более 35% окна.
- Основной текст и choices прокручиваются независимо. При смене node/step scroll сбрасывается.
- При узком окне сначала исчезает placeholder, summary остаётся; при совсем малой ширине правый блок сворачивается, текст не обрезается.

### Диалог

- Заголовок и speaker, реплика текущего node, активные choices.
- Справа: монограмма NPC и краткие данные — facility, кредиты, активная Activity/ready status.
- `J` в FACILITY открывает hub-диалог; `Tab` переключает диалог/Activity; `Esc` закрывает modal, затем покидает facility по следующему явному действию.

### Activity summary

- Список доступных и активных Activity с фактическим `canAccept/canTurnIn` и `readyToTurnIn`.
- Справа: objective/current step, reward summary и imageId placeholder, если есть.
- Только реальные choices из текущего Step. Нет обещания full quest runner, chat/social/input/finale.

## 4. Две палитры

| Роль | Dark | Light |
|---|---|---|
| window | `#080D14` | `#D9DEDF` |
| panel | `#101923` | `#F5F2EA` |
| panelRaised | `#182633` | `#E4EBEA` |
| choice | `#14232E` | `#E8EEEC` |
| choiceHover | `#203B47` | `#D1E3E2` |
| border | `#304554` | `#A7B5B7` |
| text | `#E2E9EE` | `#1B292E` |
| textSecondary | `#A1B0BA` | `#53656A` |
| accent | `#48C4D6` | `#006F7B` |
| danger | `#E06C75` | `#A93F4B` |

Основные комбинации проходят контраст WCAG AA. Focus/hover различим в обеих темах. Тема выбирается `F2`, стартовая — `-Doncraft.render.theme=dark|light`. Это локальная UI-настройка, не команда и не реплей.

## 5. Текст и ввод

- `lwjgl-stb` + natives Windows, отдельно от audio-openal.
- Canada 1500 Regular/Bold с кириллицей в `render-lwjgl/src/main/resources/fonts/`; шрифт распространяется под CC0 (public domain), обязательный лицензионный файл не нужен. KenVector не используем: нет русских glyph.
- Один atlas 1024×1024, Basic Latin + Cyrillic + UI punctuation, `GL_R8/GL_RED`, linear filtering, clamp. Native buffers и atlas texture освобождаются один раз.
- Wrap по Unicode code points, advance/kerning, explicit newline, last whitespace, аварийный перенос длинного слова, replacement glyph. Emoji/bidi/ligatures не входят.
- Layout кэшируется по `(text,width,font,size,scale)`; atlas не пересобирается и TTF не читается кадром.
- `GL_SCISSOR_TEST` для clipping с обязательным сбросом состояния. Cursor window → framebuffer масштаб независимо по X/Y.
- Колесо при активном UI идёт в body/choices, не в camera zoom. ЛКМ по choices/scrollbar поглощается. Модальный UI перехватывает клавиши и мышь до world handlers.
- `↑/↓` — focus, `Enter` — выбрать, `1…9` — видимый вариант, `PageUp/PageDown/Home/End` — текст, repeat поддерживается.
- До ACK повторный Enter/click не создаёт новую команду. Нет optimistic transition.

## 6. Протокол

```kotlin
data class RenderInteraction(
    val credits: Long,
    val dialogue: RenderDialogue? = null,
    val activities: List<RenderActivitySummary> = emptyList(),
)

data class RenderDialogue(
    val sessionId: String,
    val dialogueId: String,
    val npcId: String,
    val title: String,
    val speaker: String,
    val body: String,
    val imageId: String? = null,
    val choices: List<RenderChoice> = emptyList(),
    val terminal: Boolean = false,
)

data class RenderChoice(val id: String, val text: String, val enabled: Boolean = true)

enum class RenderActivityStatus { AVAILABLE, ACTIVE, READY_TO_TURN_IN }

data class RenderActivitySummary(
    val activityId: String,
    val title: String,
    val body: String = "",
    val objective: String? = null,
    val status: RenderActivityStatus,
    val readyToTurnIn: Boolean = false,
    val canAccept: Boolean = false,
    val canTurnIn: Boolean = false,
    val currentStepId: String? = null,
    val progress: Int = 0,
    val imageId: String? = null,
    val choices: List<RenderChoice> = emptyList(),
    val reward: RenderReward = RenderReward(),
)

data class RenderReward(
    val credits: Long = 0,
    val items: List<RenderItemReward> = emptyList(),
    val reputation: Map<String, Int> = emptyMap(),
    val unlocks: List<String> = emptyList(),
    val nextActivityIds: List<String> = emptyList(),
)

data class RenderItemReward(val itemId: String, val count: Int)
```

`RenderSnapshot.interaction: RenderInteraction? = null`. `RenderFacility` получает nullable hub IDs. `RenderCommand` получает nullable `sessionId` и `choiceId`.

Команды:

- `START_HUB_DIALOGUE` — hub берётся сервером из текущего Facility, клиент не подменяет NPC;
- `CHOOSE_DIALOGUE(sessionId, choiceId)`;
- `CLOSE_DIALOGUE(sessionId)`;
- `ACCEPT_ACTIVITY(targetId)`;
- `CHOOSE_ACTIVITY(targetId, choiceId)`;
- `TURN_IN_ACTIVITY(targetId)`.

Activity detail — локальный выбор карточки, не отдельная доменная сессия.

## 7. Мост и жизненный цикл

`InteractionSnapshotProvider` обновляет cached projection только в game coroutine: `awaitIdle`, PlayerEngine, DialogueEngine.getSession, registry, GalaxyEngine. `SnapshotMapper` только подставляет DTO.

`CommandGate` вызывает `InteractionSession`, не дублируя action routing. Отсутствие handler — `INTERACTION_UNAVAILABLE`; blank session/choice/target — стабильные ошибки. Повторный START_HUB_DIALOGUE не создаёт вторую сессию.

`BridgeRuntime` обновляет projection после interaction commands и публикует снапшот также при rejected choice, если состояние изменилось. LEAVE_FACILITY/TAKEOFF закрывает или инвалидирует dialogue, чтобы старой сессии не осталось над новым миром. Reconnect получает полное актуальное состояние, а не событие.

Состав `activities`: неhidden активные Activity независимо от источника плюс неhidden предложения текущего `giverFacilityId`. Завершённые non-repeatable исключаются; completed repeatable снова показываются как AVAILABLE. `InteractionSession.activityEligibility(activityId)` возвращает `ActivityEligibility(status, canAccept, canTurnIn)` по тем же правилам, что command-side, поэтому provider не дублирует их.

Conditional Activity choices: `Choice.hideIfLocked` исключает из projection только недоступный choice; после разблокировки он появляется. Остальные choices включаются в исходном порядке, а `enabled` вычисляется через существующий `ActivityEngine.isChoiceAvailable` с теми же flag/item providers, что command execution. Disabled choices не активируются, но сохраняют место в списке и клавиатурной нумерации.

## 8. Проверки

- JSON Cyrillic round-trip, defaults старого snapshot, команды.
- Provider: node/speaker/body/choices, Activity status/canAccept/canTurnIn/reward/imageId, hidden/completed/locked filtering, NPC image null.
- Gate: start/choose/close, accept/choose/turn-in, wrong facility, rejected choice snapshot, duplicate commandId, leave/takeoff invalidation, reconnect.
- TextLayout: русский/English, `Ё`, wrap/newline/long word, surrogate pairs, zero width, missing glyph, cache invalidation.
- Layout/scroll/focus: 1280×720, 1920×1080, narrow, hit-test=drawn rect, Home/End, resize, node/step reset, HiDPI.
- UiPalette: контраст и различимость hover/focus в обеих темах.
- FontAtlas: `А`, `я`, `Ё` bitmaps и native cleanup.
- GL smoke: dark/light non-background pixels, scroll/resize, texture/program/VAO/VBO close, no pixel-perfect glyphs.
- TCP E2E: land → facility → start hub → accept → Activity choice → ready → turn-in +100 один раз → repeat rejected → close/leave/takeoff.
- Живой визуальный сценарий: dark/light, scroll, keyboard и mouse choices, затем полный suite/render checks.

## 9. Приёмка

UI позволяет пройти hub-диалог и Activity без Compose, остаётся читаемым в dark/light и не дублирует домен. Долгий текст не обрезается, ввод не перехватывается миром, rejected choice не маскируется как успех, состояние после reconnect актуально. Следующие темы/чат/social будут отдельными срезами.
