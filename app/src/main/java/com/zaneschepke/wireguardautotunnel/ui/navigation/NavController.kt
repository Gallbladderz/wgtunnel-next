package com.zaneschepke.wireguardautotunnel.ui.navigation

import androidx.compose.runtime.mutableStateMapOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.zaneschepke.wireguardautotunnel.ui.state.NavbarState

class NavController(
    private val backStack: NavBackStack<NavKey>,
    private val isDisclosureShown: Boolean,
    private val onChange: (previous: NavKey?) -> Unit = {},
    private val onExitApp: () -> Unit = {},
) {
    internal val toolbarOverrides = mutableStateMapOf<NavKey, NavbarState>()

    fun push(route: NavKey) {
        onChange(currentRoute)
        backStack.add(route)
    }

    fun pop(): Boolean {
        if (!canPop) {
            onExitApp()
            return true
        }
        onChange(currentRoute)
        backStack.removeLastOrNull()
        return true
    }

    fun popUpTo(route: NavKey) {
        onChange(currentRoute)

        val targetRoute =
            if (route is Route.AutoTunnel && !isDisclosureShown) Route.LocationDisclosure else route
        backStack.clear()
        if (route is Route.Tunnels) backStack.add(targetRoute)
        else backStack.addAll(setOf(Route.Tunnels, targetRoute))
    }

    val currentRoute: NavKey?
        get() = backStack.lastOrNull()

    val canPop: Boolean
        get() = backStack.size > 1
}
