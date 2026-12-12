package app.lumio

import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.isolated
import app.lensly.core.registry.RegistryLoader
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.components.groupAddress
import app.lumio.approvals.ApprovalAccount
import app.lumio.approvals.ApprovalCheck
import app.lumio.approvals.ApprovalKey
import app.lumio.approvals.ApprovalNetwork
import app.lumio.approvals.ApprovalRow
import app.lumio.approvals.ApprovalsFixture
import app.lumio.approvals.ApprovalsPage
import app.lumio.approvals.ApprovalsPages
import app.lumio.approvals.SpenderNames
import app.lumio.approvals.SpenderSource
import app.lumio.evm.EvmChain
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedAccount
import app.lumio.pair.PairedWallet
import app.lumio.tokens.CustomTokenStore
import app.lumio.tokens.Token
import app.lumio.tokens.TokenCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.web3j.crypto.Keys

/** The names the Token Approvals screen reads from the paired wallets (#2762 T5): plain text only, as on Send. */
class ApprovalsSetupTest {
    private val spender = "0x66a9893cC07D91D95644AEDD05D03f95e1dBA8Af"
    private val other = "0x111111125421cA6dc452d289314280a0f8842A65"
    private val own = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    private val second = "0x52908400098527886E0F7030069857D2E4169EE7"

    /** A name that looks like part of an address (#3264): Lumio does not show it. */
    private val addressLike = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"

    private fun wallet(book: List<AddressBookEntry>, vararg accounts: PairedAccount) =
        PairedWallet(id = "w1", name = "Vault", fingerprint = 1L, createdAtMs = 0L, bitcoin = emptyList(), evmAccounts = accounts.toList(), addressBook = book)

    @Test
    fun aSpenderNameWithNothingVisibleIsUnknownAndDirectionCharactersAreRemoved() {
        // Lane b of the #3182 review: names were used as stored, so a blank name gave "Ethereum · " and U+202E reached the row.
        val names = approvalNamesOf(
            listOf(wallet(listOf(AddressBookEntry("1", spender, "   ", null), AddressBookEntry("2", other, "\u202Eeertnuo\u202C", null)))),
        )
        assertEquals(null, names[spender.lowercase()])
        assertEquals("eertnuo", names[other.lowercase()])
    }

    @Test
    fun anAccountNameWithNothingVisibleKeepsItsAutoName() {
        val accounts = approvalAccountsOf(
            listOf(wallet(emptyList(), PairedAccount(0, own, "", null, null), PairedAccount(1, second, "\u2066Savings\u2069", null, null))),
        )
        assertEquals(listOf("Vault 0", "Savings"), accounts.map { it.name })
    }

    /** The bundled spender list the app ships (#2762 D3). */
    private val listed = SpenderNames.parse(File("src/main/assets/approvals/spenders.json").readText())

    /** The row descriptions of open approvals for [spenders] (network and spender pairs), named as the route names them from [names] and the bundled list. */
    private fun descriptions(names: Map<String, String>, vararg spenders: Pair<ApprovalNetwork, String>, addressLike: Set<String> = emptySet()): List<String> {
        val account = ApprovalsFixture.PULSAR
        val rows = spenders.mapIndexed { i, (network, spender) -> ApprovalsFixture.row(network, "T$i", account, spender) }
        val networks = spenders.map { it.first }.distinct()
        val setup = ApprovalsSetup(networks, emptyList(), listOf(account), emptyMap(), names, listed, emptyMap(), emptyMap(), addressLike)
        val checks = networks.associate { network -> network.chainId to ApprovalCheck.Done(rows.filter { it.chainId == network.chainId }) }
        val page = ApprovalsPages.pageOf(networks, listOf(account), checks, ApprovalsFixture::tokenOf, setup::spenderName, addressLikeSpender = setup.addressLike::contains) as ApprovalsPage.Listed
        return page.wallets.flatMap { it.accounts }.flatMap { it.lines }.sortedBy { it.symbol }.map { it.description }
    }

    @Test
    fun aListedSpenderShowsItsNameFromTheBundledList() {
        val shown = descriptions(
            emptyMap(),
            ApprovalsFixture.ETHEREUM to ApprovalsFixture.PERMIT2,
            ApprovalsFixture.BASE to ApprovalsFixture.AAVE_BASE,
            ApprovalsFixture.ARBITRUM to ApprovalsFixture.ONE_INCH,
            ApprovalsFixture.POLYGON to ApprovalsFixture.AAVE_POLYGON,
            ApprovalsFixture.OPTIMISM to "0x851116d9223fabed8e56c0e6b8ad0c31d98b3507",
        )
        assertEquals(
            listOf(
                "Ethereum · Uniswap Permit2",
                "Base · Aave v3 Pool",
                "Arbitrum One · 1inch Aggregation Router v6",
                "Polygon PoS · Aave v3 Pool",
                "Optimism · Uniswap Universal Router",
            ),
            shown,
        )
    }

