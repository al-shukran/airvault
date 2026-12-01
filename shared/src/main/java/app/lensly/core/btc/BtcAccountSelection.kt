package app.lensly.core.btc

import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.psbt.Psbt
import app.airvault.chains.bitcoin.signer.BtcRefusal
import app.airvault.chains.bitcoin.signer.BtcRefusedException

/**
 * The (master fingerprint, key path) pairs that the inputs of [psbt] name, from their ECDSA and taproot derivations. A PSBT names
 * the key that signs each input this way, as BIP174 asks.
 */
internal fun inputClaims(psbt: Psbt): List<Pair<Long, KeyPath>> = psbt.inputs.flatMap { input ->
    input.derivationPaths.values.map { it.masterKeyFingerprint to it.keyPath } +
        input.taprootDerivationPaths.values.map { it.masterKeyFingerprint to it.keyPath }
}

/** True when some input of [psbt] names this Account: its master fingerprint, and a path under this Account's path. */
fun BtcAccount.claims(psbt: Psbt): Boolean = claimsAccount(psbt, masterFingerprint, path)

/**
 * True when some input of [psbt] names [fingerprint] and a path under [accountPath], m/purpose'/coin'/account'. It reads no seed, so a
 * wallet is matched to a PSBT by the Accounts it stores.
 */
fun claimsAccount(psbt: Psbt, fingerprint: Long, accountPath: KeyPath): Boolean = inputClaims(psbt).any { (claimed, path) ->
    claimed == fingerprint && path.path.size >= ACCOUNT_LEVELS && path.path.take(ACCOUNT_LEVELS) == accountPath.path
}

/**
 * Every (master fingerprint, key path) that the inputs of [psbt] name ([inputClaims]), as `transport::accept_path_request` reads them:
 * for each, its fingerprint, its path's length, and the first [CLAIM_STEPS] child numbers of its path, 0 past the path's end, each as the
 * Int of its 32 bits.
 */
fun pathRequestClaims(psbt: Psbt): IntArray = inputClaims(psbt).flatMap { (fingerprint, path) ->
    listOf(fingerprint.toInt(), path.path.size) + List(CLAIM_STEPS) { step -> path.path.getOrElse(step) { 0L }.toInt() }
}.toIntArray()

/** The path m/purpose'/coin'/account' of each of [accounts], in order, as `transport::accept_path_request` reads them. */
fun pathRequestAccounts(accounts: List<BtcAccount>): IntArray =
    accounts.flatMap { account -> account.path.path.map { it.toInt() } }.toIntArray()

/**
 * Chooses the Bitcoin Account of a wallet that a PSBT spends from. The wallet is given as its Accounts, which share one master
 * fingerprint. Exactly one Account must claim an input, so a request that spends from two Accounts is refused, and so is one that
 * names only another network's keys.
 */
object BtcAccountSelection {
    /**
     * The Account of [accounts] that [psbt] spends from.
     *
     * @throws BtcRefusedException with [BtcRefusal.SeveralAccounts] when more than one Account claims an input,
     *   [BtcRefusal.NetworkMismatch] when the inputs name this wallet's key on a network it holds no Account on, and
     *   [BtcRefusal.NoStoredAccount] when no input names an Account of the wallet
     */
    fun select(accounts: List<BtcAccount>, psbt: Psbt): BtcAccount {
        val claiming = accounts.filter { it.claims(psbt) }
        if (claiming.size > 1) refuse(BtcRefusal.SeveralAccounts)
        claiming.singleOrNull()?.let { return it }
        val fingerprint = accounts.firstOrNull()?.masterFingerprint
        val heldCoinTypes = accounts.map { it.network.coinType.toLong() }.toSet()
        val namesOtherNetwork = fingerprint != null && inputClaims(psbt).any { (claimed, path) ->
            claimed == fingerprint && path.path.size >= ACCOUNT_LEVELS &&
                coinTypeOf(path) !in heldCoinTypes
        }
        refuse(if (namesOtherNetwork) BtcRefusal.NetworkMismatch else BtcRefusal.NoStoredAccount)
    }

    private fun coinTypeOf(path: KeyPath): Long = path.path[1] - DeterministicWallet.hardenedKeyIndex

    private fun refuse(reason: BtcRefusal): Nothing = throw BtcRefusedException(reason)
}

/** The levels of an account path, m/purpose'/coin'/account'. */
private const val ACCOUNT_LEVELS = 3

/** The child numbers of a claim's path that the island reads: m/purpose'/coin'/account'/branch/index. */
private const val CLAIM_STEPS = 5
