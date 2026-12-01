package com.miguelcode.warrantyvault.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.miguelcode.warrantyvault.feature.addedit.AddEditScreen
import com.miguelcode.warrantyvault.feature.detail.DetailScreen
import com.miguelcode.warrantyvault.feature.home.HomeScreen
import com.miguelcode.warrantyvault.feature.onboarding.OnboardingScreen
import com.miguelcode.warrantyvault.feature.premium.PremiumScreen
import com.miguelcode.warrantyvault.feature.settings.SettingsScreen

@Composable
fun AppNavGraph(
    navController: NavHostController,
    onboardingDone: Boolean
) {
    NavHost(
        navController = navController,
        startDestination = if (onboardingDone) Screen.Home.route else Screen.Onboarding.route
    ) {
        composable(Screen.Onboarding.route) {
            OnboardingScreen(onFinish = {
                navController.navigate(Screen.Home.route) {
                    popUpTo(Screen.Onboarding.route) { inclusive = true }
                    // Segunda red bajo la guarda del ViewModel: si aun así llegaran dos
                    // navegaciones, la segunda no apila un Home duplicado.
                    launchSingleTop = true
                }
            })
        }
        composable(Screen.Home.route) {
            HomeScreen(
                onNavigateToDetail = { navController.navigateOnce(Screen.Detail.createRoute(it)) },
                onNavigateToAdd = { navController.navigateOnce(Screen.Add.route) },
                onNavigateToSettings = { navController.navigateOnce(Screen.Settings.route) },
                onNavigateToPremium = { navController.navigateOnce(Screen.Premium.route) }
            )
        }
        composable(
            route = Screen.Detail.route,
            arguments = listOf(navArgument(Screen.Detail.ARG) { type = NavType.LongType })
        ) { entry ->
            val warrantyId = entry.arguments?.getLong(Screen.Detail.ARG) ?: return@composable
            DetailScreen(
                warrantyId = warrantyId,
                onNavigateBack = { navController.popFrom(entry) },
                onNavigateToEdit = { navController.navigateOnce(Screen.Edit.createRoute(it)) },
                onNavigateToPremium = { navController.navigateOnce(Screen.Premium.route) }
            )
        }
        composable(Screen.Add.route) { entry ->
            AddEditScreen(
                onNavigateBack = { navController.popFrom(entry) },
                onNavigateToPremium = { navController.navigateOnce(Screen.Premium.route) }
            )
        }
        composable(
            route = Screen.Edit.route,
            arguments = listOf(navArgument(Screen.Edit.ARG) { type = NavType.LongType })
        ) { entry ->
            val warrantyId = entry.arguments?.getLong(Screen.Edit.ARG) ?: return@composable
            AddEditScreen(
                warrantyId = warrantyId,
                onNavigateBack = { navController.popFrom(entry) },
                onNavigateToPremium = { navController.navigateOnce(Screen.Premium.route) }
            )
        }
        composable(Screen.Settings.route) { entry ->
            SettingsScreen(
                onNavigateBack = { navController.popFrom(entry) },
                onNavigateToPremium = { navController.navigateOnce(Screen.Premium.route) }
            )
        }
        composable(Screen.Premium.route) { entry ->
            PremiumScreen(onNavigateBack = { navController.popFrom(entry) })
        }
    }
}

/**
 * Vuelve atrás solo si la pantalla que lo pide sigue siendo la actual. Durante el fundido la
 * pantalla saliente aún recibe toques: un segundo toque en la flecha sacaba también Home y
 * dejaba la app en blanco.
 */
private fun NavHostController.popFrom(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id && previousBackStackEntry != null) popBackStack()
}

/** Dos toques rápidos no apilan dos veces la misma pantalla. */
private fun NavHostController.navigateOnce(route: String) =
    navigate(route) { launchSingleTop = true }
