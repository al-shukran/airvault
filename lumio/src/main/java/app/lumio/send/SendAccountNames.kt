package app.lumio.send

import androidx.compose.ui.text.AnnotatedString
import app.lensly.app.autoAccountName
import app.lumio.headingWithRecipient
import app.lumio.pair.PairRecords
import app.lumio.pair.PairedWallet

/**
 * The name of an account on its send pages (#3159). Lensly's review names account N by its Display Name, else by its Auto-Name "<base> N", counted
 * from 0. [lenslyName] is a name other than the Auto-Name that the pairing carries: the Display Name Lensly showed when it was paired. It is null
 * when the pairing carries only the Auto-Name, as a released Lensly pairs every Solana and Algorand account whatever Display Name it shows (#3155).
 * [label] is the name Lumio's own lines give the account: [lenslyName], else the Auto-Name.
 */
internal class SendAccountName(val label: String, val lenslyName: String?)

/**
 * The name of account [index] of [wallet], whose pairing named that chain's accounts [names] in account order ([PairedWallet.solanaNames] or
 * [PairedWallet.algorandNames]). An empty name or the Auto-Name cut as the pairing cuts it ([PairRecords.cutAutoName]) is the Auto-Name. The Auto-Name
 * numbers the account by [place]: its index, except for a Bitcoin account, which its path numbers ([PairedWallet.bitcoinPlaceAt]).
 */
internal fun sendAccountNameOf(wallet: PairedWallet, names: List<String?>, index: Int, place: Int = index): SendAccountName {
    val sent = names.getOrNull(index)?.takeUnless { it.isEmpty() || it == PairRecords.cutAutoName(wallet.autoNameBase, place) }
    return SendAccountName(sent ?: autoAccountName(wallet.autoNameBase, place), sent)
}

/**
 * The heading of a Solana or Algorand send of [amount] to [recipient]: Lensly's sentence without its sender, so its Review page says only the amount,
 * address and fee are the same ([app.lumio.ui.send.SAME_AMOUNT_HINT]). It names no sending account: a released Lensly
 * pairs these accounts with their Auto-Name whatever Display Name its review shows, and a name the pairing carries can be renamed on Lensly after
 * the pairing (#3155), so no name in it is known to be the one Lensly shows.
 */
internal fun sendHeading(amount: String, recipient: AnnotatedString): AnnotatedString = headingWithRecipient("Send $amount to ", recipient)
