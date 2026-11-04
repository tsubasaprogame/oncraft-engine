# Distant Starfield Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Убрать ощущение близкой сферы, уменьшив стандартный параллакс звёзд с 8 до 0,05.

**Architecture:** Изменяются только два согласованных значения по умолчанию в `RenderOptions.kt`: конструктор `StarfieldOptions` и fallback системного свойства. Каталог, координаты, шейдеры и проекция не меняются.

**Tech Stack:** Kotlin, JUnit 5, OpenGL 3.3, Gradle, Java 17.

## Global Constraints

- Не менять `SHELL_RADIUS`, far plane, шейдеры, размер спрайтов, цвет, яркость, насыщенность и CSV.
- Не реализовывать многослойную геометрию или отдельный sky dome.
- Не использовать субагентов и не создавать коммиты.
- Сервер `127.0.0.1:4747` не останавливать.

---

### Task 1: Оптическая бесконечность по умолчанию

**Files:**
- Modify: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderOptionsTest.kt:54`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderOptions.kt:9,31`

**Interfaces:**
- Consumes: `StarfieldOptions(parallaxGain: Float)` и `RenderOptions.starfield(property: (String) -> String?): StarfieldOptions`.
- Produces: стандартный `parallaxGain = 0.05f` в обоих путях конфигурации; явное свойство `oncraft.render.starParallax` сохраняет прежнее поведение.

- [x] **Step 1: Добавить failing-тест стандартной дальности**

Добавить после `assertEquals(StarfieldOptions(), RenderOptions.starfield { null })`:

```kotlin
        assertEquals(0.05f, StarfieldOptions().parallaxGain)
        assertEquals(0.05f, RenderOptions.starfield { null }.parallaxGain)
```

- [x] **Step 2: Запустить тест и подтвердить RED**

```bash
export JAVA_HOME='C:\Users\User\.jdks\ms-17.0.20.1'
export PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH"
./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests 'org.oncraft.render.lwjgl.RenderOptionsTest.starfield defaults are finite and independently configurable' --console=plain
```

Ожидается FAIL: `expected:<0.05> but was:<8.0>`.

- [x] **Step 3: Изменить два значения по умолчанию**

В `StarfieldOptions`:

```kotlin
    val parallaxGain: Float = 0.05f,
```

В `RenderOptions.starfield`:

```kotlin
        parallaxGain = floatOption(property, "oncraft.render.starParallax", 0.05f, 0f..100f),
```

- [x] **Step 4: Повторить проверку и подтвердить GREEN**

Выполнить команду из Step 2. Ожидается `BUILD SUCCESSFUL` и один прошедший тест.

- [x] **Step 5: Выполнить полный модульный прогон без кеша**

```bash
export JAVA_HOME='C:\Users\User\.jdks\ms-17.0.20.1'
export PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH"
./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --rerun --console=plain
```

Ожидается `BUILD SUCCESSFUL`, все тесты `PASSED`, включая `StarfieldRendererTest` и `StarCoordinatesTest`.

- [x] **Step 6: Перезапустить только клиент**

Закрыть текущий `org.oncraft.render.lwjgl.LwjglMainKt`, затем выполнить:

```bash
python "C:/Users/User/Documents/kimi/Workspaces/телеграмм/owl/oncraft_evidence/start_oncraft_client.py"
```

Дождаться нового окна `SPACE`, проверить подключение к PID сервера на `127.0.0.1:4747` и вывести окно на передний план. Серверный `org.oncraft.render.bridge.BridgeMainKt` не закрывать.
