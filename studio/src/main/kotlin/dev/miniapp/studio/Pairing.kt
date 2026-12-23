package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderDoor
import dev.miniapp.studio.connection.DoorAnswer
import dev.miniapp.studio.connection.KnownBuilder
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

/** Keeps the one pairing. Failures are an [IOException] or a [GeneralSecurityException]. */
interface TokenStorage {
    /** Null when there is none, or when it can't be read any more. */
    suspend fun read(): KnownBuilder?
    suspend fun write(builder: KnownBuilder)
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

    /** This phone was paired, and what answers now is not that computer, or it has a new code. */
    NEW_CODE,

    /** The code was right, but the phone could not keep it. */
    NOT_KEPT,

    /** Unpairing could not delete the code. It is not used any more. */
    NOT_FORGOTTEN,
}

/**
 * @param hasToken true while the phone keeps a token, whether or not the computer can be reached now.
 * @param needsCode true when there is none, or when what answered last doesn't accept it.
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
    @Volatile private var paired: KnownBuilder? = null
    @Volatile private var isOld = false
    @Volatile private var job: Job? = null

    private val _state = MutableStateFlow<PairingState?>(null)

    /** Null for the moment that it takes to read the token. */
    internal val state: StateFlow<PairingState?> = _state.asStateFlow()

    internal val connection = door.connect {
        loaded.await()
        paired
    }

    init {
        scope.launch {
            paired = try {
                storage.read()
            } catch (_: IOException) {
                null
            } catch (_: GeneralSecurityException) {
                null
            }
            // Until it is checked, a kept token counts as paired.
            show(if (paired == null) PairingStep.NOT_PAIRED else PairingStep.PAIRED)
            loaded.complete(Unit)
        }
    }

    private fun show(step: PairingStep) {
        _state.value = PairingState(step, paired != null, needsCode = paired == null || isOld)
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
        val answer = door.meet(entered)
        if (answer !is DoorAnswer.Proven) return@begin show(answer.step(PairingStep.WRONG_CODE))
        try {
            storage.write(answer.builder)
        } catch (_: IOException) {
            return@begin show(PairingStep.NOT_KEPT)
        } catch (_: GeneralSecurityException) {
            return@begin show(PairingStep.NOT_KEPT)
        }
        paired = answer.builder
        door.disconnect()
        isOld = false
        show(PairingStep.PAIRED)
    }

    /** Asks the computer again. Does nothing without a token, or while another check runs. */
    internal fun check() {
        if (job?.isActive == true) return
        begin {
            val kept = paired ?: return@begin
            show(PairingStep.CHECKING)
            // The pairing stays, whatever the answer. Something else that answers must not be able to end it: once the
            // right computer is back, it goes on. Until then nothing is sent, because the certificate is wrong.
            val answer = door.check(kept)
            if (answer is DoorAnswer.OtherCode) isOld = true
            if (answer is DoorAnswer.Proven) isOld = false
            show(answer.step(PairingStep.NEW_CODE))
        }
    }

    /** Also stops a check that is running. */
    internal fun unpair() = begin {
        paired = null
        door.disconnect()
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
        show(if (paired == null) PairingStep.NOT_PAIRED else PairingStep.NEW_CODE)
    }

    private fun DoorAnswer.step(otherCode: PairingStep) = when (this) {
        is DoorAnswer.Proven -> PairingStep.PAIRED
        DoorAnswer.OtherCode -> otherCode
        DoorAnswer.NotFound -> PairingStep.NOT_FOUND
        DoorAnswer.SomethingElse -> PairingStep.SOMETHING_ELSE
    }
}
