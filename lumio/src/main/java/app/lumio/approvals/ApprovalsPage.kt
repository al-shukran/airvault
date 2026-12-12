package app.lumio.approvals

import app.airvault.chains.evm.signer.ContractCall
import app.airvault.core.model.AddressGroups
import app.lensly.app.withAddressLikeReason
import app.lumio.groupedAmount
import app.lumio.tokens.Token
import app.lumio.tokens.TokenCatalog
import java.math.BigInteger

/** A network the approvals check covers: the number of token contracts read on it ([tokens]), and how many of them are tokens Lumio knows rather than added ones ([knownTokens]). */
data class ApprovalNetwork(val chainId: Long, val name: String, val tokens: Int, val knownTokens: Int)

/**
 * One EVM account whose approvals are checked, as its header shows it: its wallet, its [name], its account number [index] (null for none) and its
 * [address]. [addressLikeName]: its [name] stands in for a Display Name, or an Auto-Name, that looks like part of an address, so the header says why
 * (#3386, #3442).
 */
data class ApprovalAccount(val walletId: String, val walletName: String, val name: String, val index: Int?, val address: String, val addressLikeName: Boolean = false)

/**
 * What names a row: an approval by its network, token, owner and spender, in lower case, and whether it is held inside Permit2 ([permit2], #3341),
 * whatever its allowance. A revoke being watched is kept by it.
 */
data class ApprovalKey(val chainId: Long, val token: String, val owner: String, val spender: String, val permit2: Boolean = false)

/** The key of this row. */
fun ApprovalRow.key(): ApprovalKey = ApprovalKey(chainId, token.lowercase(), owner.lowercase(), spender.lowercase(), permit2)

/**
 * One approval as a row draws it: the token's [symbol], or as its [title] the symbol marked as a custom token that is not verified when only the owner
 * added it (#3724, as a send's review marks it), "[network] · [spender]" as its [description], the spender's [spenderAddress], and its [value],
 * "Unlimited" for an [unlimited] allowance and the amount with its symbol otherwise. A row whose revoke is followed has its [revoke] mark. When the
 * name Lumio holds for the spender is not shown because it looks like part of an address, the description says why on its first line (#3386).
 */
data class ApprovalLine(
    val key: ApprovalKey,
    val chainId: Long,
    val token: String,
    val symbol: String,
    val description: String,
    val spenderAddress: String,
    val value: String,
    val unlimited: Boolean,
    val revoke: RevokeMark? = null,
    val title: String = symbol,
) {
    /** The revoke of this row is sent and not confirmed yet: "Revoking · Confirming" in place of its value. */
    val revoking: Boolean get() = revoke == RevokeMark.CONFIRMING
}

/** The rows of one account, under its header. */
data class ApprovalAccountGroup(val account: ApprovalAccount, val lines: List<ApprovalLine>)

/** The accounts of one wallet with open approvals, under the wallet's [eyebrow] ("Air 1 · 14 Open"). */
data class ApprovalWalletGroup(val eyebrow: String, val accounts: List<ApprovalAccountGroup>)

/** One network row of the check in progress: its name, "59 tokens" as its [description], and where its check stands. */
data class ApprovalNetworkLine(val network: ApprovalNetwork, val description: String, val check: ApprovalCheck, val status: String)

/** The note of a network that was not fully checked, with the action that checks it again. */
data class ApprovalFailedNote(val chainId: Long, val title: String, val body: String, val action: String)

/** What the Token Approvals screen shows (frames t-scanning, t-list, t-one, t-none and t-failed of #2762). */
sealed interface ApprovalsPage {
    /** At least one network is still waiting or being read: the progress card, the networks and the rows found so far (t-scanning). */
    data class Checking(
        val title: String,
        val progress: String,
        val finished: Int,
        val total: Int,
        val summary: String,
        val networks: List<ApprovalNetworkLine>,
        val foundEyebrow: String,
        val found: List<ApprovalAccountGroup>,
    ) : ApprovalsPage

    /** Every network was read in full and none has an open approval (t-none). It never shows while a network is waiting, being read or not fully checked. */
    data class Clear(val body: String, val checkedAt: String?, val footnote: List<String>) : ApprovalsPage

    /** Every network finished: the notes of the networks not fully checked (t-failed), then the open approvals (t-list, t-one). */
    data class Listed(
        val notes: List<ApprovalFailedNote>,
        val eyebrow: String,
        val count: String,
        val summary: String,
        val checkedAt: String?,
        val wallets: List<ApprovalWalletGroup>,
        val footnote: List<String>,
    ) : ApprovalsPage

