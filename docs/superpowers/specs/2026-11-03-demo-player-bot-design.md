# Демонстрационный игрок-бот

- **Дата:** 2026-11-03; рынок добавлен 2026-11-04
- **Статус:** согласовано владельцем, включая покупку через render protocol
- **Область:** общий TCP-клиент, новый `demo-bot`, аддитивный market protocol/bridge, launcher и тесты; игровые правила не меняются

## Цель

Добавить бота, который проходит основной игровой цикл как внешний игрок и оставляет
достаточный журнал для проверки без скриншотов. Одна команда `demo.bat` запускает
изолированное headless-ядро и бота, выводит читаемую хронологию и завершается с `PASS`
или `FAIL`.

Бот подключается к существующему render bridge по loopback TCP и использует тот же
`RenderCommand` / `CommandAck` / `RenderSnapshot` protocol schema 1, что и LWJGL-рендер.
Он не эмулирует игровые результаты и не вызывает внутренние доменные методы в обход протокола.

## Архитектура

### Общий `render-client`

Существующий socket-only `RenderClient` переносится из `:render-lwjgl` в отдельный модуль
`:render-client` без GLFW/OpenGL. Клиент сохраняет чтение JSON Lines, ограничение длины строк,
хранение acknowledgements, обнаружение disconnect и потокобезопасную отправку команд.

`:render-lwjgl` и `:demo-bot` используют общий клиент. Пакет клиента меняется на
`org.oncraft.render.client`; существующие вызовы рендера адаптируются без изменения протокола.
`:render-api` остаётся контрактом и не получает сетевой цикл.

### `demo-bot`

Новый модуль содержит четыре небольшие ответственности:

- TCP-адаптер: подключение, отправка команд, ожидание acknowledgement и snapshots;
- сценарий: решения игрока и проверка наблюдаемых переходов;
- ожидания: predicate по snapshot, tick/action budget и timeout;
- журнал: консоль, `demo.log`, `events.jsonl` и итоговый отчёт.

Сценарий зависит от узкого transport-интерфейса, а не напрямую от `Socket`, поэтому его
можно тестировать фейковыми ответами без сети. TCP-адаптер проверяется отдельным
интеграционным тестом.

### Market protocol и bridge

Рынок добавляется аддитивно в существующий protocol schema 1; `RENDER_SCHEMA_VERSION` не
меняется, потому что старые DTO игнорируют неизвестные поля, а новая команда не меняет
существующие сообщения. `RenderCommandKind` получает `BUY_MARKET_ITEM`; `RenderCommand`
получает optional `quantity`. Для покупки используются `targetId = templateId` и `quantity = 1`.

Interaction projection внутри facility с рынком получает компактный список offers:
`templateId`, `kind`, `price`, `ownedCount`, `canBuy`. Весь инвентарь через render API не
проецируется. Вне facility с рынком market projection отсутствует.

Bridge определяет текущий `facilityId`, проводит команду через существующие
`InteractionBoundary`/`CommandGate` и вызывает production `MarketSlices.buy`. Отклонение
возвращается как rejected acknowledgement с диагностикой. Цены, `MarketEngine`, content,
save v1 и поведение существующих команд не меняются. Бот по-прежнему не получает доменных
зависимостей и не вызывает `MarketSlices` напрямую.

### Launcher

`demo.bat` выбирает свободный loopback-порт, чтобы не пересекаться с обычной игрой, и
запускает `:render-bridge:run` с `oncraft.render.combatStand=true` и opt-in
`oncraft.render.timeScale=5.0`. Ускорение задаёт только demo launcher; без системного свойства
bridge сохраняет production default `1.0`. В ускоренном headless demo bridge публикует один
итоговый snapshot после непустого tick batch, а accepted commands по-прежнему публикуются через
`drainCommands`. Затем запускается `:demo-bot:run` с тем же портом. Текущий `RenderTcpServer`
одноклиентский: новое подключение
заменяет предыдущее. Поэтому во время headless-прогона видимый `:render-lwjgl:run` не
подключается; его запуск остаётся отдельным режимом после завершения бота. Сервер ради
одновременного наблюдения в этой задаче не расширяется.

