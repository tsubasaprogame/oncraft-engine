package org.oncraft.ui.desktop.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Строка стата: подпись слева, значение справа (дизайн-док §3.1).
 *
 * @param hint короткая иконка-глиф; пока текстовый, пока нет SVG-набора
 * @param accent цвет значения, если стат нужно выделить (цена, урон)
 */
@Immutable
data class StatUi(
    val label: String,
    val value: String,
    val hint: String? = null,
    val accent: Color? = null,
)

/**
 * Группа статов: заголовок + строки.
 *
 * Нужна для корпусов: у них есть отдельный блок сопротивлений, который
 * семантически не равен прочим статам. Плоский список заставил бы либо
 * терять эту связь, либо придумывать вложенные `StatUi`.
 */
@Immutable
data class StatGroup(
    val title: String? = null,
    val stats: List<StatUi>,
)

/**
 * Сетка статов для тултипа.
 *
 * ## Почему группы, а не плоский список
 *
 * У модуля статы линейны: урон, масса, энергия. У корпуса — броня и слоты
 * линейны, а сопротивления по типам урона образуют отдельный блок: это не
 * «ещё три стата», это одна характеристика с тремя значениями. Плоский список
 * смешал бы их с массой, и связь потерялась бы.
 *
 * ## Почему не таблица
 *
 * `Row` с `weight` — проще и не требует измерения. Значения прижимаются
 * вправо, а благодаря `tnum` в типографике цифры не дёргаются при смене
 * разряда.
 */
@Composable
fun StatGrid(
    groups: List<StatGroup>,
    modifier: Modifier = Modifier,
) {
    val colors = appColors
    val typography = appTypography

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        groups.forEach { group ->
            if (group.title != null) {
                Text(
                    text = group.title,
                    style = typography.caption,
                    color = colors.neonDim,
                    modifier = Modifier.padding(top = 2.dp, bottom = 1.dp),
                )
            }
            group.stats.forEach { stat ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (stat.hint != null) {
                            Text(
                                text = stat.hint,
                                style = typography.caption,
                                color = colors.textLo,
                            )
                        }
                        Text(
                            text = stat.label,
                            style = typography.caption,
                            color = colors.textMid,
                        )
                    }
                    Text(
                        text = stat.value,
                        style = typography.statValue,
                        color = stat.accent ?: colors.textHi,
                    )
                }
            }
        }
    }
}
