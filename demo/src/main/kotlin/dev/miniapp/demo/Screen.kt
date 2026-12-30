package dev.miniapp.demo


sealed interface Screen {
    data object Home : Screen
    data object Discover : Screen
    data object Make : Screen
    data object You : Screen
    data class Page(val app: String) : Screen
    data class Remix(val app: String) : Screen
    data object Combine : Screen
    data class Work(val project: String) : Screen
    data class Access(val app: String) : Screen
    data class Open(val app: String) : Screen
    data class Care(val app: String) : Screen
    data class Fix(val app: String) : Screen
    data class Share(val app: String) : Screen
    data object MakerPage : Screen
    data object History : Screen
    /** The gallery that a new person sees first. The three after it belong to the first launch too. */
    data object First : Screen
    data class Try(val app: String) : Screen
    data class Use(val app: String) : Screen
    data class Ask(val app: String) : Screen
}
