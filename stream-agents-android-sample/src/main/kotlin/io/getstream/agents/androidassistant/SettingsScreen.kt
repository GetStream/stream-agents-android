/*
 * Copyright (c) 2014-2026 Stream.io Inc. All rights reserved.
 *
 * Licensed under the Stream License;
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://github.com/GetStream/stream-agents-android/blob/main/LICENSE
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Compose UI functions use PascalCase.
@file:Suppress("FunctionNaming")

package io.getstream.agents.androidassistant

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.voice.VoiceSignaling

/** Juno's reply, voice and brand settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(chat: ChatViewModel, onBack: () -> Unit) {
    val brands = chat.brand
    val brand by brands.collectAsStateWithLifecycle()
    val onBrand = chat::chooseBrand
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Text(
                "Reply format",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            )
            Text(
                "How the agent writes its replies, from the next new conversation.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            chat.ReplySettings()
            Text(
                "Brand",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            )
            Column(Modifier.selectableGroup()) {
                Brand.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier.fillMaxWidth()
                                .selectable(
                                    selected = option == brand,
                                    onClick = { onBrand(option) },
                                    role = Role.RadioButton,
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Box(
                            Modifier.size(size = 28.dp)
                                .clip(RoundedCornerShape(option.cornerRadius / 2))
                                .background(option.accent)
                        )
                        Column(Modifier.weight(1f).padding(start = 16.dp)) {
                            Text(option.title, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                option.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (option == brand) {
                            Icon(Icons.Filled.Check, null, tint = option.accent)
                        }
                    }
                }
            }
            Text(
                "The accent and corners the agent's UI wears, in every conversation, straight away.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun ChatViewModel.ReplySettings() {
    val selected by replyFormat.collectAsStateWithLifecycle()
    val isInteractive by interactiveUi.collectAsStateWithLifecycle()
    val signaling by voiceSignaling.collectAsStateWithLifecycle()
    val formats = ReplyFormat.entries
    Column(Modifier.selectableGroup().padding(top = 8.dp)) {
        formats.forEach { option ->
            val row =
                Modifier.fillMaxWidth()
                    .selectable(
                        selected = option == selected,
                        onClick = { chooseReplyFormat(option) },
                        role = Role.RadioButton,
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = row) {
                RadioButton(selected = option == selected, onClick = null)
                Text(
                    option.title,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
        }
    }
    val interactiveDescription =
        "Off leaves the UI instructions out of this phone's new conversations, " +
            "so the agent is expected to answer in text."
    SettingsSwitch(
        title = "Interactive UI",
        description = interactiveDescription,
        checked = isInteractive,
        onChange = this::chooseInteractiveUi,
    )
    SettingsSwitch(
        title = "Piccolo signaling",
        description = "Use Piccolo for the next voice call. Turn off to use WebRTC.",
        checked = signaling == VoiceSignaling.Piccolo,
        onChange = this::usePiccolo,
    )
}

@Composable
private fun SettingsSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val row =
        Modifier.fillMaxWidth()
            .toggleable(value = checked, onValueChange = onChange, role = Role.Switch)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = row) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
