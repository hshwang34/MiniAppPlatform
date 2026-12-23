package dev.miniapp.studio.http

import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderDoor
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.DoorAnswer
import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.PairingToken

/**
 * The way to the builder service on the person's computer. Keep one for the whole app.
 *
 * Only this device's own address is allowed. `adb reverse`, or something like it, leads from there to the
 * computer. Any app on the phone can answer at that address, so the service first proves that it knows the pairing
 * code and owns the certificate of the connection. After that, only this certificate is accepted.
 */
class HttpBuilderDoor(address: String = "https://127.0.0.1:8737") : BuilderDoor {
    private val base = builderAddress(address)
    private val clients = PinnedClients()

    override fun read(code: String) = readCode(code)

    override suspend fun meet(token: PairingToken): DoorAnswer = Hello(base).meet(token)

    override suspend fun check(builder: KnownBuilder): DoorAnswer {
        // A connection that was kept open may be dead, which says nothing about who answers now.
        val fresh = PinnedClients()
        return try {
            check(builder, HttpBuilderConnection(base, fresh) { builder })
        } finally {
            fresh.close()
        }
    }

    private suspend fun check(builder: KnownBuilder, connection: BuilderConnection) = try {
        connection.status()
        DoorAnswer.Proven(builder)
    } catch (_: BuilderProblem.NotPaired) {
        DoorAnswer.OtherCode
    } catch (_: BuilderProblem.NotTheBuilder) {
        DoorAnswer.SomethingElse
    } catch (_: BuilderProblem.Unreachable) {
        DoorAnswer.NotFound
    } catch (_: BuilderProblem.Refused) {
        // It is the right one, and has too much to do.
        DoorAnswer.Proven(builder)
    }

    override fun connect(builder: suspend () -> KnownBuilder?): BuilderConnection =
        HttpBuilderConnection(base, clients, builder)

    override fun disconnect() = clients.close()
}
