package dev.miniapp.platform.studio

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.miniapp.core.DataType
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PackageReader
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.VerifiedPackage
import dev.miniapp.platform.BuildConfig
import dev.miniapp.studio.AppInstaller
import dev.miniapp.studio.CheckedApp
import dev.miniapp.studio.CheckedTool
import dev.miniapp.studio.InstallResult
import dev.miniapp.studio.Studio
import dev.miniapp.studio.connection.ScriptedBuilder
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Lets Studio install through the same checks and the same gateway as a package from a file. */
class PlatformInstaller @Inject constructor(
    private val gateway: Gateway,
    private val reader: PackageReader,
) : AppInstaller {
    override suspend fun check(packageBytes: ByteArray): CheckedApp {
        val pkg = withContext(Dispatchers.Default) { reader.read(packageBytes.inputStream()) }
        val manifest = pkg.manifest
        val current = gateway.apps().find { it.packageId == manifest.id }
        return CheckedApp(
            packageId = manifest.id,
            name = manifest.name,
            versionCode = manifest.versionCode,
            stores = manifest.dataTypes.map { it.title to it.fieldTitles() },
            // The app's own tools first. The platform's basic ones are the same for every app.
            tools = manifest.offeredTools.sortedBy { it.provider != ToolProvider.APP }
                .map { CheckedTool(it.label, changesData = !it.readOnly) },
            replaces = current?.appId,
            installedAppId = current?.takeIf { it.revision == pkg.revision }?.appId,
            install = { install(pkg, current) },
        )
    }

    private suspend fun install(pkg: VerifiedPackage, current: InstalledApp?): InstallResult {
        val before = current?.let { gateway.assistantAccess(it.appId) }
        val app = gateway.install(pkg)
        val after = gateway.assistantAccess(app.appId)
        return InstallResult(app.appId, before != null && (before.read && !after.read || before.change && !after.change))
    }

    private fun DataType.fieldTitles(): List<String> = (schema["properties"] as? JsonObject).orEmpty().map { (key, field) ->
        ((field as? JsonObject)?.get("title") as? JsonPrimitive)?.content ?: key
    }
}

@Module
@InstallIn(SingletonComponent::class)
object StudioModule {
    /** This app has no internet access, so only the scripted builder can live here. See D-033. */
    @Provides
    @Singleton
    fun studio(@ApplicationContext context: Context, installer: PlatformInstaller): Studio {
        val folder = File(context.filesDir, "studio")
        val builder = if (BuildConfig.DEBUG) ScriptedBuilder(File(folder, "practice"), { context.practicePackage(it) }) else null
        return Studio(folder, builder, installer)
    }

    /** Null when the build had no development key to sign with. */
    private fun Context.practicePackage(version: Int): ByteArray? = try {
        assets.open("practice-$version.miniapp").use { it.readBytes() }
    } catch (_: IOException) {
        null
    }
}
