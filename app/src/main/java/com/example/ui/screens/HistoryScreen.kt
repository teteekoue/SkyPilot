package com.example.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.AgentMemoryEntity
import com.example.data.db.AgentSessionEntity
import com.example.ui.components.GlassCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CoralStop
import com.example.ui.theme.EmeraldReady
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val HistoryFilters = listOf(
    "ALL" to "Tout",
    "MEMORY" to "Mémoire",
    "DONE" to "Terminés",
    "STOPPED" to "Arrêtés",
    "ERROR" to "Erreurs",
)

@Composable
fun HistoryScreen(
    sessions: List<AgentSessionEntity>,
    memories: List<AgentMemoryEntity>,
    activeFilter: String,
    onFilterChange: (String) -> Unit,
    onOpenSession: (AgentSessionEntity) -> Unit,
    onClearAll: () -> Unit,
    onAddMemoryFact: (String) -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onClearMemories: () -> Unit,
) {
    val dateFormat = remember { SimpleDateFormat("dd MMM · HH:mm", Locale.FRENCH) }
    val filtered = remember(sessions, activeFilter) {
        if (activeFilter == "ALL") sessions else sessions.filter { it.status == activeFilter }
    }
    var newFact by remember { mutableStateOf("") }
    val showMemoryTab = activeFilter == "MEMORY"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionHeader(
                title = if (showMemoryTab) "Mémoire de l'agent" else "Journal d'exécution",
                subtitle = if (showMemoryTab) {
                    "${memories.size} souvenir(s) persistant(s)"
                } else {
                    "${sessions.size} session(s) enregistrée(s)"
                },
                trailing = {
                    val canClear = if (showMemoryTab) memories.isNotEmpty() else sessions.isNotEmpty()
                    if (canClear) {
                        IconButton(
                            onClick = if (showMemoryTab) onClearMemories else onClearAll,
                            modifier = Modifier.testTag(if (showMemoryTab) "clear_memories_button" else "clear_history_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteSweep,
                                contentDescription = if (showMemoryTab) "Effacer toute la mémoire" else "Effacer tout l'historique",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HistoryFilters.forEach { (code, label) ->
                    val chipLabel = if (code == "MEMORY" && memories.isNotEmpty()) {
                        "$label (${memories.size})"
                    } else {
                        label
                    }
                    FilterChip(
                        selected = activeFilter == code,
                        onClick = { onFilterChange(code) },
                        label = { Text(chipLabel) },
                        modifier = Modifier.testTag("history_filter_$code"),
                    )
                }
            }
        }

        if (showMemoryTab) {
            item {
                GlassCard {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Ajouter un souvenir durable", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "SkyPilot réinjecte automatiquement vos faits et le résumé des tâches récentes pour pouvoir continuer une action sans tout réexpliquer.",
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
                            value = newFact,
                            onValueChange = { newFact = it },
                            placeholder = { Text("Ex: J'utilise Kleki dans Chrome…") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f).testTag("memory_fact_input"),
                        )
                        Button(
                            onClick = {
                                if (newFact.isNotBlank()) {
                                    onAddMemoryFact(newFact)
                                    newFact = ""
                                }
                            },
                            enabled = newFact.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.height(52.dp).testTag("add_memory_fact_button"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Ajouter")
                            Spacer(Modifier.width(4.dp))
                            Text("Noter")
                        }
                    }
                }
            }

            if (memories.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 44.dp),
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
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(44.dp),
                            )
                            Text("Mémoire vierge", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Après chaque tâche, l'agent enregistre automatiquement ce qu'il a fait pour enchaîner facilement sur la suite.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            } else {
                items(memories, key = { it.id }) { mem ->
                    val isFact = mem.kind == "FACT"
                    GlassCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            StatusPill(
                                label = if (isFact) "Fait durable" else "Tâche mémorisée",
                                dotColor = if (isFact) EmeraldReady else MaterialTheme.colorScheme.primary,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = dateFormat.format(Date(mem.updatedAt)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                IconButton(onClick = { onDeleteMemory(mem.id) }) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = "Supprimer ce souvenir",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = mem.content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        } else if (filtered.isEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 24.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp),
                        )
                        Text(
                            text = if (sessions.isEmpty()) "Aucune tâche exécutée" else "Aucun résultat pour ce filtre",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Chaque session SkyPilot conserve les étapes, coordonnées et raisonnements de l'agent ici sur votre appareil.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { session ->
                val (statusLabel, statusColor) = when (session.status) {
                    "DONE" -> "Terminé" to EmeraldReady
                    "ERROR" -> "Erreur" to CoralStop
                    "STOPPED" -> "Arrêté" to AmberWarn
                    else -> "En cours" to MaterialTheme.colorScheme.primary
                }
                GlassCard(onClick = { onOpenSession(session) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusPill(label = statusLabel, dotColor = statusColor)
                        Text(
                            text = dateFormat.format(Date(session.startedAt)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = session.prompt,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (session.summary.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = session.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "${session.stepCount} étape(s) · ${session.providerName} · ${session.modelName.substringAfterLast('/')}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
