// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VideogameAsset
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.app.shared.library.LibraryIndexScheduler
import com.swordfish.lemuroid.lib.library.db.RetrogradeDatabase
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidSystemImage
import com.swordfish.lemuroid.app.shared.systems.MetaSystemInfo
import com.swordfish.lemuroid.lib.library.metaSystemID
import com.swordfish.lemuroid.lib.library.metadata.GameMetadata
import com.swordfish.lemuroid.metadata.libretrodb.LibretroDBMetadataProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun RomBrowserScreen(
    database: RetrogradeDatabase,
    metadataProvider: LibretroDBMetadataProvider,
    lifecycle: Lifecycle,
    busy: Boolean,
    onPlay: (Game) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val manager = remember(context) { WorkManager.getInstance(context) }
    val downloads by remember(manager) { manager.getWorkInfosByTagFlow(RomDownloadWork.QUEUE) }
        .collectAsState(initial = emptyList())
    var sources by remember { mutableStateOf(RomCatalog.configuredSources(context)) }
    var selected by remember { mutableStateOf(sources.firstOrNull()) }
    var sourceInput by rememberSaveable { mutableStateOf("") }
    var editingSourceUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceName by rememberSaveable { mutableStateOf("") }
    var sourcePermission by rememberSaveable { mutableStateOf("") }
    var sourceConsoleIds by remember { mutableStateOf(emptySet<String>()) }
    var showConsolePicker by remember { mutableStateOf(false) }
    var sourceAuthorized by rememberSaveable { mutableStateOf(false) }
    var sourceAdvanced by rememberSaveable { mutableStateOf(false) }
    var addingSource by remember { mutableStateOf(false) }
    var prefetchedSource by remember { mutableStateOf<Pair<RomSource, List<RomEntry>>?>(null) }
    var sourceError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(emptyList<RomEntry>()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var forceRefresh by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<RomEntry, Boolean>?>(null) }
    var showDirect by remember { mutableStateOf(false) }
    var directLink by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showSources by rememberSaveable { mutableStateOf(sources.isEmpty()) }
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var consoleFilter by rememberSaveable { mutableStateOf("*") }
    var playWorkId by rememberSaveable { mutableStateOf<String?>(null) }
    var playUri by rememberSaveable { mutableStateOf<String?>(null) }
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val scope = rememberCoroutineScope()
    val notRecognized = stringResource(R.string.rom_browser_not_recognized)
    val alreadyDownloaded = stringResource(R.string.rom_browser_already_downloaded)
    val queueError = stringResource(R.string.rom_browser_queue_error)
    val sourceSetupError = stringResource(R.string.rom_store_source_setup_error)

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val targetWork = downloads.firstOrNull { it.id.toString() == playWorkId }
    LaunchedEffect(playWorkId, targetWork?.state) {
        val work = targetWork ?: return@LaunchedEffect
        if (!work.state.isFinished) return@LaunchedEffect
        playWorkId = null
        val uri = work.outputData.getString("romUri")
        if (work.state == WorkInfo.State.SUCCEEDED && uri != null && work.outputData.getString("error") == null) {
            playUri = uri
        } else {
            message = work.outputData.getString("error") ?: queueError
        }
    }

    // Only launch from the resumed browser screen, and only after the actual ROM
    // has been indexed. Leaving the screen does not start a game in the background.
    LaunchedEffect(playUri, busy, resumed) {
        val uri = playUri ?: return@LaunchedEffect
        if (busy || !resumed) return@LaunchedEffect
        repeat(30) {
            val game = withContext(Dispatchers.IO) { database.gameDao().selectByFileUri(uri) }
            if (game != null) {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    playUri = null
                    onPlay(game)
                }
                return@LaunchedEffect
            }
            delay(1000)
        }
        playUri = null
        message = notRecognized
    }

    fun requestEntry(entry: RomEntry, play: Boolean, confirmed: Boolean = false) {
        scope.launch {
            try {
                val cached = withContext(Dispatchers.IO) {
                    RomDownloadWork.destinationFor(context, entry).takeIf { it.isFile && it.length() > 0L }
                        ?.toUri()?.toString()
                }
                if (cached != null) {
                    if (play) {
                        playWorkId = null
                        playUri = cached
                        if (withContext(Dispatchers.IO) { database.gameDao().selectByFileUri(cached) } == null) {
                            LibraryIndexScheduler.scheduleLibrarySync(context)
                        }
                    } else {
                        message = alreadyDownloaded
                    }
                    return@launch
                }
                val key = RomDownloadWork.ENTRY_TAG + RomDownloadWork.entryKey(entry)
                val existing = withContext(Dispatchers.IO) {
                    manager.getWorkInfosByTag(key).get().firstOrNull { !it.state.isFinished }
                }
                if (existing != null) {
                    if (play) {
                        playUri = null
                        playWorkId = existing.id.toString()
                    }
                    return@launch
                }
                if (!confirmed) {
                    pending = entry to play
                    return@launch
                }
                val id = RomDownloadWork.enqueue(context, entry)
                if (play) {
                    playUri = null
                    playWorkId = id.toString()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: queueError
            }
        }
    }

    LaunchedEffect(selected, refresh) {
        entries = emptyList()
        consoleFilter = "*"
        message = null
        loading = false
        val source = selected ?: return@LaunchedEffect
        loading = true
        try {
            val prefetched = prefetchedSource
            prefetchedSource = null
            val forced = forceRefresh
            forceRefresh = false
            entries = withContext(Dispatchers.IO) {
                if (prefetched != null && prefetched.first == source) {
                    RomCatalogCache.write(context, source, prefetched.second)
                    prefetched.second
                } else {
                    val cached = if (forced) null else RomCatalogCache.read(context, source)
                    cached ?: RomCatalog.read(source).also { RomCatalogCache.write(context, source, it) }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            message = error.message ?: "Catalog could not be loaded"
        } finally {
            loading = false
        }
    }

    val consoleCounts = remember(entries) { entries.groupingBy(RomCatalog::systemFor).eachCount() }
    val consoles = remember(consoleCounts) { consoleCounts.keys.sorted() }
    val showOverview = consoleFilter == "*" && query.isBlank() && entries.isNotEmpty()
    val filtered = remember(entries, query, consoleFilter) {
        entries.filter {
            (consoleFilter == "*" || RomCatalog.systemFor(it) == consoleFilter) &&
                (it.title.contains(query, ignoreCase = true) ||
                    RomCatalog.systemFor(it).contains(query, ignoreCase = true) ||
                    it.filename.contains(query, ignoreCase = true))
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 152.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.rom_browser_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.rom_browser_legal), style = MaterialTheme.typography.bodyMedium)
                if (sources.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowItems(sources, key = { it.url }) { source ->
                            FilterChip(
                                selected = selected == source,
                                onClick = { selected = source; showSources = false },
                                label = { Text(source.name) },
                            )
                        }
                    }
                }
                if (playWorkId != null || playUri != null) {
                    Text(stringResource(R.string.rom_browser_pending_play), color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = { playWorkId = null; playUri = null }) {
                        Text(stringResource(R.string.rom_browser_cancel_autoplay))
                    }
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { showSources = !showSources }) {
                        Text(stringResource(R.string.rom_browser_sources))
                    }
                    TextButton(onClick = { showQueue = !showQueue }) {
                        Text(stringResource(R.string.rom_store_download_count, downloads.count { !it.state.isFinished }))
                    }
                }
            }
        }

        if (showSources) item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.rom_browser_sources), style = MaterialTheme.typography.titleLarge)
                if (sources.none { it.url == HomebrewHub.SOURCE_URL }) {
                    TextButton(onClick = {
                        editingSourceUrl = null
                        sourceInput = HomebrewHub.SOURCE_URL
                        sourceName = "Homebrew Hub"
                        sourcePermission = ""
                        sourceConsoleIds = emptySet()
                        sourceAuthorized = false
                        sourceError = null
                    }, enabled = !addingSource) {
                        Text(stringResource(R.string.rom_store_add_homebrew_hub))
                    }
                    Text(stringResource(R.string.rom_store_homebrew_hub_hint), style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    value = sourceInput,
                    onValueChange = { sourceInput = it; sourceAuthorized = false; sourceConsoleIds = emptySet() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.rom_browser_source_url)) },
                    singleLine = true,
                )
                Text(stringResource(R.string.rom_store_source_help), style = MaterialTheme.typography.bodySmall)
                val recognizedSource = runCatching {
                    StoreAdapters.recognize(RomCatalog.validUrl(sourceInput)) != null
                }.getOrDefault(false)
                val archiveSource = InternetArchiveCatalog.recognize(sourceInput) != null
                if (archiveSource) {
                    Text(stringResource(R.string.rom_store_archive_disclaimer), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { showConsolePicker = true }, enabled = !addingSource) {
                        Text(if (sourceConsoleIds.isEmpty()) stringResource(R.string.rom_store_choose_all_consoles) else stringResource(R.string.rom_store_choose_consoles_count, sourceConsoleIds.size))
                    }
                }
                if (!recognizedSource || archiveSource) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sourceAuthorized, onCheckedChange = { sourceAuthorized = it }, enabled = !addingSource)
                        Text(stringResource(R.string.rom_store_source_authorized), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                TextButton(onClick = { sourceAdvanced = !sourceAdvanced }) {
                    Text(stringResource(R.string.rom_store_source_advanced))
                }
                if (sourceAdvanced) {
                    OutlinedTextField(
                        value = sourceName,
                        onValueChange = { sourceName = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.rom_store_source_name)) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = sourcePermission,
                        onValueChange = { sourcePermission = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.rom_store_source_permission)) },
                        singleLine = true,
                    )
                }
                if (addingSource) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                sourceError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch {
                            addingSource = true
                            sourceError = null
                            try {
                                val permission = sourcePermission.ifBlank { if (sourceAuthorized) RomCatalog.OWNER_PERMISSION else "" }
                                val candidate = RomCatalog.newSource(sourceInput, sourceName, permission, if (archiveSource) sourceConsoleIds else emptySet())
                                val preview = withContext(Dispatchers.IO) { RomCatalog.read(candidate) }
                                prefetchedSource = candidate to preview
                                sources = sources.filterNot { it.url == candidate.url || it.url == editingSourceUrl } + candidate
                                RomCatalog.saveConfiguredSources(context, sources)
                                selected = candidate
                                sourceInput = ""
                                editingSourceUrl = null
                                sourceName = ""
                                sourcePermission = ""
                                sourceConsoleIds = emptySet()
                                sourceAuthorized = false
                                sourceAdvanced = false
                                refresh++
                                showSources = false
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                sourceError = sourceSetupError + "\n" + (error.message ?: "")
                            } finally {
                                addingSource = false
                            }
                        }
                    }, enabled = sourceInput.isNotBlank() && !addingSource && (!archiveSource || sourceAuthorized)) {
                        Text(stringResource(R.string.rom_browser_add_source))
                    }
                    TextButton(onClick = { directLink = null; showDirect = true }) {
                        Text(stringResource(R.string.rom_browser_direct))
                    }
                }
            }
        }

        if (showSources) items(sources, key = { "source:" + it.url }, span = { GridItemSpan(maxLineSpan) }) { source ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text(source.name, style = MaterialTheme.typography.titleMedium)
                    Text(source.url, style = MaterialTheme.typography.bodySmall)
                    if (InternetArchiveCatalog.recognize(source.url) != null) {
                        Text(if (source.consoles.isEmpty()) stringResource(R.string.rom_store_choose_all_consoles) else stringResource(R.string.rom_store_choose_consoles_count, source.consoles.size), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { forceRefresh = source == selected; selected = source; refresh++; showSources = false }) {
                            Text(stringResource(if (source == selected) R.string.rom_browser_refresh else R.string.rom_browser_open))
                        }
                        TextButton(onClick = {
                            editingSourceUrl = source.url
                            sourceInput = source.url
                            sourceName = source.name
                            sourceConsoleIds = source.consoles
                            sourceAuthorized = source.permission.isNotBlank()
                            sourcePermission = source.permission.takeUnless { it == RomCatalog.OWNER_PERMISSION }.orEmpty()
                            sourceAdvanced = false
                            sourceError = null
                        }, enabled = !addingSource) {
                            Text(stringResource(R.string.rom_store_source_edit))
                        }
                        TextButton(onClick = {
                            sources = sources - source
                            RomCatalog.saveConfiguredSources(context, sources)
                            if (selected == source) selected = sources.firstOrNull()
                        }) {
                            Text(stringResource(R.string.rom_browser_remove))
                        }
                    }
                }
            }
        }

        if (showQueue) item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.rom_browser_downloads), style = MaterialTheme.typography.titleLarge)
                if (downloads.isEmpty()) Text(stringResource(R.string.rom_browser_queue_empty))
            }
        }

        if (showQueue) items(
            downloads.sortedBy { if (it.state == WorkInfo.State.RUNNING) 0 else if (!it.state.isFinished) 1 else 2 },
            key = { "download:" + it.id },
            span = { GridItemSpan(maxLineSpan) },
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
                    val romUri = work.outputData.getString("romUri")
                    if (work.state == WorkInfo.State.SUCCEEDED && error == null && romUri != null) {
                        TextButton(onClick = { playWorkId = null; playUri = romUri }) {
                            Text(stringResource(R.string.rom_browser_play_now))
                        }
                    }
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

        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.rom_browser_catalog), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { forceRefresh = true; refresh++ }, enabled = selected != null && !loading) {
                        Text(stringResource(R.string.rom_browser_refresh))
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.rom_browser_search)) },
                    singleLine = true,
                )
                if (consoles.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(selected = consoleFilter == "*", onClick = { consoleFilter = "*" }, label = { Text(stringResource(R.string.rom_store_console_overview)) })
                        }
                        rowItems(consoles) { id ->
                            val label = GameSystem.all().firstOrNull { it.id.dbname == id }
                                ?.let { stringResource(it.titleResId) } ?: stringResource(R.string.rom_browser_auto)
                            FilterChip(selected = consoleFilter == id, onClick = { consoleFilter = id }, label = { Text(label) })
                        }
                    }
                    Text(stringResource(R.string.rom_store_results, filtered.size), style = MaterialTheme.typography.bodySmall)
                }
                if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (!loading && filtered.isEmpty()) {
                    Text(stringResource(if (selected == null) R.string.rom_browser_no_source else R.string.rom_browser_no_results))
                }
            }
        }

        if (showOverview) items(consoles, key = { "console:" + it }) { id ->
            val system = GameSystem.all().firstOrNull { it.id.dbname == id }
            val count = consoleCounts[id] ?: 0
            Card(onClick = { consoleFilter = id }, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (system != null) {
                        LemuroidSystemImage(MetaSystemInfo(system.metaSystemID(), count))
                    } else {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.VideogameAsset, contentDescription = null)
                        }
                    }
                    Column(Modifier.padding(10.dp)) {
                        Text(system?.let { stringResource(it.titleResId) } ?: stringResource(R.string.rom_browser_auto), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.rom_store_results, count), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (!showOverview) items(filtered) { entry ->
            val system = RomCatalog.systemFor(entry)
            val metadata by produceState<GameMetadata?>(null, entry.filename, system, entry.title) {
                value = null
                if (system.isNotBlank()) {
                    value = withContext(Dispatchers.IO) {
                        try {
                            metadataProvider.catalogMetadata(system, entry.filename, entry.title)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
            val imageUrl = entry.coverUrl.ifBlank { metadata?.thumbnail.orEmpty() }
            Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(MaterialTheme.shapes.medium).background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.background))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.VideogameAsset, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        if (imageUrl.isNotEmpty()) {
                            AsyncImage(
                                model = imageUrl,
                                contentDescription = entry.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit,
                            )
                        }
                    }
                    Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val systemLabel = GameSystem.all().firstOrNull { it.id.dbname == system }
                        ?.let { stringResource(it.titleResId) } ?: stringResource(R.string.rom_browser_auto)
                    Text(systemLabel, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    metadata?.developer?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(entry.license, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (entry.description.isNotBlank()) {
                        Text(entry.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Button(onClick = { requestEntry(entry, true) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.rom_browser_play_now))
                    }
                    TextButton(onClick = { requestEntry(entry, false) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.rom_browser_save_later))
                    }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Text(" ", modifier = Modifier.padding(bottom = 16.dp)) }
    }

    if (showConsolePicker) {
        CatalogConsolePicker(sourceConsoleIds, onDismiss = { showConsolePicker = false }, onApply = { sourceConsoleIds = it; showConsolePicker = false })
    }

    pending?.let { (entry, play) ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(entry.title) },
            text = {
                Column {
                    Text(stringResource(R.string.rom_browser_confirm, entry.license))
                    when (RomCatalog.systemFor(entry)) {
                        "mame2003plus" -> Text(stringResource(R.string.rom_browser_mame_compatibility), modifier = Modifier.padding(top = 12.dp))
                        "fbneo" -> Text(stringResource(R.string.rom_browser_fbneo_compatibility), modifier = Modifier.padding(top = 12.dp))
                        else -> Unit
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    pending = null
                    requestEntry(entry, play, confirmed = true)
                }) { Text(stringResource(if (play) R.string.rom_browser_play_now else R.string.rom_browser_save_later)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.rom_browser_cancel)) } },
        )
    }

    if (showDirect) {
        DirectRomDialog(
            initialUrl = directLink?.first.orEmpty(),
            initialFilename = directLink?.second.orEmpty(),
            onDismiss = { showDirect = false; directLink = null },
            onEntry = { entry, play -> showDirect = false; directLink = null; requestEntry(entry, play) },
        )
    }
}

