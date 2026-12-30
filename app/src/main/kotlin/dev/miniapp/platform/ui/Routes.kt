package dev.miniapp.platform.ui

import androidx.navigation.NavController
import dev.miniapp.screens.Place
import dev.miniapp.screens.SETTINGS
import kotlinx.serialization.Serializable

@Serializable data object FirstRoute
@Serializable data object LibraryRoute
@Serializable data object PlaygroundRoute
@Serializable data class TryRoute(val packageId: String)
@Serializable data object YouRoute
@Serializable data object SettingsRoute
@Serializable data class MomentumRoute(val appId: String)
@Serializable data object CommandRoute
@Serializable data object ActivityRoute
@Serializable data object LicensesRoute
@Serializable data class AppRoute(val appId: String)
@Serializable data class AccessRoute(val appId: String)

/** What the online part may ask for: one of the platform's main places, or Settings. */
internal fun routeOf(place: String?): Any? = when (place) {
    Place.HOME.name -> LibraryRoute
    Place.DISCOVER.name -> PlaygroundRoute
    Place.YOU.name -> YouRoute
    SETTINGS -> SettingsRoute
    else -> null
}

/** Opens a screen once, however quickly it is tapped. */
fun NavController.open(route: Any) = navigate(route) { launchSingleTop = true }

/** Goes back once, however quickly it is tapped. The first screen always stays. */
fun NavController.back() {
    if (previousBackStackEntry != null) popBackStack()
}
