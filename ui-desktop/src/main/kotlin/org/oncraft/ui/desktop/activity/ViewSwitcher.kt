package org.oncraft.ui.desktop.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.activity.model.PanelConfig
import org.oncraft.ui.desktop.SoundButton

/**
 * Переключатель панелей экрана квеста (ACTIVITY Фаза 4a, пункт 6).
 *
 * ## Зачем табы, а не фиксированные колонки
 *
 * В группе на 4 участника чат становится шумным: игрок хочет смотреть карту
 * или картинку, пока лог копится. Фиксированные три колонки этого не дают —
 * они всегда делят ширину поровну, независимо от того, что нужно сейчас.
 *
 * `ViewType.SINGLE` остаётся для квестов, где панель одна.
 *
 * ## Почему индекс, а не `PanelConfig.id`
 *
 * `id` в конфиге **необязателен** (дефолт пустая строка) — два панели без id
 * были бы неразличимы. Индекс уникален всегда, поэтому выбранный таб
 * живёт как `Int` и не требует валидации конфига в UI.
 *
 * @param panels панели из `ScreenConfig.panels` (или `variants[mode]`)
 * @param selectedTab индекс выбранной панели; вне диапазона → первая
 * @param onTabSelected колбэк клика по табу
 * @param content рендер панели; вызывается только для выбранной
 */
@Composable
fun ViewSwitcher(
    panels: List<PanelConfig>,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (PanelConfig) -> Unit,
) {
    if (panels.isEmpty()) {
        Text(
            "Нет панелей",
            color = Color(0xFF5C7C9E),
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            modifier = modifier.padding(16.dp),
        )
        return
    }

    // Панель могла исчезнуть при смене режима (solo ↔ group): индекс
    // приходит из состояния и может указывать за границу списка.
    //
    // Зажим именно к нулю, а не к `lastIndex`: при переходе на сокращённый
    // набор панелей игрок ожидает увидеть ПЕРВУЮ (основную) панель, а не
    // последнюю (обычно техничную — статы/инвентарь).
    val safeIndex = if (selectedTab in panels.indices) selectedTab else 0

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            panels.forEachIndexed { index, panel ->
                val isSelected = index == safeIndex
                // testTag на обёртке, а не на SoundButton: Material Button
                // вешает клик-семантику на свой внутренний узел, и тег на
                // внешнем modifier может оказаться не на том узле, который
                // принимает клик.
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier.testTag("panelTab:$index")
                ) {
                    SoundButton(
                        onClick = { onTabSelected(index) },
                    ) {
                        Text(
                            text = panel.tabTitle(),
                            color = if (isSelected) Color.White else Color(0xFF8FA6BF),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                // weight, а не fillMaxSize: внешний Column даёт ограниченную
                // высоту только через weight. С fillMaxSize внутри Column
                // панель получает бесконечный максимум и схлопывается в ноль
                // после того, как осядут анимации табов — контент пропадает.
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF0D111A), RoundedCornerShape(8.dp))
                .padding(12.dp),
        ) {
            content(panels[safeIndex])
        }
    }
}

/**
 * Подпись таба.
 *
 * Приоритет: явный `title` из конфига → человекочитаемое имя типа.
 * Пустой заголовок в JSON не должен давать пустую кнопку, на которую
 * невозможно нажать осмысленно.
 */
internal fun PanelConfig.tabTitle(): String = when {
    title.isNotBlank() -> title
    else -> when (type.name) {
        "CHAT" -> "Лог"
        "IMAGE" -> "Сцена"
        "MAP" -> "Карта"
        "INVENTORY" -> "Инвентарь"
        "STATS" -> "Статы"
        "TEXT" -> "Текст"
        else -> type.name
    }
}
