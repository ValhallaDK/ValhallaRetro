package com.swordfish.lemuroid.app.mobile.feature.home

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.swordfish.lemuroid.app.mobile.feature.main.MainRoute
import com.swordfish.lemuroid.app.mobile.feature.main.navigateToRoute
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidGameImage
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidSystemCard
import com.swordfish.lemuroid.app.shared.systems.MetaSystemInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.shared.compose.layout.LazyWeightedVerticalGrid
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidGameCard
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidScaffold
import com.swordfish.lemuroid.app.mobile.shared.compose.utils.games
import com.swordfish.lemuroid.app.utils.android.ComposableLifecycle
import com.swordfish.lemuroid.common.displayDetailsSettingsScreen
import com.swordfish.lemuroid.lib.library.db.entity.Game

@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    navController: NavController,
    commonActions: @Composable RowScope.() -> Unit,
    viewModel: HomeViewModel,
    onGameClick: (Game) -> Unit,
    onGameLongClick: (Game) -> Unit,
    onOpenCoreSelection: () -> Unit,
) {
    val context = LocalContext.current
    val applicationContext = context.applicationContext
    val gridState = rememberLazyGridState()

    LaunchedEffect(viewModel, gridState) {
        viewModel.gameLaunches.collect { gridState.scrollToItem(0) }
    }

    ComposableLifecycle { _, event ->
        when (event) {
            Lifecycle.Event.ON_RESUME -> {
                viewModel.updateMicrophonePermission(applicationContext)
            }
            else -> { }
        }
    }

    val permissionsLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { isGranted: Boolean ->
            if (!isGranted) {
                context.displayDetailsSettingsScreen()
            }
        }

    val state = viewModel.getViewStates().collectAsState(HomeViewModel.UIState())

    LemuroidScaffold(
        modifier = modifier,
        navController = navController,
        title = { Text(stringResource(R.string.valhalla_brand), color = MaterialTheme.colorScheme.primary) },
        actions = commonActions,
        content = { paddingValues ->
            HomeScreenContent(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                state = state.value,
                gridState = gridState,
                games = viewModel.games.collectAsLazyPagingItems(),
                systems = viewModel.systems.collectAsState(emptyList()).value,
                onStore = { navController.navigateToRoute(MainRoute.ROM_BROWSER) },
                onFavorites = { navController.navigateToRoute(MainRoute.FAVORITES) },
                onSystem = { navController.navigate(MainRoute.SYSTEM_GAMES.route.replace("{metaSystemId}", it.metaSystem.name)) },
                onGameClicked = onGameClick,
                onGameLongClick = onGameLongClick,
                onOpenCoreSelection = onOpenCoreSelection,
                onEnableMicrophoneClicked = { permissionsLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                onSetDirectoryClicked = { viewModel.changeLocalStorageFolder(context) },
            )
        },
    )
}

@Composable
private fun HomeScreenContent(
    modifier: Modifier,
    state: HomeViewModel.UIState,
    gridState: LazyGridState,
    games: LazyPagingItems<Game>,
    systems: List<MetaSystemInfo>,
    onStore: () -> Unit,
    onFavorites: () -> Unit,
    onSystem: (MetaSystemInfo) -> Unit,
    onGameClicked: (Game) -> Unit,
    onGameLongClick: (Game) -> Unit,
    onOpenCoreSelection: () -> Unit,
    onEnableMicrophoneClicked: () -> Unit,
    onSetDirectoryClicked: () -> Unit,
) {
    if (state.showNoGamesCard) {
        HomeEmptyView(
            modifier = modifier,
            enabled = !state.indexInProgress,
            onSetDirectoryClicked = onSetDirectoryClicked,
            onStore = onStore,
        )
        return
    }

    LazyWeightedVerticalGrid(
        modifier = modifier,
        state = gridState,
        contentPadding = PaddingValues(16.dp),
        spacing = 12.dp,
        targetItemWidth = 160.dp,
    ) {
        item(key = "valhalla-hero", span = { GridItemSpan(maxLineSpan) }) {
            HomeHero(games.itemSnapshotList.items.firstOrNull { it.lastPlayedAt != null }, onGameClicked, onStore, onFavorites)
        }
        if (systems.isNotEmpty()) item(key = "valhalla-systems", span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.valhalla_your_systems), style = MaterialTheme.typography.titleLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(systems, key = { it.metaSystem.name }) { system ->
                        LemuroidSystemCard(Modifier.width(136.dp), system, onClick = { onSystem(system) })
                    }
                }
            }
        }
        if (state.showNoMicrophonePermissionCard) {
            item(
                key = "notice-microphone-permission",
                contentType = "notice",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                HomeNotification(
                    titleId = R.string.home_microphone_title,
                    messageId = R.string.home_microphone_message,
                    actionId = R.string.home_microphone_action,
                    onAction = onEnableMicrophoneClicked,
                )
            }
        }
        if (state.showDesmumeDeprecatedCard) {
            item(
                key = "notice-desmume-deprecated",
                contentType = "notice",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                HomeNotification(
                    titleId = R.string.home_notification_desmume_deprecated_title,
                    messageId = R.string.home_notification_desmume_deprecated_message,
                    actionId = R.string.home_notification_change_core_action,
                    onAction = onOpenCoreSelection,
                )
            }
        }
        if (state.showCitraDeprecatedCard) {
            item(
                key = "notice-citra-deprecated",
                contentType = "notice",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                HomeNotification(
                    titleId = R.string.home_notification_citra_deprecated_title,
                    messageId = R.string.home_notification_citra_deprecated_message,
                    actionId = R.string.home_notification_change_core_action,
                    onAction = onOpenCoreSelection,
                )
            }
        }
        item(key = "valhalla-library", span = { GridItemSpan(maxLineSpan) }) {
            Text(stringResource(R.string.valhalla_library), style = MaterialTheme.typography.titleLarge)
        }
        games(games) { game ->
            if (game == null) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f),
                )
            } else {
                LemuroidGameCard(
                    modifier = Modifier.animateItem(),
                    game = game,
                    onClick = { onGameClicked(game) },
                    onLongClick = { onGameLongClick(game) },
                )
            }
        }
    }
}

