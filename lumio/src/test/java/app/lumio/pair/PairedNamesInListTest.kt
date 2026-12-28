package app.lumio.pair

import app.lensly.app.autoAccountName
import app.lensly.app.export.PairingCodec
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletRecordNames
import app.lumio.btc.BtcAccountRef
import app.lumio.btc.BtcRow
import app.lumio.data.net.Networks
import app.lumio.network.NetworkMode
import app.lumio.wallets.WalletAccounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A wallet that Lensly names account by account, paired into Lumio: the list of accounts that the Wallet screen renders shows the name of
 * every account, on every chain, and not only the Ethereum ones.
 */
class PairedNamesInListTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() }) }

    @Test
    fun theListShowsTheNameOfEverySolanaAlgorandAndBitcoinAccountAfterPairing() {
        val bitcoin = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT).watchOnly()
        val sent = PairFixtures.payloadOf(
            listOf(
                PairFixtures.ethereumAccount(0, "Rent"),
                PairFixtures.bitcoinAccount(bitcoin, "Cold Storage"),
                PairFixtures.solanaAccount(0, "Trading"),
                PairFixtures.solanaAccount(1, "Memecoins"),
                PairFixtures.algorandAccount(0, "Savings"),
            ),
        )

        PairedWallets.save(session, pairingOf(PairingCodec.urParts(sent, brotli = null)), nowMs = 1L)
        val wallet = PairedWallets.list(session).single()
        val accounts = WalletAccounts.of(
            wallet,
            NetworkMode.MAINNET,
            evmChains = listOf(EVM_MAINNET),
            evmCache = emptyList(),
            addressCount = 1,
            bitcoin = listOf(BtcRow(BtcAccountRef(wallet.id, bitcoin), null)),
            coins = emptyList(),
            nativeCache = emptyList(),
        )

        assertEquals(
            listOf(
                Networks.BIP122 to "Cold Storage",
                Networks.EIP155 to "Rent",
                Networks.SOLANA to "Trading",
                Networks.SOLANA to "Memecoins",
                Networks.ALGORAND to "Savings",
            ),
            accounts.map { it.namespace to it.name },
        )
    }

    @Test
    fun aRepairRenamesTheSolanaAccountsAndDropsTheNamesOfTheAccountsLenslyRemoved() {
        PairedWallets.save(session, PairFixtures.payloadOf(listOf(PairFixtures.solanaAccount(0, "Trading"), PairFixtures.solanaAccount(1, "Memecoins"))), nowMs = 1L)
        PairedWallets.save(session, PairFixtures.payloadOf(listOf(PairFixtures.solanaAccount(0, "Payroll"))), nowMs = 2L)

        assertEquals(listOf<String?>("Payroll"), PairedWallets.list(session).single().solanaNames)
    }

    /** #2048: a code with more custom names than the wallet record holds is refused whole, so Lumio never replaces a name. Lensly cannot make it. */
    @Test
    fun aCodeWhoseNamesTheWalletRecordCannotHoldIsRefusedAndNoNameIsReplaced() {
        val long = "N".repeat(PairingCodec.MAX_NAME_BYTES)
        val accounts = (0 until PairImport.MAX_BITCOIN_KEYS).map { index ->
            PairFixtures.bitcoinAccount(BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, index).watchOnly(), long)
        } + (0 until PairImport.MAX_SOLANA_ACCOUNTS).map { PairFixtures.solanaAccount(it, long) } +
            (0 until PairImport.MAX_ALGORAND_ACCOUNTS).map { PairFixtures.algorandAccount(it, long) }

        val step = scanToEnd(PairingCodec.urParts(PairFixtures.payloadOf(accounts), brotli = null))

        assertEquals(ScanStep.Refused(PairImport.NAMES_TOO_LONG), step)
        assertTrue(PairedWallets.list(session).isEmpty())
    }

    /**
     * #2048: names are counted in UTF-8 bytes, a code that fills the wallet record exactly keeps every name as Lensly sent it, and one byte more is
     * refused. Under a base of 96 bytes Lensly sends each Auto-Name cut to 96 bytes, which the record keeps in one byte and reads back as sent.
     */
    @Test
    fun aCodeThatFillsTheWalletRecordExactlyKeepsEveryNameAsSentAndOneByteMoreIsRefused() {
        val walletName = "W".repeat(PairingCodec.MAX_NAME_BYTES)
        val base = "B".repeat(PairingCodec.MAX_NAME_BYTES)
        val wide = "€".repeat(PairingCodec.MAX_NAME_BYTES / 3)
        // The record's 19 fixed bytes, the wallet name, the base, and one length byte for each of the 100 names.
        val room = WalletRecordNames.META_CAPACITY - 19 - 2 * PairingCodec.MAX_NAME_BYTES - PairImport.MAX_SOLANA_ACCOUNTS
        val whole = room / PairingCodec.MAX_NAME_BYTES
        val left = room - whole * PairingCodec.MAX_NAME_BYTES
        val exact = "€".repeat(left / 3) + "x".repeat(left % 3)
        assertEquals(left, exact.toByteArray(Charsets.UTF_8).size)
        assertEquals(base, PairRecords.cutAutoName(base, whole + 1))
        fun sent(last: String) = PairFixtures.payloadOf(
            (0 until PairImport.MAX_SOLANA_ACCOUNTS).map { index ->
                PairFixtures.solanaAccount(index, if (index < whole) wide else if (index == whole) last else PairRecords.cutAutoName(base, index))
            },
            name = walletName,
            base = base,
        )

        PairedWallets.save(session, pairingOf(PairingCodec.urParts(sent(exact), brotli = null)), nowMs = 1L)
        val wallet = PairedWallets.list(session).single()

        assertEquals(sent(exact).accounts.map { it.name }, wallet.solana.indices.map { wallet.solanaNameAt(it) })
        assertEquals(ScanStep.Refused(PairImport.NAMES_TOO_LONG), scanToEnd(PairingCodec.urParts(sent(exact + "x"), brotli = null)))
        // The record is full, so a code that also carries a Lensly version is refused, not stored without it.
        assertEquals(ScanStep.Refused(PairImport.NAMES_TOO_LONG), scanToEnd(PairingCodec.urParts(sent(exact).copy(lenslyVersion = "2.1.0"), brotli = null)))
    }

    @Test
    fun aHundredAutoNamedSolanaAndAlgorandAccountsUnderALongBasePairAndShowTheirAutoNames() {
        val base = "My Long Wallet Name Of 22"
        val sent = PairFixtures.payloadOf(
            (0 until 100).map { PairFixtures.solanaAccount(it, if (it == 7) "Payroll" else autoAccountName(base, it)) } +
                (0 until 100).map { PairFixtures.algorandAccount(it, autoAccountName(base, it)) },
            name = base,
            base = base,
        )

        PairedWallets.save(session, pairingOf(PairingCodec.urParts(sent, brotli = null)), nowMs = 1L)
        val wallet = PairedWallets.list(session).single()
        val accounts = WalletAccounts.of(
            wallet, NetworkMode.MAINNET, evmChains = listOf(EVM_MAINNET), evmCache = emptyList(), addressCount = 1,
            bitcoin = emptyList(), coins = emptyList(), nativeCache = emptyList(),
        )

        assertEquals(
            (0 until 100).map { if (it == 7) "Payroll" else autoAccountName(base, it) } + (0 until 100).map { autoAccountName(base, it) },
            accounts.map { it.name },
        )
        assertEquals(listOf<String?>("Payroll"), wallet.solanaNames.filterNotNull())
    }

    @Test
    fun aRenamedWalletWhoseAccountsKeepTheirAutoNamesPairsAndShowsTheNamesLenslyShows() {
        val base = "B".repeat(90)
        val sent = PairFixtures.payloadOf(
            (0 until 60).map { PairFixtures.solanaAccount(it, autoAccountName(base, it)) },
            name = "Renamed",
            base = base,
        )

        PairedWallets.save(session, pairingOf(PairingCodec.urParts(sent, brotli = null)), nowMs = 1L)
        val wallet = PairedWallets.list(session).single()
        val accounts = WalletAccounts.of(
            wallet, NetworkMode.MAINNET, evmChains = listOf(EVM_MAINNET), evmCache = emptyList(), addressCount = 1,
            bitcoin = emptyList(), coins = emptyList(), nativeCache = emptyList(),
        )

        assertEquals("Renamed", wallet.name)
        assertEquals(base, wallet.autoNameBase)
        assertEquals((0 until 60).map { autoAccountName(base, it) }, accounts.map { it.name })
        assertEquals(List(60) { null }, wallet.solanaNames)
    }

    private companion object {
        val EVM_MAINNET = app.lumio.evm.EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    }
}
