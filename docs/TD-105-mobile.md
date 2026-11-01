# TD-105: Мобильная версия

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — условно, только если десктоп выстрелит.

**Приоритет:** 🟣 (условно, только если десктоп выстрелит)
**Оценка:** 2-3 месяца

## Суть

Kotlin Multiplatform → Android/iOS.

Ядро то же, UI переписан под тач.

## Решение

### Архитектура

```
:oncraft-core       — ядро (общее, без UI)
:oncraft-android    — Android приложение
:oncraft-ios        — iOS приложение (через KMP)
```

### KMP структура

```
commonMain/
  ├── game/           — игровой движок (общий)
  ├── model/          — модели данных (общие)
  ├── content/        — контент (общий)
  └── network/        — сеть (общая)

androidMain/
  ├── MainActivity.kt
  ├── AndroidGame.kt
  └── AndroidInput.kt

iosMain/
  ├── iOSGame.kt
  └── iOSInput.kt
```

### MobileInput

```kotlin
/**
 * Мобильный ввод (тач).
 * Виртуальный джойстик + кнопки.
 */
class MobileInput(
    private val joystick: VirtualJoystick,
    private val buttons: List<TouchButton>
) : InputProvider {
    override fun getMovement(): Vector2 = joystick.currentVector

    override fun isActionPressed(action: String): Boolean =
        buttons.find { it.id == action }?.pressed ?: false

    override fun getTouchPosition(): Pair<Float, Float> =
        joystick.touchPosition
}

/** Виртуальный джойстик. */
data class VirtualJoystick(
    val baseX: Float,
    val baseY: Float,
    val radius: Float,
    var touchId: Int? = null,
    var touchX: Float = 0f,
    var touchY: Float = 0f
) {
    val currentVector: Vector2
        get() = if (touchId != null) {
            val dx = (touchX - baseX) / radius
            val dy = (touchY - baseY) / radius
            Vector2(dx.coerceIn(-1f, 1f), dy.coerceIn(-1f, 1f))
        } else Vector2(0f, 0f)

    val touchPosition: Pair<Float, Float>
        get() = Pair(touchX, touchY)
}

/** Кнопка на экране. */
data class TouchButton(
    val id: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    var pressed: Boolean = false
)
```

### MobileRenderer

```kotlin
/**
 * Мобильный рендерер.
 * Адаптивное разрешение, UI scale.
 */
class MobileRenderer(
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val uiScale: Float = 1.5f  // UI крупнее для тача
) : Renderer {
    override fun begin() {
        // Настройка viewport под экран
        setViewport(0f, 0f, screenWidth.toFloat(), screenHeight.toFloat())
    }

    override fun drawUI(ui: UIRenderer) {
        // Масштабировать UI
        pushMatrix()
        scale(uiScale, uiScale)
        ui.draw(this)
        popMatrix()
    }
}
```

### MobileScreen

```kotlin
/**
 * Мобильные экраны.
 * Адаптированные под тач.
 */
data class MobileGalaxyScreen(
    val galaxy: Galaxy,
    val input: MobileInput
) : Screen {
    override fun render() {
        // Крупные кнопки, swipe навигация
        drawGalaxyMap(galaxy)
        drawTouchControls(input)
    }

    override fun onTouch(x: Float, y: Float) {
        // Обработка тача
        if (isSystemButtonHit(x, y)) {
            navigateToSystem(x, y)
        }
    }
}
```

## Файлы

- `:oncraft-core/src/commonMain/.../game/` — общий движок
- `:oncraft-android/src/androidMain/.../` — Android
- `:oncraft-ios/src/iosMain/.../` — iOS
- `:mobile-input/src/.../MobileInput.kt`
- `:mobile-renderer/src/.../MobileRenderer.kt`
- `docs/TD-105-mobile.md`
