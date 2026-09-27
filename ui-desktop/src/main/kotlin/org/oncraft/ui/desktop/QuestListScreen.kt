package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.i18n.Messages
import org.oncraft.quest.model.QuestMeta

@Composable
fun QuestListScreen(
    quests: List<QuestMeta>,
    onQuestClick: (fileName: String) -> Unit,
    onBack: () -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Top
        ) {
            SoundButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text(messages.get("ui.back"))
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = messages.get("ui.quest_list_title", quests.size),
                color = Color(0xFFFFD54F),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(16.dp))
            if (quests.isEmpty()) {
                Text(messages.get("ui.quest_list_empty"), color = Color(0xFF9E9E9E), fontSize = 13.sp)
            } else {
                quests.forEach { q ->
                    val faction = q.factionId
                    SoundButton(
                        onClick = { onQuestClick(q.fileName) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(q.title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            val sub = if (faction != null)
                                messages.get("ui.quest_list_item", faction, q.fileName)
                            else q.fileName
                            Text(sub, color = Color(0xFFB0C4DE), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
