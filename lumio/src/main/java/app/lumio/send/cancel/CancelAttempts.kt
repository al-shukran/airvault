package app.lumio.send.cancel

import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.SendAttempt

/**
 * Whether a cancel of the send whose broadcasts are [attempts] also stops attempts other than the one its review shows: the send has more than one
 * attempt that is not a cancel. Every attempt holds the slot the cancel takes (the EVM nonce, the Algorand lease and rounds, the Solana durable nonce
 * value, the Bitcoin coins), so the cancel stops each of them (Decision 2026-12-10, #3382, #3405).
 */
internal fun othersStopped(attempts: List<SendAttempt>): Boolean = attempts.count { it.kind != AttemptKind.CANCEL } > 1
