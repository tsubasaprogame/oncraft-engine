# TD-115 — Session/Render code cleanup

> **Статус (ревизия 2026-10-18):** ЧАСТИЧНО — `prepareCombatTurn` всё ещё в коде (2 вхождения), пункт B0 не закрыт; B5/B6 требуют отдельной проверки.

**Статус:** open
**Создан:** 2026-10-13
**Оценка:** 2-3 ч
**Приоритет:** после TD-110, TD-82, TD-22 Ф2.4
**Источник:** анализ 6 «блокеров» от внешнего AI (2026-10-13).
Из 6 пунктов 3 оказались фантомами (B1, B2, B4 — recon подтвердил),
1 дублирует TD-59 (B3), 3 — реальные code-smell (B0, B5, B6).

## B0: prepareCombatTurn waste CPU

**Где:** `SystemSession.prepareCombatTurn` (~line 490)

**Проблема:** AIPilot.fillPlan вызывается для всех NPC на каждом
`startTurn()`, даже если бой не начался (никто не стрелял).

**Фикс:** лениво — генерировать планы только если `combatState != null`.

**Риск:** низкий. Работает, но неэффективно.

## B5: runBlocking в PlayerSaveSection.serialize()

**Где:** `PlayerSaveSection.kt` line 21

    val state: PlayerState = when (val r = runBlocking { engine.current() }) { ... }

**Проблема:** `runBlocking` в Compose-контексте — anti-pattern.
Сейчас безопасен (current() — просто чтение без Mutex), но станет
deadlock, если кто-то добавит Mutex в current() в будущем.

**Фикс:** заменить на suspend-контекст (SaveGameService уже suspend)
или прямую синхронизацию.

**Риск:** низкий (теоретический deadlock на будущее).

## B6: returnTo без валидации

**Где:** `Screen.ActivityDetail(returnTo = s)`, `Screen.Ship(returnTo = screen)`

**Проблема:** returnTo может быть `Screen.System("nonexistent_id")`.
При `navigateTo(s.returnTo)` → sessionLoader возвращает null →
пустой экран или crash.

**Фикс:** null-safe fallback в TasksList (или другой безопасный экран).

**Риск:** низкий. Зависит от контента.

## Что НЕ входит в этот TD

- B1 (RenderState скачок) — recon 2026-10-13 показал: не баг.
  `capturePrev(session)` заполняет prev из текущей сессии,
  `interpolateShip` возвращает `currentPos` на 1-2 кадра. Корректно.
- B2 (combatState в кеше) — recon 2026-10-13 показал: не баг.
  `endCombat()` вызывается из навигации (Main.kt:582, 611).
- B3 (GameTime save) — уже TD-59.
- B4 (SessionCache после save) — не баг. Clear кеша при save = правильно.

## Проверка

    .\gradlew.bat :ui-desktop:compileKotlin
    .\gradlew.bat :app:installDist
    .\gradlew.bat test

## Коммит

    git add docs/TD-115-session-render-cleanup.md
    git commit -m "docs: add TD-115 session/render code cleanup (B0/B5/B6)"
    git push
