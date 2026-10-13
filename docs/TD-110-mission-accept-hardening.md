# TD-110 — Mission accept hardening

**Приоритет:** P1
**Оценка:** 2-3 ч

## Проблема

Main.kt `Screen.TaskMission` onAccept (line ~1543):

```kotlin
onAccept = { missionId ->
    scope.launch {
        val p = (root.session.playerEngine.current() as? Result.Success)?.value
        if (p is PlayerState.Active) {
            val prog = PlayerProgress(...)
            val r = root.domain.missionEngine.accept(missionId, prog)
            if (r is Result.Success) {
                root.session.playerEngine.restore(p.withMissionLog(r.value))
                appState.refreshPlayer()
                qState.missionTick++
            } else if (r is Result.Failure) {
                System.err.println("[Mission] accept failed: ${r.error.message}")
            }
        }
    }
}
```

Три проблемы:

1. **Result.Failure логируется в stderr, юзер не видит.** Нет UI-feedback — нажал кнопку, ничего не произошло, непонятно почему.
2. **p !is PlayerState.Active → silent skip.** Если игрок в Resting состоянии, accept молча пропускается.
3. **restore(p.withMissionLog(...)) на устаревшем снапшоте → race condition.** Между `current()` и `restore()` мог произойти другой event, который перезапишет изменения.

## Решение

### 1. UI-feedback

В `MissionScreen` добавить error state:

```kotlin
@Composable
fun MissionScreen(
    available: List<Mission>,
    active: List<MissionState.Active>,
    completed: List<MissionState.Completed>,
    showAvailable: Boolean,
    onAccept: (missionId: String) -> Unit,
    onAcceptError: (String) -> Unit?,  // НОВОЕ
    onBack: () -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier
)
```

При Result.Failure — показать toast/snackbar с текстом ошибки.

### 2. Mutex на read-modify-write

По образцу `ActivitySlices` — создать `MissionSlices`:

```kotlin
class MissionSlices(
    private val engine: MissionEngine,
    private val playerEngine: PlayerEngine
) {
    private val channel = Channel<MissionAction>()

    init {
        CoroutineScope(Dispatchers.Default).launch {
            for (action in channel) {
                processAction(action)
            }
        }
    }

    suspend fun accept(missionId: String) {
        channel.send(MissionAction.Accept(missionId))
    }

    private suspend fun processAction(action: MissionAction) {
        when (action) {
            is MissionAction.Accept -> {
                val p = playerEngine.current()
                if (p is Result.Success && p.value is PlayerState.Active) {
                    val result = engine.accept(action.missionId, buildProgress(p.value))
                    if (result is Result.Success) {
                        playerEngine.restore(p.value.withMissionLog(result.value))
                    }
                }
            }
        }
    }

    sealed interface MissionAction {
        data class Accept(val missionId: String) : MissionAction
    }
}
```

### 3. PlayerState.Resting

Явная обработка:

```kotlin
when (p) {
    is PlayerState.Active -> { /* normal path */ }
    is PlayerState.Resting -> {
        showError("Сначала загрузите сохранение")
    }
    is Result.Failure -> {
        showError("Ошибка состояния: ${p.error.message}")
    }
}
```

## Файлы

- `ui-desktop/.../Main.kt` — onAccept → через MissionSlices
- `ui-desktop/.../MissionScreen.kt` — error state + onAcceptError
- `slices-session/.../MissionSlices.kt` — новый (по образцу ActivitySlices)
- `slices-session/.../MissionAction.kt` — sealed interface
