# Отчёт о работе — 2026-10-19

> Серия работ по живому логу квеста: перевод с строк на структуры (TD-200..TD-210).
> Базовая точка — коммит `3bca6b2`, итог — `dac0cb8`.

## 1. Что сделано

### 1.1. Модель данных (TD-200)

Создан `activity-model/.../ChatMessage.kt`:

```kotlin
enum class ChatAuthor { PLAYER, BOT, SYSTEM, NARRATOR }

data class ChatMessage(
    val author: ChatAuthor,
    val senderId: String,     // "player" | "bot_1" | "system" | "n0de"
    val day: Int = 0,
    val stepId: String? = null,
    val text: String,         // ЧИСТЫЙ текст
    val target: String? = null,
)

object Chat {                 // фабрики — единая точка создания
    fun player(day, text, stepId, target): ChatMessage
    fun bot(day, botId, text, stepId, target): ChatMessage
    fun system(day, text, stepId): ChatMessage
    fun narrator(day, voiceId, text, stepId): ChatMessage
}
```

`ActiveActivity.botActionsLog: List<String>` → `chatLog: List<ChatMessage>`.
Старое поле сохранено как `legacyBotActionsLog` (`READ_ONLY`) — **нигде не читается** (TD-215).

### 1.2. Писатели — все 7 мест переписаны

| Место | Что делает |
|---|---|
| `ActivityEngine.simulateBotActions` | ночная болтовня ботов → `List<ChatMessage>` |
| `ActivityEngine.chatBotBanter` | **новый**: пул «болтовни ни о чём» |
| `ActivityEngine.generateBotReactionToAction` | реакции на выбор игрока |
| `SocialSessionOrchestrator.applySocialAction` | фраза игрока + ответ адресата |
| `SocialSessionOrchestrator` (поимка) | реплика свидетеля |
| `SocialSessionOrchestrator.appendChatMessages` | запись в лог |
| `Main.kt onSendChatMessage` | свободный ввод игрока |

### 1.3. Единая модель соцдействий (TD-204)

До: `help` → 1 реплика, `lie`/`steal` → 1-3 реплики, `witness` → 2 реплики без ответа адресата.

После: **любое** действие (`help`, `lie`, `steal`, `witness`, `silent`) даёт
ровно **одну** реплику адресата. Поимка добавляет **второе** сообщение — свидетеля.

```kotlin
val watcher = allBots
    .filter { it != targetId }   // не жертва
    .filter { it != actorId }    // не сам игрок
    .ifEmpty { allBots }
    .random(rng)
```

### 1.4. Рендер (TD-200, TD-209, TD-210)

| Что | Было | Стало |
|---|---|---|
| Парсинг строк | `substringBefore("]")` | `when (msg.author)` |
| Выравнивание | PLAYER слева, BOT справа | **PLAYER слева, BOT справа, SYSTEM по центру** |
| Стикеры | нет | `[текст]` от бота → стикер по центру |
| Мерцание | список укорачивался/растягивался | список постоянной длины, скрыт 1 индекс |
| Индикатор | под пузырём | **на месте пузыря** |

### 1.5. Порядок доставки (TD-203, TD-205)

```
нажатие → фраза печатается в поле ввода (8 мс/симв) → пауза 120 мс
        → flushPendingChat: игрок + боты ОДНОЙ операцией, игрок первым
        → бот «печатает» 1.5 с → пузырь бота появляется
```

Защита от двойной записи — **по идентичности объекта** (`pendingChat !== pending`),
а не по тексту (дедуп по тексту молча выбрасывал повторные фразы — TD-205).

Фолбэк в `Main.kt`: через 2600 мс принудительная запись, если `pendingChat` тот же.

## 2. Коммиты

```
dac0cb8 fix(chat): typing indicator replaces the bubble instead of trailing it (TD-210)
e3e3e9a feat(chat): unified ChatMessage model for the live log (TD-200..TD-209)
```
Оба запушены: `origin/main = dac0cb8`, ahead/behind = 0/0.

## 3. Верификация

```
./gradlew test
BUILD SUCCESSFUL
modules=40  TESTS=1321  FAILURES=0  ERRORS=0
```

До серии было 1308 тестов, добавлено **13**:
`ChatMessageTest` (7) + `ChatSimulationTest` (6).

`ChatSimulationTest` прогоняет сценарий «5 действий за день» и проверяет:
структура строго `PLAYER, BOT, PLAYER, BOT…`, повторные фразы не теряются,
свидетель не заменяет ответ, `NARRATOR` не попадает в чат.

## 4. Что осталось непроверенным

**Рантайм.** Все четыре бага UI (TD-205, TD-207, TD-209, TD-210) исправлены
**по чтению кода**, а не по логам. Ни один из них не воспроизведён
автоматически — тесты покрывают модель данных, не Compose-отрисовку.

Если что-то ещё не так — нужна диагностика (`println("chat=${chatMessages.size}, target=$targetSize")`),
а не очередная правка вслепую. Это зафиксировано в TD-211.

## 5. Новые TD (записаны в `AI_CONTEXT.md`)

| TD | Суть |
|---|---|
| **211** | `ChatLog`/`TerminalStream` без тестов вообще — 3 бага подряд были в UI |
| **212** | Стикер — эвристика по скобкам, нет поля `kind` в модели |
| **213** | Задержка 1500 мс жёстко зашита — в опции вместе с TD-194 |
| **214** | Фолбэк `flushPendingChat` — магическое число 2600 мс |
| **215** | `legacyBotActionsLog` — мёртвое поле |
| **216** | Два представления голосов: `ChatMessage(NARRATOR)` vs `LogEntry`/`Voice` |
| **217** | `CHAT_LOG_LIMIT = 60` (движок) vs `windowSize = 40` (UI) — 20 сообщений невидимы |
| **218** | Причины четырёх UI-багов не закреплены тестами |

TD-194 (анимации в опции) объединён с TD-213 и остаётся открытым.

## 6. Уроки (для будущих сессий)

1. **Лечить формат отображением, а не источником — не работает.** Первая попытка
   (TD-197) фильтровала `chatHistory` и отключала `BotBubble`, но писатели
   продолжали писать старые строки. Правильно было переписать их.
2. **Захват локальной переменной в `LaunchedEffect(Unit)` — главная ловушка
   этого файла.** Три разных фикса провалились по одной причине.
3. **Дедуп по тексту — плохой ключ.** `pickFresh` после исчерпания пула
   возвращает старые фразы, дедуп выбрасывал их, игрок не видел своих сообщений.
4. **Не укорачивать список для анимации.** Скрывать нужно индекс, а не менять
   длину — иначе мерцание.
