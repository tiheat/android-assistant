package com.tiago.androidassistant.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.tiago.androidassistant.ui.assistant.AssistantScreen
import com.tiago.androidassistant.ui.settings.SettingsPage
import com.tiago.androidassistant.ui.settings.SettingsScreen

object Routes {
    const val ASSISTANT = "assistant"
    const val SETTINGS = "settings"
    const val ARG_PAGE = "page"

    /** Configurações, já numa página (ex.: Conexão a partir do aviso da tela principal). */
    fun settings(page: SettingsPage? = null): String = if (page == null) SETTINGS else "$SETTINGS?$ARG_PAGE=${page.name}"
}

@Composable
fun AppNavHost(navController: NavHostController = rememberNavController()) {
    NavHost(
        navController = navController,
        startDestination = Routes.ASSISTANT,
    ) {
        composable(Routes.ASSISTANT) {
            AssistantScreen(
                onOpenSettings = { navController.navigate(Routes.settings()) },
                onOpenConnection = { navController.navigate(Routes.settings(SettingsPage.CONNECTION)) },
            )
        }
        composable(
            "${Routes.SETTINGS}?${Routes.ARG_PAGE}={${Routes.ARG_PAGE}}",
            arguments = listOf(navArgument(Routes.ARG_PAGE) { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { entry ->
            SettingsScreen(
                onBack = { navController.popBackStack() },
                initialPage = SettingsPage.fromKey(entry.arguments?.getString(Routes.ARG_PAGE)),
            )
        }
    }
}
