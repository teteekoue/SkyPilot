package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.prefs.AgentSettings
import com.example.data.prefs.CursorColorPreset
import com.example.ui.components.GlassCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.EmeraldReady
import com.example.ui.theme.ThemeMode
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AgentSettings,
    overlayGranted: Boolean,
    accessibilityEnabled: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onCursorColorChange: (CursorColorPreset) -> Unit,
    onCursorScaleChange: (Float) -> Unit,
    onCursorSpeedChange: (Int) -> Unit,
    onShowLabelChange: (Boolean) -> Unit,
    onShowAnnotationsChange: (Boolean) -> Unit,
    onRequireConfirmChange: (Boolean) -> Unit,
    onMaxStepsChange: (Int) -> Unit,
    onStepDelayChange: (Int) -> Unit,
    onIncludeUiTreeChange: (Boolean) -> Unit,
    onAutoMinimizeChange: (Boolean) -> Unit,
    onNotifyMessage: (String) -> Unit,
) {
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onNotifyMessage(
            if (granted) "Notifications autorisées pour le contrôle d'arrêt rapide."
            else "Notifications refusées. Vous pourrez toujours arrêter l'agent depuis la bulle."
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SectionHeader(
                title = "Réglages & Permissions",
                subtitle = "Contrôle de la bulle, du curseur et des garde-fous",
            )
        }

        // Permissions Card with Preview Art
        item {
            GlassCard(
                borderColor = if (overlayGranted && accessibilityEnabled) EmeraldReady.copy(alpha = 0.4f)
                else AmberWarn.copy(alpha = 0.4f),
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_overlay_preview),
                    contentDescription = stringResource(R.string.cd_overlay_preview),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(152.dp)
                        .clip(RoundedCornerShape(14.dp)),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Autorisations système",
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "SkyPilot utilise le service d'accessibilité uniquement pour lire l'écran actif et exécuter les gestes que vous demandez. Aucune donnée ne quitte l'appareil sans votre action.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                // Accessibility Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Filled.AccessibilityNew,
                        contentDescription = null,
                        tint = if (accessibilityEnabled) EmeraldReady else AmberWarn,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Service d'accessibilité", style = MaterialTheme.typography.titleSmall)
                        StatusPill(
                            label = if (accessibilityEnabled) "Actif" else "Désactivé",
                            dotColor = if (accessibilityEnabled) EmeraldReady else AmberWarn,
                        )
                    }
                    Button(
                        onClick = onOpenAccessibilitySettings,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp).testTag("open_accessibility_settings_button"),
                    ) {
                        Text(if (accessibilityEnabled) "Gérer" else "Activer")
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Overlay Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Filled.Layers,
                        contentDescription = null,
                        tint = if (overlayGranted) EmeraldReady else AmberWarn,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Superposition (bulle)", style = MaterialTheme.typography.titleSmall)
                        StatusPill(
                            label = if (overlayGranted) "Autorisé" else "Requis",
                            dotColor = if (overlayGranted) EmeraldReady else AmberWarn,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenOverlaySettings,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp).testTag("open_overlay_settings_button"),
                    ) {
                        Text(if (overlayGranted) "Gérer" else "Autoriser")
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Filled.Notifications, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Activer la notification d'arrêt rapide")
                    }
                }
            }
        }

        // Cursor Customization
        item {
            GlassCard {
                Text("Apparence du curseur", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CursorColorPreset.entries.forEach { preset ->
                        val selected = settings.cursorColor == preset
                        val color = Color(preset.hex)
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clickable { onCursorColorChange(preset) }
                                .testTag("cursor_color_${preset.name}"),
                            shape = RoundedCornerShape(12.dp),
                            color = color.copy(alpha = if (selected) 0.24f else 0.08f),
                            border = BorderStroke(if (selected) 2.dp else 1.dp, color.copy(alpha = if (selected) 1f else 0.35f)),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(color),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                SliderRow(
                    label = "Taille du curseur",
                    valueText = "${(settings.cursorScale * 100).roundToInt()}%",
                    value = settings.cursorScale,
                    range = 0.7f..1.6f,
                    onValueChange = onCursorScaleChange,
                )
                SliderRow(
                    label = "Vitesse de déplacement",
                    valueText = "${settings.cursorSpeedMs} ms",
                    value = settings.cursorSpeedMs.toFloat(),
                    range = 100f..750f,
                    onValueChange = { onCursorSpeedChange(it.roundToInt()) },
                )
                SwitchRow(
                    title = "Étiquette d'action sur le curseur",
                    subtitle = "Affiche un badge flottant à côté du pointeur",
                    checked = settings.showCursorLabel,
                    onCheckedChange = onShowLabelChange,
                )
                SwitchRow(
                    title = "Annotations visuelles à l'écran",
                    subtitle = "Entoure les zones guidées par l'agent",
                    checked = settings.showAnnotations,
                    onCheckedChange = onShowAnnotationsChange,
                )
            }
        }

        // Safety Guardrails
        item {
            GlassCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Sécurité & exécution", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(8.dp))
                SwitchRow(
                    title = "Confirmer les actions sensibles",
                    subtitle = "Envoi de messages, suppressions ou achats",
                    checked = settings.requireConfirmationForSensitive,
                    onCheckedChange = onRequireConfirmChange,
                )
                SwitchRow(
                    title = "Inclure la structure UI (Accessibilité)",
                    subtitle = "Accélère le repérage des boutons et champs",
                    checked = settings.includeUiHierarchy,
                    onCheckedChange = onIncludeUiTreeChange,
                )
                SwitchRow(
                    title = "Réduire l'app au lancement",
                    subtitle = "Passe en arrière-plan pour piloter l'écran actif",
                    checked = settings.autoMinimizeOnLaunch,
                    onCheckedChange = onAutoMinimizeChange,
                )
                SliderRow(
                    label = "Étapes maximum par tâche",
                    valueText = "${settings.maxStepsPerTask}",
                    value = settings.maxStepsPerTask.toFloat(),
                    range = 5f..50f,
                    onValueChange = { onMaxStepsChange(it.roundToInt()) },
                )
                SliderRow(
                    label = "Délai entre deux actions",
                    valueText = "${settings.stepDelayMs} ms",
                    value = settings.stepDelayMs.toFloat(),
                    range = 150f..2500f,
                    onValueChange = { onStepDelayChange(it.roundToInt()) },
                )
            }
        }

        // Theme
        item {
            GlassCard {
                Text("Thème de l'interface", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("theme_chip_${mode.name}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = label, style = MaterialTheme.typography.titleSmall)
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
    }
}
