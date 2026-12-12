package app.lumio.data.tx

import app.lumio.data.net.NetworkId
import java.math.BigInteger

/** Why a transaction is flagged as spam. Each reason is one pattern of [TxSpam]. */
enum class SpamReason { ZERO_VALUE, DUST, LOOKALIKE, NAME }

/**
 * The spam heuristic. It judges the mainnet transfers of tokens and coins; a testnet transfer is never flagged. Every transfer the account receives,
 * of any token or coin, listed, added by the owner or not, is flagged when it comes from an address that looks like one the account has dealt with: the
 * same first four and last four hex digits as a known address, but a different address ([SpamReason.LOOKALIKE], #3655). This is the address-poisoning
 * pattern: it sends from a lookalike, often a listed token such as USDC, and waits for the holder to copy the address from the history.
 *
 * The other patterns judge only the transfers of tokens that the registry does not list ([isKnownToken]) and the owner did not add ([isCustomToken]); a
 * native coin, a listed token and a token the owner added are never flagged by them. An Algorand asset that the account has opted in to counts as added
 * (`optedIn`, #3711). A transfer of such an unlisted token is flagged when it:
 * - moves no value ([SpamReason.ZERO_VALUE]), or less than one millionth of a whole token ([SpamReason.DUST]);
 * - has a name or a symbol with a link or a call to action, "claim" or "visit" ([SpamReason.NAME]).
 *
 * An Algorand row with a fee is one the account sent and signed (an opt-in is a transfer of 0 to itself), so it is the account's own and never flagged;
 * so is a pending or Not Sent Algorand row, which only Lumio's own send writes.
 *
 * [knownCounterparties] are the addresses that the account has dealt with, and the caller reads them from the store, never from the transaction itself.
 * The account's own address is known too: a sender that looks like the account itself is the same bait. Addresses are compared without regard to case,
 * as an explorer writes them in lower case and a wallet in its checksum case.
 */
class TxSpam(
    private val isKnownToken: (NetworkId, String) -> Boolean,
    private val isCustomToken: (NetworkId, String) -> Boolean,
) {
    /**
     * The reasons that flag [tx]. The set is empty when the transaction is not spam. [optedIn] holds the network and the asset ID (the row's contract) of
     * each Algorand asset that the account has opted in to; an empty set, as when the opt-ins could not be read, judges every asset as not added.
     */
    fun reasons(tx: LumioTx, knownCounterparties: Set<String>, optedIn: Set<Pair<NetworkId, String>> = emptySet()): Set<SpamReason> {
        if (tx.network.testnet) return emptySet()
        // Only the sender pays an Algorand fee, and only its signature moves its coin: a row with a fee is the account's own. The indexer lists only
        // confirmed transactions, so a pending or Not Sent row is Lumio's own send, which has no fee yet or paid none.
        if (tx.network.isAlgo && (tx.fee != null || tx.status != TxStatus.CONFIRMED)) return emptySet()
        val contract = tx.asset.contract
        val added = contract != null && (isCustomToken(tx.network, contract) || (tx.network.isAlgo && (tx.network to contract) in optedIn))
        val unlisted = contract != null && !isKnownToken(tx.network, contract) && !added
        return buildSet {
            if (unlisted && tx.amount.signum() == 0) {
                add(SpamReason.ZERO_VALUE)
            } else if (unlisted && isDust(tx.amount, tx.asset.decimals)) {
                add(SpamReason.DUST)
            }
            val sender = tx.counterparty
            if (tx.direction == TxDirection.IN && sender != null && isLookalike(sender, knownCounterparties + tx.account)) add(SpamReason.LOOKALIKE)
            if (unlisted && (NAME.containsMatchIn(tx.asset.name) || NAME.containsMatchIn(tx.asset.symbol))) add(SpamReason.NAME)
        }
    }

    /**
     * True when [tx] moved an EVM token that the registry does not list ([isKnownToken]) and the owner did not add ([isCustomToken]): its activity row and
     * its page say UNVERIFIED, as anyone can deploy a token with any name and symbol (#3659). Testnets are included, unlike [reasons]. A native coin, a
     * Bitcoin row and an Algorand asset are never marked: an Algorand asset arrives only after its owner opts in to it.
     */
    fun isUnverified(tx: LumioTx): Boolean {
        val contract = tx.asset.contract ?: return false
        return tx.network.isEvm && !isKnownToken(tx.network, contract) && !isCustomToken(tx.network, contract)
    }

    /** True when [reasons] is not empty. */
    fun isSpam(tx: LumioTx, knownCounterparties: Set<String>, optedIn: Set<Pair<NetworkId, String>> = emptySet()): Boolean =
        reasons(tx, knownCounterparties, optedIn).isNotEmpty()

    /**
     * The ids of the spam among [txs], the rows of one account. The rows are judged oldest first, each against the counterparties of the earlier rows that
     * are not spam: a poisoning transfer comes after the transfer whose address it copies, so the first sync of a history, a page read later and a stored
     * row judged again all reach the same verdict (#3655). Rows of the same time and block are judged together, each against the others as well, so a
     * lookalike in the same block as the address it copies flags both rows. [optedIn] is as [reasons] reads it.
     */
    fun spamIds(txs: List<LumioTx>, optedIn: Set<Pair<NetworkId, String>> = emptySet()): Set<String> {
        val known = HashSet<String>()
        val spam = HashSet<String>()
        val groups = txs.groupBy { it.timestampMs to it.blockNumber }.entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))
        for ((_, group) in groups) {
            val seen = known + group.mapNotNull { it.counterparty }
            val (flagged, clean) = group.partition { isSpam(it, seen, optedIn) }
            flagged.forEach { spam += it.id }
            clean.forEach { tx -> tx.counterparty?.let { known += it } }
        }
        return spam
    }

    companion object {
        private val DUST_SCALE: BigInteger = BigInteger.valueOf(1_000_000)
        private val NAME = Regex(
            "https?://|www\\.|\\.(com|io|net|org|xyz|app|finance|click|link|top|site|vip|info)\\b|claim|visit",
            RegexOption.IGNORE_CASE,
        )

        /** True when [amount] of a coin with [decimals] decimals is less than one millionth of a whole unit. */
        fun isDust(amount: BigInteger, decimals: Int): Boolean = amount.multiply(DUST_SCALE) < BigInteger.TEN.pow(decimals)

        /** True when [sender] is not one of [known], and it shares its first four and last four hex digits with one of them. Case does not count. */
        fun isLookalike(sender: String, known: Set<String>): Boolean = known.any { k ->
            !k.equals(sender, ignoreCase = true) && k.length == sender.length &&
                k.take(LOOKALIKE_PREFIX).equals(sender.take(LOOKALIKE_PREFIX), ignoreCase = true) &&
                k.takeLast(LOOKALIKE_SUFFIX).equals(sender.takeLast(LOOKALIKE_SUFFIX), ignoreCase = true)
        }

        /** `0x` and four hex digits. */
        private const val LOOKALIKE_PREFIX = 6

        private const val LOOKALIKE_SUFFIX = 4
    }
}
