package com.swordfish.lemuroid.app.mobile.feature.main

import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.shared.compose.utils.saveFocus

@Composable
fun MainNavigationBar(
    currentRoute: MainRoute,
    navController: NavHostController,
    navigationSuiteType: NavigationSuiteType,
) {
    MainNavigationRoutes.entries.forEach { destination ->
        val isSelected = currentRoute.root == destination.route
        val iconDrawable = if (isSelected) destination.selectedIcon else destination.unselectedIcon

        NavigationSuiteItem(
            modifier = Modifier.saveFocus(destination.route.route),
            navigationSuiteType = navigationSuiteType,
            label = { Text(stringResource(when (destination.route) {
                MainRoute.HOME -> R.string.valhalla_nav_home
                MainRoute.FAVORITES -> R.string.valhalla_nav_favorites
                MainRoute.SYSTEMS -> R.string.valhalla_nav_systems
                MainRoute.SEARCH -> R.string.valhalla_nav_search
                MainRoute.ROM_BROWSER -> R.string.valhalla_nav_store
                else -> R.string.valhalla_nav_settings
            }), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            icon = {
                Icon(
                    imageVector = iconDrawable,
                    contentDescription = stringResource(destination.titleId),
                )
            },
            selected = isSelected,
            onClick = {
                if (currentRoute != MainRoute.HOME || destination.route != MainRoute.HOME) {
                    navController.navigateToTab(destination.route)
                }
            },
        )
    }
}

fun NavHostController.navigateToTab(route: MainRoute) {
    navigate(route.route) {
        popUpTo(graph.findStartDestination().id)
        launchSingleTop = true
    }
}
