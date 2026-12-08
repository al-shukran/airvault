package app.lumio.pair

import app.airvault.chains.algorand.wallet.AlgorandWallet
import app.airvault.chains.evm.wallet.EvmWallet
import app.airvault.chains.solana.wallet.SolanaWallet
import app.lensly.app.autoAccountName
import app.lensly.app.export.PairingPayload
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.toHex
import app.lumio.data.net.Networks

/**
 * One account that a pairing of an already-paired wallet adds or removes: its [name], its app ([chain]), its derivation [path], and its [address]
 * in full. A Bitcoin account has no single address, so its [address] is null and it shows its name, app and path only.
 */
data class DiffAccount(val chain: PairChain, val name: String, val path: String, val address: String?)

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
            val name = account.name ?: autoAccountName(wallet.autoNameBase, account.index)
            add(evm(account.index, account.address, name))
        }
        wallet.bitcoin.forEachIndexed { index, account ->
            val name = wallet.bitcoinNameAt(index) ?: wallet.bitcoinAutoNameAt(index)
            add(bitcoin(account.path.path, account.xpub.publickeybytes.toByteArray(), account.xpub.chaincode.toByteArray(), name))
        }
        wallet.solana.forEachIndexed { index, key -> add(solana(index, key, wallet.solanaNameAt(index) ?: autoAccountName(wallet.autoNameBase, index))) }
        wallet.algorand.forEachIndexed { index, key -> add(algorand(index, key, wallet.algorandNameAt(index) ?: autoAccountName(wallet.autoNameBase, index))) }
    }

    /** The accounts of [pairing] at the places [PairedWallets.save] stores them: an Ethereum, Solana or Algorand account by its place on its chain. */
    private fun scannedAccounts(pairing: PairingPayload): List<Held> = buildList {
        val ethereum = PairImport.accountsOf(pairing, Networks.EIP155)
        PairImport.ethereumAddressesOf(pairing).forEachIndexed { index, address -> add(evm(index, address, ethereum[index].name)) }
        PairImport.bitcoinAccountsOf(pairing).zip(PairImport.accountsOf(pairing, Networks.BIP122)) { account, sent ->
            add(bitcoin(account.path.path, account.xpub.publickeybytes.toByteArray(), account.xpub.chaincode.toByteArray(), sent.name))
        }
        val solana = PairImport.accountsOf(pairing, Networks.SOLANA)
        PairImport.solanaPublicKeysOf(pairing).forEachIndexed { index, key -> add(solana(index, key, solana[index].name)) }
        val algorand = PairImport.accountsOf(pairing, Networks.ALGORAND)
        PairImport.algorandPublicKeysOf(pairing).forEachIndexed { index, key -> add(algorand(index, key, algorand[index].name)) }
    }

    // An Ethereum address is compared in one case: Lumio 1.1.0 kept the address in the case it was given.
    private fun evm(index: Int, address: String, name: String) =
        Held(address.lowercase(), DiffAccount(PairChain.EVM, name, pathText(EvmWallet.pathOf(index)), address))

    private fun bitcoin(path: List<Long>, key: ByteArray, chainCode: ByteArray, name: String) =
        Held(key.toHex() + chainCode.toHex(), DiffAccount(PairChain.BITCOIN, name, keyPathText(path), address = null))

    private fun solana(index: Int, key: ByteArray, name: String) =
        Held(key.toHex(), DiffAccount(PairChain.SOLANA, name, pathText(SolanaWallet.pathOf(index)), SolanaAccount.addressOf(key)))

    private fun algorand(index: Int, key: ByteArray, name: String) =
        Held(key.toHex(), DiffAccount(PairChain.ALGORAND, name, pathText(AlgorandWallet.pathOf(index)), AlgorandAccount.addressOf(key)))

    /** A path as m/44'/60'/0'/0/0, a hardened step with its mark. */
    private fun pathText(steps: List<PathStep>): String = "m/" + steps.joinToString("/") { if (it.hardened) "${it.index}'" else "${it.index}" }

    private fun keyPathText(steps: List<Long>): String = pathText(steps.map { PathStep((it and INDEX_MASK).toInt(), it and HARDENED != 0L) })

    private const val HARDENED = 0x8000_0000L
    private const val INDEX_MASK = 0x7FFF_FFFFL
}