Launcher останавливает только созданные им демо-процессы и не завершает чужую игру,
Gradle или рендер. Код выхода `0` означает `PASS`; ошибка сценария, протокола или запуска
возвращает ненулевой код. В консоль печатается путь к журналам.

## Изоляция и детерминизм

- Демо использует отдельный каталог сохранений внутри `build/demo-bot`; обычные saves и
  настройки игрока не читаются и не перезаписываются.
- `AppConfig` получает opt-in системное свойство `oncraft.seed`. Если оно задано корректным
  `Long`, используется оно; иначе сохраняется текущее поведение `System.currentTimeMillis()`.
  Launcher передаёт фиксированный seed.
- Контент остаётся production-контентом проекта. Тестовая Activity или подменённый корабль
  не создаются; боевой стенд включается существующим `oncraft.render.combatStand=true`.
- Бот не меняет формулы, баланс, сохранения, миграции или правила Activity ради успешного
  прохождения. Обнаруженная игровая ошибка фиксируется как `FAIL`, а не маскируется.

## Сценарий

### 1. Полёт

Дождаться initial `SPACE` snapshot и корабля игрока. Отправить `SET_AUTOPILOT`, дождаться
accepted acknowledgement и подтвердить изменение координат игрока. Повторный snapshot без
изменений не считается движением.

### 2. Бой

Выбрать ближайшего живого NPC, отправить `START_COMBAT`, назначить все доступные оружейные
слоты на ту же цель и запускать `START_TURN` в `PLANNING`.

Сценарий подтверждает:

- появление combat state и назначенной цели;
- хотя бы один выстрел игрока;
- фактическое уменьшение `hullHp` именно выбранной цели;
- завершение боя с живым игроком.

Процент щита логируется, но не вычитается из HP и не используется как второй запас
прочности. Броня и отдельный урон модулей не изменяются. Точный урон и число ходов заранее
не фиксируются. Смерть игрока, отсутствие выстрела или исчерпание turn budget — `FAIL`.

### 3. Посадка

Перейти к Земле через автопилот, если текущая дистанция не допускает посадку. Дождаться
наличия цели в `landableTargetIds`, выполнить `REQUEST_LANDING`, дождаться завершения фазы
`RESOLVING`, затем выполнить `COMPLETE_LANDING` и подтвердить `RenderLocationKind.PLANET`.

### 4. Диалог

Войти в `earth_bar`, подтвердить `FACILITY`, отправить `START_HUB_DIALOGUE`. На каждом узле
записать speaker/body и выбрать первый enabled choice. Завершение диалога определяется по
terminal node или исчезновению active dialogue. Если dialogue уже завершён игрой, дополнительный
`CLOSE_DIALOGUE` не требуется.

### 5. Activity

Найти `corelib` в interaction snapshot. Если Activity ещё не активна, принять её через
`ACCEPT_ACTIVITY`. Если диалог уже активировал её, повторное принятие не выполняется.

На каждом шаге записать `currentStepId`, objective и choices. Выбирать первый enabled choice
через `CHOOSE_ACTIVITY`; при `READY_TO_TURN_IN` отправить `TURN_IN_ACTIVITY`. Автоматические
переходы без choices ожидаются через новые snapshots.

Успех подтверждается accepted turn-in и завершением Activity в том же facility: завершённая
non-repeatable Activity исчезает из доступного/active списка. Конкретный финал и точная награда
не навязываются; финальный step, credits и доступные награды логируются. Отсутствие прогресса
или превышение 60 действий — `FAIL`.

### 6. Рынок

После `corelib` выйти из `earth_bar`, войти в `earth_market` и подтвердить `FACILITY`.
Выбрать первый offer с `kind == MODULE`, `canBuy == true` и `price <= credits`. Сохранить
baseline `credits` и `ownedCount`, отправить `BUY_MARKET_ITEM` с `targetId = templateId` и
`quantity = 1`.

Accepted acknowledgement сам по себе покупкой не считается. Успех подтверждается только
свежим snapshot, в котором кредиты уменьшились ровно на `price`, а `ownedCount` выбранного
`templateId` увеличился ровно на 1. Если доступного модуля нет, покупка отклонена или
наблюдаемый результат не совпал с ожиданием — `FAIL`. Установка и продажа не выполняются.