    /** Lumio could not read what the check needs (the wallets, the networks or the tokens), so nothing was checked: a note says so, and Check Again reads them again. */
    data object NotStarted : ApprovalsPage

    /** There is nothing to check: no EVM network is on, or no paired wallet has an EVM address ([reason]). A note says so, with the way to fix it. */
    data class Unchecked(val reason: UncheckedReason) : ApprovalsPage
}

/** Why nothing was checked, with the note's words and the page its action opens (frames no-network and no-address, #2762 D4). */
enum class UncheckedReason(val body: String, val action: String) {
    NO_NETWORK(
        "No network with token approvals is on, so Lumio checked nothing. Turn on Ethereum, Base or another one in Networks.",
        "Open Networks",
    ),
    NO_ADDRESS(
        "None of your wallets has an Ethereum address, so Lumio checked nothing. Add an Ethereum account in Lensly, then pair again.",
        "Open Wallets",
    ),
}

/** The screen's words that do not change. */
internal const val APPROVALS_TITLE = "Token Approvals"
internal const val APPROVALS_LEAD = "An approval lets a spender move up to that amount of a token from your address, until you revoke it. Tap one to revoke it."
internal const val NO_OPEN_APPROVALS = "No Open Approvals"
internal const val CHECK_AGAIN = "Check Again"
internal const val WHAT_LUMIO_CHECKED = "What Lumio Checked"
internal const val NETWORKS_EYEBROW = "Networks"
internal const val UNLIMITED = "Unlimited"
internal const val UNKNOWN_SPENDER = "Unknown Spender"
internal const val REVOKING = "Revoking"
internal const val CONFIRMING = "Confirming"
internal const val WAITING = "Waiting"
internal const val CHECKING = "Checking"
internal const val NOT_CHECKED = "Not checked"
internal const val NOT_STARTED_TITLE = "Approvals Were Not Checked"
internal const val NOT_STARTED_BODY = "Lumio could not start the check, so no approval is shown."
internal const val NOT_LISTED = "Networks turned off in Networks are not checked. Lumio does not list a Permit2 allowance that has expired: Permit2 lets no one spend it."

/** What follows the spender's name on a row of an allowance held inside Permit2 (#3341). */
internal const val VIA_PERMIT2 = "via Permit2"

/**
 * An allowance as the screen writes it: "Unlimited" at or above 2^160 - 1, the rule of Lensly's review, so both apps call the same allowance
 * unlimited, and otherwise the exact amount with [symbol], in units of [decimals].
 */
internal fun allowanceText(allowance: BigInteger, symbol: String, decimals: Int): String =
    if (ContractCall.isUnlimited(allowance)) UNLIMITED else "${groupedAmount(allowance, decimals)} $symbol"

/** "Checked 12:41", from the time the check ended. */
internal fun checkedLine(time: String): String = "Checked $time"

/**
 * The clock time the page shows once a check that ended at [now] is over. A check of every network shows [now]. A check of some networks again
 * (a note's "Try X Again") keeps [before], the time of the check before it: the other networks were last read then, so every row and every
 * network not fully checked is at least that old, and a later time would show older results as newer than they are.
 */
internal fun checkedAtAfter(before: String?, everyNetwork: Boolean, now: String): String = if (everyNetwork || before == null) now else before

