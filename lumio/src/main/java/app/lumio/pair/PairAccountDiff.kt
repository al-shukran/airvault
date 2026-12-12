package app.lumio.pair

import app.airvault.chains.algorand.wallet.AlgorandWallet
import app.airvault.chains.evm.wallet.EvmWallet
import app.airvault.chains.solana.wallet.SolanaWallet
import app.lensly.app.autoAccountName
import app.lensly.app.export.PairingPayload
import app.lensly.app.plainNameOrNull
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.toHex
import app.lumio.data.net.Networks
import app.lumio.droppedBefore
import app.lumio.ui.transactions.AccountFace

/**
 * One account that a pairing of an already-paired wallet adds or removes: its [name], its app ([chain]), its derivation [path], and its [address]
 * in full. A Bitcoin account shows its first receive address (m/.../0/0), the address Lumio names the account by, so its key can be compared with
 * Lensly (#3654). [addressLikeName] is true when its name looks like part of an address, so [name] is its Auto-Name and the row says why (#3386).
 */
data class DiffAccount(val chain: PairChain, val name: String, val path: String, val address: String, val addressLikeName: Boolean = false)

/**
 * What a pairing changes in the accounts of the paired wallet of its fingerprint. [conflict] is true when it gives an account path that the wallet
 * stores another key or address: such a pairing is refused and saves nothing. [added] are the paths the wallet lacks, and [removed] the stored paths
 * the pairing lacks, each in app order (Ethereum, Bitcoin, Solana, Algorand) and then in account order.
 */
data class AccountDiff(val conflict: Boolean, val added: List<DiffAccount>, val removed: List<DiffAccount>)

/**
 * Compares a scanned pairing with the paired wallet of the same fingerprint, account path by account path (issue #1901). An account path is the
 * app and the derivation path as the stored account holds it: a Bitcoin account holds its path, and an Ethereum, Solana or Algorand account holds
 * its account number N, the place of its record, which names the path of N on its chain. Its value is the public key material the account holds:
 * the extended public key of a Bitcoin account, the address of an Ethereum account, and the public key of a Solana or Algorand account. Names,
 * labels and groups are not compared, since Lensly's owner can change them freely.
 */
object PairAccountDiff {

    /** The refusal of a pairing that gives a stored account path of the wallet named [walletName] another key or address. */
    fun refusal(walletName: String): String =
        "This code has the same wallet ID as $walletName, but different keys. Lumio did not update the wallet. If this is your Lensly, remove the wallet in Lumio and pair again."

    /** What [scanned] changes in the accounts of [stored], the readable paired wallet of the same fingerprint. */
    fun diff(stored: PairedWallet, scanned: PairingPayload): AccountDiff {
        val held = storedAccounts(stored).associateBy { it.key }
        val sent = scannedAccounts(scanned).associateBy { it.key }
        return AccountDiff(
            conflict = held.any { (key, account) -> sent[key]?.let { it.value != account.value } == true },
            added = sent.filterKeys { it !in held }.values.map { it.shown },
            removed = held.filterKeys { it !in sent }.values.map { it.shown },
        )
    }

    /** One account at its path: [key] is its app and path, [value] its public key material, and [shown] what the review lists. */
    private class Held(val value: String, val shown: DiffAccount) {
        val key: Pair<PairChain, String> get() = shown.chain to shown.path
    }

    private fun storedAccounts(wallet: PairedWallet): List<Held> = buildList {
        wallet.evmAccounts.forEach { account ->
            val auto = autoAccountName(wallet.autoNameBase, account.index)
            add(evm(account.index, account.address, shownName(account.name ?: auto, auto)))
        }
        wallet.bitcoin.forEachIndexed { index, account ->
            val auto = wallet.bitcoinAutoNameAt(index)
            val name = shownName(wallet.bitcoinNameAt(index) ?: auto, auto)
            add(bitcoin(account, name))
        }
        wallet.solana.forEachIndexed { index, key ->
            val auto = autoAccountName(wallet.autoNameBase, index)
            add(solana(index, key, shownName(wallet.solanaNameAt(index) ?: auto, auto)))
        }
        wallet.algorand.forEachIndexed { index, key ->
            val auto = autoAccountName(wallet.autoNameBase, index)
            add(algorand(index, key, shownName(wallet.algorandNameAt(index) ?: auto, auto)))
        }
    }

