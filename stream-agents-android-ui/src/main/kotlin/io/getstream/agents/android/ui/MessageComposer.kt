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

@file:Suppress("MagicNumber")
@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.core.InternalAgentsApi
import java.util.Locale
import kotlin.math.min
import kotlinx.coroutines.delay

/**
 * AI message composer drawn as one rounded field: queued photos at its top, the text, and the
 * attach, dictation and send/stop controls. It is one row while idle and gives the text a row of
 * its own once focused or filled. While dictating it is one row with a live waveform of the voice,
 * then a transcribing state until the final text lands.
 *
 * [trailingActions] show only while there is no send or stop button: once there is something to
 * send, or while a reply is generating, that button takes their place.
 *
 * While this device is on a call on the conversation (`session.activeCall`), the call has the
 * microphone: dictation shows disabled, and one under way stops as its stop button would, so what
 * was heard still lands.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
public fun MessageComposer(
    state: AgentSessionState,
    modifier: Modifier = Modifier,
    placeholder: String = stringResource(R.string.stream_ai_composer_placeholder),
    enableAttachments: Boolean = true,
    enableVoiceDictation: Boolean = true,
    leadingActions: (@Composable RowScope.() -> Unit)? = null,
    trailingActions: (@Composable RowScope.() -> Unit)? = null,
) {
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    val status by state.status.collectAsStateWithLifecycle()
    val isBusy = status.isBusy
    val onCall = rememberActiveCall(state).value != null

    var draft by rememberSaveable { mutableStateOf("") }
    var attachedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var dictation by remember { mutableStateOf(DictationMode.Off) }
    val isListening = dictation == DictationMode.Listening
    val dictating = dictation != DictationMode.Off
    val dictationLevels = remember { DictationLevels(DictationLevelCapacity) }
    var latestLevel by remember { mutableFloatStateOf(0f) }
    val levelTick = remember { mutableIntStateOf(0) }
    val focusManager = LocalFocusManager.current
    var dictationPrefix by remember { mutableStateOf("") }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    val canSend = draft.isNotBlank() || attachedUris.isNotEmpty()

    val dictationAvailable =
        remember(context, isPreview) {
            !isPreview &&
                runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
        }

    val remainingAttachments = MaxAttachments - attachedUris.size
    val photoPicker =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.PickVisualMedia()) {
            uri ->
            attachedUris = mergeAttachments(attachedUris, listOfNotNull(uri), MaxAttachments)
        }
    val multiPhotoPicker =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickMultipleVisualMedia(MaxAttachments)
        ) { uris ->
            attachedUris = mergeAttachments(attachedUris, uris, MaxAttachments)
        }

    fun pickPhotos() {
        // The multi-picker needs a limit of at least 2, so the last free slot uses the single one.
        if (remainingAttachments >= 2) {
            multiPhotoPicker.launch(
                PickVisualMediaRequest(
                    mediaType = ActivityResultContracts.PickVisualMedia.ImageOnly,
                    maxItems = remainingAttachments,
                )
            )
        } else if (remainingAttachments == 1) {
            photoPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
    }

    // Stops hearing; what was said still lands as the final result, after the transcribing state.
    fun stopDictation() {
        if (dictation == DictationMode.Listening) dictation = DictationMode.Transcribing
        runCatching { speechRecognizer?.stopListening() }
    }

    // Drops the dictation and puts back the text from before it.
    fun cancelDictation() {
        runCatching { speechRecognizer?.cancel() }
        dictation = DictationMode.Off
        draft = dictationPrefix
    }

    fun appendDictated(prefix: String, spoken: String): String {
        val clean = spoken.trim()
        if (clean.isEmpty()) return prefix
        return if (prefix.isBlank()) clean else "${prefix.trimEnd()} $clean"
    }

    val currentDraft by rememberUpdatedState(draft)

    fun startDictation() {
        // A permission granted after a call started finds the microphone taken.
        if (!dictationAvailable || onCall) return
        val recognizer =
            speechRecognizer
                ?: runCatching {
                        SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                    }
                    .getOrNull()
                    ?.also { created ->
                        created.setRecognitionListener(
                            object : RecognitionListener {
                                override fun onReadyForSpeech(params: Bundle?) = Unit

                                override fun onBeginningOfSpeech() = Unit

                                override fun onRmsChanged(rmsdB: Float) {
                                    latestLevel = dictationLevel(rmsdB)
                                }

                                override fun onBufferReceived(buffer: ByteArray?) = Unit

                                override fun onEndOfSpeech() {
                                    if (dictation == DictationMode.Listening) {
                                        dictation = DictationMode.Transcribing
                                    }
                                }

                                override fun onError(error: Int) {
                                    dictation = DictationMode.Off
                                }

                                override fun onPartialResults(partialResults: Bundle?) {
                                    // A cancelled or sent dictation keeps the field as it left it.
                                    if (dictation == DictationMode.Off) return
                                    val spoken =
                                        partialResults
                                            ?.getStringArrayList(
                                                SpeechRecognizer.RESULTS_RECOGNITION
                                            )
                                            ?.firstOrNull()
                                            .orEmpty()
                                    if (spoken.isNotBlank()) {
                                        draft = appendDictated(dictationPrefix, spoken)
                                    }
                                }

                                override fun onResults(results: Bundle?) {
                                    if (dictation == DictationMode.Off) return
                                    dictation = DictationMode.Off
                                    val spoken =
                                        results
                                            ?.getStringArrayList(
                                                SpeechRecognizer.RESULTS_RECOGNITION
                                            )
                                            ?.firstOrNull()
                                            .orEmpty()
                                    if (spoken.isNotBlank()) {
                                        draft = appendDictated(dictationPrefix, spoken)
                                    }
                                }

                                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                            }
                        )
                        speechRecognizer = created
                    }
                ?: return

        dictationPrefix = currentDraft
        val intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
        val started =
            runCatching {
                    recognizer.startListening(intent)
                    true
                }
                .getOrDefault(false)
        dictation = if (started) DictationMode.Listening else DictationMode.Off
        if (started) {
            dictationLevels.clear()
            latestLevel = 0f
            focusManager.clearFocus()
        }
    }

    val requestAudioPermission =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.RequestPermission()) {
            granted ->
            if (granted) startDictation()
        }

    fun toggleDictation() {
        if (dictation != DictationMode.Off) {
            stopDictation()
            return
        }
        val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        if (granted) {
            startDictation()
        } else {
            requestAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // A call takes the microphone, so it ends a dictation the way its stop button does.
    LaunchedEffect(onCall) {
        if (onCall && dictation == DictationMode.Listening) stopDictation()
    }

    // One bar per tick, whatever pace the recognizer reports levels at.
    LaunchedEffect(isListening) {
        if (!isListening) return@LaunchedEffect
        while (true) {
            delay(DictationBarMillis)
            dictationLevels.push(latestLevel)
            levelTick.intValue++
        }
    }

    // Some recognizers never deliver a final result after stopping; give up waiting for it.
    LaunchedEffect(dictation) {
        if (dictation != DictationMode.Transcribing) return@LaunchedEffect
        delay(TranscribingTimeoutMillis)
        runCatching { speechRecognizer?.cancel() }
        dictation = DictationMode.Off
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
    }

    fun submit() {
        // Sending ends a dictation with what it heard so far.
        if (dictation != DictationMode.Off) {
            runCatching { speechRecognizer?.cancel() }
            dictation = DictationMode.Off
        }
        val textToSend = draft.trim()
        val attachmentsToSend = attachedUris
        if (textToSend.isEmpty() && attachmentsToSend.isEmpty()) return
        draft = ""
        attachedUris = emptyList()
        state.createResponse(textToSend, attachmentsToSend)
    }

    // Send while listening: sends what was heard so far, or with nothing heard yet just stops
    // listening. Text typed before dictation alone doesn't count as heard.
    fun sendWhileDictating() {
        val heard = draft.isNotBlank() && draft.trim() != dictationPrefix.trim()
        if (heard) submit() else stopDictation()
    }

    val tokens = streamAITokens()
    val shape = LocalStreamAIShapes.current.composer
    val textStyle = StreamAIType.body.copy(color = tokens.textPrimary)
    val placeholderStyle = StreamAIType.body
    val focusRequester = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }
    // Hiding the keyboard (Back) leaves the field; showing it never does.
    val imeVisible by rememberUpdatedState(WindowInsets.isImeVisible)
    LaunchedEffect(focusManager) {
        var wasVisible = imeVisible
        snapshotFlow { imeVisible }
            .collect { visible ->
                if (wasVisible && !visible && isFocused) focusManager.clearFocus()
                wasVisible = visible
            }
    }
    val stacked = !dictating && (isFocused || draft.isNotEmpty() || attachedUris.isNotEmpty())
    val contentScroll = rememberScrollState()
    // New photos scroll a long draft back to the top, where they show.
    var photoCount by remember { mutableIntStateOf(attachedUris.size) }
    LaunchedEffect(attachedUris.size) {
        if (attachedUris.size > photoCount) contentScroll.animateScrollTo(0)
        photoCount = attachedUris.size
    }
    // The field edits a value with a selection, so the caret can be kept in view; text set
    // elsewhere (dictation, sending, a picked suggestion) puts the caret at its end.
    var fieldValue by remember { mutableStateOf(TextFieldValue(draft)) }
    val shownValue =
        if (fieldValue.text == draft) fieldValue
        else TextFieldValue(draft, selection = TextRange(draft.length))
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val caretInView = remember { BringIntoViewRequester() }
    LaunchedEffect(shownValue.selection, textLayout, isFocused) {
        val layout = textLayout ?: return@LaunchedEffect
        if (!isFocused) return@LaunchedEffect
        val caret = shownValue.selection.end.coerceIn(0, layout.layoutInput.text.length)
        caretInView.bringIntoView(layout.getCursorRect(caret))
    }
    LocalComposerLink.current?.let { link ->
        ComposerLinkEffect(link, draft, { draft = it }, focusRequester, isFocused, dictating)
    }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .composerOuterPadding()
                .dropShadow(
                    shape = shape,
                    shadow =
                        Shadow(
                            radius = 12.dp,
                            color = tokens.shadowElevation3,
                            offset = DpOffset(0.dp, 4.dp),
                        ),
                )
                .dropShadow(
                    shape = shape,
                    shadow =
                        Shadow(
                            radius = 6.dp,
                            color = tokens.shadowElevation3Ambient,
                            offset = DpOffset(0.dp, 2.dp),
                        ),
                )
                .clip(shape)
                .background(tokens.backgroundElevation1)
                .border(1.dp, tokens.borderDefault, shape)
    ) {
        Layout(
            modifier =
                Modifier.fillMaxWidth()
                    .then(
                        if (stacked || dictating) {
                            Modifier
                        } else {
                            Modifier.pointerInput(Unit) {
                                detectTapGestures { focusRequester.requestFocus() }
                            }
                        }
                    ),
            content = {
                Row(
                    modifier = Modifier.layoutId(ComposerSlot.Leading),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (dictating) {
                        ComposerIconButton(
                            onClick = ::cancelDictation,
                            icon = ImageVector.vectorResource(R.drawable.stream_ai_ic_xmark),
                            contentDescription =
                                stringResource(R.string.stream_ai_composer_cancel_dictation),
                            containerColor = tokens.buttonSecondaryBackground,
                            contentColor = tokens.textPrimary,
                        )
                    } else if (leadingActions != null) {
                        leadingActions()
                    } else if (enableAttachments) {
                        ComposerActionCircle(
                            onClick = { pickPhotos() },
                            enabled = remainingAttachments > 0,
                            containerColor = Color.Transparent,
                            contentColor = tokens.textPrimary,
                        ) {
                            Icon(
                                imageVector =
                                    ImageVector.vectorResource(R.drawable.stream_ai_ic_plus),
                                contentDescription =
                                    stringResource(R.string.stream_ai_composer_attach_photo),
                                tint =
                                    if (remainingAttachments <= 0) {
                                        tokens.textPrimary.copy(alpha = 0.38f)
                                    } else {
                                        tokens.textPrimary
                                    },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                // The photos and the text scroll together once they outgrow the cap, clipped
                // inside the vertical padding rather than at the field's edge.
                val hasPhotos = attachedUris.isNotEmpty()
                Column(
                    modifier =
                        Modifier.layoutId(ComposerSlot.Content)
                            .heightIn(max = 124.dp)
                            .padding(
                                top =
                                    when {
                                        !stacked -> 0.dp
                                        hasPhotos -> 8.dp
                                        else -> 14.dp
                                    },
                                bottom = if (stacked) 2.dp else 0.dp,
                            )
                            .then(
                                // Scrolled photos clip where the text does, 6dp further in.
                                if (hasPhotos) {
                                    Modifier.drawWithContent {
                                        val inset = min(contentScroll.value.toFloat(), 6.dp.toPx())
                                        clipRect(top = inset) { this@drawWithContent.drawContent() }
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .verticalScroll(contentScroll)
                ) {
                    if (hasPhotos) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(start = 8.dp, end = 8.dp),
                        ) {
                            items(items = attachedUris, key = { it.toString() }) { uri ->
                                QueuedAttachmentThumbnail(
                                    uri = uri,
                                    onRemove = {
                                        attachedUris = attachedUris.filterNot { it == uri }
                                    },
                                )
                            }
                        }
                    }
                    BasicTextField(
                        value = shownValue,
                        onValueChange = {
                            fieldValue = it
                            draft = it.text
                        },
                        onTextLayout = { textLayout = it },
                        modifier =
                            Modifier.fillMaxWidth()
                                .then(
                                    if (stacked) {
                                        Modifier.padding(
                                            start = 16.dp,
                                            end = 16.dp,
                                            top = if (hasPhotos) 14.dp else 0.dp,
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .bringIntoViewRequester(caretInView)
                                .focusRequester(focusRequester)
                                .onFocusChanged { isFocused = it.isFocused },
                        textStyle = textStyle,
                        cursorBrush = SolidColor(tokens.accent),
                        keyboardOptions =
                            KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Send,
                            ),
                        keyboardActions =
                            KeyboardActions(onSend = { if (!isBusy && canSend) submit() }),
                        decorationBox = { innerTextField ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (draft.isEmpty()) {
                                    Text(
                                        text = placeholder,
                                        style = placeholderStyle,
                                        color = tokens.textTertiary,
                                        maxLines = 1,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                }

                if (dictating) {
                    Box(
                        modifier = Modifier.layoutId(ComposerSlot.Dictation),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isListening) {
                            DictationWaveform(
                                levels = dictationLevels,
                                tick = { levelTick.intValue },
                                contentDescription =
                                    stringResource(R.string.stream_ai_composer_listening),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = tokens.spinnerArc,
                                    strokeWidth = 2.dp,
                                    trackColor = tokens.borderDefault,
                                )
                                Text(
                                    text = stringResource(R.string.stream_ai_composer_transcribing),
                                    style = StreamAIType.body,
                                    color = tokens.textTertiary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.layoutId(ComposerSlot.Actions),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (dictation) {
                        DictationMode.Transcribing -> {
                            if (isBusy) {
                                ComposerIconButton(
                                    onClick = { state.interrupt() },
                                    icon =
                                        ImageVector.vectorResource(
                                            R.drawable.stream_ai_ic_recording_stop_fill
                                        ),
                                    contentDescription =
                                        stringResource(R.string.stream_ai_composer_stop_generating),
                                    containerColor = tokens.accent,
                                    contentColor = tokens.textOnAccent,
                                )
                            } else {
                                // Nothing to send until the final result lands.
                                ComposerIconButton(
                                    onClick = {},
                                    icon =
                                        ImageVector.vectorResource(
                                            R.drawable.stream_ai_ic_arrow_up
                                        ),
                                    contentDescription =
                                        stringResource(R.string.stream_ai_composer_send_message),
                                    containerColor = tokens.disabledBackground,
                                    contentColor = tokens.textDisabled,
                                    enabled = false,
                                )
                            }
                        }
                        DictationMode.Listening -> {
                            ComposerIconButton(
                                onClick = ::stopDictation,
                                icon =
                                    ImageVector.vectorResource(
                                        R.drawable.stream_ai_ic_recording_stop_fill
                                    ),
                                contentDescription =
                                    stringResource(R.string.stream_ai_composer_stop_dictation),
                                containerColor = tokens.buttonSecondaryBackground,
                                contentColor = tokens.textPrimary,
                            )
                            if (isBusy) {
                                ComposerIconButton(
                                    onClick = { state.interrupt() },
                                    icon =
                                        ImageVector.vectorResource(
                                            R.drawable.stream_ai_ic_recording_stop_fill
                                        ),
                                    contentDescription =
                                        stringResource(R.string.stream_ai_composer_stop_generating),
                                    containerColor = tokens.accent,
                                    contentColor = tokens.textOnAccent,
                                )
                            } else {
                                ComposerIconButton(
                                    onClick = ::sendWhileDictating,
                                    icon =
                                        ImageVector.vectorResource(
                                            R.drawable.stream_ai_ic_arrow_up
                                        ),
                                    contentDescription =
                                        stringResource(R.string.stream_ai_composer_send_message),
                                    containerColor = tokens.accent,
                                    contentColor = tokens.textOnAccent,
                                )
                            }
                        }
                        DictationMode.Off -> {
                            if (enableVoiceDictation && dictationAvailable) {
                                ComposerIconButton(
                                    onClick = ::toggleDictation,
                                    icon =
                                        ImageVector.vectorResource(R.drawable.stream_ai_ic_voice),
                                    contentDescription =
                                        stringResource(R.string.stream_ai_composer_voice_dictation),
                                    containerColor = Color.Transparent,
                                    contentColor =
                                        if (onCall) tokens.textDisabled else tokens.textPrimary,
                                    enabled = !onCall,
                                )
                            }

                            when {
                                isBusy ->
                                    ComposerIconButton(
                                        onClick = { state.interrupt() },
                                        icon =
                                            ImageVector.vectorResource(
                                                R.drawable.stream_ai_ic_recording_stop_fill
                                            ),
                                        contentDescription =
                                            stringResource(
                                                R.string.stream_ai_composer_stop_generating
                                            ),
                                        containerColor = tokens.accent,
                                        contentColor = tokens.textOnAccent,
                                    )
                                canSend ->
                                    ComposerIconButton(
                                        onClick = ::submit,
                                        icon =
                                            ImageVector.vectorResource(
                                                R.drawable.stream_ai_ic_arrow_up
                                            ),
                                        contentDescription =
                                            stringResource(
                                                R.string.stream_ai_composer_send_message
                                            ),
                                        containerColor = tokens.accent,
                                        contentColor = tokens.textOnAccent,
                                    )
                                else -> trailingActions?.invoke(this)
                            }
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            measureComposerRows(measurables, constraints, stacked, dictating)
        }
    }
}

/** The children of the composer field's [Layout]. */
private enum class ComposerSlot {
    Leading,
    Content,
    Dictation,
    Actions,
}

