package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.BubbleChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

@Composable
fun PilotScreen(
    runtime: AgentRuntimeState,
    activeProfile: ModelProfileEntity?,
    hasOverlayPermission: Boolean,
    hasAccessibilityPermission: Boolean,
    hasMicPermission: Boolean = true,
    memoryCount: Int = 0,
    onStartOverlay: () -> Unit,
    onStopOverlay: () -> Unit,
    onStopAgent: () -> Unit,
    onTogglePause: () -> Unit,
    onDemoCursor: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenPermissions: () -> Unit,
) {
    val isRunning = runtime.status == AgentRunStatus.THINKING ||
        runtime.status == AgentRunStatus.ACTING ||
        runtime.status == AgentRunStatus.WAITING_CONFIRM
    val isOverlayActive = runtime.isOverlayActive
    val allCoreReady = hasOverlayPermission && hasAccessibilityPermission

    val statusColor = when {
        runtime.status == AgentRunStatus.ERROR -> CoralStop
        runtime.status == AgentRunStatus.WAITING_CONFIRM -> AmberWarn
        isRunning -> MaterialTheme.colorScheme.primary
        isOverlayActive -> EmeraldReady
        allCoreReady -> EmeraldReady
        else -> AmberWarn
    }

    val pulseTransition = rememberInfiniteTransition(label = "pilot_halo")
    val haloScale by pulseTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "halo_scale",
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero Banner
        item {
            Surface(
                modifier = Modifier.fillMaxWidth().height(164.dp),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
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
                                    colors = listOf(Color(0x5A060C18), Color(0xE6060C18))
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
                                    isOverlayActive -> "Menu flottant actif"
                                    allCoreReady -> "Système prêt"
                                    else -> "Configuration requise"
                                },
                                dotColor = statusColor,
                                containerColor = Color(0xCC0A1324),
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color(0xAA0A1324),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                                modifier = Modifier.clickable(onClick = onOpenModels).testTag("pilot_model_pill"),
                            ) {
                                Text(
                                    text = activeProfile?.selectedModel?.substringAfterLast('/')?.take(18) ?: "Choisir modèle",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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
                    title = "Superposition",
                    subtitle = if (hasOverlayPermission) "Autorisé" else "À autoriser",
                    isReady = hasOverlayPermission,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onClick = onOpenPermissions,
                    modifier = Modifier.weight(1f).testTag("readiness_overlay"),
                )
                ReadinessTile(
                    icon = Icons.Filled.Mic,
                    title = "Micro",
                    subtitle = if (hasMicPermission) "Prêt" else "Optionnel",
                    isReady = hasMicPermission,
                    accentColor = EmeraldReady,
                    onClick = onOpenPermissions,
                    modifier = Modifier.weight(1f).testTag("readiness_mic"),
                )
            }
        }

        // Centerpiece Floating Overlay Launcher (replaces in-app text composer completely)
        item {
            val accent = if (isOverlayActive) EmeraldReady else MaterialTheme.colorScheme.primary
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.2.dp, accent.copy(alpha = if (isOverlayActive) 0.55f else 0.35f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    accent.copy(alpha = if (isOverlayActive) 0.22f else 0.16f),
                                    MaterialTheme.colorScheme.surface,
                                ),
                                radius = 640f,
                            )
                        )
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Ambient glowing orb visual centerpiece
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                modifier = Modifier
                                    .size(92.dp)
                                    .scale(if (isOverlayActive || isRunning) haloScale else 1f)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = if (isOverlayActive) 0.16f else 0.10f))
                            )
                            Surface(
                                shape = CircleShape,
                                color = accent.copy(alpha = 0.20f),
                                border = BorderStroke(1.5.dp, accent.copy(alpha = 0.72f)),
                                modifier = Modifier.size(66.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isOverlayActive) Icons.Filled.BubbleChart else Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(32.dp),
                                    )
                                }
                            }
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = when {
                                    isRunning -> "Agent en action"
                                    isOverlayActive -> "Menu flottant actif"
                                    else -> "Prêt à piloter"
                                },
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = when {
                                    isRunning -> "Utilisez le clavier ou le micro flottant à tout moment pour guider l'agent en direct."
                                    isOverlayActive -> "Écrivez ou parlez directement depuis le menu flottant affiché par-dessus vos applications."
                                    else -> "Appuyez sur Démarrer pour afficher le menu flottant avec clavier, micro et contrôle en direct."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }

                        if (!isOverlayActive) {
                            Button(
                                onClick = onStartOverlay,
                                shape = RoundedCornerShape(18.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .testTag("start_overlay_button"),
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Démarrer",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        } else {
                            if (isRunning || runtime.status == AgentRunStatus.PAUSED) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = onTogglePause,
                                        modifier = Modifier.weight(1f).height(50.dp).testTag("pause_agent_button"),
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
                                        modifier = Modifier.weight(1f).height(50.dp).testTag("stop_agent_button"),
                                        shape = RoundedCornerShape(16.dp),
                                    ) {
                                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Arrêter")
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = onStopOverlay,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, CoralStop.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("close_overlay_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = null,
                                    tint = CoralStop,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Fermer le menu flottant", color = CoralStop)
                            }
                        }

                        // Compact secondary visual preview button
                        OutlinedButton(
                            onClick = onDemoCursor,
                            enabled = !runtime.isDemoCursorRunning,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.height(48.dp).testTag("demo_cursor_button"),
                        ) {
                            Icon(Icons.Filled.Mouse, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (runtime.isDemoCursorRunning) "Aperçu en cours…" else "Aperçu visuel du curseur")
                        }
                    }
                }
            }
        }

        // Floating Menu Controls Guide
        item {
            GlassCard {
                Text(
                    text = "Commandes du menu flottant",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OverlayGuideItem(
                        icon = Icons.Filled.Mic,
                        title = "Micro",
                        subtitle = "Voix continue",
                        accent = EmeraldReady,
                        modifier = Modifier.weight(1f),
                    )
                    OverlayGuideItem(
                        icon = Icons.Filled.Keyboard,
                        title = "Clavier",
                        subtitle = "Saisir / guider",
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    OverlayGuideItem(
                        icon = Icons.Filled.Close,
                        title = "Fermer",
                        subtitle = "Arrêter menu",
                        accent = CoralStop,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (memoryCount > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Mémoire active : $memoryCount souvenir(s) réinjecté(s) automatiquement.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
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
                        if (runtime.maxSteps > 0) {
                            LinearProgressIndicator(
                                progress = {
                                    (runtime.currentStep.toFloat() / runtime.maxSteps).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (runtime.maxSteps > 0) {
                                "Étape ${runtime.currentStep} / ${runtime.maxSteps}"
                            } else {
                                "Étape ${runtime.currentStep} · mode autonome sans limite"
                            },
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
        }
    }
}

@Composable
private fun OverlayGuideItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.25f)),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}
