package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BubbleChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.db.ModelProfileEntity
import com.example.service.AgentRunStatus
import com.example.service.AgentRuntimeState
import com.example.ui.components.GlassCard
import com.example.ui.components.ReadinessTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CoralStop
import com.example.ui.theme.EmeraldReady
import java.util.Locale

private val QuickSuggestions = listOf(
    "Ouvre les Paramètres et active le Wi-Fi",
    "Descends la page jusqu'en bas",
    "Active le mode sombre du téléphone",
    "Montre-moi où régler la luminosité",
)

@Composable
fun PilotScreen(
    runtime: AgentRuntimeState,
    activeProfile: ModelProfileEntity?,
    hasOverlayPermission: Boolean,
    hasAccessibilityPermission: Boolean,
    taskDraft: String,
    onTaskDraftChange: (String) -> Unit,
    onLaunchAgent: () -> Unit,
    onStopAgent: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleBubble: () -> Unit,
    onDemoCursor: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenPermissions: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    var isListening by remember { mutableStateOf(false) }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            recognizer?.destroy()
        }
    }

    fun startVoice() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onShowMessage("La reconnaissance vocale n'est pas disponible sur cet appareil.")
            return
        }
        runCatching {
            recognizer?.destroy()
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { isListening = true }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { isListening = false }
                override fun onError(error: Int) {
                    isListening = false
                    onShowMessage("Dictée interrompue. Réessayez.")
                }
                override fun onResults(results: Bundle?) {
                    isListening = false
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) onTaskDraftChange(text)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!partial.isNullOrBlank()) onTaskDraftChange(partial)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.FRENCH.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            recognizer = sr
            sr.startListening(intent)
        }.onFailure {
            isListening = false
            onShowMessage("Impossible de démarrer le microphone.")
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startVoice()
        else onShowMessage("Autorisez le microphone pour dicter vos tâches.")
    }

    val isRunning = runtime.status == AgentRunStatus.THINKING ||
        runtime.status == AgentRunStatus.ACTING ||
        runtime.status == AgentRunStatus.WAITING_CONFIRM
    val statusColor = when (runtime.status) {
        AgentRunStatus.THINKING, AgentRunStatus.ACTING -> MaterialTheme.colorScheme.primary
        AgentRunStatus.WAITING_CONFIRM -> AmberWarn
        AgentRunStatus.DONE -> EmeraldReady
        AgentRunStatus.ERROR -> CoralStop
        else -> if (hasOverlayPermission && hasAccessibilityPermission) EmeraldReady else AmberWarn
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero Banner
        item {
            Surface(
                modifier = Modifier.fillMaxWidth().height(178.dp),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_agent_hero),
                        contentDescription = stringResource(R.string.cd_hero_banner),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color(0x66060C18),
                                        Color(0xD9060C18),
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier.fillMaxSize().padding(18.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusPill(
                                label = when {
                                    isRunning -> runtime.status.label
                                    hasOverlayPermission && hasAccessibilityPermission -> "Système prêt"
                                    else -> "Configuration requise"
                                },
                                dotColor = statusColor,
                                containerColor = Color(0xCC0A1324),
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color(0xAA0A1324),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                                modifier = Modifier.clickable(onClick = onOpenModels),
                            ) {
                                Text(
                                    text = activeProfile?.selectedModel?.substringAfterLast('/')?.take(18) ?: "Choisir modèle",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "SkyPilot",
                                style = MaterialTheme.typography.displaySmall,
                                color = Color.White,
                            )
                            Text(
                                text = stringResource(R.string.hero_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFCBD5E1),
                            )
                        }
                    }
                }
            }
        }

        // Readiness Strip
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ReadinessTile(
                    icon = Icons.Filled.AccessibilityNew,
                    title = "Accessibilité",
                    subtitle = if (hasAccessibilityPermission) "Activé" else "À activer",
                    isReady = hasAccessibilityPermission,
                    accentColor = EmeraldReady,
                    onClick = onOpenPermissions,
                    modifier = Modifier.weight(1f).testTag("readiness_accessibility"),
                )
                ReadinessTile(
                    icon = Icons.Filled.Layers,
                    title = "Bulle écran",
                    subtitle = if (hasOverlayPermission) "Autorisé" else "À autoriser",
                    isReady = hasOverlayPermission,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onClick = onOpenPermissions,
                    modifier = Modifier.weight(1f).testTag("readiness_overlay"),
                )
            }
        }

        // Floating Bubble Quick Toggle
        item {
            GlassCard(
                borderColor = if (runtime.isOverlayActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.outlineVariant,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BubbleChart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Bulle flottante & curseur",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (runtime.isOverlayActive) {
                                "Active par-dessus vos applications"
                            } else {
                                "Affiche le contrôle rapide au-dessus de l'écran"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = runtime.isOverlayActive,
                        onCheckedChange = { onToggleBubble() },
                        modifier = Modifier.testTag("toggle_bubble_switch"),
                    )
                }
            }
        }

        // Task Composer
        item {
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Consigne de l'agent",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (isListening) {
                        StatusPill(label = "Écoute…", dotColor = CoralStop)
                    }
                }
                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = taskDraft,
                    onValueChange = onTaskDraftChange,
                    placeholder = { Text(stringResource(R.string.task_hint)) },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (taskDraft.isNotEmpty()) {
                                IconButton(
                                    onClick = { onTaskDraftChange("") },
                                    modifier = Modifier.testTag("clear_task_button"),
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_clear_task))
                                }
                            }
                            IconButton(
                                onClick = {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context, Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) startVoice()
                                    else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                modifier = Modifier.testTag("voice_input_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Mic,
                                    contentDescription = stringResource(R.string.cd_voice_input),
                                    tint = if (isListening) CoralStop else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("task_prompt_input"),
                )

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuickSuggestions.forEach { suggestion ->
                        SuggestionChip(
                            onClick = { onTaskDraftChange(suggestion) },
                            label = {
                                Text(
                                    text = suggestion,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                if (isRunning || runtime.status == AgentRunStatus.PAUSED) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onTogglePause,
                            modifier = Modifier.weight(1f).height(52.dp).testTag("pause_agent_button"),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(
                                imageVector = if (runtime.status == AgentRunStatus.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (runtime.status == AgentRunStatus.PAUSED) "Reprendre" else "Pause")
                        }
                        Button(
                            onClick = onStopAgent,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CoralStop,
                                contentColor = Color(0xFF2B0812),
                            ),
                            modifier = Modifier.weight(1f).height(52.dp).testTag("stop_agent_button"),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.hero_cta_stop))
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onDemoCursor,
                            enabled = !runtime.isDemoCursorRunning,
                            modifier = Modifier.height(52.dp).testTag("demo_cursor_button"),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(Icons.Filled.Mouse, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (runtime.isDemoCursorRunning) "Démo…" else "Curseur")
                        }
                        Button(
                            onClick = onLaunchAgent,
                            modifier = Modifier.weight(1f).height(52.dp).testTag("launch_agent_button"),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.hero_cta_launch))
                        }
                    }
                }
            }
        }

        // Live Activity Status
        item {
            AnimatedVisibility(visible = isRunning || runtime.lastThought.isNotBlank() || !runtime.errorMessage.isNullOrBlank()) {
                GlassCard(
                    borderColor = when (runtime.status) {
                        AgentRunStatus.ERROR -> CoralStop.copy(alpha = 0.5f)
                        AgentRunStatus.DONE -> EmeraldReady.copy(alpha = 0.45f)
                        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Activité en direct",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        StatusPill(label = runtime.status.label, dotColor = statusColor)
                    }
                    if (isRunning) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = {
                                if (runtime.maxSteps > 0) (runtime.currentStep.toFloat() / runtime.maxSteps).coerceIn(0f, 1f)
                                else 0f
                            },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Étape ${runtime.currentStep} / ${runtime.maxSteps}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = runtime.errorMessage ?: runtime.lastThought,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (!runtime.errorMessage.isNullOrBlank()) CoralStop else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // Recent Live Step Logs
        if (runtime.liveLogs.isNotEmpty()) {
            item {
                SectionHeader(title = "Dernières actions", subtitle = "Trace temps réel du curseur")
            }
            items(runtime.liveLogs.take(6), key = { "${it.stepIndex}-${it.timestamp}" }) { log ->
                GlassCard(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (log.success) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = if (log.success) EmeraldReady else CoralStop,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "#${log.stepIndex} ${log.action.uppercase()} · ${log.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = log.coordsText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (log.thought.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = log.thought,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            item {
                GlassCard(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.TouchApp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = "Le bouton « Curseur » lance un aperçu visuel local (sans IA) du pointeur animé, des ondulations et des annotations.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
