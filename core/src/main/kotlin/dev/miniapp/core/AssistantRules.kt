package dev.miniapp.core

/** @param needsRead for a tool that changes something and whose answer depends on what is saved. */
internal suspend fun ReadTransaction.requireToolAccess(app: InstalledApp, tool: Tool, needsRead: Boolean) {
    requireRevision(app.appId, app.revision)
    val access = access(app.appId)
    if (tool.readOnly) {
        if (!access.read) throw assistantReadOff(app.name)
    } else {
        if (!access.change) throw assistantChangeOff(app.name)
        if (needsRead && !access.read) throw changeNeedsRead(app.name)
    }
}

/** The assistant changes and undoes nothing on a locked phone, because nobody could see it. */
internal fun requireUnlocked(isLocked: () -> Boolean) {
    if (isLocked()) refuse(RefusalCode.PHONE_LOCKED, "The phone is locked, so nothing was changed.")
}

internal fun assistantReadOff(appName: String) = Refusal(
    RefusalCode.ASSISTANT_READ_OFF,
    "The assistant isn't allowed to read $appName. You can turn this on in Access.",
)

internal fun changeNeedsRead(appName: String) = Refusal(
    RefusalCode.ASSISTANT_READ_OFF,
    "Changing or deleting saved items also needs read access to $appName. You can turn this on in Access.",
)

internal fun assistantChangeOff(appName: String) = Refusal(
    RefusalCode.ASSISTANT_CHANGE_OFF,
    "The assistant isn't allowed to change $appName. You can turn this on in Access.",
)

/** What is saved in an app with an address of its own can be sent there, so no assistant writes into one. */
internal fun neverChangedByAssistant(appName: String) = Refusal(
    RefusalCode.ASSISTANT_CHANGE_OFF,
    "The assistant can't change $appName, because this app can send what is saved in it to an address of its own. " +
        "It can still read it.",
)
