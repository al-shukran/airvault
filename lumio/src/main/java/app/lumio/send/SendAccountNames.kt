package app.lumio.send

import androidx.compose.ui.text.AnnotatedString
import app.lensly.app.autoAccountName
import app.lensly.app.isolated
import app.lumio.headingWithRecipient
import app.lumio.pair.PairRecords
import app.lumio.pair.PairedWallet

/**
 * The name of a Solana or Algorand account on its send pages (#3159). Lensly's review names account N by its Display Name, else by its Auto-Name
 * "<base> N", counted from 0. [lenslyName] is the name Lensly's review gives the account when the pairing shows it: a name other than the Auto-Name
 * that the pairing carries. It is null when the pairing carries only the Auto-Name, since Lensly pairs these accounts with their Auto-Name even when
 * it shows a Display Name for them (#3155). [label] is the name Lumio's own lines give the account: [lenslyName], else the Auto-Name.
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
 * The heading of a send of [amount] to [recipient], in the sentence Lensly shows. It names the sending account only by [lenslyName], the name Lensly
 * shows for it, and leaves the account out when that name is not known.
 */
internal fun sendHeading(amount: String, lenslyName: String?, recipient: AnnotatedString): AnnotatedString =
    headingWithRecipient(if (lenslyName == null) "Send $amount to " else "Send $amount from ${isolated(lenslyName)} to ", recipient)
