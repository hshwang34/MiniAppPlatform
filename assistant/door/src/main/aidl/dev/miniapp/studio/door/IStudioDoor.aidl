package dev.miniapp.studio.door;

import android.app.PendingIntent;

/**
 * What Studio may ask about one mini-app that it can already name. Kept apart from the assistant's door, so
 * that nothing the assistant can call leads to installing. Installing itself is a screen, see StudioDoor.kt.
 */
interface IStudioDoor {
    /** A KnownApp, or null for any ID that is not on this phone. */
    @nullable String installed(String packageId);

    /** Opens the mini-app in the platform. Null for any ID that is not on this phone. */
    @nullable PendingIntent open(String packageId);

    /**
     * Which app is still being made, for a tile on Home that leads back to its chat: an UnfinishedApp, or null when
     * there is none. It replaces what was told before.
     */
    void unfinished(@nullable String app);
}