@Composable
private fun HomeEmptyView(
    modifier: Modifier,
    enabled: Boolean,
    onSetDirectoryClicked: () -> Unit,
    onStore: () -> Unit,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Image(painterResource(R.drawable.valhalla_retro_adaptive), contentDescription = null, modifier = Modifier.size(100.dp).clip(MaterialTheme.shapes.large))
            Text(
                text = stringResource(R.string.home_empty_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.home_empty_message),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onSetDirectoryClicked, enabled = enabled) {
                Text(stringResource(R.string.home_empty_action))
            }
            OutlinedButton(onClick = onStore) { Text(stringResource(R.string.valhalla_open_store)) }
        }
    }
}

@Composable
private fun HomeNotification(
    titleId: Int,
    messageId: Int,
    actionId: Int,
    onAction: () -> Unit = { },
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(titleId),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(messageId),
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(
                modifier = Modifier.align(Alignment.End),
                onClick = onAction,
            ) {
                Text(stringResource(id = actionId))
            }
        }
    }
}

@Composable
private fun HomeHero(game: Game?, onGameClick: (Game) -> Unit, onStore: () -> Unit, onFavorites: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer)) {
        Column(
            modifier = Modifier.fillMaxWidth().background(
                Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.20f), colors.surfaceContainer, colors.background))
            ).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(R.drawable.valhalla_retro_adaptive), contentDescription = null, modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.medium))
                Text(stringResource(R.string.valhalla_brand), color = colors.primary, style = MaterialTheme.typography.titleLarge)
            }
            if (game != null) {
                Text(stringResource(R.string.valhalla_continue), color = colors.primary, style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.width(92.dp).clip(MaterialTheme.shapes.small)) { LemuroidGameImage(game = game) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(game.titleWithoutTags.ifBlank { game.title }, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Button(onClick = { onGameClick(game) }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Text(stringResource(R.string.valhalla_play))
                        }
                    }
                }
            } else {
                Text(stringResource(R.string.valhalla_library), style = MaterialTheme.typography.headlineMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onStore, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.valhalla_open_store)) }
                OutlinedButton(onClick = onFavorites, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.valhalla_nav_favorites)) }
            }
        }
    }
}
