package dev.miniapp.studio.door;

import android.app.PendingIntent;

/**
 * What Studio may ask about one mini-app that it can already name. Kept apart from the assistant's door, so
 * that nothing the assistant can call leads to installing. Installing itself is a screen, see StudioDoor.kt.
 */
interface IStudioDoor {
    /** StudioDoor.VERSION of the platform. Never change or remove this method. */
    int version();

    /** A StudioApp, or null for any ID that is not on this phone. */
    @nullable String installed(String packageId);

    /** Opens the mini-app in the platform. Null for any ID that is not on this phone. */
    @nullable PendingIntent open(String packageId);
}
