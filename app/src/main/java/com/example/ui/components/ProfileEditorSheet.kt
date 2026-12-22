package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.db.ModelProfileEntity
import com.example.data.model.ProviderPresets
import com.example.data.network.UrlValidationResult
import com.example.data.network.UrlValidator
import com.example.ui.theme.EmeraldReady
import com.example.ui.viewmodel.ModelUiFeedback

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileEditorSheet(
    editingProfile: ModelProfileEntity?,
    initialApiKey: String,
    feedback: ModelUiFeedback,
    onDismiss: () -> Unit,
    onFetchModels: (profileId: String?, baseUrl: String, apiKey: String) -> Unit,
    onTestConnection: (profileId: String?, baseUrl: String, apiKey: String) -> Unit,
    onOpenModelPicker: () -> Unit,
    onSave: (
        existingId: String?,
        presetId: String,
        name: String,
        baseUrl: String,
        selectedModel: String,
        supportsVision: Boolean,
        temperature: Float,
        maxTokens: Int,
        systemPromptAddon: String,
        apiKey: String?,
        makeActive: Boolean,
    ) -> Unit,
    selectedModelOverride: String?,
    hasSecretFallback: Boolean = false,
    hasSecretKeyAvailable: Boolean = hasSecretFallback,
    maskedSecretKey: String = "",
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var presetId by remember(editingProfile) { mutableStateOf(editingProfile?.presetId ?: "arena") }
    var name by remember(editingProfile) { mutableStateOf(editingProfile?.name ?: ProviderPresets.byId(presetId).label) }
    var baseUrl by remember(editingProfile) {
        mutableStateOf(editingProfile?.baseUrl ?: ProviderPresets.byId(presetId).defaultBaseUrl)
    }
    var model by remember(editingProfile, selectedModelOverride) {
        mutableStateOf(selectedModelOverride ?: editingProfile?.selectedModel ?: ProviderPresets.byId(presetId).suggestedModel)
    }
    var apiKey by remember(editingProfile, initialApiKey) { mutableStateOf(initialApiKey) }
    var showKey by remember { mutableStateOf(false) }
    var supportsVision by remember(editingProfile) { mutableStateOf(editingProfile?.supportsVision ?: true) }
    var temperature by remember(editingProfile) { mutableFloatStateOf(editingProfile?.temperature ?: 0.2f) }
    var maxTokensText by remember(editingProfile) { mutableStateOf((editingProfile?.maxTokens ?: 1536).toString()) }
    var systemAddon by remember(editingProfile) { mutableStateOf(editingProfile?.systemPromptAddon ?: "") }
    var makeActive by remember(editingProfile) { mutableStateOf(editingProfile?.isActive ?: true) }

    val urlValidation = remember(baseUrl) { UrlValidator.validateBaseUrl(baseUrl) }
    val presetInfo = ProviderPresets.byId(presetId)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (editingProfile == null) "Nouveau modèle API" else "Modifier « ${editingProfile.name} »",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Text(
                text = "Fournisseur prédéfini",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ProviderPresets.all.forEach { preset ->
                    FilterChip(
                        selected = presetId == preset.id,
                        onClick = {
                            presetId = preset.id
                            if (editingProfile == null || name == ProviderPresets.byId(editingProfile.presetId).label) {
                                name = preset.label
                            }
                            baseUrl = preset.defaultBaseUrl
                            if (preset.suggestedModel.isNotBlank()) model = preset.suggestedModel
                            supportsVision = preset.supportsVisionByDefault
                        },
                        label = { Text(preset.label) },
                        modifier = Modifier.testTag("preset_chip_${preset.id}"),
                    )
                }
            }
            Text(
                text = presetInfo.hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nom du profil") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("profile_name_input"),
                shape = RoundedCornerShape(14.dp),
            )

            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("URL de base (compatible OpenAI)") },
                placeholder = { Text("https://openrouter.ai/api/v1") },
                singleLine = true,
                isError = baseUrl.isNotBlank() && urlValidation is UrlValidationResult.Invalid,
                supportingText = {
                    when (urlValidation) {
                        is UrlValidationResult.Invalid -> if (baseUrl.isNotBlank()) Text(urlValidation.reason)
                        is UrlValidationResult.Valid -> if (urlValidation.isLocalCleartext) {
                            Text("Serveur local détecté (HTTP loopback autorisé)")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth().testTag("profile_baseurl_input"),
                shape = RoundedCornerShape(14.dp),
            )

            // Dual-source API Key card: Built-in secret + Manual on-device override
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                border = BorderStroke(
                    1.dp,
                    when {
                        apiKey.isNotBlank() -> EmeraldReady.copy(alpha = 0.45f)
                        hasSecretKeyAvailable -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        else -> MaterialTheme.colorScheme.outlineVariant
                    },
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Key,
                                contentDescription = null,
                                tint = when {
                                    apiKey.isNotBlank() -> EmeraldReady
                                    hasSecretKeyAvailable -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Clé API",
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        StatusPill(
                            label = when {
                                apiKey.isNotBlank() -> "Clé manuelle"
                                hasSecretKeyAvailable -> "Secret intégré${if (maskedSecretKey.isNotBlank()) " · $maskedSecretKey" else ""}"
                                presetInfo.requiresApiKey -> "Non configurée"
                                else -> "Optionnelle"
                            },
                            dotColor = when {
                                apiKey.isNotBlank() -> EmeraldReady
                                hasSecretKeyAvailable -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.outline
                            },
                        )
                    }

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = {
                            Text(
                                if (hasSecretKeyAvailable) "Clé API manuelle (optionnelle)"
                                else "Saisir votre clé API"
                            )
                        },
                        placeholder = {
                            Text(
                                if (hasSecretKeyAvailable) "Vide = utiliser le secret intégré"
                                else "Collez votre clé API (sk-…)"
                            )
                        },
                        singleLine = true,
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (apiKey.isNotEmpty()) {
                                    IconButton(
                                        onClick = { apiKey = "" },
                                        modifier = Modifier.testTag("profile_apikey_clear_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = "Effacer la clé manuelle",
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { showKey = !showKey },
                                    modifier = Modifier.testTag("profile_apikey_toggle_visibility"),
                                ) {
                                    Icon(
                                        imageVector = if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = if (showKey) "Masquer la clé" else "Afficher la clé",
                                    )
                                }
                            }
                        },
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        supportingText = {
                            Text(
                                when {
                                    apiKey.isNotBlank() && hasSecretKeyAvailable ->
                                        "Votre clé manuelle remplace temporairement le secret intégré (chiffrée via Android Keystore)."
                                    hasSecretKeyAvailable ->
                                        "Le secret intégré est actif automatiquement. Collez une clé ici pour le remplacer manuellement."
                                    else ->
                                        "Saisissez votre clé manuellement (chiffrée localement) ou configurez ARENA_API_KEY, GROQ_API_KEY ou OPENROUTER_API_KEY dans les Secrets."
                                }
                            )
                        },
                        modifier = Modifier.fillMaxWidth().testTag("profile_apikey_input"),
                        shape = RoundedCornerShape(14.dp),
                    )

                    if (apiKey.isNotBlank() && hasSecretKeyAvailable) {
                        TextButton(
                            onClick = { apiKey = "" },
                            modifier = Modifier.testTag("use_builtin_secret_button"),
                        ) {
                            Text("Revenir au secret intégré")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Identifiant du modèle") },
                    placeholder = { Text("gpt-6.3-astra") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("profile_model_input"),
                    shape = RoundedCornerShape(14.dp),
                )
                OutlinedButton(
                    onClick = {
                        onFetchModels(editingProfile?.id, baseUrl, apiKey)
                        onOpenModelPicker()
                    },
                    enabled = urlValidation is UrlValidationResult.Valid && !feedback.isFetchingModels,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.height(54.dp).testTag("fetch_models_button"),
                ) {
                    if (feedback.isFetchingModels) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.CloudDownload, contentDescription = "Charger les modèles", modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Connection test feedback
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { onTestConnection(editingProfile?.id, baseUrl, apiKey) },
                    enabled = urlValidation is UrlValidationResult.Valid && !feedback.isTesting,
                    modifier = Modifier.testTag("test_connection_button"),
                ) {
                    if (feedback.isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("Tester la connexion")
                }
            }
            feedback.testResult?.let { res ->
                val color = if (res.success) EmeraldReady else MaterialTheme.colorScheme.error
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = color.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (res.success) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = color,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "${res.message} (${res.latencyMs} ms)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Vision (captures d'écran)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Envoie une capture compressée sur Android 11+",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = supportsVision,
                    onCheckedChange = { supportsVision = it },
                    modifier = Modifier.testTag("profile_vision_switch"),
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Température", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "%.2f".format(temperature),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = temperature,
                    onValueChange = { temperature = it },
                    valueRange = 0f..1.2f,
                )
            }

            OutlinedTextField(
                value = maxTokensText,
                onValueChange = { maxTokensText = it.filter(Char::isDigit).take(4) },
                label = { Text("Tokens max par action") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            OutlinedTextField(
                value = systemAddon,
                onValueChange = { systemAddon = it },
                label = { Text("Consignes personnalisées (optionnel)") },
                placeholder = { Text("Ex. privilégie les raccourcis clavier ou confirme avant d'ouvrir une app") },
                minLines = 2,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Définir comme modèle actif", style = MaterialTheme.typography.titleSmall)
                Switch(checked = makeActive, onCheckedChange = { makeActive = it })
            }

            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Annuler")
                }
                Button(
                    onClick = {
                        onSave(
                            editingProfile?.id,
                            presetId,
                            name,
                            baseUrl,
                            model,
                            supportsVision,
                            temperature,
                            maxTokensText.toIntOrNull() ?: 1536,
                            systemAddon,
                            apiKey,
                            makeActive,
                        )
                    },
                    enabled = urlValidation is UrlValidationResult.Valid,
                    modifier = Modifier.weight(1f).height(50.dp).testTag("save_profile_button"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Enregistrer")
                }
            }
        }
    }
}
