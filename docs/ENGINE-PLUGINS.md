# Engine plugins v2

Статус: действующий контракт `:engine-core`. Расширение аддитивное: плагины,
написанные под прежний API (`id`, `dependencies`, `install`), собираются и
работают без изменений.

`engine-core` не содержит ECS, `World`, `SystemParam`, загрузки плагинов из
внешнего кода или скрытого реестра. Это слой композиции: детерминированный
порядок установки, фазы, системы, типизированные сервисы и диагностика.

## 1. Модель

```text
EngineApp.builder()
  -> addPlugin / addPlugins(PluginGroup)
  -> build(): установка плагинов в детерминированном порядке
  -> EngineApp: неизменяемые Schedule, descriptors, services
  -> start() / runFrame() / shutdown()
```

- `EnginePlugin` объявляет системы, сервисы и вложенные плагины. Он не владеет
  внешним циклом.
- `EngineContext` существует только на время `EnginePlugin.install`. После
  возврата из `install` контекст закрыт, и любая попытка его использовать
  выбрасывает `EngineConfigurationException`.
- `Schedule` сортирует системы по `Phase.ordinal`, затем по `order`, затем по
  `id`. Выполнение однопоточное: `runFrame`/`runFrameSuspend` обходят системы
  последовательно на вызывающем потоке.
- `Phase.Startup` и `Phase.Shutdown` — жизненный цикл, а не кадровые фазы. Они
  запускаются через `EngineApp.start()`/`shutdown()` (и их suspend-версии).

Порядок установки плагинов: алгоритм Кана, при равной готовности — лексикографи-
чески меньший `id`. Один и тот же набор плагинов всегда даёт один и тот же
порядок установки, расписания и сервисов.

## 2. Plugin descriptor

`EnginePlugin` сохраняет обязательные `id` и `install`, а также необязательные
`dependencies` (по умолчанию пусто). В v2 добавлены необязательные метаданные:

| Свойство | Тип | По умолчанию | Назначение |
|---|---|---|---|
| `id` | `String` | обязательное | уникальный id, зависимости, диагностика |
| `dependencies` | `Set<String>` | `emptySet()` | плагины, которые должны быть установлены раньше |
| `version` | `String` | `""` | свободная строка версии для диагностики |
| `description` | `String` | `""` | одна строка описания |
| `features` | `Set<String>` | `emptySet()` | теги возможностей; пустые теги запрещены |

Установленные метаданные доступны как снимок:

```kotlin
val app = EngineApp.builder()
    .addPlugin(object : EnginePlugin {
        override val id = "oncraft.render"
        override val dependencies = setOf("oncraft.assets")
        override val version = "1.3.0"
        override val description = "Render bridge wiring"
        override val features = setOf("render", "gpu")

        override fun install(context: EngineContext) {
            // системы и сервисы
        }
    })
    .build()

val descriptor: EnginePluginDescriptor = app.installedPluginDescriptors.single()
// descriptor.id, .version, .description, .features, .dependencies
```

`EnginePlugin.descriptor` — extension-свойство, которое собирает снимок и
копирует множества. `EngineApp.installedPluginDescriptors` фиксирует снимки в
порядке установки. Плагин, который меняет свою коллекцию `features` после
`build()`, уже не меняет descriptor.

`EnginePluginDescriptor` — value-объект (`data class`). Это не runtime-состояние
плагина и не способ управлять уже собранным приложением.

## 3. Типизированные сервисы

Сервис — объект, который плагин публикует для других плагинов и хоста.
Хранилище живёт в пределах одного `build()`.

### 3.1. Публикация и получение

```kotlin
class RenderSettings(val scale: Float)

class SettingsPlugin : EnginePlugin {
    override val id = "settings"

    override fun install(context: EngineContext) {
        context.provide(RenderSettings(scale = 1.0f))
    }
}

class RenderPlugin : EnginePlugin {
    override val id = "render"
    override val dependencies = setOf("settings")

    override fun install(context: EngineContext) {
        val settings = context.require<RenderSettings>()
        context.addSystem(Phase.Simulation, 0, "render-sim") {
            // settings можно захватить замыканием; context сохранять нельзя
        }
    }
}
```

Reified-форма использует класс `T` как ключ:

```kotlin
context.provide(service)          // EngineContext.provide<T>(service: T)
context.require<T>()              // T или EngineConfigurationException
context.getOrNull<T>()            // T? без исключения при отсутствии
```

Публикуйте сервис под тем типом, по которому будете читать. Для интерфейса это
`context.provide<MyService>(impl)`: вызов без явного типа сохранит ключ
конкретного класса реализации, и `service<MyService>()` его не найдёт.

