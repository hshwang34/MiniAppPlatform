package dev.miniapp.platform.connections

import android.content.Context
import dev.miniapp.core.PhoneBlock

/**
 * The phone blocks that this build can answer, by their name in the catalog. A block that is in the catalog and not
 * here is answered with "this phone can't do that".
 *
 * None yet. Health and location each add their class here, and the Android permission it needs to the manifest.
 */
@Suppress("UNUSED_PARAMETER")
internal fun phoneBlocks(context: Context): Map<String, PhoneBlock> = emptyMap()
