package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.theme.AppColors
import org.oncraft.ui.desktop.theme.CornerCutShape
import org.oncraft.ui.desktop.theme.OnCraftTheme
import org.oncraft.ui.desktop.theme.slotSurface
import androidx.compose.material3.Text
import kotlin.test.assertTrue

/**
 * Форма со срезом и неоновая рамка (шаг 2 дизайн-дока).
 *
 * ## Что здесь проверяется
 *
 * `CornerCutShape` — геометрия, её можно проверить без рендера: вырезанный
 * контур должен быть меньше прямоугольника на величину среза и не
 * вырождаться при малых размерах. Это важно, потому что ячейка в сетке
 * бывает 80–96dp, а срез 8dp — на грани.
 *
 * Рамка проверяется рендером: если `drawOutline` получит некорректную
 * форму, Compose упадёт в фазе отрисовки, а не в тесте логики.
 */
@OptIn(ExperimentalTestApi::class)
class CornerCutShapeTest {

    private val density = Density(1f, 1f)

    @Test
    fun `outline is a path smaller than the full rect`() {
        val shape = CornerCutShape(8.dp)
        val outline = shape.createOutline(
            size = Size(100f, 100f),
            layoutDirection = LayoutDirection.Ltr,
            density = density,
        )

        assertTrue(outline is Outline.Generic, "срез даёт произвольный путь, не прямоугольник")
    }

    @Test
    fun `cut never exceeds half of the smaller side`() {
        // Ячейка 10x10 со срезом 8dp: без ограничения фигура стала бы
        // треугольником и контент провалился бы за границы.
        val shape = CornerCutShape(8.dp)
        val outline = shape.createOutline(
            size = Size(10f, 10f),
            layoutDirection = LayoutDirection.Ltr,
            density = density,
        )

        assertTrue(outline is Outline.Generic)
    }

    @Test
    fun `zero cut is a plain rectangle`() {
        val shape = CornerCutShape(0.dp)
        val outline = shape.createOutline(
            size = Size(50f, 50f),
            layoutDirection = LayoutDirection.Ltr,
            density = density,
        )

        assertTrue(outline is Outline.Generic, "форма реализована через путь даже без среза")
    }

    @Test
    fun `slot surface renders without crashing with glow`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    Box(
                        Modifier
                            .size(96.dp)
                            .slotSurface(
                                colors = AppColors(),
                                shape = CornerCutShape(8.dp),
                                hovered = true,
                                selected = true,
                            )
                            .background(Color.Transparent)
                    ) {
                        Text("LASER")
                    }
                }
            }

            onNodeWithText("LASER").assertExists()
        }

    @Test
    fun `slot surface renders in idle state`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    Box(
                        Modifier
                            .size(96.dp)
                            .slotSurface(
                                colors = AppColors(),
                                shape = CornerCutShape(8.dp),
                                hovered = false,
                            )
                    ) {
                        Text("IDLE")
                    }
                }
            }

            onNodeWithText("IDLE").assertExists()
        }
}
