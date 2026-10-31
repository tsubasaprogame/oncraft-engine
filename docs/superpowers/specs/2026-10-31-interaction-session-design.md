# InteractionSession: диалоги и Activity через одну application-границу

- **Дата:** 2026-10-31
- **Статус:** следующий движковый срез после LocationTransitionService; уточнены ошибки действий, event barrier, NPC и сериализация переходов
- **Цель:** единая склейка GalaxyEngine, DialogueEngine, ActivitySlices и PlayerEngine для Compose и будущего внешнего клиента

## 1. Почему

Сейчас Compose вручную строит `DialogueContext` и направляет `StartActivity`/`CompleteActivity` в ActivitySlices. Внешний клиент вынужден был бы повторить эту логику. Дополнительно `ActivityEngine.locationProvider` в production не подключён, а `matchVisit` не принимает канонический `PlanetLandedEvent`.

Срез создаёт `InteractionSession` в `:slices-session`, подключает locationProvider и переводит Compose `DialogueHost` на тот же фасад. Существующие ActivityEngine/rewards/finales не меняются, кроме точечных интеграционных исправлений.

## 2. Границы

### Входит

- `InteractionSession` и `root.session.interactions`;
- `startDialogue`, `dialogueChoices`, `chooseDialogue`, `closeDialogue`;
- `acceptActivity`, `chooseActivity`, `turnInActivity`;
- централизованный `DialogueContext` из PlayerEngine;
- host-authoritative проверки facility для диалога, accept и turn-in;
- `GalaxyEngine.matchesLocation` с default false для старых реализаций API;
- `matchVisit` для `PlanetLandedEvent` и legacy `LandingCompletedEvent` без двойной публикации;
- `ActivitySlices.awaitIdle()` как барьер обработки ранее поставленных событий;
- общий `Mutex` для location/interaction переходов;
- Compose DialogueHost как тонкий адаптер, без собственного action routing;
- E2E land → facility → dialogue accept → choice → turn-in → reward → takeoff.

### Не входит

- внешний протокол/LWJGL quest UI, текстовый рендер, LLM, станции;
- новый quest engine, награды, изменение corelib.json или social/finale rules;
- изменение `ActivitySlices` actor и его атомарного updateActive, кроме additive awaitIdle;
- полный перенос TasksList/ActivityDetail UI.

## 3. Контракт

```kotlin
class InteractionSession(
    private val dialogues: DialogueEngineAPI,
    private val activities: ActivitySlices,
    private val actionApplier: PlayerDialogueActionApplier,
    private val players: PlayerEngine,
    private val galaxy: GalaxyEngineAPI,
    private val activityRegistry: ActivityRegistry,
    private val localPlayerId: String,
    private val transitionMutex: Mutex,
) {
    suspend fun startDialogue(dialogueId: String, npcId: String): Result<DialogueSession>
    suspend fun dialogueChoices(sessionId: String): Result<List<DialogueChoice>>
    suspend fun chooseDialogue(sessionId: String, choiceId: String): Result<DialogueExecutionResult>
    suspend fun closeDialogue(sessionId: String): Result<Unit>

    suspend fun acceptActivity(activityId: String): Result<Unit>
    suspend fun chooseActivity(activityId: String, choiceId: String): Result<Unit>
    suspend fun turnInActivity(activityId: String): Result<Unit>
}
```

`DialogueContext` создаётся из одного актуального `PlayerState.Active`: active activity IDs и readyToTurnIn IDs, как в текущем Compose. `PlayerDialogueActionApplier` обрабатывает все действия, кроме Start/CompleteActivity.

Публичные методы InteractionSession и LocationTransitionService выполняются под одним `transitionMutex`. Поэтому exitFacility/takeOff не может вклиниться между facility-проверкой и accept/turnIn/choice. Проверка и вызовы доменных команд — одна сериализованная последовательность на игровой корутине.

Публичные методы — только locking-обёртки. `chooseDialogue` уже владеет mutex и поэтому вызывает приватные `acceptActivityLocked`/`turnInActivityLocked` без повторного захвата и без повторного `awaitIdle`. `Mutex` нереентерабелен: вложенного публичного вызова нет.