@Composable
private fun CatalogConsolePicker(initial: Set<String>, onDismiss: () -> Unit, onApply: (Set<String>) -> Unit) {
    val systems = remember { GameSystem.all().sortedBy { it.id.dbname } }
    val all = remember(systems) { systems.map { it.id.dbname }.toSet() }
    var checked by remember { mutableStateOf(initial.ifEmpty { all }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rom_store_choose_consoles)) },
        text = {
            Column {
                Text(stringResource(R.string.rom_store_choose_consoles_help), style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { checked = all }) { Text(stringResource(R.string.rom_store_select_all)) }
                    TextButton(onClick = { checked = emptySet() }) { Text(stringResource(R.string.rom_store_select_none)) }
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    rowItems(systems, key = { it.id.dbname }) { system ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = system.id.dbname in checked, onCheckedChange = {
                                checked = if (it) checked + system.id.dbname else checked - system.id.dbname
                            })
                            Text(stringResource(system.titleResId))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(if (checked == all) emptySet() else checked) }, enabled = checked.isNotEmpty()) {
                Text(stringResource(R.string.rom_store_apply_consoles))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.rom_browser_cancel)) } },
    )
}

@Composable
private fun DirectRomDialog(
    initialUrl: String,
    initialFilename: String,
    onDismiss: () -> Unit,
    onEntry: (RomEntry, Boolean) -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var filename by remember { mutableStateOf(initialFilename) }
    var console by remember { mutableStateOf("") }
    var license by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun submit(play: Boolean) {
        runCatching {
            RomCatalog.validate(RomEntry(filename.substringBeforeLast('.'), url, filename, license, console))
        }.onSuccess { onEntry(it, play) }.onFailure { error = it.message }
    }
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
            Button(onClick = { submit(true) }) { Text(stringResource(R.string.rom_browser_play_now)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { submit(false) }) { Text(stringResource(R.string.rom_browser_save_later)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.rom_browser_cancel)) }
            }
        },
    )
}
