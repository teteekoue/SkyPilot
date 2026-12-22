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
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.AgentMemoryEntity
import com.example.data.prefs.AgentSettings
import com.example.data.prefs.CursorColorPreset
import com.example.ui.components.GlassCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.EmeraldReady
import com.example.ui.theme.ThemeMode
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

private enum class SettingsTab(val label: String, val icon: ImageVector) {
    GENERAL("Général", Icons.Filled.Tune),
    MEMORY("Mémoire", Icons.Filled.Psychology),
}

@Composable
fun SettingsScreen(
    settings: AgentSettings,
    memories: List<AgentMemoryEntity> = emptyList(),
    overlayGranted: Boolean,
    accessibilityEnabled: Boolean,
    accessibilityEnabledInSettings: Boolean = accessibilityEnabled,
    batteryUnrestricted: Boolean = false,
    micGranted: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenBatterySettings: () -> Unit = {},
    onPermissionsChanged: () -> Unit,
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
    onMemoryEnabledChange: (Boolean) -> Unit,
    onCalibrationGridChange: (Boolean) -> Unit,
    onAddMemoryFact: (String) -> Unit = {},
    onUpdateMemory: (Long, String) -> Unit = { _, _ -> },
    onDeleteMemory: (Long) -> Unit = {},
    onClearMemories: () -> Unit = {},
    onNotifyMessage: (String) -> Unit,
) {
    var selectedTab by remember { mutableStateOf(SettingsTab.GENERAL) }
    var memorySearch by remember { mutableStateOf("") }
    var memoryFilter by remember { mutableStateOf(MemoryFilterKind.ALL) }
    var newFactDraft by remember { mutableStateOf("") }
    var editingMemory by remember { mutableStateOf<AgentMemoryEntity?>(null) }
    var editMemoryDraft by remember { mutableStateOf("") }
    var showClearConfirm by remember { mutableStateOf(false) }
    val dateFormat = remember { SimpleDateFormat("dd MMM · HH:mm", Locale.FRENCH) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onNotifyMessage(
            if (granted) "Notifications autorisées pour le contrôle d'arrêt rapide."
            else "Notifications refusées. Vous pourrez toujours arrêter l'agent depuis la bulle."
        )
    }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onPermissionsChanged()
        onNotifyMessage(
            if (granted) "Microphone autorisé pour la commande vocale continue."
            else "Microphone refusé. Utilisez le clavier dans la bulle si besoin."
        )
    }

    editingMemory?.let { mem ->
        EditMemoryDialog(
            memory = mem,
            draft = editMemoryDraft,
            onDraftChange = { editMemoryDraft = it },
            onConfirm = {
                onUpdateMemory(mem.id, editMemoryDraft)
                editingMemory = null
            },
            onDismiss = { editingMemory = null },
        )
    }

    if (showClearConfirm) {
        ClearMemoriesConfirmDialog(
            count = memories.size,
            onConfirm = {
                onClearMemories()
                showClearConfirm = false
            },
            onDismiss = { showClearConfirm = false },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SectionHeader(
                title = "Réglages",
                subtitle = if (selectedTab == SettingsTab.GENERAL) {
                    "Permissions, curseur, sécurité et thème"
                } else {
                    "Consultez et gérez ce que l'agent retient"
                },
            )
        }

        // Sleek segmented tab switcher inside Settings
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SettingsTab.entries.forEach { tab ->
                        val active = selectedTab == tab
                        val labelText = if (tab == SettingsTab.MEMORY && memories.isNotEmpty()) {
                            "${tab.label} (${memories.size})"
                        } else {
                            tab.label
                        }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { selectedTab = tab }
                                .testTag("settings_tab_${tab.name}"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                            else Color.Transparent,
                            border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                            else null,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = if (active) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = labelText,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (active) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (selectedTab == SettingsTab.MEMORY) {
            memorySettingsTabItems(
                memories = memories,
                memoryEnabled = settings.memoryEnabled,
                searchQuery = memorySearch,
                activeFilter = memoryFilter,
                newFactDraft = newFactDraft,
                dateFormat = dateFormat,
                onMemoryEnabledChange = onMemoryEnabledChange,
                onSearchQueryChange = { memorySearch = it },
                onFilterChange = { memoryFilter = it },
                onNewFactDraftChange = { newFactDraft = it },
                onAddFact = {
                    if (newFactDraft.isNotBlank()) {
                        onAddMemoryFact(newFactDraft)
                        newFactDraft = ""
                    }
                },
                onEditMemory = { mem ->
                    editingMemory = mem
                    editMemoryDraft = mem.content
                },
                onDeleteMemory = onDeleteMemory,
                onRequestClearAll = { showClearConfirm = true },
            )
            return@LazyColumn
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
                            label = when {
                                accessibilityEnabled -> "Actif et connecté"
                                accessibilityEnabledInSettings -> "Coupé par le système — réactivez"
                                else -> "Désactivé"
                            },
                            dotColor = if (accessibilityEnabled) EmeraldReady else AmberWarn,
                        )
                    }
                    Button(
                        onClick = onOpenAccessibilitySettings,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp).testTag("open_accessibility_settings_button"),
                    ) {
                        Text(if (accessibilityEnabled) "Gérer" else if (accessibilityEnabledInSettings) "Réparer" else "Activer")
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

                Spacer(Modifier.height(10.dp))

                // Microphone Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Filled.Mic,
                        contentDescription = null,
                        tint = if (micGranted) EmeraldReady else AmberWarn,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Microphone (voix continue)", style = MaterialTheme.typography.titleSmall)
                        StatusPill(
                            label = if (micGranted) "Autorisé" else "Requis pour parler",
                            dotColor = if (micGranted) EmeraldReady else AmberWarn,
                        )
                    }
                    OutlinedButton(
                        onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp).testTag("request_mic_permission_button"),
                    ) {
                        Text(if (micGranted) "OK" else "Autoriser")
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Battery / Background Stability Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Filled.BatteryChargingFull,
                        contentDescription = null,
                        tint = if (batteryUnrestricted) EmeraldReady else AmberWarn,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Batterie (anti-coupure)", style = MaterialTheme.typography.titleSmall)
                        StatusPill(
                            label = if (batteryUnrestricted) "Sans restriction" else "Optimisée (risque de coupure)",
                            dotColor = if (batteryUnrestricted) EmeraldReady else AmberWarn,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenBatterySettings,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp).testTag("open_battery_settings_button"),
                    ) {
                        Text(if (batteryUnrestricted) "OK" else "Régler")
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
                SwitchRow(
                    title = "Mémoire persistante inter-tâches",
                    subtitle = "Retient vos tâches récentes et préférences d'une session à l'autre",
                    checked = settings.memoryEnabled,
                    onCheckedChange = onMemoryEnabledChange,
                )
                SwitchRow(
                    title = "Grille de calibration IA (0..1000)",
                    subtitle = "Repères invisibles ajoutés sur la capture envoyée au modèle pour des clics et dessins ultra-précis",
                    checked = settings.calibrationGridEnabled,
                    onCheckedChange = onCalibrationGridChange,
                )
                SwitchRow(
                    title = "Aucune limite de tours (mode autonome)",
                    subtitle = "L'agent continue jusqu'à la fin réelle de la tâche (recommandé pour les dessins complexes)",
                    checked = settings.maxStepsPerTask <= 0,
                    onCheckedChange = { unlimited ->
                        onMaxStepsChange(if (unlimited) 0 else 60)
                    },
                )
                if (settings.maxStepsPerTask > 0) {
                    SliderRow(
                        label = "Plafond personnalisé d'étapes",
                        valueText = "${settings.maxStepsPerTask}",
                        value = settings.maxStepsPerTask.toFloat(),
                        range = 10f..200f,
                        onValueChange = { onMaxStepsChange(it.roundToInt()) },
                    )
                }
                SliderRow(
                    label = "Délai entre deux actions",
                    valueText = "${settings.stepDelayMs} ms",
                    value = settings.stepDelayMs.toFloat(),
                    range = 60f..2500f,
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
