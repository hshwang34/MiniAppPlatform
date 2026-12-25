package dev.miniapp.companion.connections

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.RemoteException
import dev.miniapp.connections.door.IConnectionReply
import dev.miniapp.connections.door.IConnectionsDoor

/**
 * Where the platform, which has no internet, asks for a listed service or an approved address. Android lets in only
 * who holds the platform's permission, and [BrokerDoor] checks the caller again on every call.
 *
 * It needs nothing of the rest of this app, so it also answers when the companion was never opened. It keeps no
 * log, no cache and no file, and it is never told which mini-app asked.
 */
class ConnectionsService : Service() {
    private lateinit var door: BrokerDoor

    override fun onCreate() {
        super.onCreate()
        door = BrokerDoor(Callers(AndroidApps(this)), brokerOf(this))
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        door.close()
        super.onDestroy()
    }

    // Each call arrives on one of Android's threads and returns at once. The asking happens on the door's own.
    private val binder = object : IConnectionsDoor.Stub() {
        override fun version(): Int = door.version(Binder.getCallingUid())

        override fun call(requestId: String?, request: String?, reply: IConnectionReply?) =
            door.call(Binder.getCallingUid(), requestId, request, reply?.let(::sender))

        override fun get(requestId: String?, request: String?, reply: IConnectionReply?) =
            door.get(Binder.getCallingUid(), requestId, request, reply?.let(::sender))

        override fun cancel(requestId: String?) = door.cancel(Binder.getCallingUid(), requestId)
    }

    private fun sender(reply: IConnectionReply) = Reply { text ->
        try {
            reply.onReply(text)
        } catch (_: RemoteException) {
            // The platform is gone, so nobody waits for this.
        } catch (_: RuntimeException) {
            // The same: Android also reports a dead caller this way.
        }
    }
}
