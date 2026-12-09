package app.lumio.send.solana

import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.tx.TxAttemptStore
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertIs

/**
 * A Solana send that the network accepted reads as sent, whatever storing its attempt does: the record helper runs inside the broadcast step, so a
 * throw there would show Failed with Retry for a transaction that went out, and a second send would pay twice (#2834).
 */
class SolanaBroadcastRecordTest {
    private val mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"

    private fun plan(decimals: Int) = SolanaSendPlan(
        network = SOLANA_MAINNET,
        account = SolanaSendAccount(index = 0, key = ByteArray(32) { 3 }, sourceFingerprint = null),
        recipient = ByteArray(32) { 4 },
        lamports = 0L,
        feeLamports = 5_000L,
        blockhash = ByteArray(32) { 9 },
        requestId = ByteArray(16) { 1 },
        message = ByteArray(0),
        token = SplSendToken(mint, decimals, 1uL),
    )

    /** The submit page's state after a broadcast that returns a signature and then records the attempt, as SolanaSendRoute does. */
    private fun outcome(decimals: Int): SubmitState<String> = runBlocking {
        val plan = plan(decimals)
        val shown = SolanaSendAsset(token = null, symbol = "X", decimals = decimals)
        val machine = SubmitMachine<Unit, String>(
            signed = Unit,
            broadcast = { _ -> "sig".also { txid -> (null as TxAttemptStore?).recordSolanaBroadcast(plan, setup = false, txid = txid, shown = shown) } },
            describe = { e, unknown -> solanaFailure(e, setup = false, unknown = unknown) },
        )
        machine.submit()
        machine.state.value
    }

    @Test
    fun aSentTokenReadsAsSentAt77DecimalPlaces() {
        assertIs<SubmitState.Sent<*>>(outcome(77))
    }

    @Test
    fun aSentTokenReadsAsSentEvenWhenItsAttemptCannotBeBuilt() {
        for (decimals in listOf(78, 255)) {
            val state = outcome(decimals)
            assertIs<SubmitState.Sent<*>>(state, "$decimals decimals: " + ((state as? SubmitState.Failed)?.message ?: state.toString()))
        }
    }
}
