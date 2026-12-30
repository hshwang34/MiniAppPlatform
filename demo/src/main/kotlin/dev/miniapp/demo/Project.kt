package dev.miniapp.demo

import dev.miniapp.screens.ChatLine
import dev.miniapp.screens.Design

/** What can be pointed at in a drawing. */
enum class Part { THINGS, GROUND }

/**
 * An app being made. A version is never lost: going on from an old one adds a new one at the end.
 *
 * @param step what was answered so far. From 2 on, the person can change anything.
 * @param target the app to replace when it is done, if there is one.
 */
data class Project(
    val id: String,
    val name: String,
    val versions: List<Design>,
    val at: Int = 0,
    val lines: List<ChatLine> = emptyList(),
    val step: Int = 0,
    val thinking: Boolean = false,
    val answers: List<Pair<String, Design>> = emptyList(),
    val ideas: List<String> = emptyList(),
    val part: Triple<Part, Float, Float>? = null,
    val kept: Set<Part> = emptySet(),
    val done: Int? = null,
    val stuck: Boolean = false,
    val ready: Boolean = false,
    val target: String? = null,
) { val design get() = versions[at] }

data class RemixChoice(val from: String, val design: Design)
data class Mix(val first: String, val second: String, val turned: Boolean = false)
