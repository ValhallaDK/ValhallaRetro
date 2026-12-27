// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.lib.library.GameSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun RomBrowserScreen() {
    val context = LocalContext.current.applicationContext
    val manager = remember(context) { WorkManager.getInstance(context) }
    val downloads by remember(manager) { manager.getWorkInfosByTagFlow(RomDownloadWork.QUEUE) }
        .collectAsState(initial = emptyList())
    var sources by remember { mutableStateOf(RomCatalog.sources(context)) }
    var selected by remember { mutableStateOf(sources.firstOrNull()) }
    var sourceInput by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(emptyList<RomEntry>()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var pending by remember { mutableStateOf<RomEntry?>(null) }
    var showDirect by remember { mutableStateOf(false) }

    LaunchedEffect(selected, refresh) {
        entries = emptyList()
        message = null
        val source = selected ?: return@LaunchedEffect
        loading = true
        try {
            entries = withContext(Dispatchers.IO) { RomCatalog.read(source) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            message = error.message ?: "Catalog could not be loaded"
        } finally {
            loading = false
        }
    }

    val filtered = remember(entries, query) {
        entries.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.system.contains(query, ignoreCase = true) ||
                it.filename.contains(query, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(stringResource(R.string.rom_browser_title), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.rom_browser_legal), style = MaterialTheme.typography.bodyMedium)
        }

        item {
            Text(stringResource(R.string.rom_browser_sources), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = sourceInput,
                onValueChange = { sourceInput = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.rom_browser_source_url)) },
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    runCatching { RomCatalog.validUrl(sourceInput) }
                        .onSuccess { url ->
                            sources = (sources + url).distinct()
                            RomCatalog.saveSources(context, sources)
                            selected = url
                            sourceInput = ""
                            refresh++
                        }
                        .onFailure { message = it.message }
                }, enabled = sourceInput.isNotBlank()) {
                    Text(stringResource(R.string.rom_browser_add_source))
                }
                TextButton(onClick = { showDirect = true }) {
                    Text(stringResource(R.string.rom_browser_direct))
                }
            }
        }

        items(sources, key = { "source:" + it }) { source ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text(source, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { selected = source; refresh++ }) {
                            Text(stringResource(if (source == selected) R.string.rom_browser_refresh else R.string.rom_browser_open))
                        }
                        TextButton(onClick = {
                            sources = sources - source
                            RomCatalog.saveSources(context, sources)
                            if (selected == source) selected = sources.firstOrNull()
                        }) {
                            Text(stringResource(R.string.rom_browser_remove))
                        }
                    }
                }
            }
        }

        item {
            Text(stringResource(R.string.rom_browser_downloads), style = MaterialTheme.typography.titleLarge)
            if (downloads.isEmpty()) Text(stringResource(R.string.rom_browser_queue_empty))
        }

        items(
            downloads.sortedBy { if (it.state == WorkInfo.State.RUNNING) 0 else if (!it.state.isFinished) 1 else 2 },
            key = { "download:" + it.id },
        ) { work ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(work.tags.firstOrNull { it.startsWith(RomDownloadWork.TITLE_TAG) }
                        ?.removePrefix(RomDownloadWork.TITLE_TAG) ?: "ROM")
                    val error = work.outputData.getString("error")
                    val status = when {
                        error != null -> stringResource(R.string.rom_browser_failed, error)
                        work.state == WorkInfo.State.SUCCEEDED -> stringResource(R.string.rom_browser_import_scheduled)
                        work.state == WorkInfo.State.RUNNING -> stringResource(R.string.rom_browser_downloading)
                        work.state == WorkInfo.State.FAILED -> stringResource(R.string.rom_browser_failed, "")
                        work.state == WorkInfo.State.CANCELLED -> stringResource(R.string.rom_browser_cancelled)
                        else -> stringResource(R.string.rom_browser_queued)
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall)
                    if (work.state == WorkInfo.State.RUNNING) {
                        val percent = work.progress.getInt("percent", -1)
                        if (percent >= 0) {
                            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                            Text("$percent%")
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }

        item {
            Text(stringResource(R.string.rom_browser_catalog), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.rom_browser_search)) },
                singleLine = true,
            )
            if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (!loading && filtered.isEmpty()) {
                Text(stringResource(if (selected == null) R.string.rom_browser_no_source else R.string.rom_browser_no_results))
            }
        }

        items(filtered) { entry ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                    val system = entry.system.ifEmpty {
                        GameSystem.findByUniqueFileExtension(entry.filename.substringAfterLast('.'))?.id?.dbname.orEmpty()
                    }
                    val systemLabel = GameSystem.all().firstOrNull { it.id.dbname == system }
                        ?.let { stringResource(it.titleResId) } ?: stringResource(R.string.rom_browser_auto)
                    Text(systemLabel + " • " + entry.license, style = MaterialTheme.typography.bodySmall)
                    Text(entry.filename, style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { pending = entry }) { Text(stringResource(R.string.rom_browser_download)) }
                }
            }
        }
        item { Text(" ", modifier = Modifier.padding(bottom = 16.dp)) }
    }

    pending?.let { entry ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(entry.title) },
            text = { Text(stringResource(R.string.rom_browser_confirm, entry.license)) },
            confirmButton = {
                Button(onClick = {
                    runCatching { RomDownloadWork.enqueue(context, entry) }
                        .onFailure { message = it.message }
                    pending = null
                }) { Text(stringResource(R.string.rom_browser_download)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.rom_browser_cancel)) } },
        )
    }

    if (showDirect) {
        DirectRomDialog(
            onDismiss = { showDirect = false },
            onEntry = { entry -> showDirect = false; pending = entry },
        )
    }
}

@Composable
private fun DirectRomDialog(onDismiss: () -> Unit, onEntry: (RomEntry) -> Unit) {
    var url by remember { mutableStateOf("") }
    var filename by remember { mutableStateOf("") }
    var console by remember { mutableStateOf("") }
    var license by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rom_browser_direct)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(url, { url = it }, label = { Text("HTTPS URL") }, singleLine = true)
                OutlinedTextField(filename, { filename = it }, label = { Text(stringResource(R.string.rom_browser_filename)) }, singleLine = true)
                OutlinedTextField(console, { console = it }, label = { Text(stringResource(R.string.rom_browser_system)) }, singleLine = true)
                OutlinedTextField(license, { license = it }, label = { Text(stringResource(R.string.rom_browser_license)) }, singleLine = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                runCatching {
                    RomCatalog.validate(RomEntry(filename.substringBeforeLast('.'), url, filename, license, console))
                }.onSuccess(onEntry).onFailure { error = it.message }
            }) { Text(stringResource(R.string.rom_browser_continue)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.rom_browser_cancel)) } },
    )
}
