package org.oncraft.ui.desktop.theme

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.oncraft.audio.AudioEngine

/**
 * Ячейка предмета (дизайн-док §2).
 *
 * ## Компонент «глупый» намеренно
 *
 * Он не знает, что это магазин. `price == null` — инвентарь, не рисуем цену.
 * `icon` — слот для голограммы, SVG или чего угодно: компонент не решает,
 * чем изображать предмет. Благодаря этому одна и та же ячейка работает
 * на трёх экранах: магазин, трюм, склад локации.
 *
 * ## Пять состояний
 *
 * `disabled` и `locked` разделены намеренно: первое — временное («не хватает
 * кредитов»), второе — правило («нужен корпус mk3»). Разные причины требуют
 * разных подсказок при наведении, и склеивать их в один флаг — значит потом
 * разбираться, почему нельзя купить.
 *
 * @param icon содержимое иконки; обычно `HologramIcon`
 * @param price `null` — цену не показывать (инвентарь)
 * @param disabled не хватает средств
 * @param locked заблокировано правилом (тир, репутация)
 * @param onHoverChange сообщает наружу о наведении — для тултипа
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ItemSlot(
    /**
     * Содержимое иконки. Получает флаг наведения — голограмма должна поворачиваться
     * только у слота под курсором и сама решает, что именно анимировать.
     */
    icon: @Composable (hovered: Boolean) -> Unit,
    label: String? = null,
    /**
     * Уникальный ключ для семантики и тестов.
     *
     * `label` для этого не годится: у всех корпусов он `HULL`, у любого
     * лазера — `LAS`. Без ключа два слота в сетке неразличимы для
     * автотестов и для скринридера.
     */
    semanticKey: String? = null,
    modifier: Modifier = Modifier,
    price: Long? = null,
    disabled: Boolean = false,
    locked: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit = {},
    /**
     * Подсказка, рисуемая при наведении.
     *
     * Живёт **внутри** слота: Popup берёт `anchorBounds` непосредственного
     * родителя, и только так тултип выезжает рядом с ячейкой. Если объявить
     * его в корне экрана, он якорится к (0,0).
     */
    tooltip: (@Composable () -> Unit)? = null,
    onHoverChange: (Boolean) -> Unit = {},
    size: Dp = 96.dp,
    cut: Dp = 8.dp,
) {
    val colors = appColors
    val typography = appTypography
    val shape = remember(cut) { CornerCutShape(cut) }

    // Hover живёт здесь, а не в состоянии экрана: иначе каждое движение
    // мыши пересобирало бы весь список из 24 ячеек.
    var hovered by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }

    val blocked = disabled || locked

    Box(
        // Порядок критичен: внешний modifier (от сетки) идёт первым, размер —
        // последним и жёсткий. aspectRatio после size давал обратный эффект:
        // ячейка растягивалась до ширины колонки, и слоты становились
        // гигантскими квадратами, выдавливая текст.
        modifier = modifier
            .then(Modifier.size(size))
            .slotSurface(
                colors = colors,
                shape = shape,
                hovered = hovered && !blocked,
                selected = selected,
                cut = cut,
            )
            // pointerMoveFilter в Compose Desktop для enter/exit ненадёжен,
            // используем onPointerEvent по типу события.
            .onPointerEvent(PointerEventType.Enter) {
                hovered = true
                // hover.wav в контенте нет — используем существующий click.
                // AudioEngine fail-safe: файла нет — просто тишина.
                AudioEngine.play("audio/ui/click.wav")
                onHoverChange(true)
            }
            .onPointerEvent(PointerEventType.Exit) {
                hovered = false
                onHoverChange(false)
            }
            .selectable(
                selected = selected,
                enabled = !blocked,
                interactionSource = interaction,
                indication = null,
                onClick = {
                    AudioEngine.play("audio/ui/click.wav")
                    onClick()
                },
            )
            .semantics {
                contentDescription = "item:${semanticKey ?: label}:${if (blocked) "blocked" else "ok"}"
            },
        contentAlignment = Alignment.Center,
    ) {
        // Иконка на всю ячейку — голограмма и есть фон слота.
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 5.dp)
                .alpha(if (blocked) 0.4f else 1f),
            contentAlignment = Alignment.Center,
        ) {
            icon(hovered)
        }

        // Текст накладывается поверх нижней части иконки, а не встаёт
        // в поток: иначе голограмма сжимается до трети слота.
        if (label != null || price != null) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .drawBehind {
                        // Градиент снизу вверх: резкая граница подложки
                        // читается как ещё одна рамка внутри слота.
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to colors.void.copy(alpha = 0.88f),
                            ),
                        )
                    }
                    .padding(top = 10.dp, bottom = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (label != null) {
                    Text(
                        text = label,
                        style = typography.caption,
                        color = when {
                            locked -> colors.danger
                            disabled -> colors.textLo
                            else -> colors.textMid
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (price != null) {
                    Text(
                        text = price.toString(),
                        style = typography.statValue,
                        // Красный — только для ошибок и запретов. «Не хватает денег»
                        // это не ошибка, а состояние: янтарный = можно взять,
                        // приглушённый = пока не по карману.
                        color = if (disabled) colors.textLo else colors.amber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Подсказка рендерится только при наведении и только внутри слота:
        // только так Popup получает anchorBounds самой ячейки.
        if (hovered && !blocked && tooltip != null) {
            tooltip()
        }
    }
}
