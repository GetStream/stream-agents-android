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

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.ui.currentStreamAITokens

/**
 * The dialog that asks for the microphone before a call, over a scrim: [title], why the agent needs
 * it, and "Continue" and "Not now". Show it before opening the call screen while the microphone is
 * not granted, and ask the system for it on [onContinue]. "Not now", Back and a tap on the scrim
 * call [onDismiss]. [rememberVoicePermissionRequest] does all of that.
 *
 * @param title "Talk to Assistant" unless given; name the agent here.
 */
@Composable
public fun VoicePermissionDialog(
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String =
        stringResource(
            R.string.stream_ai_voice_permission_title,
            stringResource(R.string.stream_ai_voice_title_default),
        ),
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // The scrim below is the dialog's own, in the design's colour, in place of the window's
        // dim.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }

        val tokens = currentStreamAITokens()
        val currentOnDismiss by rememberUpdatedState(onDismiss)
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(
                modifier =
                    Modifier.matchParentSize().background(tokens.scrim).pointerInput(Unit) {
                        detectTapGestures { currentOnDismiss() }
                    }
            )
            VoicePermissionCard(
                title = title,
                onContinue = onContinue,
                onDismiss = onDismiss,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun VoicePermissionCard(
    title: String,
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = currentStreamAITokens()
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val shadows = if (dark) VoiceDialogShadowsDark else VoiceDialogShadowsLight

    Column(
        modifier =
            modifier
                .width(306.dp)
                .dropShadow(shape = VoiceDialogShape, shadow = shadows[2])
                .dropShadow(shape = VoiceDialogShape, shadow = shadows[1])
                .dropShadow(shape = VoiceDialogShape, shadow = shadows[0])
                .clip(VoiceDialogShape)
                .background(tokens.backgroundElevation1)
                // Taps on the card land on it, not on the scrim under it.
                .pointerInput(Unit) {}
                .semantics { paneTitle = title }
                // Taller than the screen at a large font size in landscape: scroll to the buttons.
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, top = 32.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                painter = painterResource(R.drawable.stream_agents_ic_voice),
                contentDescription = null,
                tint = tokens.textTertiary,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = title,
                style = voiceBodyStyle(FontWeight.SemiBold),
                color = tokens.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 16.dp).semantics { heading() },
            )
            Text(
                text = stringResource(R.string.stream_ai_voice_permission_body),
                style = voiceCaptionStyle(),
                color = tokens.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VoicePrimaryPillButton(
                text = stringResource(R.string.stream_ai_voice_permission_continue),
                onClick = onContinue,
                height = VoiceDialogButtonHeight,
                modifier = Modifier.fillMaxWidth(),
            )
            VoiceOutlinePillButton(
                text = stringResource(R.string.stream_ai_voice_permission_not_now),
                onClick = onDismiss,
                height = VoiceDialogButtonHeight,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Returns what to call before opening the call screen. With the microphone granted it calls
 * [onGranted] at once; otherwise it shows [VoicePermissionDialog], and Continue asks the system.
 * Not now, or a refusal, calls [onDenied]. Android can't tell "never asked" from "refused once", so
 * the dialog shows whenever the permission is not granted; once the system stops asking, Continue
 * ends in [onDenied] straight away.
 *
 * `VoiceScreen` still asks for the microphone itself when a call starts without it.
 *
 * @param title The dialog's title, "Talk to Assistant" unless given.
 */
@Composable
public fun rememberVoicePermissionRequest(
    onGranted: () -> Unit,
    onDenied: () -> Unit = {},
    title: String =
        stringResource(
            R.string.stream_ai_voice_permission_title,
            stringResource(R.string.stream_ai_voice_title_default),
        ),
): () -> Unit {
    val context = LocalContext.current
    val currentOnGranted by rememberUpdatedState(onGranted)
    val currentOnDenied by rememberUpdatedState(onDenied)
    var showDialog by rememberSaveable { mutableStateOf(false) }

    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) currentOnGranted() else currentOnDenied()
        }

    if (showDialog) {
        VoicePermissionDialog(
            onContinue = {
                showDialog = false
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onDismiss = {
                showDialog = false
                currentOnDenied()
            },
            title = title,
        )
    }

    return remember(context) {
        { if (context.hasMicrophone()) currentOnGranted() else showDialog = true }
    }
}

private fun Context.hasMicrophone(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

private val VoiceDialogShape = RoundedCornerShape(32.dp)

private val VoiceDialogButtonHeight = 48.dp

/** Elevation 4: a 1 dp ring over two soft drops. */
private val VoiceDialogShadowsLight =
    listOf(
        Shadow(radius = 0.dp, spread = 1.dp, color = Color(0x0D000000)),
        Shadow(radius = 12.dp, color = Color(0x29000000), offset = DpOffset(0.dp, 6.dp)),
        Shadow(radius = 32.dp, color = Color(0x1F000000), offset = DpOffset(0.dp, 20.dp)),
    )

private val VoiceDialogShadowsDark =
    listOf(
        Shadow(radius = 0.dp, spread = 1.dp, color = Color(0x40FFFFFF)),
        Shadow(radius = 12.dp, color = Color(0x47000000), offset = DpOffset(0.dp, 6.dp)),
        Shadow(radius = 32.dp, color = Color(0x29000000), offset = DpOffset(0.dp, 20.dp)),
    )