    @Test
    fun anAddressBookNameWinsOverTheBundledList() {
        val names = approvalNamesOf(listOf(wallet(listOf(AddressBookEntry("1", ApprovalsFixture.PERMIT2, "My Swap Allowance", null)))))
        assertEquals(listOf("Ethereum · My Swap Allowance"), descriptions(names, ApprovalsFixture.ETHEREUM to ApprovalsFixture.PERMIT2))
    }

    @Test
    fun anUnlistedSpenderShowsAsUnknown() {
        // A stranger, and a listed address on a network the list does not name it on (the Aave v3 Pool of Base read on Ethereum).
        val shown = descriptions(emptyMap(), ApprovalsFixture.ETHEREUM to ApprovalsFixture.STRANGER, ApprovalsFixture.ETHEREUM to ApprovalsFixture.AAVE_BASE)
        assertEquals(listOf("Ethereum · Unknown Spender", "Ethereum · Unknown Spender"), shown)
    }

    /** #3386: an account whose Display Name looks like part of an address shows its Auto-Name, and is marked so its header says why. */
    @Test
    fun anAccountNameThatLooksLikeAnAddressShowsItsAutoNameAndIsMarked() {
        val accounts = approvalAccountsOf(
            listOf(wallet(emptyList(), PairedAccount(0, own, addressLike, null, null), PairedAccount(1, second, "Savings", null, null))),
        )
        assertEquals(listOf("Vault 0", "Savings"), accounts.map { it.name })
        assertEquals(listOf(true, false), accounts.map { it.addressLikeName })
    }

    /**
     * #3386: a spender whose name Lumio holds looks like part of an address reads the bundled list's name, "Unknown Spender" or the account's Auto-Name,
     * under the reason. A spender another name of Lumio's names keeps its row as it was.
     */
    @Test
    fun aSpenderWhoseNameLooksLikeAnAddressSaysWhyOnItsRow() {
        val book = listOf(
            AddressBookEntry("1", ApprovalsFixture.PERMIT2, addressLike, null),
            AddressBookEntry("2", ApprovalsFixture.STRANGER, addressLike, null),
            AddressBookEntry("3", ApprovalsFixture.ONE_INCH, "My Router", null),
            AddressBookEntry("4", second, addressLike, null),
        )
        val wallets = listOf(wallet(book, PairedAccount(0, own, addressLike, null, null), PairedAccount(1, second, "Savings", null, null)))
        val shown = descriptions(
            approvalNamesOf(wallets),
            ApprovalsFixture.ETHEREUM to ApprovalsFixture.PERMIT2,
            ApprovalsFixture.ETHEREUM to ApprovalsFixture.STRANGER,
            ApprovalsFixture.ARBITRUM to ApprovalsFixture.ONE_INCH,
            ApprovalsFixture.ETHEREUM to own.lowercase(),
            ApprovalsFixture.ETHEREUM to second.lowercase(),
            addressLike = approvalAddressLikeOf(wallets),
        )
        assertEquals(
            listOf(
                "$ADDRESS_LIKE_NAME_REASON\nEthereum · Uniswap Permit2",
                "$ADDRESS_LIKE_NAME_REASON\nEthereum · Unknown Spender",
                "Arbitrum One · My Router",
                "$ADDRESS_LIKE_NAME_REASON\nEthereum · Vault 0",
                "Ethereum · Savings",
            ),
            shown,
        )
    }
    /**
     * #3386: the revoke review reads its two marks from the same names as the list. An account whose Display Name looks like part of an address, and a
     * spender whose held name does, say why on the From row and the spender card; a plain account and a spender with a plain name do not.
     */
    @Test
    fun aRevokeOfAnAddressLikeAccountOrSpenderSaysWhyOnItsReview() {
        val book = listOf(AddressBookEntry("1", ApprovalsFixture.PERMIT2, addressLike, null), AddressBookEntry("2", ApprovalsFixture.ONE_INCH, "My Router", null))
        val wallets = listOf(wallet(book, PairedAccount(0, own, addressLike, null, null), PairedAccount(1, second, "Savings", null, null)))
        val accounts = approvalAccountsOf(wallets)
        val setup = ApprovalsSetup(emptyList(), emptyList(), accounts, emptyMap(), approvalNamesOf(wallets), listed, emptyMap(), emptyMap(), approvalAddressLikeOf(wallets))
        val chain = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
        val usdt = Token(1L, "0xdac17f958d2ee523a2206206994597c13d831ec7", "USDT", "Tether USD", 6)
        fun copyOf(account: ApprovalAccount, spender: String) =
            revokeCopyOf(setup, wallets, ApprovalKey(1L, usdt.contract, account.address.lowercase(), spender), chain, account, usdt)

        val marked = copyOf(accounts[0], ApprovalsFixture.PERMIT2)
        assertEquals("Uniswap Permit2", marked.spender)
        assertEquals("$ADDRESS_LIKE_NAME_REASON\n${SpenderSource.LIST.detail}", marked.spenderDetail)
        assertTrue(marked.fromDetail.startsWith("$ADDRESS_LIKE_NAME_REASON\nVault"))

        val plain = copyOf(accounts[1], ApprovalsFixture.ONE_INCH)
        assertEquals("My Router", plain.spender)
        assertEquals(SpenderSource.BOOK.detail, plain.spenderDetail)
        assertFalse(plain.fromDetail.contains(ADDRESS_LIKE_NAME_REASON))
    }

