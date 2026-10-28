package org.oncraft.ui.desktop.world

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.activity.model.GroupActivity
import org.oncraft.ui.desktop.SoundButton

/**
 * ACTIVITY Фаза 4b: правая панель с переключателем «ЛИЧНОЕ / ОБЩЕЕ».
 *
 * ## Почему вкладка, а не отдельная панель
 *
 * Место справа уже занято статами. Вторая панель отняла бы его у текста
 * или у действий. Переключатель внутри той же панели — как табы
 * в `ViewSwitcher`.
 *
 * ## Почему в соло вкладок нет вовсе
 *
 * Общего у одинокого игрока не бывает, и кнопка «ОБЩЕЕ» вела бы в пустоту.
 * Поэтому переключатель появляется только при живой группе.
 *
 * @param group состояние группы; `null` — соло
 * @param personal содержимое вкладки «ЛИЧНОЕ» (статы и инвентарь)
 */
@Composable
fun GroupPanel(
    group: GroupActivity?,
    personal: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Ключ по наличию группы: при входе в кооп панель пересоздаётся,
    // а не остаётся с прошлым выбором вкладки.
    var sharedTab by remember(GroupPanelContent.shouldShowTabs(group)) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        if (GroupPanelContent.shouldShowTabs(group)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // `weight` доступен только в RowScope — поэтому вызов
                // остаётся внутри Row, а не вынесен в отдельную функцию.
                TabButton("ЛИЧНОЕ", active = !sharedTab) { sharedTab = false }
                TabButton("ОБЩЕЕ", active = sharedTab) { sharedTab = true }
            }
        }

        if (sharedTab) {
            val rows = GroupPanelContent.sharedRows(group)
            Column {
                if (rows.isEmpty()) {
                    Text("Общих данных пока нет", color = Color.Gray, fontSize = 12.sp)
                } else {
                    rows.forEach { (label, value) ->
                        Text(
                            label,
                            color = Color(0xFF7A8CA0),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            value,
                            color = Color(0xFFB0C4DE),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                }
            }
        } else {
            personal()
        }

        Spacer(Modifier.height(0.dp))
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TabButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    SoundButton(
        onClick = onClick,
        modifier = Modifier.weight(1f),
    ) {
        Text(
            label,
            color = if (active) Color(0xFFFFD54F) else Color(0xFF7A8CA0),
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier
                .background(
                    if (active) Color(0xFF1B2430) else Color.Transparent,
                    RoundedCornerShape(4.dp),
                )
                .padding(horizontal = 6.dp, vertical = 3.dp),
        )
    }
}