/** The pages of the Token Approvals screen, from the check's state. No screen state is decided anywhere else, so the tests cover every page here. */
object ApprovalsPages {
    /**
     * The page for the check of [networks] over [accounts]. [checks] holds each network's state by chain ID; a network missing from it is waiting.
     * [tokenOf] names a token by chain ID and lower-case contract, [spenderName] names a spender by chain ID and lower-case address (null for an unknown one),
     * [revokes] holds the mark of each row whose revoke is followed, and [checkedAt] is the clock time the check ended. [addressLikeSpender] says whether
     * the name Lumio holds for a spender (lower case) is not shown because it looks like part of an address, so its row says why (#3386). [customToken]
     * says whether a token (chain ID and lower-case contract) is one only the owner added, so its row is marked (#3724).
     */
    fun pageOf(
        networks: List<ApprovalNetwork>,
        accounts: List<ApprovalAccount>,
        checks: Map<Long, ApprovalCheck>,
        tokenOf: (Long, String) -> Token?,
        spenderName: (Long, String) -> String?,
        revokes: Map<ApprovalKey, RevokeMark> = emptyMap(),
        checkedAt: String? = null,
        addressLikeSpender: (String) -> Boolean = { false },
        customToken: (Long, String) -> Boolean = { _, _ -> false },
    ): ApprovalsPage {
        if (networks.isEmpty()) return ApprovalsPage.Unchecked(UncheckedReason.NO_NETWORK)
        if (accounts.isEmpty()) return ApprovalsPage.Unchecked(UncheckedReason.NO_ADDRESS)
        val states = networks.associate { it.chainId to (checks[it.chainId] ?: ApprovalCheck.Waiting) }
        val order = networks.mapIndexed { index, network -> network.chainId to index }.toMap()
        val names = networks.associate { it.chainId to it.name }
        // A network still read shows the rows an indexer proposed and an allowance read showed open (#2762 D1), under Found So Far only.
        val rows = states.values.flatMap { (it as? ApprovalCheck.Done)?.rows ?: (it as? ApprovalCheck.Checking)?.found.orEmpty() }
        val lines = rows.map { lineOf(it, names.getValue(it.chainId), tokenOf, spenderName, revokes, addressLikeSpender, customToken) }
        val wallets = accounts.map { it.walletId }.distinct().size
        val running = networks.filter { states[it.chainId] == ApprovalCheck.Waiting || states[it.chainId] is ApprovalCheck.Checking }
        if (running.isNotEmpty()) return checking(networks, accounts, states, lines, order, wallets)
        val failed = networks.filter { states[it.chainId] == ApprovalCheck.Incomplete }
        val checked = networks - failed.toSet()
        // With no network read in full, the line naming what was checked is left out: it would name 0 tokens on no network.
        val footnote = listOfNotNull(checked.takeIf { it.isNotEmpty() }?.let { checkedNote(it, wallets) }) + failed.map { "${it.name}: not checked${checkedAt?.let { " at $it" } ?: ""}." } + NOT_LISTED
        if (failed.isEmpty() && lines.isEmpty()) {
            val body = "None of your ${count(wallets, "wallet", "wallets")} has an open approval for the ${count(checked.sumOf { it.knownTokens }, "token", "tokens")} Lumio knows on your ${count(checked.size, "network", "networks")}."
            return ApprovalsPage.Clear(body, checkedAt, footnote)
        }
        val groups = groupsOf(lines, accounts, order)
        val walletGroups = groups.groupBy { it.account.walletId }.values.map { inWallet ->
            val open = "${inWallet.sumOf { it.lines.size }} Open"
            ApprovalWalletGroup(inWallet.first().account.walletName.takeIf { it.isNotEmpty() }?.let { "$it · $open" } ?: open, inWallet)
        }
        val summary = if (failed.isEmpty() && lines.size == 1) {
            val line = lines.single()
            "${line.value} · ${groups.single().account.walletName} · ${names.getValue(line.chainId)}"
        } else {
            val networkPart = if (failed.isEmpty()) count(networks.size, "network", "networks") else "${checked.size} of ${count(networks.size, "network", "networks")}"
            "${lines.count { it.unlimited }} unlimited · ${count(wallets, "wallet", "wallets")} · $networkPart"
        }
        val notes = failed.map { network ->
            val others = networks.size - failed.size
            val listed = when (others) {
                0 -> ""
                1 -> " The other network is listed below."
                else -> " The other $others networks are listed below."
            }
            ApprovalFailedNote(
                chainId = network.chainId,
                title = "${network.name} Was Not Checked",
                body = "Lumio could not check all of ${network.name}, so approvals there are not shown.$listed",
                action = "Try ${network.name} Again",
            )
        }
        return ApprovalsPage.Listed(
            notes = notes,
            eyebrow = if (lines.size == 1) "Open Approval" else "Open Approvals",
            count = lines.size.toString(),
            summary = summary,
            checkedAt = checkedAt,
            wallets = walletGroups,
            footnote = footnote,
        )
    }

