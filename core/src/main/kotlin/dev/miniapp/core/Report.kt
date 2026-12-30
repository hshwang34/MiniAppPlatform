package dev.miniapp.core

/**
 * Tells the platform about an error that core goes on without, so that a fault leaves a trace. A refusal is an
 * ordinary answer and a cancelled call is no fault, so neither comes here.
 *
 * The error's message can hold what a person saved. Whoever writes a report down leaves it out. A report never
 * throws.
 *
 * `where` is the part of core that went on.
 */
typealias Report = (where: String, error: Throwable) -> Unit
