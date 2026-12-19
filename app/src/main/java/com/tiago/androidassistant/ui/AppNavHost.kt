package com.tiago.androidassistant.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.tiago.androidassistant.ui.assistant.AssistantScreen
import com.tiago.androidassistant.ui.settings.SettingsScreen

object Routes {
    const val ASSISTANT = "assistant"
    const val SETTINGS = "settings"
}

@Composable
fun AppNavHost(navController: NavHostController = rememberNavController()) {
    NavHost(
        navController = navController,
        startDestination = Routes.ASSISTANT,
    ) {
        composable(Routes.ASSISTANT) {
            AssistantScreen(
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
            )
        }
    }
}
