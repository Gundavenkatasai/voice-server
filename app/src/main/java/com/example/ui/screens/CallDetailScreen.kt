package com.example.ui.screens

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.CallActionHelpers
import com.example.data.model.CallRecord
import com.example.data.model.Speaker
import com.example.data.telephony.ForwardingHelper
import com.example.ui.EchoViewModel
import com.example.ui.components.CategoryBadge
import com.example.ui.components.SentimentPill
import com.example.ui.components.categoryVisual
import com.example.ui.components.formatRelativeTime
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.CreamSurfaceVariant
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageTint
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral
import com.example.ui.theme.scriptFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun CallDetailScreen(
    call: CallRecord,
    onBack: () -> Unit,
    onMarkSpam: () -> Unit,
    onSaveContact: () -> Unit,
    onDeleteRecording: () -> Unit,
    onPlaySummaryAudio: () -> Unit,
    onStopAudio: () -> Unit,
    onResolveRecordingUrl: suspend (CallRecord) -> String? = { null },
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val visual = categoryVisual(call.category)
    var isPlaying by remember { mutableStateOf(false) }
    var isLoadingRemoteAudio by remember { mutableStateOf(false) }
    var playbackProgress by remember { mutableFloatStateOf(0f) }
    var speed by remember { mutableStateOf("1x") }
    var transcriptExpanded by remember { mutableStateOf(true) }
    var showJson by remember { mutableStateOf(false) }
    var remoteAudioNotice by remember(call.id) { mutableStateOf<String?>(null) }

    val localAudioFile = remember(call.recordingPath) {
        call.recordingPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
    }
    var mediaPlayer by remember(call.id) { mutableStateOf<MediaPlayer?>(null) }
    var usingRealMediaPlayer by remember(call.id) { mutableStateOf(false) }

    val speedMultiplier = when (speed) {
        "1.5x" -> 1.5f
        "2x" -> 2f
        else -> 1f
    }

    DisposableEffect(call.id) {
        onDispose {
            runCatching { mediaPlayer?.stop() }
            runCatching { mediaPlayer?.release() }
            mediaPlayer = null
        }
    }

    LaunchedEffect(speedMultiplier, usingRealMediaPlayer, isPlaying) {
        val mp = mediaPlayer
        if (usingRealMediaPlayer && mp != null && isPlaying && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                mp.playbackParams = mp.playbackParams.setSpeed(speedMultiplier)
            }
        }
    }

    LaunchedEffect(isPlaying, speedMultiplier, usingRealMediaPlayer) {
        while (isPlaying) {
            delay(150L)
            val mp = mediaPlayer
            if (usingRealMediaPlayer && mp != null) {
                val dur = runCatching { mp.duration }.getOrDefault(0).coerceAtLeast(1)
                val pos = runCatching { mp.currentPosition }.getOrDefault(0).coerceAtLeast(0)
                playbackProgress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            } else if (!isLoadingRemoteAudio) {
                val step = (0.02f * speedMultiplier)
                playbackProgress = (playbackProgress + step).coerceAtMost(1f)
                if (playbackProgress >= 1f) {
                    isPlaying = false
                    playbackProgress = 0f
                    onStopAudio()
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CreamCanvas)
    ) {
        // Top App Bar
        Surface(color = PureCard, border = BorderStroke(1.dp, WarmBorder)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("detail_back_btn")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to call feed")
                }
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(visual.containerColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = visual.icon,
                        contentDescription = call.category.label,
                        tint = visual.contentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = call.callerName?.takeIf { it.isNotBlank() } ?: call.callerNumber,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${call.callerNumber} · ${formatRelativeTime(call.createdAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                CategoryBadge(call.category)
                Spacer(modifier = Modifier.width(8.dp))
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // AI Summary Card
            item {
                val summary = call.summary
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = PureCard,
                    shadowElevation = 2.dp,
                    border = BorderStroke(1.dp, WarmBorder)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SmartToy,
                                    contentDescription = "AI Summary",
                                    tint = ForestGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Summary",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CharcoalInk
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                summary?.let { SentimentPill(it.sentiment) }
                                IconButton(
                                    onClick = { showJson = !showJson },
                                    modifier = Modifier.testTag("toggle_summary_json_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Code,
                                        contentDescription = "Toggle structured JSON view",
                                        tint = if (showJson) ForestGreen else MutedSlate
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        if (summary != null) {
                            Text(
                                text = "Who",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${call.callerName?.takeIf { it.isNotBlank() } ?: "Unknown caller"} (${call.callerNumber})",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Why",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = summary.purpose,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontFamily = scriptFontFamily(summary.purpose)
                                )
                            )

                            if (summary.keyDetails.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Key Details",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                summary.keyDetails.forEach { detail ->
                                    Text(
                                        text = "• $detail",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 1.dp)
                                    )
                                }
                            }

                            if (summary.actionItems.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Action Needed",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ForestGreen
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                summary.actionItems.forEach { item ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp),
                                        color = SageTint,
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(
                                            text = "→ $item",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = ForestGreen,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }

                            AnimatedVisibility(visible = showJson) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp),
                                    color = CharcoalInk,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = summary.toPrettyJson(),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            color = SageTint
                                        ),
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = "Summary unavailable for this call.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Audio Player Card (UI.md waveform scrubber + speed toggle + delete)
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = PureCard,
                    shadowElevation = 2.dp,
                    border = BorderStroke(1.dp, WarmBorder)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (call.recordingPath != null) "Call Recording" else "Recording Deleted",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = EchoViewModel.formatDuration(call.durationSec),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        if (call.recordingPath != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        if (isPlaying) {
                                            isPlaying = false
                                            isLoadingRemoteAudio = false
                                            mediaPlayer?.let { runCatching { it.pause() } }
                                            onStopAudio()
                                        } else {
                                            isPlaying = true
                                            val existing = mediaPlayer
                                            if (existing != null && usingRealMediaPlayer) {
                                                runCatching {
                                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                                        existing.playbackParams = existing.playbackParams.setSpeed(speedMultiplier)
                                                    }
                                                    existing.start()
                                                }
                                            } else if (localAudioFile != null) {
                                                runCatching {
                                                    val mp = MediaPlayer().apply {
                                                        setDataSource(localAudioFile.absolutePath)
                                                        prepare()
                                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                                            playbackParams = playbackParams.setSpeed(speedMultiplier)
                                                        }
                                                        setOnCompletionListener {
                                                            isPlaying = false
                                                            playbackProgress = 0f
                                                            usingRealMediaPlayer = false
                                                            runCatching { release() }
                                                            mediaPlayer = null
                                                        }
                                                        start()
                                                    }
                                                    mediaPlayer = mp
                                                    usingRealMediaPlayer = true
                                                }.onFailure {
                                                    usingRealMediaPlayer = false
                                                    onPlaySummaryAudio()
                                                }
                                            } else {
                                                val remotePath = call.recordingPath.orEmpty()
                                                if (remotePath.isNotBlank() && !remotePath.startsWith("demo/")) {
                                                    isLoadingRemoteAudio = true
                                                    remoteAudioNotice = "Loading recording…"
                                                    scope.launch {
                                                        val signedUrl = onResolveRecordingUrl(call)
                                                        if (!signedUrl.isNullOrBlank()) {
                                                            runCatching {
                                                                val mp = MediaPlayer().apply {
                                                                    setDataSource(signedUrl)
                                                                    setOnPreparedListener { ready ->
                                                                        isLoadingRemoteAudio = false
                                                                        if (!isPlaying) {
                                                                            usingRealMediaPlayer = false
                                                                            runCatching { ready.release() }
                                                                            mediaPlayer = null
                                                                            return@setOnPreparedListener
                                                                        }
                                                                        remoteAudioNotice = "Playing recording"
                                                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                                                            ready.playbackParams = ready.playbackParams.setSpeed(speedMultiplier)
                                                                        }
                                                                        usingRealMediaPlayer = true
                                                                        ready.start()
                                                                    }
                                                                    setOnCompletionListener {
                                                                        isPlaying = false
                                                                        playbackProgress = 0f
                                                                        usingRealMediaPlayer = false
                                                                        runCatching { release() }
                                                                        mediaPlayer = null
                                                                    }
                                                                    setOnErrorListener { _, _, _ ->
                                                                        isLoadingRemoteAudio = false
                                                                        usingRealMediaPlayer = false
                                                                        remoteAudioNotice = "Recording unavailable — playing summary"
                                                                        onPlaySummaryAudio()
                                                                        true
                                                                    }
                                                                    prepareAsync()
                                                                }
                                                                mediaPlayer = mp
                                                            }.onFailure {
                                                                isLoadingRemoteAudio = false
                                                                usingRealMediaPlayer = false
                                                                remoteAudioNotice = "Recording unavailable — playing summary"
                                                                onPlaySummaryAudio()
                                                            }
                                                        } else {
                                                            isLoadingRemoteAudio = false
                                                            usingRealMediaPlayer = false
                                                            remoteAudioNotice = "Playing summary audio"
                                                            onPlaySummaryAudio()
                                                        }
                                                    }
                                                } else {
                                                    onPlaySummaryAudio()
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("audio_play_pause_btn")
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(ForestGreen),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = if (isPlaying) "Pause recording" else "Play recording",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }

                                StaticWaveformBar(
                                    progress = playbackProgress,
                                    activeColor = ForestGreen,
                                    inactiveColor = CreamSurfaceVariant,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                )

                                TextButton(
                                    onClick = {
                                        speed = when (speed) {
                                            "1x" -> "1.5x"
                                            "1.5x" -> "2x"
                                            else -> "1x"
                                        }
                                    },
                                    modifier = Modifier.testTag("audio_speed_btn")
                                ) {
                                    Text(speed, fontWeight = FontWeight.SemiBold, color = ForestGreen)
                                }

                                IconButton(
                                    onClick = {
                                        isPlaying = false
                                        isLoadingRemoteAudio = false
                                        usingRealMediaPlayer = false
                                        playbackProgress = 0f
                                        mediaPlayer?.let { mp ->
                                            runCatching { mp.stop() }
                                            runCatching { mp.release() }
                                        }
                                        mediaPlayer = null
                                        onStopAudio()
                                        onDeleteRecording()
                                    },
                                    modifier = Modifier.testTag("delete_recording_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = "Delete recording",
                                        tint = WarmCoral
                                    )
                                }
                            }
                            Text(
                                text = when {
                                    remoteAudioNotice != null -> remoteAudioNotice!!
                                    localAudioFile != null -> "Saved audio: ${localAudioFile.name} (${localAudioFile.length() / 1024} KB)"
                                    !call.recordingPath.isNullOrBlank() && !call.recordingPath.startsWith("demo/") ->
                                        "Private recording ready — tap play"
                                    else -> "Sample summary audio"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSlate,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Text(
                                text = "No audio stored for this call (removed or bypassed).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Action Row: Call Back, WhatsApp Follow-up (+91), Save, Block / Spam + conditional Add to Calendar
            item {
                val showCalendar = remember(call.summary) {
                    CallActionHelpers.shouldShowCalendarAction(call.summary)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DetailActionTile(
                            icon = Icons.Rounded.Call,
                            label = "Call Back",
                            tint = ForestGreen,
                            testTag = "action_call_back",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                ForwardingHelper.placeCall(context, call.callerNumber)
                            }
                        )
                        DetailActionTile(
                            icon = Icons.AutoMirrored.Rounded.Chat,
                            label = "WhatsApp",
                            tint = ForestGreen,
                            testTag = "action_whatsapp",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val waUrl = CallActionHelpers.buildWhatsAppUrl(call.callerNumber, call.summary)
                                val digits = CallActionHelpers.normalizeIndiaWhatsAppDigits(call.callerNumber)
                                val bodyText = CallActionHelpers.buildFollowUpMessage(call.summary)
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(waUrl))
                                    )
                                }.onFailure {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$digits")).apply {
                                                putExtra("sms_body", bodyText)
                                            }
                                        )
                                    }
                                }
                            }
                        )
                        DetailActionTile(
                            icon = Icons.Rounded.PersonAdd,
                            label = if (call.isSaved) "Saved" else "Save",
                            tint = ForestGreen,
                            testTag = "action_save_contact",
                            modifier = Modifier.weight(1f),
                            onClick = onSaveContact
                        )
                        DetailActionTile(
                            icon = Icons.Rounded.Block,
                            label = "Spam",
                            tint = WarmCoral,
                            testTag = "action_mark_spam",
                            modifier = Modifier.weight(1f),
                            onClick = onMarkSpam
                        )
                    }
                    if (showCalendar) {
                        OutlinedButton(
                            onClick = {
                                val title = CallActionHelpers.buildCalendarTitle(
                                    call.callerName,
                                    call.callerNumber,
                                    call.summary
                                )
                                val desc = CallActionHelpers.buildCalendarDescription(call.summary)
                                val intent = Intent(Intent.ACTION_INSERT).apply {
                                    data = CalendarContract.Events.CONTENT_URI
                                    putExtra(CalendarContract.Events.TITLE, title)
                                    putExtra(CalendarContract.Events.DESCRIPTION, desc)
                                }
                                runCatching { context.startActivity(intent) }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("action_add_to_calendar"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CalendarMonth,
                                contentDescription = "Add follow-up to Calendar",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Add Follow-up to Calendar")
                        }
                    }
                }
            }

            // Expandable Full Transcript Accordion
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = PureCard,
                    shadowElevation = 2.dp,
                    border = BorderStroke(1.dp, WarmBorder)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { transcriptExpanded = !transcriptExpanded }
                                .padding(vertical = 4.dp)
                                .testTag("transcript_accordion_toggle"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Full Transcript (${call.turns.size} turns)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = CharcoalInk
                            )
                            Icon(
                                imageVector = if (transcriptExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (transcriptExpanded) "Collapse transcript" else "Expand transcript",
                                tint = MutedSlate
                            )
                        }
                        AnimatedVisibility(visible = transcriptExpanded) {
                            Column(
                                modifier = Modifier.padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                call.turns.forEach { turn ->
                                    val speakerLabel = when (turn.speaker) {
                                        Speaker.CALLER -> "Caller"
                                        Speaker.AI -> "EchoAssist"
                                        Speaker.USER -> "You"
                                        Speaker.SYSTEM -> "System"
                                    }
                                    val labelColor = when (turn.speaker) {
                                        Speaker.AI -> ForestGreen
                                        Speaker.USER -> ForestGreen
                                        Speaker.SYSTEM -> MutedSlate
                                        Speaker.CALLER -> CharcoalInk
                                    }
                                    val bubbleColor = when (turn.speaker) {
                                        Speaker.AI -> SageTint
                                        Speaker.USER -> SageTint
                                        else -> CreamSurfaceVariant
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(bubbleColor)
                                            .padding(12.dp)
                                    ) {
                                        Text(
                                            text = speakerLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = labelColor
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = turn.message,
                                            color = CharcoalInk,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontFamily = scriptFontFamily(turn.message)
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StaticWaveformBar(
    progress: Float,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier
) {
    val bars = remember {
        listOf(0.3f, 0.55f, 0.8f, 0.45f, 0.95f, 0.6f, 0.4f, 0.75f, 0.9f, 0.5f, 0.35f, 0.7f, 0.85f, 0.45f, 0.65f, 0.92f, 0.55f, 0.4f, 0.78f, 0.6f, 0.35f, 0.82f, 0.5f, 0.3f)
    }
    Canvas(modifier = modifier) {
        val count = bars.size
        val step = size.width / count
        val barW = (step * 0.55f).coerceAtLeast(3f)
        bars.forEachIndexed { idx, amp ->
            val barH = size.height * amp
            val x = idx * step
            val y = (size.height - barH) / 2f
            val fraction = idx.toFloat() / count
            drawRoundRect(
                color = if (fraction <= progress) activeColor else inactiveColor,
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

@Composable
private fun DetailActionTile(
    icon: ImageVector,
    label: String,
    tint: Color,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        color = PureCard,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, WarmBorder),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = CharcoalInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