    /** The accounts of [pairing] at the places [PairedWallets.save] stores them: an Ethereum, Solana or Algorand account by its place on its chain. */
    private fun scannedAccounts(pairing: PairingPayload): List<Held> = buildList {
        val ethereum = PairImport.accountsOf(pairing, Networks.EIP155)
        PairImport.ethereumAddressesOf(pairing).forEachIndexed { index, address ->
            add(evm(index, address, shownName(ethereum[index].name, autoAccountName(pairing.autoNameBase, index))))
        }
        PairImport.bitcoinAccountsOf(pairing).zip(PairImport.accountsOf(pairing, Networks.BIP122)) { account, sent ->
            val place = (account.path.path[PairedWallet.ACCOUNT_STEP] and INDEX_MASK).toInt()
            val name = shownName(sent.name, autoAccountName(pairing.autoNameBase, place))
            add(bitcoin(account, name))
        }
        val solana = PairImport.accountsOf(pairing, Networks.SOLANA)
        PairImport.solanaPublicKeysOf(pairing).forEachIndexed { index, key ->
            add(solana(index, key, shownName(solana[index].name, autoAccountName(pairing.autoNameBase, index))))
        }
        val algorand = PairImport.accountsOf(pairing, Networks.ALGORAND)
        PairImport.algorandPublicKeysOf(pairing).forEachIndexed { index, key ->
            add(algorand(index, key, shownName(algorand[index].name, autoAccountName(pairing.autoNameBase, index))))
        }
    }

    // An Ethereum address is compared in one case: Lumio 1.1.0 kept the address in the case it was given.
    private fun evm(index: Int, address: String, name: ShownName) =
        Held(address.lowercase(), DiffAccount(PairChain.EVM, name.text, pathText(EvmWallet.pathOf(index)), address, name.addressLike))

    // A Bitcoin account's value is its extended public key: the key and the chain code.
    private fun bitcoin(account: BtcWatchOnlyAccount, name: ShownName) = Held(
        account.xpub.publickeybytes.toByteArray().toHex() + account.xpub.chaincode.toByteArray().toHex(),
        DiffAccount(PairChain.BITCOIN, name.text, keyPathText(account.path.path), account.receiveAddress(0), name.addressLike),
    )

    private fun solana(index: Int, key: ByteArray, name: ShownName) =
        Held(key.toHex(), DiffAccount(PairChain.SOLANA, name.text, pathText(SolanaWallet.pathOf(index)), SolanaAccount.addressOf(key), name.addressLike))

    private fun algorand(index: Int, key: ByteArray, name: ShownName) =
        Held(key.toHex(), DiffAccount(PairChain.ALGORAND, name.text, pathText(AlgorandWallet.pathOf(index)), AlgorandAccount.addressOf(key), name.addressLike))

    /** The name an account row shows and whether its own name looks like part of an address (#3386). */
    private class ShownName(val text: String, val addressLike: Boolean)

    /**
     * The name an account row shows: its name as plain text, or its Auto-Name when the name has nothing visible left or looks like part of an address,
     * or "Account" ([AccountFace.UNKNOWN]) when the Auto-Name looks like part of an address too (a wallet named before the check). The row says why
     * when a name before the one shown was dropped so ([droppedBefore], #3442).
     */
    private fun shownName(name: String, auto: String): ShownName = ShownName(plainNameOrNull(name) ?: plainNameOrNull(auto) ?: AccountFace.UNKNOWN.title, droppedBefore(name, auto))

    /** A path as m/44'/60'/0'/0/0, a hardened step with its mark. */
    private fun pathText(steps: List<PathStep>): String = "m/" + steps.joinToString("/") { if (it.hardened) "${it.index}'" else "${it.index}" }

    private fun keyPathText(steps: List<Long>): String = pathText(steps.map { PathStep((it and INDEX_MASK).toInt(), it and HARDENED != 0L) })

    private const val HARDENED = 0x8000_0000L
    private const val INDEX_MASK = 0x7FFF_FFFFL
}
