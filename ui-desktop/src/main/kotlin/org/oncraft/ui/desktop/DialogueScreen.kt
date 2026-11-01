package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.i18n.Messages

/**
 * Экран диалога с NPC.
 * Показывает текущий узел, варианты выбора, кнопки навигации.
 */
@Composable
fun DialogueScreen(
    dialogueTitle: String,
    currentNode: DialogueNode,
    availableChoices: List<DialogueChoice>,
    onChoiceClick: (choiceId: String) -> Unit,
    onClose: () -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Top
        ) {
            SoundButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text(messages.get("ui.close"))
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = dialogueTitle,
                color = Color(0xFFFFD54F),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(16.dp))
            if (currentNode.speaker.isNotBlank()) {
                Text(
                    text = currentNode.speaker,
                    color = Color(0xFF4FC3F7),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
            }
            Text(
                text = currentNode.text,
                color = Color(0xFFE0E0E0),
                fontSize = 14.sp
            )
            Spacer(Modifier.height(24.dp))
            if (availableChoices.isEmpty()) {
                Text(
                    text = messages.get("ui.dialogue_end"),
                    color = Color(0xFF9E9E9E),
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                SoundButton(
                    onClick = onClose,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(messages.get("ui.close"))
                }
            } else {
                availableChoices.forEach { choice ->
                    SoundButton(
                        onClick = { onChoiceClick(choice.id) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Text(choice.text, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
