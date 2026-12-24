package dev.miniapp.platform.data

/** A place outside the database where the platform keeps something for each app. */
interface KeptForApps {
    /** The apps that something is kept for, as far as this can be known. */
    suspend fun appIds(): Set<String>

    /** Deletes what is kept for an app that was removed. Its id is never used again. */
    suspend fun forget(appId: String)
}