Явный ключ нужен для generic-сервисов, нескольких экземпляров одного типа и
кода без reified-контекста:

```kotlin
val primary = ServiceKey.of<RenderSettings>()          // без квалификатора
val secondary = ServiceKey.named<RenderSettings>("ui") // с квалификатором

context.provide(primary, RenderSettings(1.0f))
context.provide(secondary, RenderSettings(0.75f))

val ui = context.require(secondary)
```

`ServiceKey.named` с пустым или пробельным квалификатором выбрасывает
`EngineConfigurationException("Service key qualifier must not be blank")`.
Java-стирание generic-типов означает, что `List<Ship>` и `List<Station>` имеют
один и тот же `KClass` (`List`); для них обязателен named-ключ.

### 3.2. Время жизни

| Этап | Что доступно |
|---|---|
| `EnginePlugin.install` | `provide`, `require`, `getOrNull`, `addPlugin(s)`, `addSystem` |
| после `build()` | `EngineApp.service<T>()`, `service(key)`, `serviceOrNull`, `services()` |
| системы и хост | сервис, захваченный замыканием при установке, или чтение через собственный `EngineApp` |

Правила:

- Реестр сервисов неизменяем после `build()`; `EngineApp.services()` возвращает
  unmodifiable-карту в порядке публикации.
- «Неизменяемость» относится к членству в реестре, а не к внутреннему состоянию
  объекта. Если сервису нужно меняющееся состояние, им владеет плагин; движок
  не делает deep-copy и не сериализует сервисы.
- `EngineContext` нельзя сохранять. После `install` он закрыт: `provide`,
  `require` и `getOrNull` падают с
  `EngineConfigurationException("EngineContext is only valid during EnginePlugin.install")`.
- Каждый ключ имеет ровно одного провайдера. Повторная публикация — ошибка,
  даже если это тот же экземпляр.
- Провайдер и потребитель должны быть в детерминированном порядке. Если
  потребителю нужен сервис, объявите зависимость, а не полагайтесь на
  случайный лексикографический порядок.

Ошибки конфигурации:

| Ситуация | Сообщение (стабильное начало) |
|---|---|
| нет сервиса для `require` | `Plugin '<id>' requires service '<key>' but it is not registered` |
| нет сервиса для `EngineApp.service` | `Required service '<key>' is not registered` |
| дубликат провайдера | `Duplicate service provider for key '<key>'` |
| тип не совпадает с ключом | `Plugin '<id>' cannot provide service for key '<key>': expected ...` |
| пустой квалификатор | `Service key qualifier must not be blank` |
| закрытый контекст | `EngineContext is only valid during EnginePlugin.install` |

### 3.3. Read-only доступ после сборки

```kotlin
val render = app.service<RenderSettings>()
val maybeUi = app.serviceOrNull(ServiceKey.named<RenderSettings>("ui"))
val all: Map<ServiceKey<*>, Any> = app.services()
```

`EngineApp.services()` — только чтение. Это не глобальный service locator:
карта принадлежит конкретному приложению, а не процессу.

## 4. Plugin groups

`PluginGroup` — способ собрать несколько плагинов в один корневой набор.
Группа не является установленным плагином и не имеет собственного `id`.

```kotlin
val app = EngineApp.builder()
    .addPlugins(
        PluginGroup.of(
            AssetsPlugin(),
            WorldPlugin(),
            RenderPlugin(),
        ),
    )
    .build()
```

Семантика:

- каждый элемент группы регистрируется как корневой плагин в том же
  пространстве id, что и `addPlugin`;
- дубликат id внутри группы или между группой и другим корнем отклоняется
  немедленно: `Duplicate plugin id '<id>'`;
- зависимости работают как обычно, в том числе между элементами одной группы и
  на плагины вне группы;
- порядок установки остаётся детерминированным (Кан + лексикографический
  tie-break), а не порядком аргументов.

Плагин может добавить группу во время установки:

```kotlin
override fun install(context: EngineContext) {
    context.addPlugins(PluginGroup.of(MetricsPlugin(), TelemetryPlugin()))
}
```

Вложенные плагины, добавленные через `addPlugin`/`addPlugins` из `install`,
попадают в тот же граф и проходят ту же проверку дубликатов и зависимостей.
`addPlugins(vararg EnginePlugin)` — короткая форма без создания группы.

## 5. Диагностика и детерминизм

```kotlin
val diagnostics = app.diagnostics()

diagnostics.plugins              // List<EnginePluginDescriptor> в порядке установки
diagnostics.systemsByPhase       // Map<Phase, List<EngineSystemInfo>>, системы в порядке выполнения
diagnostics.services             // List<String> ключей в порядке публикации
println(diagnostics.toText())
```

