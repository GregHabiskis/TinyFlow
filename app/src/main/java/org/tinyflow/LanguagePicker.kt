// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val popular = listOf(Language.EN, Language.HI, Language.BN, Language.ES, Language.AR, Language.FR)

@Composable
internal fun LanguagePicker(selected: Language, auto: Boolean, dismiss: () -> Unit,
                            choose: (Language) -> Unit, onAuto: () -> Unit) {
    val context = LocalContext.current
    val revision by Models.invalidation.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(query) { Language.entries.filter { it.matches(query) } }
    val autoSet = remember(revision) { Models.autoSet(context) }
    val installedChoices = remember(revision) { Models.installedChoices(context) }
    val autoLangs = remember(revision) { Models.autoLanguages(context) }
    val canAuto = remember(revision) { Models.canAuto(context) }
    val lidReady = remember(revision) { Models.lidReady(context) }
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.imePadding().padding(12.dp).widthIn(max = 520.dp).fillMaxWidth().fillMaxHeight(.92f),
            shape = RoundedCornerShape(26.dp)) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Dictation language", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = dismiss) { Text("Close") }
                }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Search languages") }, shape = RoundedCornerShape(18.dp),
                    trailingIcon = {
                        if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("Clear") }
                    })
                Spacer(Modifier.height(10.dp))
                LazyColumn(Modifier.weight(1f), state = list) {
                    if (query.isBlank()) {
                        item {
                            Text("Download once from Hugging Face. Some languages share a pack.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        item {
                            Heading("Auto-detect")
                            Row(Modifier.fillMaxWidth().clickable(enabled = canAuto) { onAuto() }
                                .padding(vertical = 8.dp).heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text("Auto-detect language", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        if (autoLangs.isEmpty()) "Download at least 2 languages below first"
                                        else if (!canAuto) "Download another distinct language below to enable"
                                        else autoLangs.joinToString(" · ") { it.label },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(when {
                                    auto && canAuto && lidReady -> "✓ Selected"
                                    canAuto && !lidReady -> "Download · ${(Models.lid.bytes + 1048575) / 1048576} MiB"
                                    else -> "Use auto"
                                }, style = MaterialTheme.typography.labelMedium,
                                    color = if (canAuto) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (installedChoices.isNotEmpty()) {
                                Text("Detect among", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
                                installedChoices.forEach { lang ->
                                    val checked = lang in autoSet
                                    Row(Modifier.fillMaxWidth().clickable {
                                        Models.setAutoLanguage(context, lang, !checked)
                                    }.heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = checked, onCheckedChange = {
                                            Models.setAutoLanguage(context, lang, it)
                                        })
                                        Text(lang.label, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                Text("Download another language below to add it; selecting a language switches back to fixed mode.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 6.dp))
                            } else {
                                Text("Download two languages below to enable automatic detection with TinyLID.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 6.dp))
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))
                        }
                        item { Heading("Popular") }
                        items(popular, key = { "popular-" + it.code }) { choice ->
                            Choice(choice, if (auto) null else selected,
                                remember(choice, revision) { Models.pack(context, choice).ready }, choose)
                        }
                    }
                    item { Heading(if (query.isBlank()) "All languages · ${matches.size}" else "Results · ${matches.size}") }
                    if (matches.isEmpty()) item { Text("No matches. Try a different name or language code.") }
                    items(matches, key = { it.code }) { choice ->
                        Choice(choice, if (auto) null else selected,
                            remember(choice, revision) { Models.pack(context, choice).ready }, choose)
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(title: String) {
    Text(title, Modifier.padding(top = 18.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Choice(choice: Language, selected: Language?, ready: Boolean, choose: (Language) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable { choose(choice) }.heightIn(min = 58.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(choice.label, style = MaterialTheme.typography.bodyLarge)
            if (!choice.label.equals(choice.nativeName, true)) {
                Text(choice.nativeName, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Text(when {
            !ready -> "Download · ${(choice.model.bytes + 1048575) / 1048576} MiB"
            choice == selected -> "✓ Selected"
            else -> "Use offline"
        }, style = MaterialTheme.typography.labelMedium, color = if (ready) colors.primary else colors.onSurfaceVariant)
    }
    HorizontalDivider(color = colors.onSurface.copy(alpha = .08f))
}
