package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.AgentMemoryEntity
import com.example.ui.components.GlassCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.CoralStop
import com.example.ui.theme.EmeraldReady
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class MemoryFilterKind(val label: String) {
    ALL("Tout"),
    FACT("Faits"),
    EPISODE("Tâches"),
}

fun LazyListScope.memorySettingsTabItems(
    memories: List<AgentMemoryEntity>,
    memoryEnabled: Boolean,
    searchQuery: String,
    activeFilter: MemoryFilterKind,
    newFactDraft: String,
    dateFormat: SimpleDateFormat,
    onMemoryEnabledChange: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onFilterChange: (MemoryFilterKind) -> Unit,
    onNewFactDraftChange: (String) -> Unit,
    onAddFact: () -> Unit,
    onEditMemory: (AgentMemoryEntity) -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onRequestClearAll: () -> Unit,
) {
    val factsCount = memories.count { it.kind == "FACT" }
    val episodesCount = memories.count { it.kind != "FACT" }
    val filtered = memories.filter { mem ->
        val matchesKind = when (activeFilter) {
            MemoryFilterKind.ALL -> true
            MemoryFilterKind.FACT -> mem.kind == "FACT"
            MemoryFilterKind.EPISODE -> mem.kind != "FACT"
        }
        val q = searchQuery.trim()
        val matchesQuery = q.isEmpty() ||
            mem.content.contains(q, ignoreCase = true) ||
            mem.packageName.contains(q, ignoreCase = true) ||
            mem.relatedPrompt.contains(q, ignoreCase = true)
        matchesKind && matchesQuery
    }

    // Overview & Master Switch
    item(key = "mem_overview") {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(
                1.dp,
                if (memoryEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {
            Column(
                modifier = Modifier
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (memoryEnabled) 0.45f else 0.14f),
                                MaterialTheme.colorScheme.surface,
                            )
                        )
                    )
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Psychology,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Column {
                            Text(
                                text = "Mémoire persistante",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (memoryEnabled) "Active entre vos tâches" else "En pause",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Switch(
                        checked = memoryEnabled,
                        onCheckedChange = onMemoryEnabledChange,
                        modifier = Modifier.testTag("settings_memory_toggle"),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MemoryStatPill(
                        value = factsCount.toString(),
                        label = "Faits durables",
                        accent = EmeraldReady,
                        modifier = Modifier.weight(1f),
                    )
                    MemoryStatPill(
                        value = episodesCount.toString(),
                        label = "Tâches retenues",
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (memories.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onRequestClearAll,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CoralStop.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("settings_clear_memories_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = null,
                            tint = CoralStop,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Tout effacer (${memories.size})", color = CoralStop)
                    }
                }
            }
        }
    }

    // Add manual memory fact
    item(key = "mem_add_card") {
        GlassCard {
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
                    text = "Ajouter un fait durable",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Tout ce que vous notez ici (préférence, contexte, habitude) est réinjecté automatiquement à l'agent.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newFactDraft,
                    onValueChange = onNewFactDraftChange,
                    placeholder = { Text("Ex : Réponds toujours en français…") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).testTag("settings_memory_add_input"),
                )
                Button(
                    onClick = onAddFact,
                    enabled = newFactDraft.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.height(54.dp).testTag("settings_memory_add_button"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Ajouter", modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Noter")
                }
            }
        }
    }

    // Search + Filter Row
    item(key = "mem_filters") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("Rechercher dans la mémoire…") },
                singleLine = true,
                leadingIcon = {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "Effacer la recherche")
                        }
                    }
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("settings_memory_search_input"),
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MemoryFilterKind.entries.forEach { kind ->
                    val count = when (kind) {
                        MemoryFilterKind.ALL -> memories.size
                        MemoryFilterKind.FACT -> factsCount
                        MemoryFilterKind.EPISODE -> episodesCount
                    }
                    FilterChip(
                        selected = activeFilter == kind,
                        onClick = { onFilterChange(kind) },
                        label = { Text("${kind.label} ($count)") },
                        modifier = Modifier.testTag("settings_memory_filter_${kind.name}"),
                    )
                }
            }
        }
    }

    if (filtered.isEmpty()) {
        item(key = "mem_empty") {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Psychology,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(44.dp),
                    )
                    Text(
                        text = if (memories.isEmpty()) "Mémoire vierge" else "Aucun résultat",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = if (memories.isEmpty()) {
                            "Les faits et résumés de tâches enregistrés par l'agent apparaîtront ici."
                        } else {
                            "Essayez un autre filtre ou un autre mot-clé."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    } else {
        items(filtered, key = { "mem_${it.id}" }) { mem ->
            val isFact = mem.kind == "FACT"
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        StatusPill(
                            label = if (isFact) "Fait" else "Tâche",
                            dotColor = if (isFact) EmeraldReady else MaterialTheme.colorScheme.primary,
                        )
                        if (mem.packageName.isNotBlank() && mem.packageName != "inconnu") {
                            Text(
                                text = mem.packageName.substringAfterLast('.'),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = dateFormat.format(Date(mem.updatedAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = mem.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { onEditMemory(mem) },
                        modifier = Modifier.testTag("edit_memory_${mem.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Modifier ce souvenir",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = { onDeleteMemory(mem.id) },
                        modifier = Modifier.testTag("delete_memory_${mem.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = "Supprimer ce souvenir",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryStatPill(
    value: String,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.3f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
            Column {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun EditMemoryDialog(
    memory: AgentMemoryEntity,
    draft: String,
    onDraftChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (memory.kind == "FACT") "Modifier ce fait" else "Modifier ce souvenir")
        },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("edit_memory_dialog_input"),
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = draft.isNotBlank(),
                modifier = Modifier.testTag("edit_memory_dialog_save"),
            ) {
                Text("Enregistrer")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annuler")
            }
        },
    )
}

@Composable
fun ClearMemoriesConfirmDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Effacer toute la mémoire ?") },
        text = {
            Text("Les $count souvenirs enregistrés par l'agent seront définitivement supprimés.")
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CoralStop,
                    contentColor = Color(0xFF2B0812),
                ),
                modifier = Modifier.testTag("confirm_clear_memories_button"),
            ) {
                Text("Effacer")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annuler")
            }
        },
    )
}