    /**
     * #3724: a token the owner added whose contract answers a bundled token's symbol and name is marked on its row and on its revoke review, as a send's
     * review marks it (#1896), and the review names its contract. The bundled token, and an added copy of the bundled contract, are not marked.
     */
    @Test
    fun anAddedTokenWithABundledSymbolIsMarkedOnItsRowAndItsRevokeReview() {
        val usdt = Token(1L, "0xdac17f958d2ee523a2206206994597c13d831ec7", "USDT", "Tether USD", 6)
        val copycat = Token(1L, "0x" + "ba".repeat(20), "USDT", "Tether USD", 6)
        val (tokens, custom) = approvalTokensOf(listOf(usdt), listOf(copycat, usdt.copy(symbol = "Mine")))
        assertEquals(setOf(1L to copycat.contract), custom)
        val wallets = listOf(wallet(emptyList(), PairedAccount(0, own, "Savings", null, null)))
        val accounts = approvalAccountsOf(wallets)
        val network = ApprovalNetwork(1L, "Ethereum", 2, 1)
        val setup = ApprovalsSetup(listOf(network), emptyList(), accounts, tokens, emptyMap(), listed, emptyMap(), emptyMap(), custom = custom)
        val chain = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
        fun copyOf(token: Token) =
            revokeCopyOf(setup, wallets, ApprovalKey(1L, token.contract, own.lowercase(), ApprovalsFixture.PERMIT2), chain, accounts.single(), token)

        val bundled = copyOf(usdt)
        assertEquals("USDT", bundled.tokenValue)
        assertEquals(null, bundled.contractValue)
        val added = copyOf(copycat)
        assertEquals("${isolated("USDT")} · custom token, not verified", added.tokenValue)
        assertEquals(groupAddress(Keys.toChecksumAddress(copycat.contract)), added.contractValue)

        val rows = listOf(usdt, copycat).map { ApprovalRow(1L, it.contract, own.lowercase(), ApprovalsFixture.PERMIT2, ApprovalsFixture.UNLIMITED) }
        val page = setup.pageOf(mapOf(1L to ApprovalCheck.Done(rows))) as ApprovalsPage.Listed
        val titles = page.wallets.flatMap { it.accounts }.flatMap { it.lines }.associate { it.token to it.title }
        assertEquals(mapOf(usdt.contract to "USDT", copycat.contract to added.tokenValue), titles)
    }

    @get:Rule
    val tmp = TemporaryFolder()

    /**
     * #3724: the setup the route reads from the vault holds the owner's added token that no list of Lumio's holds as custom, and an added copy of a
     * bundled contract as the bundled token.
     */
    @Test
    fun theSetupReadFromTheVaultHoldsOnlyAnAddedTokenNoListHoldsAsCustom() {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        val registry = RegistryLoader.load { path ->
            listOf("../shared/src/main/assets", "../shared/src/debug/assets").map { File(it, path) }.firstOrNull(File::isFile)?.readText()
        }
        val defaults = TokenCatalog.parse(File("src/main/assets/tokens/default-tokens.json").readText())
        val bundled = defaults.first { it.chainId == 1L }
        val copycat = bundled.copy(contract = "0x" + "ba".repeat(20))
        CustomTokenStore.add(session, copycat)
        CustomTokenStore.add(session, bundled.copy(symbol = "Mine"))

        val setup = approvalsSetupOf(registry, defaults, listed, session, NetworkMode.MAINNET)
        assertTrue(setup.isCustom(1L, copycat.contract.lowercase()))
        assertFalse(setup.isCustom(1L, bundled.contract.lowercase()))
        assertEquals(bundled.symbol, setup.tokens[1L to bundled.contract.lowercase()]?.symbol)
    }
}
