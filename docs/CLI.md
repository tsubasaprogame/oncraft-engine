# CLI: текущий статус

Интерактивный игровой CLI удалён вместе с `:ui-cli`, QM/mission-системами и их командами. Команды `map`, `goto`, `land`, `start <file.qm>`, `missions`, `combat.*`, `save <slot>` и подобные **не работают** и не должны использоваться в новых инструкциях.

## Что делает `:app`

`app/src/main/kotlin/org/oncraft/app/Main.kt` — минимальный bootstrap:

1. загружает настройки;
2. вызывает `RootSlices.bootstrap(args)`;
3. создаёт `SaveMigrator` для текущего save v1;
4. регистрирует секции `player`, `galaxy`, `rng`, `multiplayer`, `instances`;
5. выводит, что основной UI — `:ui-desktop`.

Интерактивного цикла ввода команд там нет. Названия `[CLI]` в двух диагностических строках не означают наличие CLI.

## Актуальные точки входа

### Compose Desktop

```powershell
.\gradlew.bat :ui-desktop:run --console=plain
```

### Внешний LWJGL-рендер

В двух отдельных терминалах:

```powershell
.\gradlew.bat :render-bridge:run --console=plain
.\gradlew.bat :render-lwjgl:run --console=plain
```

Это два процесса одной машины: headless-ядро и визуальный клиент. Их JSON Lines/TCP-команды являются программным render-протоколом, а не текстовым CLI. Список команд находится в `render-api/.../RenderContract.kt`, архитектура — в [../ARCHITECTURE.md](../ARCHITECTURE.md).

## Проверки из командной строки

```powershell
.\gradlew.bat test --console=plain
.\gradlew.bat :ui-desktop:test --console=plain
.\gradlew.bat :render-api:check :render-bridge:check :render-lwjgl:check
.\gradlew.bat :audio-engine:test :audio-openal:test :audio-codecs-lgpl:test
.\gradlew.bat :audio-openal:verifyPermissiveRuntimeClasspath
```

Справка по запуску и benchmark: [../README.md](../README.md), [render-acceptance.md](render-acceptance.md).