    private fun checking(
        networks: List<ApprovalNetwork>,
        accounts: List<ApprovalAccount>,
        states: Map<Long, ApprovalCheck>,
        lines: List<ApprovalLine>,
        order: Map<Long, Int>,
        wallets: Int,
    ): ApprovalsPage.Checking {
        val finished = networks.count { states[it.chainId] is ApprovalCheck.Done || states[it.chainId] == ApprovalCheck.Incomplete }
        val tokens = networks.sumOf { it.tokens }
        return ApprovalsPage.Checking(
            title = "Checking ${count(networks.size, "Network", "Networks")}",
            progress = "$finished of ${networks.size}",
            finished = finished,
            total = networks.size,
            summary = "${count(tokens, "token", "tokens")} · ${count(accounts.size, "address", "addresses")} in ${count(wallets, "wallet", "wallets")}",
            networks = networks.map { network ->
                val check = states.getValue(network.chainId)
                val status = when (check) {
                    is ApprovalCheck.Done -> "${check.rows.size} open"
                    is ApprovalCheck.Checking -> CHECKING
                    ApprovalCheck.Waiting -> WAITING
                    ApprovalCheck.Incomplete -> NOT_CHECKED
                }
                ApprovalNetworkLine(network, count(network.tokens, "token", "tokens"), check, status)
            },
            foundEyebrow = "Found So Far · ${lines.size}",
            found = groupsOf(lines, accounts, order),
        )
    }

    /** "ERC-20 and Permit2 approvals of the 172 tokens Lumio knows on Ethereum, Base and Optimism, ...": the networks read in full and their known tokens. */
    private fun checkedNote(checked: List<ApprovalNetwork>, wallets: Int): String =
        "ERC-20 and Permit2 approvals of the ${checked.sumOf { it.knownTokens }} tokens Lumio knows on ${listed(checked.map { it.name })}, and of the tokens you added, " +
            "for every address of your ${count(wallets, "wallet", "wallets")}. Lumio reads each one from the network's RPC."

    /**
     * The rows under their accounts, in the order of [accounts]. Inside an account, unlimited approvals come first, then the rest, each by network in
     * the order of the networks, then by token symbol and spender. A row whose owner no account holds is never dropped: it gets a header of its own.
     */
    private fun groupsOf(lines: List<ApprovalLine>, accounts: List<ApprovalAccount>, order: Map<Long, Int>): List<ApprovalAccountGroup> {
        val byOwner = lines.groupBy { it.key.owner }
        val known = accounts.distinctBy { it.address.lowercase() }
        val strays = byOwner.keys.filter { owner -> known.none { it.address.lowercase() == owner } }.map { ApprovalAccount("", "", AddressGroups.compact(it), null, it) }
        val sorted = compareBy<ApprovalLine>({ if (it.unlimited) 0 else 1 }, { order[it.chainId] ?: Int.MAX_VALUE }, { it.symbol.lowercase() }, { it.key.spender }, { it.key.permit2 })
        return (known + strays).mapNotNull { account -> byOwner[account.address.lowercase()]?.let { ApprovalAccountGroup(account, it.sortedWith(sorted)) } }
    }

    private fun lineOf(row: ApprovalRow, network: String, tokenOf: (Long, String) -> Token?, spenderName: (Long, String) -> String?, revokes: Map<ApprovalKey, RevokeMark>, addressLikeSpender: (String) -> Boolean, customToken: (Long, String) -> Boolean): ApprovalLine {
        val key = row.key()
        val token = tokenOf(row.chainId, key.token)
        val symbol = token?.symbol ?: AddressGroups.compact(key.token)
        val unlimited = ContractCall.isUnlimited(row.allowance)
        return ApprovalLine(
            key = key,
            chainId = row.chainId,
            token = key.token,
            symbol = symbol,
            description = withAddressLikeReason(
                "$network · ${spenderName(row.chainId, key.spender) ?: UNKNOWN_SPENDER}${if (row.permit2) " $VIA_PERMIT2" else ""}",
                addressLikeSpender(key.spender),
            ),
            spenderAddress = key.spender,
            value = allowanceText(row.allowance, symbol, token?.decimals ?: 0),
            unlimited = unlimited,
            revoke = revokes[key],
            title = if (customToken(row.chainId, key.token)) TokenCatalog.customTokenValue(symbol) else symbol,
        )
    }

    /** [n] and the noun that goes with it: "1 wallet", "3 wallets". */
    private fun count(n: Int, one: String, many: String): String = "$n ${if (n == 1) one else many}"

    /** Names joined as a sentence lists them: "Ethereum", "Ethereum and Base", "Ethereum, Base and Optimism". */
    private fun listed(names: List<String>): String = if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " and " + names.last()
}
