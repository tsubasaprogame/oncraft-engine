# TD-106: Веб-клиент

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — условно, только если будет спрос.

**Приоритет:** 🟣 (условно, только если будет спрос)
**Оценка:** 1-2 месяца

## Суть

`:ui-web` на Kotlin/JS. Ядро то же.

Браузерная игра — низкий порог входа.

## Решение

### Архитектура

```
:oncraft-web          — веб-клиент
:ui-web               — веб UI (Compose for Web)
```

### WebGame

```kotlin
/**
 * Веб-версия игры.
 * Компоненты общие с десктопом, рендеринг через Canvas.
 */
class WebGame(
    canvas: HTMLCanvasElement,
    private val webInput: WebInput,
    private val webRenderer: WebRenderer
) : Game(canvas) {
    override fun init() {
        // Инициализация ядра
        bootstrap(args = emptyArray())
    }

    override fun render() {
        webRenderer.begin()
        currentScreen?.render(webRenderer)
        webRenderer.end()
    }

    override fun update(dt: Float) {
        currentScreen?.update(dt)
    }
}
```

### WebInput

```kotlin
/**
 * Веб-ввод (мышь + клавиатура).
 */
class WebInput(
    private val canvas: HTMLCanvasElement
) : InputProvider {
    private var mouseX: Float = 0f
    private var mouseY: Float = 0f
    private var mousePressed: Boolean = false
    private var keysPressed: MutableSet<Int> = mutableSetOf()

    init {
        // Обработчики событий
        canvas.addEventListener("mousemove") { event ->
            val jsEvent = event as dynamic
            mouseX = jsEvent.offsetX.toFloat()
            mouseY = jsEvent.offsetY.toFloat()
        }

        canvas.addEventListener("mousedown") { event ->
            mousePressed = true
        }

        canvas.addEventListener("mouseup") { event ->
            mousePressed = false
        }

        canvas.addEventListener("keydown") { event ->
            val jsEvent = event as dynamic
            keysPressed.add(jsEvent.keyCode)
        }

        canvas.addEventListener("keyup") { event ->
            val jsEvent = event as dynamic
            keysPressed.remove(jsEvent.keyCode)
        }
    }

    override fun getMousePosition(): Pair<Float, Float> = Pair(mouseX, mouseY)
    override fun isMousePressed(): Boolean = mousePressed
    override fun isKeyPressed(keyCode: Int): Boolean = keysPressed.contains(keyCode)
}
```

### WebRenderer

```kotlin
/**
 * Веб-рендерер.
 * Canvas 2D context.
 */
class WebRenderer(
    private val canvas: HTMLCanvasElement,
    private val ctx: CanvasRenderingContext2D
) : Renderer {
    override fun begin() {
        ctx.clearRect(0, 0, canvas.width, canvas.height)
    }

    override fun drawRect(x: Float, y: Float, w: Float, h: Float, color: Color) {
        ctx.fillStyle = color.toCssString()
        ctx.fillRect(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble())
    }

    override fun drawText(text: String, x: Float, y: Float, fontSize: Int, color: Color) {
        ctx.font = "${fontSize}px Arial"
        ctx.fillStyle = color.toCssString()
        ctx.fillText(text, x.toDouble(), y.toDouble())
    }

    override fun drawImage(image: Image, x: Float, y: Float, w: Float, h: Float) {
        ctx.drawImage(image.htmlImage, x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble())
    }
}
```

### WebScreen

```kotlin
/**
 * Веб-экран галактики.
 */
data class WebGalaxyScreen(
    val galaxy: Galaxy,
    val input: WebInput
) : Screen {
    override fun render(renderer: Renderer) {
        renderer.drawText("Galaxy Map", 10f, 30f, 24, Color.WHITE)
        drawGalaxyMap(galaxy, renderer)
        drawMiniMap(renderer)
    }

    override fun update(dt: Float) {
        // Обновление состояния
    }

    override fun onMouseClick(x: Float, y: Float) {
        // Обработка клика
        val system = findSystemAt(x, y)
        system?.let { navigateToSystem(it) }
    }
}
```

### WebBootstrap

```kotlin
/**
 * Точка входа для веб-версии.
 */
fun main() {
    val canvas = document.getElementById("game-canvas") as HTMLCanvasElement
    val ctx = canvas.getContext("2d") as CanvasRenderingContext2D

    val input = WebInput(canvas)
    val renderer = WebRenderer(canvas, ctx)

    val game = WebGame(canvas, input, renderer)
    game.init()

    // Game loop
    fun gameLoop() {
        game.update(1f / 60f)
        game.render()
        requestAnimationFrame(::gameLoop)
    }
    gameLoop()
}
```

## Файлы

- `:ui-web/src/.../WebGame.kt`
- `:ui-web/src/.../WebInput.kt`
- `:ui-web/src/.../WebRenderer.kt`
- `:ui-web/src/.../WebGalaxyScreen.kt`
- `:ui-web/src/index.html`
- `docs/TD-106-web-client.md`