### 7. Возврат в космос

Выйти из `earth_market`, затем выполнить `TAKEOFF`; подтвердить последовательно `PLANET` и
`SPACE`. После этого записать итоговый `PASS`.

## Журнал

Каждый прогон создаёт `build/demo-bot/runs/<timestamp>/`:

- `demo.log` — читаемая хронология действий и наблюдений;
- `events.jsonl` — структурированные события для поиска и автоматического анализа.

Каждое событие содержит последовательный номер, игровой tick, этап, тип и сообщение. Для
команд дополнительно записываются `commandId`, kind, target/slot/choice/quantity и
acknowledgement с accepted/code/message. Для состояний — только релевантные поля: координаты,
world phase, hull HP, shield reduction, combat target/shots, location, dialogue/activity
progress и rewards. Для покупки — facility, templateId, price, credits до/после и ownedCount
до/после.

Не логируется каждый неизменённый snapshot. Записываются команды, acknowledgements,
изменения наблюдаемых полей и heartbeat раз в 90 игровых тиков ожидания. Ошибка содержит
причину, этап, последнюю команду/acknowledgement и компактное последнее релевантное состояние,
а не полный многомегабайтный dump.

Пример читаемых строк:

```text
[FLIGHT] command=SET_AUTOPILOT id=bot-0007 target=(900,500)
[FLIGHT] ack id=bot-0007 accepted=true
[FLIGHT] moved from=(100,100) to=(118,100) tick=90
[COMBAT] hull target=pirate-1 100 -> 72; shieldReduction=25%
[ACTIVITY] step=d1_morning choice=d1_work accepted=true
[MARKET] bought facility=earth_market templateId=<id> price=100 credits=500->400 ownedCount=0->1
[PASS] stages=7 ticks=18420 log=demo.log
```

## Ошибки и ограничения

- Каждый этап имеет собственный deadline; ожидание не может быть бесконечным.
- Бой ограничен 90 ходами, Activity — 60 действиями, dialogue — 30 выборами.
- `accepted=false`, `PROTOCOL_ERROR`, disconnect, incompatible schema и невозможность найти
  обязательную цель немедленно дают `FAIL` с диагностикой.
- Неизменившееся состояние до deadline — `STUCK`, затем `FAIL`; бот не повторяет отклонённую
  команду бесконечно.
- Повторный `commandId` не создаётся: идентификаторы уникальны в пределах прогона и включают
  последовательный номер бота.
- После `PASS`, `FAIL` или исключения transport и launcher закрываются в `finally`.

## Проверка

1. Unit-тесты сценария через fake transport: accepted/rejected commands, движение, чужой урон,
   победа/смерть, посадка, dialogue, уже активная Activity, turn-in, выбор и доказательство
   покупки, rejected/несовпадающий market snapshot, stuck и timeout.
2. Unit-тесты журнала: команда/ack/transition/heartbeat, отсутствие записи каждого повторного
   snapshot, корректный итоговый PASS/FAIL и создание JSONL по одному событию на строку.
3. Сохранение существующих тестов `RenderClient` после переноса в общий модуль; проверка
   отправки команд и получения snapshots/acknowledgements без OpenGL.
4. Интеграционный тест через настоящий TCP и существующий стенд, без UI и screenshots.
5. Market contract: JSON schema 1, validation/dispatch, accepted/rejected покупка и projection
   внутри/вне market facility; реальный `ExternalInteractionE2ETest` для `earth_market`.
6. Тест `AppConfig`: валидный `oncraft.seed`, отсутствие свойства и некорректное значение.
7. Реальный запуск `demo.bat`: прочитать `demo.log`, подтвердить семь этапов, фактическую
   покупку и `PASS`, убедиться в остановке демо-процессов и неизменности обычных saves.
8. Запустить узкие проверки затронутых модулей, затем полный `check` и `git diff --check`.

## Не входит

- UI-робот с мышью/клавиатурой и анализ скриншотов;
- универсальный язык сценариев или пользовательский конфигурационный DSL;
- multiplayer, удалённый сервер и не-loopback подключения;
- изменение игровых правил, баланса, Activity, save v1 и миграций;
- обязательный запуск видимого рендера;
- коммит и push без отдельной просьбы владельца.