/** Where a dictation is: off, hearing the voice, or waiting for the final text after it. */
private enum class DictationMode {
    Off,
    Listening,
    Transcribing,
}

/** A [ComposerActionCircle] holding one 20 dp icon. */
@Composable
private fun ComposerIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean = true,
) {
    ComposerActionCircle(
        onClick = onClick,
        containerColor = containerColor,
        contentColor = contentColor,
        enabled = enabled,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * One row while [stacked] is false: leading, text, actions. Otherwise the content (photos and text,
 * which pads itself) spans the field above a row holding the leading and the actions. The text
 * field is the same child in both, so it keeps focus and the keyboard.
 */
private fun MeasureScope.measureComposerRows(
    measurables: List<Measurable>,
    constraints: Constraints,
    stacked: Boolean,
    dictating: Boolean,
): MeasureResult {
    val width = constraints.maxWidth
    val gutter = 8.dp.roundToPx()
    val textInset = 16.dp.roundToPx()
    val rowHeight = 48.dp.roundToPx()
    val loose = constraints.copy(minWidth = 0, minHeight = 0)

    val leading = measurables.first { it.layoutId == ComposerSlot.Leading }.measure(loose)
    val actions = measurables.first { it.layoutId == ComposerSlot.Actions }.measure(loose)
    val text = measurables.first { it.layoutId == ComposerSlot.Content }

    // An empty slot still leaves the text's inset from the edge.
    val leadingSpan = if (leading.width == 0) textInset else gutter + leading.width + gutter
    val actionsSpan = if (actions.width == 0) textInset else actions.width + gutter

    if (dictating) return measureDictationRow(measurables, width, leading, actions)

    // Too short for two rows (landscape with the keyboard up): stay on one row.
    val bounded = constraints.hasBoundedHeight
    return if (stacked && (!bounded || constraints.maxHeight >= 2 * rowHeight)) {
        val textMax = if (bounded) constraints.maxHeight - rowHeight else Constraints.Infinity
        val textPlaceable = text.measure(Constraints(width, width, 0, textMax))
        val rowTop = textPlaceable.height
        layout(width, rowTop + rowHeight) {
            textPlaceable.placeRelative(0, 0)
            leading.placeRelative(gutter, rowTop + (rowHeight - leading.height) / 2)
            actions.placeRelative(
                width - gutter - actions.width,
                rowTop + (rowHeight - actions.height) / 2,
            )
        }
    } else {
        val textWidth = (width - leadingSpan - actionsSpan).coerceAtLeast(0)
        val textPlaceable =
            text.measure(Constraints(textWidth, textWidth, 0, constraints.maxHeight))
        val height = maxOf(rowHeight, textPlaceable.height, leading.height, actions.height)
        layout(width, height) {
            leading.placeRelative(gutter, (height - leading.height) / 2)
            textPlaceable.placeRelative(leadingSpan, (height - textPlaceable.height) / 2)
            actions.placeRelative(width - gutter - actions.width, (height - actions.height) / 2)
        }
    }
}

/**
 * The one row shown while dictating: cancel, the waveform or transcribing state filling the middle,
 * then the actions. The text isn't placed, though it stays composed.
 */
private fun MeasureScope.measureDictationRow(
    measurables: List<Measurable>,
    width: Int,
    leading: Placeable,
    actions: Placeable,
): MeasureResult {
    val gutter = 8.dp.roundToPx()
    val gap = DictationGap.roundToPx()
    val rowHeight = 48.dp.roundToPx()
    // The leading control sits in a 48 dp slot (8 + 32 + 8); the middle starts 12 dp after it.
    val start = if (leading.width == 0) gutter else gutter + leading.width + gutter + gap
    val end = if (actions.width == 0) gutter else actions.width + gutter + gap
    val middleWidth = (width - start - end).coerceAtLeast(0)
    val middle =
        measurables
            .firstOrNull { it.layoutId == ComposerSlot.Dictation }
            ?.measure(
                Constraints(minWidth = middleWidth, maxWidth = middleWidth, maxHeight = rowHeight)
            )
    return layout(width, rowHeight) {
        leading.placeRelative(gutter, (rowHeight - leading.height) / 2)
        middle?.placeRelative(start, (rowHeight - middle.height) / 2)
        actions.placeRelative(width - gutter - actions.width, (rowHeight - actions.height) / 2)
    }
}

/** The space between the leading slot, the middle and the actions of the dictation row. */
private val DictationGap = 12.dp

/** How often the waveform takes a new bar. */
private const val DictationBarMillis = 50L

/** How long to wait for the final text after the voice stops. */
private const val TranscribingTimeoutMillis = 5_000L

/** 16 dp around the field, 4 dp above and below when the height can't spare 32 dp. */
private fun Modifier.composerOuterPadding(): Modifier = layout { measurable, constraints ->
    val horizontal = 16.dp.roundToPx()
    val tight = constraints.hasBoundedHeight && constraints.maxHeight < 128.dp.roundToPx()
    val vertical = if (tight) 4.dp.roundToPx() else horizontal
    val placeable = measurable.measure(constraints.offset(-2 * horizontal, -2 * vertical))
    layout(
        constraints.constrainWidth(placeable.width + 2 * horizontal),
        constraints.constrainHeight(placeable.height + 2 * vertical),
    ) {
        placeable.placeRelative(horizontal, vertical)
    }
}

@Composable
private fun ComposerActionCircle(
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    // Keep the 32 dp layout footprint while expanding the interactive touch target to 48 dp.
    // Material 3's minimumInteractiveComponentSize() does not work here because an outer
    // .size(32.dp) wins.
    Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = Color.Transparent,
            contentColor = contentColor,
            modifier = Modifier.requiredSize(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier.size(32.dp).clip(CircleShape).background(containerColor),
                    contentAlignment = Alignment.Center,
                ) {
                    content()
                }
            }
        }
    }
}

