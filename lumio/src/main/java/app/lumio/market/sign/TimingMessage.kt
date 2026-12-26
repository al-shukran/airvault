package app.lumio.market.sign

import fr.acinq.bitcoin.Base58

/** The size of a whole Solana transaction, its signatures included, that no transaction can pass. */
const val LARGEST_TRANSACTION_BYTES = 1232

/** A transaction of the size of a plain one-instruction send, to time the two scans beside the largest one. */
const val NORMAL_TRANSACTION_BYTES = 215

private const val MEMO_PROGRAM = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr"
private const val TEXT = "Lumio scan timing. "

/** The signature count and the one signature that come before the message of a transaction with one signer. */
private const val SIGNATURE_BYTES_AHEAD = 1 + 64

/** Every part of the message but the memo's text and its length: the header, both keys with their count, the blockhash and the instruction's start. */
private const val FIXED_BYTES = 3 + 1 + 32 + 32 + 32 + 1 + 1 + 1

/** The request to time the two scans with: [timingMessage] of [transactionBytes] for the Solana account [key], named as Lumio's own request, which no site made. */
fun timingRequest(key: ByteArray, fingerprint: Long, transactionBytes: Int, mayAddSignatureKeys: Boolean = false): LenslyRequest =
    LenslyRequest.Solana(0, key, fingerprint, timingMessage(key, transactionBytes), LUMIO_ORIGIN, mayAddSignatureKeys)

/**
 * A legacy message of one memo, signed by [key], whose signed transaction is [transactionBytes] long: a request to time the two scans with. Its
 * blockhash is all zeros, so no network can ever accept it.
 */
fun timingMessage(key: ByteArray, transactionBytes: Int): ByteArray {
    val rest = transactionBytes - SIGNATURE_BYTES_AHEAD - FIXED_BYTES
    // A length of 128 or more takes two bytes in the compact form.
    val length = if (rest <= 128) rest - 1 else rest - 2
    require(key.size == 32 && transactionBytes <= LARGEST_TRANSACTION_BYTES && length > 0) { "No timing transaction of $transactionBytes bytes." }
    val lengthBytes = if (length < 128) byteArrayOf(length.toByte()) else byteArrayOf((length and 0x7F or 0x80).toByte(), (length shr 7).toByte())
    val text = ByteArray(length) { TEXT[it % TEXT.length].code.toByte() }
    // One signer, no read-only signer and one read-only key, the memo program. Then one instruction of program 1 with no accounts.
    return byteArrayOf(1, 0, 1, 2) + key + Base58.decode(MEMO_PROGRAM) + ByteArray(32) + byteArrayOf(1, 1, 0) + lengthBytes + text
}
