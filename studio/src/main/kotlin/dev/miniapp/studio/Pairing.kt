package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderDoor
import dev.miniapp.studio.connection.DoorAnswer
import dev.miniapp.studio.connection.PairingToken
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Keeps the one token. Failures are an [IOException] or a [GeneralSecurityException]. */
interface TokenStorage {
    /** Null when there is none, or when it can't be read any more. */
    suspend fun read(): PairingToken?
    suspend fun write(token: PairingToken)
    suspend fun clear()
}

internal enum class PairingStep {
    NOT_PAIRED,

    /** The check character shows a typing mistake. Nothing was contacted. */
    TYPO,
    CHECKING,
    PAIRED,
    WRONG_CODE,
    NOT_FOUND,
    SOMETHING_ELSE,

    /** This phone was paired, and the computer now proves to know another code only. */
    NEW_CODE,

    /** The code was right, but the phone could not keep it. */
    NOT_KEPT,

    /** Unpairing could not delete the code. It is not used any more. */
    NOT_FORGOTTEN,
}

/**
 * @param hasToken true while the phone keeps a token, whether or not the computer can be reached now.
 * @param needsCode true when there is none, or when the computer last proved to know another one.
 */
internal data class PairingState(val step: PairingStep, val hasToken: Boolean, val needsCode: Boolean) {
    /** New apps can be started. Without a connection they wait on the phone. */
    val isUsable get() = !needsCode
}

/**
 * Joins this phone to the builder on the person's computer. Keep one for the whole app, and give it to [Studio].
 * It works on its own, so that a check goes on when its screen is gone.
 */
class Pairing(
    private val door: BuilderDoor,
    private val storage: TokenStorage,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val oneAtATime = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    @Volatile private var token: PairingToken? = null
    @Volatile private var isOld = false
    @Volatile private var job: Job? = null

    private val _state = MutableStateFlow<PairingState?>(null)

    /** Null for the moment that it takes to read the token. */
    internal val state: StateFlow<PairingState?> = _state.asStateFlow()

    internal val connection = door.connect {
        loaded.await()
        token
    }

    init {
        scope.launch {
            token = try {
                storage.read()
            } catch (_: IOException) {
                null
            } catch (_: GeneralSecurityException) {
                null
            }
            // Until it is checked, a kept token counts as paired.
            show(if (token == null) PairingStep.NOT_PAIRED else PairingStep.PAIRED)
            loaded.complete(Unit)
        }
    }

    private fun show(step: PairingStep) {
        _state.value = PairingState(step, token != null, needsCode = token == null || isOld)
    }

    private fun begin(work: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch {
            loaded.await()
            oneAtATime.withLock { work() }
        }
    }

    /** The code is kept only once the computer has proved that it knows it. */
    internal fun enter(code: String) = begin {
        val entered = door.read(code) ?: return@begin show(PairingStep.TYPO)
        show(PairingStep.CHECKING)
        val answer = door.check(entered)
        if (answer != DoorAnswer.PROVEN) return@begin show(answer.step(PairingStep.WRONG_CODE))
        try {
            storage.write(entered)
        } catch (_: IOException) {
            return@begin show(PairingStep.NOT_KEPT)
        } catch (_: GeneralSecurityException) {
            return@begin show(PairingStep.NOT_KEPT)
        }
        token = entered
        isOld = false
        show(PairingStep.PAIRED)
    }

    /** Asks the computer again. Does nothing without a token, or while another check runs. */
    internal fun check() {
        if (job?.isActive == true) return
        begin {
            val kept = token ?: return@begin
            show(PairingStep.CHECKING)
            // The token stays, whatever the answer. Something else that answers must not be able to unpair the phone.
            val answer = door.check(kept)
            if (answer == DoorAnswer.OTHER_CODE) isOld = true
            if (answer == DoorAnswer.PROVEN) isOld = false
            show(answer.step(PairingStep.NEW_CODE))
        }
    }

    /** Also stops a check that is running. */
    internal fun unpair() = begin {
        token = null
        try {
            storage.clear()
            show(PairingStep.NOT_PAIRED)
        } catch (_: IOException) {
            show(PairingStep.NOT_FORGOTTEN)
        } catch (_: GeneralSecurityException) {
            show(PairingStep.NOT_FORGOTTEN)
        }
    }

    /** Clears what the last try said, once the person changes the code. */
    internal fun forgetMistake() {
        val now = _state.value ?: return
        if (!now.needsCode || now.step == PairingStep.CHECKING) return
        show(if (token == null) PairingStep.NOT_PAIRED else PairingStep.NEW_CODE)
    }

    private fun DoorAnswer.step(otherCode: PairingStep) = when (this) {
        DoorAnswer.PROVEN -> PairingStep.PAIRED
        DoorAnswer.OTHER_CODE -> otherCode
        DoorAnswer.NOT_FOUND -> PairingStep.NOT_FOUND
        DoorAnswer.SOMETHING_ELSE -> PairingStep.SOMETHING_ELSE
    }
}
