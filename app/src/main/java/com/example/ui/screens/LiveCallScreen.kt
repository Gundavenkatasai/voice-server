package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.audio.AudioOutputRoute
import com.example.data.audio.LiveAudioBridge
import com.example.data.model.CallStatus
import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn
import com.example.ui.EchoUiState
import com.example.ui.EchoViewModel
import com.example.ui.components.CategoryBadge
import com.example.ui.components.VoiceSpeakingCard
import com.example.ui.components.pressScale
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.CreamSurfaceVariant
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageBorder
import com.example.ui.theme.SageTint
import com.example.ui.theme.SubtleInk
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral
import com.example.ui.theme.scriptFontFamily

private val QUICK_NUDGES = listOf(
    "Tell them I'll call back",
    "Leave at gate",
    "Ask to WhatsApp",
    "End politely"
)

/**
 * Full-screen calm Cream & Forest Green Live AI Call Sheet (UI.md v2).
 * Opens automatically during an active or sample call; back minimizes to the floating banner.
 */
@Composable
fun LiveCallScreen(
    state: EchoUiState,
    onMinimize: () -> Unit,
    onSendCallerMessage: (String) -> Unit,
    onSendNudge: (String) -> Unit,
    onToggleTts: () -> Unit,
    onTakeOver: () -> Unit,
    onEndCall: () -> Unit,
    onCycleAudioRoute: () -> Unit = {},
    onToggleMicMute: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onMinimize)

    val activeCall = state.activeLiveCall ?: return
    val context = LocalContext.current
    var callerInput by remember { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var micNotice by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    val speechRecognizer = remember {
        runCatching {
            if (SpeechRecognizer.isRecognitionAvailable(context)) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else null
        }.getOrNull()
    }

    DisposableEffect(speechRecognizer) {
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { isListening = true; micNotice = "Listening…" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { isListening = false }
            override fun onError(error: Int) { isListening = false; micNotice = "Didn't catch that — try typing below." }
            override fun onResults(results: Bundle?) {
                isListening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!spoken.isNullOrBlank()) {
                    onSendCallerMessage(spoken)
                    micNotice = null
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        onDispose {
            runCatching { speechRecognizer?.destroy() }
        }
    }

    val startListening = {
        if (speechRecognizer != null) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, activeCall.language)
            }
            runCatching { speechRecognizer.startListening(intent) }
                .onFailure { micNotice = "Voice input unavailable — type below." }
        } else {
            micNotice = "Voice input unavailable on this device — type below."
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startListening()
        else micNotice = "Microphone permission needed for voice input."
    }

    val takeOverMicLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            micNotice = null
            onTakeOver()
        } else {
            micNotice = "Microphone permission is needed to speak directly to the caller."
        }
    }

    val handleTakeOverTap = {
        val needsMic = state.voiceServerConfigured && !state.liveAudioState.isDemo
        if (needsMic && !LiveAudioBridge.hasRecordAudioPermission(context)) {
            takeOverMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            onTakeOver()
        }
    }

    val isHumanLive = activeCall.status == CallStatus.TAKEN_OVER || state.liveAudioState.isHumanLive
    val audioState = state.liveAudioState

    LaunchedEffect(activeCall.turns.size) {
        if (activeCall.turns.isNotEmpty()) {
            listState.animateScrollToItem(activeCall.turns.size - 1)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CreamCanvas)
    ) {
        // Calm Cream Header + Forest Green Waveform Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CreamCanvas)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onMinimize,
                    modifier = Modifier.testTag("live_call_minimize_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Minimize live call",
                        tint = CharcoalInk
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeCall.callerName ?: activeCall.callerNumber,
                        style = MaterialTheme.typography.titleLarge,
                        color = CharcoalInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${activeCall.callerNumber} · ${EchoViewModel.formatDuration(state.liveCallSeconds)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                }
                CategoryBadge(activeCall.category)
                IconButton(
                    onClick = onToggleTts,
                    modifier = Modifier.testTag("tts_toggle_btn")
                ) {
                    Icon(
                        imageVector = if (state.ttsEnabled) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                        contentDescription = if (state.ttsEnabled) "Mute voice preview" else "Play voice preview aloud",
                        tint = if (state.ttsEnabled) ForestGreen else MutedSlate
                    )
                }
            }

            VoiceSpeakingCard(
                speakingState = if (isHumanLive) "You are Live" else state.liveSpeakingState,
                isTakenOver = isHumanLive,
                isRecording = state.isRecordingAudio,
                realtimeConnected = state.realtimeConnected || audioState.isConnected,
                lastNudgeStatus = audioState.statusNote ?: state.lastNudgeStatus
            )

            // Compact Listen / Speaker / Earpiece / Muted control pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isHumanLive) ForestGreen else SageTint,
                    border = BorderStroke(1.dp, if (isHumanLive) ForestGreen else SageBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isHumanLive) Icons.Rounded.PhoneInTalk else Icons.Rounded.Hearing,
                            contentDescription = null,
                            tint = if (isHumanLive) Color.White else ForestGreen,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = when {
                                isHumanLive && audioState.isMicMuted -> "You are Live · Mic muted"
                                isHumanLive -> "You are Live"
                                audioState.isDemo -> "Listen Preview (Demo)"
                                audioState.isConnected -> "Listening live · Mic muted"
                                else -> "Audio standby"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isHumanLive) Color.White else ForestGreen,
                            maxLines = 1
                        )
                    }
                }
                Surface(
                    onClick = onCycleAudioRoute,
                    shape = RoundedCornerShape(999.dp),
                    color = PureCard,
                    border = BorderStroke(1.dp, WarmBorder),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("live_audio_route_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = when (audioState.outputRoute) {
                                AudioOutputRoute.MUTED -> Icons.AutoMirrored.Rounded.VolumeOff
                                AudioOutputRoute.SPEAKER -> Icons.AutoMirrored.Rounded.VolumeUp
                                AudioOutputRoute.EARPIECE -> Icons.Rounded.Call
                            },
                            contentDescription = "Switch audio output route",
                            tint = if (audioState.outputRoute == AudioOutputRoute.MUTED) WarmCoral else ForestGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = audioState.outputRoute.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = CharcoalInk,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = WarmBorder)

        // Live Transcript Chat Bubbles
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(activeCall.turns, key = { it.id }) { turn ->
                TranscriptBubble(turn = turn)
            }
        }

        // Bottom Controls Sheet (Pure White + WarmBorder hairline)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = PureCard,
            shadowElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Quick Nudge Chips (edge-to-edge LazyRow with 20.dp padding)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(QUICK_NUDGES, key = { it }) { nudge ->
                        Surface(
                            onClick = { onSendNudge(nudge) },
                            shape = RoundedCornerShape(999.dp),
                            color = SageTint,
                            border = BorderStroke(1.dp, SageBorder),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("nudge_${nudge.take(10).replace(" ", "_").lowercase()}")
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Text(
                                    text = nudge,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ForestGreen,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Sample caller lines for interactive sample call preview
                val sampleLines = state.activeScenario?.sampleLines.orEmpty()
                if (sampleLines.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(sampleLines) { index, line ->
                            Surface(
                                onClick = { onSendCallerMessage(line) },
                                shape = RoundedCornerShape(999.dp),
                                color = CreamCanvas,
                                border = BorderStroke(1.dp, WarmBorder),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("sample_caller_line_$index")
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                                    Text(
                                        text = "“${line.take(28)}${if (line.length > 28) "…" else ""}”",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontFamily = scriptFontFamily(line)
                                        ),
                                        color = CharcoalInk,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                micNotice?.let { notice ->
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.labelSmall,
                        color = ForestGreen,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                }

                // Caller Reply Input + Mic
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (isListening) {
                                runCatching { speechRecognizer?.stopListening() }
                                isListening = false
                            } else {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        modifier = Modifier.testTag("caller_mic_btn")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (isListening) WarmCoral else SageTint),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                contentDescription = if (isListening) "Stop listening" else "Speak as caller",
                                tint = if (isListening) Color.White else ForestGreen,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = callerInput,
                        onValueChange = { callerInput = it },
                        placeholder = { Text("Reply as caller…", color = SubtleInk) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("caller_message_input"),
                        shape = RoundedCornerShape(999.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = CreamCanvas,
                            unfocusedContainerColor = CreamCanvas,
                            focusedBorderColor = ForestGreen,
                            unfocusedBorderColor = WarmBorder,
                            cursorColor = ForestGreen
                        )
                    )
                    IconButton(
                        onClick = {
                            if (callerInput.isNotBlank()) {
                                onSendCallerMessage(callerInput)
                                callerInput = ""
                            }
                        },
                        enabled = callerInput.isNotBlank(),
                        modifier = Modifier.testTag("send_caller_msg_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send caller message",
                            tint = if (callerInput.isNotBlank()) ForestGreen else SubtleInk
                        )
                    }
                }

                // Sticky Primary Action Bar: Monitor (Take Over + End) or Human Live (Mute Mic + Speaker + End)
                if (isHumanLive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            onClick = onToggleMicMute,
                            shape = RoundedCornerShape(16.dp),
                            color = if (audioState.isMicMuted) WarmCoral.copy(alpha = 0.14f) else SageTint,
                            border = BorderStroke(1.dp, if (audioState.isMicMuted) WarmCoral else SageBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("live_mic_mute_btn")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            ) {
                                Icon(
                                    imageVector = if (audioState.isMicMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                    contentDescription = if (audioState.isMicMuted) "Unmute microphone" else "Mute microphone",
                                    tint = if (audioState.isMicMuted) WarmCoral else ForestGreen,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (audioState.isMicMuted) "Unmute" else "Mute",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (audioState.isMicMuted) WarmCoral else ForestGreen,
                                    maxLines = 1
                                )
                            }
                        }
                        Surface(
                            onClick = onCycleAudioRoute,
                            shape = RoundedCornerShape(16.dp),
                            color = CreamCanvas,
                            border = BorderStroke(1.dp, WarmBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("live_speaker_route_btn")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            ) {
                                Icon(
                                    imageVector = when (audioState.outputRoute) {
                                        AudioOutputRoute.MUTED -> Icons.AutoMirrored.Rounded.VolumeOff
                                        AudioOutputRoute.SPEAKER -> Icons.AutoMirrored.Rounded.VolumeUp
                                        AudioOutputRoute.EARPIECE -> Icons.Rounded.Call
                                    },
                                    contentDescription = "Switch audio output",
                                    tint = ForestGreen,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = audioState.outputRoute.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = CharcoalInk,
                                    maxLines = 1
                                )
                            }
                        }
                        val endInteraction = remember { MutableInteractionSource() }
                        Button(
                            onClick = onEndCall,
                            interactionSource = endInteraction,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WarmCoral,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .pressScale(endInteraction, 0.97f)
                                .testTag("end_call_btn")
                        ) {
                            Icon(Icons.Rounded.CallEnd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("End", maxLines = 1)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val takeOverInteraction = remember { MutableInteractionSource() }
                        Button(
                            onClick = handleTakeOverTap,
                            interactionSource = takeOverInteraction,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ForestGreen,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .pressScale(takeOverInteraction, 0.97f)
                                .testTag("take_over_call_btn")
                        ) {
                            Icon(Icons.Rounded.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Take Over Call", maxLines = 1)
                        }
                        val endInteraction = remember { MutableInteractionSource() }
                        Button(
                            onClick = onEndCall,
                            interactionSource = endInteraction,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WarmCoral,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(0.8f)
                                .height(52.dp)
                                .pressScale(endInteraction, 0.97f)
                                .testTag("end_call_btn")
                        ) {
                            Icon(Icons.Rounded.CallEnd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("End Call", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TranscriptBubble(turn: TranscriptTurn) {
    when (turn.speaker) {
        Speaker.SYSTEM -> {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = CreamSurfaceVariant
                ) {
                    Text(
                        text = turn.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSlate,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
        Speaker.CALLER -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = "Caller",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate,
                    modifier = Modifier.padding(start = 6.dp, bottom = 3.dp)
                )
                Surface(
                    shape = RoundedCornerShape(topStart = 4.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 20.dp),
                    color = PureCard,
                    border = BorderStroke(1.dp, WarmBorder),
                    shadowElevation = 1.dp,
                    modifier = Modifier.widthIn(max = 310.dp)
                ) {
                    Text(
                        text = turn.message,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            fontFamily = scriptFontFamily(turn.message)
                        ),
                        color = CharcoalInk,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                    )
                }
            }
        }
        Speaker.AI, Speaker.USER -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(end = 6.dp, bottom = 3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SmartToy,
                        contentDescription = null,
                        tint = ForestGreen,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (turn.speaker == Speaker.USER) "You" else "EchoAssist",
                        style = MaterialTheme.typography.labelSmall,
                        color = ForestGreen
                    )
                }
                Surface(
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 4.dp, bottomEnd = 20.dp, bottomStart = 20.dp),
                    color = SageTint,
                    border = BorderStroke(1.dp, SageBorder),
                    modifier = Modifier.widthIn(max = 310.dp)
                ) {
                    Text(
                        text = turn.message,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            fontFamily = scriptFontFamily(turn.message)
                        ),
                        color = CharcoalInk,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                    )
                }
            }
        }
    }
}