`EngineSystemInfo` содержит `id`, `phase`, `order`, `suspending`.
`toText()` — стабильный текстовый дамп без часов, потоков и глобального
состояния. Пример:

```text
EngineApp diagnostics
plugins: 2
  - oncraft.assets v1.0.0 [assets] deps: core
  - oncraft.render v1.2.0 - Render wiring [gpu, render] deps: assets
systems:
  Startup: 1
    - assets.startup (order=0)
  Input: 0
  Command: 1
    - render.command (order=0, suspend)
  Simulation: 1
    - render.simulate (order=10)
  PostSimulation: 0
  Extraction: 0
  Shutdown: 1
    - render.shutdown (order=0)
services: 1
  - org.oncraft.render.RenderSettings
```

Диагностика не добавляет скрытых потоков и не меняет расписание. Startup и
Shutdown остаются единственными lifecycle-хуками; кадровые фазы выполняются
только через `runFrame`/`runFrameSuspend`.

## 6. Отличия от Bevy

| Bevy | OnCraft v2 |
|---|---|
| ECS: `World`, entities, components, queries | нет ECS; доменные объекты живут в Kotlin-моделях |
| `SystemParam`, `Res<T>`, `ResMut<T>` | только `EngineContext.provide/require` при установке и `EngineApp.service<T>()` после сборки |
| plugin `build(&mut App)`, `PluginGroupBuilder` с `set`/`disable`/`add_before` | `EnginePlugin.install(EngineContext)`; группа — фиксированный набор, без override-семантики |
| расписание с labels, ambiguity detection, parallel executor | фиксированные `Phase`, порядок `(phase, order, id)`, один поток |
| динамическая загрузка плагинов, `dylib`, hot reload | нет загрузки недоверенного кода и динамических библиотек |
| `SubApp`, render world, extract schedule | нет; внешний рендер остаётся отдельным процессом и контрактом |
| reflection/DI-контейнеры | нет reflection-heavy DI и аннотаций |
| `App::insert_resource` меняет ресурс в рантайме | состав сервисов фиксируется при `build()` |

Группы повторяют только идею «несколько плагинов как один root», без ECS и без
переписывания домена.

## 7. Ограничения

- Нет runtime-загрузки плагинов из внешнего кода; плагины — обычные Kotlin-
  объекты, собранные в приложение.
- Нет автоматического разрешения зависимостей сервисов. `require` должен
  вызываться после того, как провайдер установлен; для этого нужна зависимость
  плагина или явный порядок.
- Reified-ключ стирает generic-аргументы. Для `List<T>`/`Map<K, V>` и для
  нескольких экземпляров одного типа используйте `ServiceKey.named`.
- Реестр сервисов не является глобальным и не сериализуется в save.
- `EngineApp.services()` защищает только карту; изменяемое состояние самого
  сервиса остаётся ответственностью плагина.
- `EngineContext` нельзя сохранять в поле, замыкании системы или синглтоне.
- Группа не имеет id, версии и собственных lifecycle-хуков; диагностируется
  только по входящим в неё плагинам.
- Порядок зависимостей проверяется на момент установки. Корневой плагин не
  может зависеть от плагина, который будет добавлен позже другим плагином;
  вложенные плагины, добавленные вместе, могут зависеть друг от друга.
- Нет аннотаций, APT, service-loader и reflection-heavy DI.

## 8. Миграция

Существующие плагины менять не нужно:

```kotlin
class LegacyPlugin : EnginePlugin {
    override val id = "legacy"

    override fun install(context: EngineContext) {
        context.addSystem(Phase.Simulation, 0, "legacy.sim") { }
    }
}
```

После сборки у него будет descriptor с `version = ""`, `description = ""`,
пустыми `features` и `dependencies`. Чтобы добавить метаданные, достаточно
переопределить необязательные свойства. Чтобы сгруппировать плагины, оберните
их в `PluginGroup.of(...)` и используйте `addPlugins`; поведение зависимостей и
дубликатов не меняется.

Сервисы добавляйте постепенно: сначала провайдер и потребитель с явной
зависимостью, затем захват сервиса в систему. Не превращайте `EngineApp` или
`EngineContext` в глобальный locator.

## 9. Проверка

```bash
./gradlew :engine-core:test :engine-core:check
./gradlew :slices-session:test
```

Тесты `:engine-core` покрывают provide/require, отсутствие и дубликаты
сервисов, несовпадение типа, закрытый контекст, неизменяемость карты, группы,
вложенный порядок, метаданные descriptor, детерминированный порядок установки,
диагностику и совместимость legacy-плагина.
