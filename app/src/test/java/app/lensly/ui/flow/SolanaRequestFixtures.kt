package app.lensly.ui.flow

import app.airvault.chains.solana.lumioNonceAccountOf
import app.airvault.chains.solana.signer.SolanaMessage
import app.lensly.core.solana.SolanaMessageEncoder
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.UrScanner
import app.lensly.core.ur.framesOf
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Base58
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Solana requests of the sign flow tests: the sol-sign-request a wallet sends, the transaction it carries, and the sol-signature the app
 * answers with. The sign data is built here byte for byte, so a test reads what it signs.
 */
internal object SolanaRequestFixtures {
    /** The System Program, which is the all-zero address. */
    const val SYSTEM_ADDRESS = "11111111111111111111111111111111"

    /** The requestId a wallet sends, which the response echoes. */
    val REQUEST_ID = ByteArray(16) { 0x11 }

    /** A legacy transfer of 1000 lamports from [payer] to a stranger. [payer] is the one signer, so the account it is the key of signs it. */
    fun legacyTransfer(payer: ByteArray): ByteArray {
        val keys = listOf(payer, ByteArray(32) { 9 }, Base58.decode(SYSTEM_ADDRESS))
        val data = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putLong(1_000L).array()
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(1, 0, 1))
        out.write(keys.size)
        keys.forEach { out.write(it) }
        out.write(ByteArray(32) { 7 })
        out.write(byteArrayOf(1, 2, 2, 0, 1, 12))
        out.write(data)
        return out.toByteArray()
    }

    /**
     * A sol-sign-request for [signData] on the account at [path], from the wallet with [fingerprint]. Pass null for [requestId] to leave it out,
     * and pass the public key of the address it names for [address], or null to name none.
     */
    fun requestCbor(
        signData: ByteArray,
        fingerprint: Int,
        path: List<Pair<Long, Boolean>> = listOf(44L to true, 501L to true, 0L to true),
        requestId: ByteArray? = REQUEST_ID,
        address: ByteArray? = null,
    ): ByteArray {
        val components = path.flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }
        val keypath = Cbor.Tagged(
            304,
            Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(components), Cbor.Uint(2L) to Cbor.Uint(fingerprint.toLong()))),
        )
        val fields = listOfNotNull(
            requestId?.let { Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(it)) },
            Cbor.Uint(2L) to Cbor.Bytes(signData),
            Cbor.Uint(3L) to keypath,
            address?.let { Cbor.Uint(4L) to Cbor.Bytes(it) },
            Cbor.Uint(5L) to Cbor.Text("solflare"),
            Cbor.Uint(6L) to Cbor.Uint(1L),
        )
        return Cbor.encode(Cbor.Dict(fields))
    }

    /** The RecentBlockhashes sysvar, which an advance of a durable nonce names. */
    private const val RECENT_BLOCKHASHES = "SysvarRecentB1ockHashes11111111111111111111"

    /** The Compute Budget program, which sets the compute price. */
    private const val COMPUTE_BUDGET = "ComputeBudget111111111111111111111111111111"

    /** One instruction of [message]: its program, its accounts and its data, by key. */
    class Instruction(val program: ByteArray, val accounts: List<ByteArray>, val data: ByteArray)

    /** The advance of durable nonce [nonce] by [authority], as the first instruction of a durable-nonce transaction carries it. */
    fun advance(nonce: ByteArray, authority: ByteArray) =
        Instruction(Base58.decode(SYSTEM_ADDRESS), listOf(nonce, Base58.decode(RECENT_BLOCKHASHES), authority), le(4).putInt(4).array())

    /** SetComputeUnitPrice at [microLamports] per compute unit. */
    fun price(microLamports: Long) = Instruction(Base58.decode(COMPUTE_BUDGET), emptyList(), byteArrayOf(3) + le(8).putLong(microLamports).array())

    /** A System Program transfer of [lamports] from [from] to [to]. */
    fun transfer(from: ByteArray, to: ByteArray, lamports: Long) =
        Instruction(Base58.decode(SYSTEM_ADDRESS), listOf(from, to), le(12).putInt(2).putLong(lamports).array())

    /**
     * A legacy message signed by [signers], the first of them paying the fee, then the [writable] accounts, the System Program, the RecentBlockhashes
     * sysvar, the Compute Budget program and [readonly], at [blockhash], with [instructions].
     */
    fun message(
        signers: List<ByteArray>,
        writable: List<ByteArray>,
        blockhash: ByteArray,
        instructions: List<Instruction>,
        readonly: List<ByteArray> = emptyList(),
    ): ByteArray {
        val unsigned = listOf(SYSTEM_ADDRESS, RECENT_BLOCKHASHES, COMPUTE_BUDGET).map(Base58::decode) + readonly
        val keys = signers + writable + unsigned
        fun at(key: ByteArray): Int = keys.indexOfFirst { it.contentEquals(key) }.also { require(it >= 0) { "a key of an instruction is not listed" } }
        return SolanaMessageEncoder.encode(
            SolanaMessage(
                version = SolanaMessage.Version.LEGACY,
                header = SolanaMessage.Header(signers.size, 0, unsigned.size),
                accountKeys = keys,
                recentBlockhash = blockhash,
                instructions = instructions.map { SolanaMessage.CompiledInstruction(at(it.program), it.accounts.map(::at), it.data) },
                addressTableLookups = emptyList(),
            ),
        )
    }

    /**
     * Lumio's send of [lamports] from [account] to [recipient] (SolanaNonce.transferMessage with the Priority Fee on): the advance of the account's
     * own nonce account at [nonceValue], Lumio's compute price, then the transfer.
     */
    fun nonceSend(account: ByteArray, recipient: ByteArray, lamports: Long, nonceValue: ByteArray): ByteArray {
        val nonce = lumioNonceAccountOf(account)
        return message(
            listOf(account),
            listOf(nonce, recipient),
            nonceValue,
            listOf(advance(nonce, account), price(LUMIO_PRICE), transfer(account, recipient, lamports)),
        )
    }

    /**
     * The cancel of [nonceSend] (#2806, the #2764 cancel shape): the advance of the same nonce at the same [nonceValue], a compute price of
     * [microLamports], then 0 SOL from [account] to itself.
     */
    fun nonceCancel(account: ByteArray, nonceValue: ByteArray, microLamports: Long = CANCEL_PRICE): ByteArray {
        val nonce = lumioNonceAccountOf(account)
        return message(
            listOf(account),
            listOf(nonce),
            nonceValue,
            listOf(advance(nonce, account), price(microLamports), transfer(account, account, 0L)),
        )
    }

    /** Lumio's compute price, SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT: 900 lamports over the 9000 units of a send. */
    const val LUMIO_PRICE = 100_000L

    /** The compute price of the cancel the approved frame presign-sol draws: 100000 lamports over the 9000 units of a cancel, rounded up. */
    const val CANCEL_PRICE = 11_111_111L

    /** [cbor], a sol-sign-request, carrying [cancel] as key 8, the cancel Lensly signs with it (#2806). */
    fun withCancel(cbor: ByteArray, cancel: ByteArray): ByteArray =
        Cbor.encode(Cbor.Dict((Cbor.decode(cbor) as Cbor.Dict).entries + (Cbor.Uint(8L) to Cbor.Bytes(cancel))))

    /** The fields of the sol-signature in the one frame of [parts], by key. */
    fun signatureFieldsOf(parts: List<String>): Map<Long, ByteArray> {
        val scanner = UrScanner()
        assertTrue(scanner.receive(parts.single()))
        val ur = assertNotNull(scanner.result())
        assertEquals("sol-signature", ur.type)
        return (Cbor.decode(ur.cborBytes) as Cbor.Dict).entries
            .filter { (_, value) -> value is Cbor.Bytes }
            .associate { (key, value) -> (key as Cbor.Uint).value to (value as Cbor.Bytes).value }
    }

    private fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    /** The one frame of a request that fits in one QR code. */
    fun partOf(cbor: ByteArray): String = framesOf(UR("sol-sign-request", cbor), maxFragment = 4096).first()

    /** The 64-byte signature inside a single `ur:sol-signature` frame. */
    fun signatureOf(parts: List<String>): ByteArray {
        val scanner = UrScanner()
        assertTrue(scanner.receive(parts.single()))
        val ur = assertNotNull(scanner.result())
        assertEquals("sol-signature", ur.type)
        val fields = (Cbor.decode(ur.cborBytes) as Cbor.Dict).entries.associate { (key, value) ->
            (key as Cbor.Uint).value to value
        }
        return (fields.getValue(2L) as Cbor.Bytes).value
    }
}
