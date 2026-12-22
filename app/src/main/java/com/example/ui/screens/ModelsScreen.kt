package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RemoveRedEye
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.ModelProfileEntity
import com.example.data.model.ProviderPresets
import com.example.data.prefs.AgentSettings
import com.example.ui.components.GlassCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.EmeraldReady
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.VioletAccent
import com.example.ui.viewmodel.HarnessRoleKind

@Composable
fun ModelsScreen(
    profiles: List<ModelProfileEntity>,
    activeProfile: ModelProfileEntity?,
    settings: AgentSettings,
    hasKeyForProfile: (String) -> Boolean,
    maskKeyForProfile: (String) -> String,
    isSecretKeyForProfile: (String) -> Boolean = { false },
    onAddProfile: () -> Unit,
    onEditProfile: (ModelProfileEntity) -> Unit,
    onSetActive: (String) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onQuickTest: (ModelProfileEntity) -> Unit,
    onToggleHarness: (Boolean) -> Unit,
    onSelectRoleProvider: (HarnessRoleKind, ModelProfileEntity) -> Unit,
    onPickRoleModel: (HarnessRoleKind, ModelProfileEntity) -> Unit,
    onToggleVoiceTts: (Boolean) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SectionHeader(
                title = "Modèles & API",
                subtitle = "Architecture 3 rôles inspirée de Skydive (Arena, Groq, OpenRouter…)",
                trailing = {
                    Button(
                        onClick = onAddProfile,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(48.dp).testTag("add_model_profile_button"),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Ajouter")
                    }
                },
            )
        }

        // First-run helper card when no cloud API key has been entered physically on the device yet
        val missingAnyCloudKey = profiles.any { ProviderPresets.byId(it.presetId).requiresApiKey } &&
            profiles.none { ProviderPresets.byId(it.presetId).requiresApiKey && hasKeyForProfile(it.id) }
        if (missingAnyCloudKey) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("on_device_keys_banner"),
                    shape = RoundedCornerShape(18.dp),
                    color = AmberWarn.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(AmberWarn.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Key,
                                contentDescription = null,
                                tint = AmberWarn,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Aucune clé détectée",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Définissez ARENA_API_KEY, GROQ_API_KEY ou OPENROUTER_API_KEY dans le panneau Secrets d'AI Studio, ou saisissez une clé manuellement ci-dessous.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // 3-Role Harness Section
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(
                    1.dp,
                    if (settings.harnessEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (settings.harnessEnabled) 0.42f else 0.14f),
                                    MaterialTheme.colorScheme.surface,
                                )
                            )
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            StatusPill(
                                label = if (settings.harnessEnabled) "HARNESS 3 MODÈLES ACTIF" else "MODE MODÈLE UNIQUE",
                                dotColor = if (settings.harnessEnabled) EmeraldReady else AmberWarn,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Orchestration temps réel",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Planifie rarement, décide ultra-vite, écoute en continu.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.harnessEnabled,
                            onCheckedChange = onToggleHarness,
                            modifier = Modifier.testTag("toggle_3role_harness"),
                        )
                    }

                    if (settings.harnessEnabled && profiles.isNotEmpty()) {
                        val plannerProfile = profiles.firstOrNull { it.id == settings.plannerProfileId }
                            ?: activeProfile ?: profiles.first()
                        val decisionProfile = profiles.firstOrNull { it.id == settings.decisionProfileId }
                            ?: plannerProfile
                        val voiceProfile = profiles.firstOrNull { it.id == settings.voiceProfileId }
                            ?: profiles.firstOrNull { it.presetId == "groq" }
                            ?: plannerProfile

                        HarnessRoleCard(
                            badge = "1 · Raisonnement (Planificateur)",
                            description = "Découpe la tâche et intervient si le décideur escalade.",
                            icon = Icons.Filled.Psychology,
                            accent = VioletAccent,
                            role = HarnessRoleKind.PLANNER,
                            selectedProfile = plannerProfile,
                            selectedModel = settings.plannerModel.ifBlank { plannerProfile.selectedModel },
                            profiles = profiles,
                            hasKeyForProfile = hasKeyForProfile,
                            maskKeyForProfile = maskKeyForProfile,
                            isSecretKeyForProfile = isSecretKeyForProfile,
                            onSelectProvider = { onSelectRoleProvider(HarnessRoleKind.PLANNER, it) },
                            onPickModel = { onPickRoleModel(HarnessRoleKind.PLANNER, plannerProfile) },
                            onConfigureKey = { onEditProfile(plannerProfile) },
                        )

                        HarnessRoleCard(
                            badge = "2 · Décision (Réflexe rapide)",
                            description = "Exécute chaque action avec faible latence.",
                            icon = Icons.Filled.Bolt,
                            accent = SkyCyan,
                            role = HarnessRoleKind.DECISION,
                            selectedProfile = decisionProfile,
                            selectedModel = settings.decisionModel.ifBlank { decisionProfile.selectedModel },
                            profiles = profiles,
                            hasKeyForProfile = hasKeyForProfile,
                            maskKeyForProfile = maskKeyForProfile,
                            isSecretKeyForProfile = isSecretKeyForProfile,
                            onSelectProvider = { onSelectRoleProvider(HarnessRoleKind.DECISION, it) },
                            onPickModel = { onPickRoleModel(HarnessRoleKind.DECISION, decisionProfile) },
                            onConfigureKey = { onEditProfile(decisionProfile) },
                        )

                        HarnessRoleCard(
                            badge = "3 · Voix (STT / Synthèse)",
                            description = "Transcription rapide (Whisper / Android) et retour oral.",
                            icon = Icons.Filled.GraphicEq,
                            accent = EmeraldReady,
                            role = HarnessRoleKind.VOICE,
                            selectedProfile = voiceProfile,
                            selectedModel = settings.voiceSttModel.ifBlank { "whisper-large-v3-turbo" },
                            profiles = profiles,
                            hasKeyForProfile = hasKeyForProfile,
                            maskKeyForProfile = maskKeyForProfile,
                            isSecretKeyForProfile = isSecretKeyForProfile,
                            onSelectProvider = { onSelectRoleProvider(HarnessRoleKind.VOICE, it) },
                            onPickModel = { onPickRoleModel(HarnessRoleKind.VOICE, voiceProfile) },
                            onConfigureKey = { onEditProfile(voiceProfile) },
                            footer = {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Réponses vocales (TTS local FR)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Switch(
                                        checked = settings.voiceTtsEnabled,
                                        onCheckedChange = onToggleVoiceTts,
                                        modifier = Modifier.testTag("toggle_voice_tts"),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        // Single-mode active profile card (or quick summary)
        if (!settings.harnessEnabled) {
            activeProfile?.let { active ->
                val hasKey = hasKeyForProfile(active.id)
                val needsKey = ProviderPresets.byId(active.presetId).requiresApiKey
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    ) {
                        Column(
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusPill(label = "MODÈLE UNIQUE ACTIF", dotColor = MaterialTheme.colorScheme.primary)
                                if (active.lastLatencyMs != null) {
                                    StatusPill(label = "${active.lastLatencyMs} ms", dotColor = EmeraldReady)
                                }
                            }
                            Text(active.name, style = MaterialTheme.typography.headlineSmall)
                            Text(
                                text = active.selectedModel.ifBlank { "Aucun modèle sélectionné" },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            StatusPill(
                                label = when {
                                    hasKey && isSecretKeyForProfile(active.id) -> "Secret actif · ${maskKeyForProfile(active.id)}"
                                    hasKey -> "Clé active · ${maskKeyForProfile(active.id)}"
                                    !needsKey -> "Sans clé (local)"
                                    else -> "Clé API manquante"
                                },
                                dotColor = if (hasKey || !needsKey) EmeraldReady else AmberWarn,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { onQuickTest(active) },
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("active_model_test_button"),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(Icons.Filled.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Tester")
                                }
                                Button(
                                    onClick = { onEditProfile(active) },
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("active_model_edit_button"),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Configurer")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "Profils fournisseurs",
                subtitle = "${profiles.size} API compatible(s) OpenAI",
            )
        }

        items(profiles, key = { it.id }) { profile ->
            val hasKey = hasKeyForProfile(profile.id)
            val isLocal = !ProviderPresets.byId(profile.presetId).requiresApiKey
            GlassCard(
                onClick = { onSetActive(profile.id) },
                borderColor = if (profile.isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                else MaterialTheme.colorScheme.outlineVariant,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (profile.isActive) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (profile.isActive) Icons.Filled.CheckCircle else Icons.Filled.Hub,
                            contentDescription = null,
                            tint = if (profile.isActive) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = profile.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = profile.selectedModel.ifBlank { "Modèle non défini" },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = when {
                                    hasKey && isSecretKeyForProfile(profile.id) -> "Secret intégré · ${maskKeyForProfile(profile.id)}"
                                    hasKey -> "Clé manuelle · ${maskKeyForProfile(profile.id)}"
                                    isLocal -> "Serveur local"
                                    else -> "Clé requise"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hasKey || isLocal) EmeraldReady else AmberWarn,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (profile.supportsVision) {
                                Icon(
                                    imageVector = Icons.Filled.RemoveRedEye,
                                    contentDescription = "Vision activée",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = { onEditProfile(profile) },
                        modifier = Modifier.testTag("edit_profile_${profile.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Modifier ${profile.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (profiles.size > 1) {
                        IconButton(
                            onClick = { onDeleteProfile(profile.id) },
                            modifier = Modifier.testTag("delete_profile_${profile.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = "Supprimer ${profile.name}",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HarnessRoleCard(
    badge: String,
    description: String,
    icon: ImageVector,
    accent: Color,
    role: HarnessRoleKind,
    selectedProfile: ModelProfileEntity,
    selectedModel: String,
    profiles: List<ModelProfileEntity>,
    hasKeyForProfile: (String) -> Boolean,
    maskKeyForProfile: (String) -> String,
    isSecretKeyForProfile: (String) -> Boolean = { false },
    onSelectProvider: (ModelProfileEntity) -> Unit,
    onPickModel: () -> Unit,
    onConfigureKey: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
) {
    val hasKey = hasKeyForProfile(selectedProfile.id)
    val needsKey = ProviderPresets.byId(selectedProfile.presetId).requiresApiKey

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Provider selector chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                profiles.forEach { profile ->
                    val selected = profile.id == selectedProfile.id
                    val pHasKey = hasKeyForProfile(profile.id) || !ProviderPresets.byId(profile.presetId).requiresApiKey
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectProvider(profile) },
                        label = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (pHasKey) EmeraldReady else AmberWarn),
                                )
                                Text(
                                    text = profile.name,
                                    maxLines = 1,
                                )
                            }
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.22f),
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            selectedBorderColor = accent.copy(alpha = 0.7f),
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("role_${role.name.lowercase()}_provider_${profile.id}"),
                    )
                }
            }

            // Model picker trigger
            OutlinedButton(
                onClick = onPickModel,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("role_${role.name.lowercase()}_model_button"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedModel.ifBlank { "Choisir un modèle…" },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                hasKey && isSecretKeyForProfile(selectedProfile.id) -> "${selectedProfile.name} · secret intégré (${maskKeyForProfile(selectedProfile.id)})"
                                hasKey -> "${selectedProfile.name} · clé manuelle (${maskKeyForProfile(selectedProfile.id)})"
                                !needsKey -> "${selectedProfile.name} · local"
                                else -> "${selectedProfile.name} · clé manquante"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasKey || !needsKey) MaterialTheme.colorScheme.onSurfaceVariant else AmberWarn,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.Filled.ArrowDropDown,
                        contentDescription = "Choisir le modèle",
                        tint = accent,
                    )
                }
            }

            if (needsKey && !hasKey) {
                OutlinedButton(
                    onClick = onConfigureKey,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("role_${role.name.lowercase()}_configure_key_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Key,
                        contentDescription = null,
                        tint = AmberWarn,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Saisir la clé API ${selectedProfile.name}",
                        style = MaterialTheme.typography.labelMedium,
                        color = AmberWarn,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            footer?.invoke()
        }
    }
}

