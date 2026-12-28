package dev.miniapp.platform.connections

import android.content.Context
import dev.miniapp.core.PhoneBlock

/**
 * The phone blocks that this build can answer, by their name in the catalog. A block that is in the catalog and not
 * here is answered with "this phone can't do that". One that is here and not released in the catalog is never asked.
 *
 * Health adds its class here, and the Android permission it needs to the manifest.
 */
internal fun phoneBlocks(context: Context, location: LocationPermission): Map<String, PhoneBlock> =
    mapOf(LOCATION to LocationBlock(AndroidLocation(context), location))

internal const val LOCATION = "location"
