package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Opens an app's own pages for the person: its screen, its tile, and one press on its widget. */
internal class Sessions(
    private val store: Store,
    private val clock: Clock,
    private val newId: () -> String,
    private val catalog: Catalog,
    private val screens: Screens,
    private val saving: Saving,
    private val versions: Versions,
    private val report: Report,
) {
    suspend fun openScreen(appId: String): AppSession {
        val scope = scope(appId)
        val writer = SavingWriter(
            scope,
            newId,
            clock,
            store,
            save = { tx, change -> saveByPerson(tx, scope.app, scope.manifest, listOf(change)) },
            saved = versions::changed,
        )
        if (screens.outside != null && !store.read { it.facts(appId).opened }) store.transaction { tx ->
            tx.requireApp(appId)
            tx.putFacts(appId, tx.facts(appId).copy(opened = true))
        }
        return AppSession(
            scope,
            RecordReader(scope, store.readOnly),
            writer,
            report,
            versions.elsewhereIn(appId),
            screens.open(scope),
        )
    }

    suspend fun openTile(appId: String): AppSession {
        val scope = scope(appId)
        return AppSession(scope, RecordReader(scope, store.readOnly), writer = null, report)
    }

    suspend fun openPress(appId: String): AppSession {
        val scope = scope(appId)
        return AppSession(
            scope,
            RecordReader(scope, store.readOnly),
            StagingWriter(scope, newId, clock, store.readOnly, byPerson = true),
            report,
        )
    }

    /** Once started it goes through to the end, so that the answer is never "not saved" for something that was. */
    suspend fun savePress(session: AppSession): Boolean = withContext(NonCancellable) {
        val writer = session.writer as? StagingWriter ?: refuse(RefusalCode.TOOL_READ_ONLY, "This is not a press.")
        val changes = writer.take()
        if (changes.isEmpty()) return@withContext false
        val app = session.app
        store.transaction { tx ->
            session.requireLive(tx)
            saveByPerson(tx, app, Manifest.parse(app.manifestText, catalog), changes)
        }
        // The app may still be open behind the phone's home screen, and has to read again.
        versions.changedElsewhere(app.appId)
        versions.changed()
        true
    }

    private suspend fun scope(appId: String): AppScope {
        val app = store.read { it.requireApp(appId) }
        return AppScope(app, Manifest.parse(app.manifestText, catalog), forAssistant = false)
    }

    private suspend fun saveByPerson(
        tx: Transaction,
        app: InstalledApp,
        manifest: Manifest,
        changes: List<RecordChange>,
    ) {
        saving.save(tx, app, manifest, newId(), Actor.TOUCH, tool = null, changes = changes)
    }
}