/** A queued photo with its remove button standing out past the photo's top-end corner. */
@Composable
private fun QueuedAttachmentThumbnail(uri: Uri, onRemove: () -> Unit) {
    val bitmap by rememberAsyncImageBitmap(uri)
    val tokens = streamAITokens()
    val shape = LocalStreamAIShapes.current.queuedAttachment

    // The 4 dp around the photo is the room the remove button overhangs into.
    Box(modifier = Modifier.padding(4.dp)) {
        Box(
            modifier =
                Modifier.size(72.dp)
                    .clip(shape)
                    .background(tokens.buttonSecondaryBackground)
                    .border(1.dp, tokens.borderSubtle, shape),
            contentAlignment = Alignment.Center,
        ) {
            val loaded = bitmap
            if (loaded != null) {
                Image(
                    bitmap = loaded,
                    contentDescription = stringResource(R.string.stream_ai_composer_attached_photo),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Image,
                    contentDescription = stringResource(R.string.stream_ai_composer_attached_photo),
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Box(
            modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                onClick = onRemove,
                shape = CircleShape,
                color = Color.Transparent,
                modifier = Modifier.requiredSize(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier =
                            Modifier.size(20.dp)
                                .clip(CircleShape)
                                .background(tokens.inverseBackground)
                                .border(2.dp, tokens.inverseBorder, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        // The cross glyph fills about 7 dp of a 12 dp icon.
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription =
                                stringResource(R.string.stream_ai_composer_remove_attachment),
                            tint = tokens.inverseText,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
    }
}

/** How many photos one message can carry. */
private const val MaxAttachments = 3

/** [current] plus the [picked] items it lacks, up to [max] in all. */
internal fun <T> mergeAttachments(current: List<T>, picked: List<T>, max: Int): List<T> =
    (current + picked).distinct().take(max.coerceAtLeast(current.size))