## 4. Диалог и ошибки действий

`chooseDialogue` сначала вызывает `selectChoice`, затем применяет `executedActions` в исходном порядке: StartActivity → acceptActivity, CompleteActivity → turnInActivity, остальное → actionApplier. Boolean Activity APIs преобразуется в `Result.Failure`; ошибка видна вызывающему, а не только печатается.

- На первой ошибке останавливаемся: последующие действия не выполняются.
- `DialogueEngine.selectChoice` уже мог продвинуть узел и применить часть действий. Полного rollback не существует и он явно не обещается.
- Повтор того же выбора автоматически не выполняется, чтобы не дублировать уже применённые награды. Нетерминальная сессия остаётся на уже продвинутом узле; терминальная закрывается через тот же DialogueEngine.
- Терминальная сессия после `nextNodeId == null` закрывается и при успехе, и при ошибке применения, чтобы повторный вызов не исполнил действия снова.

## 5. Барьер событий и локационные правила

`ActivitySlices.awaitIdle()` использует отдельный sealed queue message: обычное событие или `CompletableDeferred` barrier. Аctor обрабатывает barrier под тем же mutex после всех ранее поставленных событий и завершает deferred. Это гарантирует, что `land()` → dialogueChoices/turnInActivity видит уже обработанное состояние, а не устаревший PlayerState. Закрытие actor не оставляет barrier бесконечно ожидающим.

`startDialogue`, `dialogueChoices`, `acceptActivity`, `turnInActivity` вызывают awaitIdle перед чтением/мутацией, избегая вложенного ожидания внутри самого actor.

- `startDialogue` требует текущий facility и совпадение и `facility.hubDialogueId == dialogueId`, и `facility.hubNpcId == npcId`. Удалённый или подменённый NPC запрещён, иначе TALK_TO был бы засчитан не тому.
- `acceptActivity`: если `giverFacilityId != null`, он обязан совпадать с текущим facility; иначе accept из любой терминальной локации допустим.
- `turnInActivity`: требуемая локация = `turnInFacilityId ?: (giverFacilityId если returnToGiver)`. Если задана, текущий facility обязан совпадать. Сама готовность `readyToTurnIn` остаётся проверкой ActivitySlices.
- `chooseActivity` не требует facility: terminal/corelib продолжаются вне диалога.
- `GalaxyEngine.matchesLocation`: `facility:<id>` сравнивает currentFacilityId, `system:<id>` — currentSystemId; остальные формы false. GalaxyEngineAPI имеет default false для совместимости тестовых реализаций.
- SessionSlices передаёт этот синхронный предикат в существующий ActivityEngine.locationProvider.
- `matchVisit` принимает `PlanetLandedEvent` и `LandingCompletedEvent`; событие не дублируется.

## 6. Проверки

- startDialogue только hub текущего facility; wrong dialogue/NPC/remote отклоняется.
- dialogueChoices использует актуальный PlayerState после accept/ready и awaitIdle.
- Start/CompleteActivity вызываются ровно один раз; прочие actions идут через applier; Boolean false становится Failure; последующие действия не выполняются; повтор не дублируется.
- accept/turnIn по правильному/неправильному facility; terminal activity без facility продолжается; location transition не вклинивается между проверкой и действием.
- awaitIdle обрабатывает предыдущее событие перед возвратом и не оставляет ожидание после close.
- `matchesLocation` facility/system/unknown; CHECK_LOCATION видит только реальное состояние.
- PlanetLandedEvent продвигает VISIT ровно один раз; legacy тоже работает.
- E2E: награда +100 один раз, повторный turnIn отклонён, +2h за подлёт/взлёт.
- Compose DialogueHost не содержит собственного Start/Complete routing; существующие UI/corelib walkthrough тесты зелёные.
- Полный `./gradlew test` и независимые ревью.

## 7. Приёмка

Один `InteractionSession` выполняет полный quest-цикл без Compose. Compose использует тот же фасад. Условия и награды остаются в существующих движках, а локация — в GalaxyState. Внешний протокол следующего шага сможет вызывать этот фасад без переписывания квестовой логики.
