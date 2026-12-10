package app.lensly.app

import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.BulkCap
import app.lensly.core.wallet.Mnemonic
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The accounts of the vault on every chain, the map that a review and the Activity detail name an address by: an Ethereum account by its
 * address, a Solana or Algorand account by the address of its key, and a Bitcoin account by the first receive address of its stored account
 * key (#3103, #3105). A review of one wallet names that wallet's accounts without a wallet name, and every other wallet's accounts with theirs.
 */
class InternalAccountsTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private val words = List(23) { "abandon" } + "art"
    private val otherWords = List(23) { "zoo" } + "vote"
    private val cap = BulkCap.DEFAULT.accounts
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), keys, ByteArray(32) { (it + 7).toByte() })
        store = WalletStore(session)
    }

    @After
    fun closeVault() {
        session.close()
    }

    private fun wallet(name: String, phrase: List<String> = words): String = store.create(
        name = name,
        deviceGenerated = false,
        words = phrase,
        passphrase = null,
        nowMs = 1L,
    ).also { store.installAll(it) }

    @Test
    fun anEthereumAccountIsNamedByItsDisplayNameAndLabel() {
        val id = wallet("Savings")
        store.addAccount(id)
        store.saveAccountProfile(id, 1, AccountProfile(name = "Trading", label = "Hot"))

        val accounts = internalAccountsOf(store, signingWalletId = id)

        assertEquals(InternalAccount("Trading", "Savings 1", "Hot"), accounts[addressKeyOf(store.accountAddress(id, 1))])
        assertEquals(InternalAccount(null, "Savings 0", null), accounts[addressKeyOf(store.accountAddress(id, 0))])
    }

    @Test
    fun aMultiAccountWalletNamesEachAccountByItsIndex() {
        val id = wallet("Vault")
        store.addAccount(id)
        store.addAccount(id)
        store.renameAccount(id, 1, "Trading")
        store.saveAccountProfile(id, 2, AccountProfile(label = "Cold"))

        val accounts = internalAccountsOf(store, signingWalletId = id)

        assertEquals(InternalAccount(null, "Vault 0", null), accounts[addressKeyOf(store.accountAddress(id, 0))])
        assertEquals(InternalAccount("Trading", "Vault 1", null), accounts[addressKeyOf(store.accountAddress(id, 1))])
        assertEquals(InternalAccount(null, "Vault 2", "Cold"), accounts[addressKeyOf(store.accountAddress(id, 2))])
    }

    @Test
    fun anEthereumAddressIsFoundInAnyLetterCase() {
        val id = wallet("Savings")
        val address = store.accountAddress(id, 0)
        val accounts = internalAccountsOf(store, signingWalletId = id)
        val expected = InternalAccount(null, "Savings 0", null)

        assertEquals(expected, addressNotesOf(address.lowercase(), EVM_FAMILY, accounts, emptyList())?.internal)
        assertEquals(expected, addressNotesOf(address.uppercase().replace("0X", "0x"), EVM_FAMILY, accounts, emptyList())?.internal)
    }

    @Test
    fun aSolanaAccountIsNamedByItsAutoName() {
        val id = wallet("Savings")
        val solana = assertNotNull(store.addSolanaAccounts(id, 2, cap))

        val accounts = internalAccountsOf(store, signingWalletId = id)

        assertEquals(InternalAccount(null, "Savings 1", null), accounts[addressKeyOf(SolanaAccount.addressOf(solana[0]))])
        assertNull(accounts[addressKeyOf(SolanaAccount.addressOf(solana[0])).lowercase()])
    }

    @Test
    fun anAlgorandAccountIsNamedByItsAutoName() {
        val id = wallet("Savings")
        val algorand = assertNotNull(store.addAlgorandAccounts(id, 2, cap))

        val accounts = internalAccountsOf(store, signingWalletId = id)

        assertEquals(InternalAccount(null, "Savings 1", null), accounts[addressKeyOf(AlgorandAccount.addressOf(algorand[0]))])
    }

    /**
     * #3103, #3105: every Bitcoin account of every wallet is named by the first receive address of its stored key, the signing wallet's without
     * a wallet name and every other wallet's with it.
     */
    @Test
    fun everyBitcoinAccountOfEveryWalletIsNamedByTheFirstReceiveAddressOfItsKey() {
        val id = wallet("Savings")
        val other = wallet("Trading", otherWords)
        ScriptType.entries.forEach { scriptType -> assertNotNull(store.addBitcoinAccounts(id, scriptType, BtcNetwork.TESTNET4, 2, cap)) }
        assertNotNull(store.addBitcoinAccounts(other, ScriptType.TAPROOT, BtcNetwork.MAINNET, 1, cap))

        val accounts = internalAccountsOf(store, signingWalletId = id)

        // The wallet's own Native Segwit account 0 on mainnet comes first, with the two accounts of each Script Type on testnet.
        assertEquals(ScriptType.entries.size * 2 + 1, store.bitcoinAccounts(id).size)
        listOf(id to "Savings", other to "Trading").forEach { (wallet, name) ->
            val seed = Mnemonic.toSeed(if (wallet == id) words else otherWords)
            store.bitcoinAccounts(wallet).forEach { record ->
                val derived = BtcAccount.fromSeed(seed, record.network, record.scriptType, record.index).receiveAddress(0)
                assertEquals(derived, record.firstReceiveAddress, "${record.key}")
                val walletName = name.takeIf { wallet == other }
                assertEquals(InternalAccount(null, autoAccountName(name, record.index), null, walletName), accounts[addressKeyOf(derived)], "${record.key}")
            }
        }
    }

    /**
     * #3032, #3103: the Bitcoin record stores each account's key and no address. A record given another seed's first receive address of the same
     * network and Script Type reads back with the address of its own key, so the other address names no account and the real one keeps its name.
     */
    @Test
    fun aBitcoinAccountGivenAnotherKeysAddressIsNamedByTheAddressOfItsOwnKey() {
        val id = wallet("Savings")
        val record = WalletRecords.decodeBitcoinRecord(requireNotNull(session.getRecord(id, WalletRecords.BITCOIN)))
        val real = record.accounts.first()
        assertEquals(Triple(ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 0), real.key)
        val foreign = BtcAccount.fromSeed(Mnemonic.toSeed(otherWords, passphrase = "outside"), real.network, real.scriptType, real.index).receiveAddress(0)
        val swapped = listOf(real.copy(firstReceiveAddress = foreign)) + record.accounts.drop(1)
        session.putRecord(id, WalletRecords.BITCOIN, WalletRecords.encodeBitcoinRecord(record.copy(accounts = swapped)))
        assertEquals(real.firstReceiveAddress, store.bitcoinAccounts(id).first().firstReceiveAddress)

        listOf(null, id).forEach { signing ->
            val accounts = internalAccountsOf(store, signingWalletId = signing)

            assertNull(accounts[addressKeyOf(foreign)], "signing wallet $signing")
            assertEquals("Savings 0", accounts[addressKeyOf(real.firstReceiveAddress)]?.autoName, "signing wallet $signing")
        }
    }

    /**
     * #3105: another wallet's Bitcoin account is a lookalike target again. An address that shares the first and last four characters of its
     * first receive address, and differs, gets that account as its lookalike, as an output of a Bitcoin review does (WalletStore.bitcoinReview
     * builds its notes from this map).
     */
    @Test
    fun anAddressThatImitatesAnotherWalletsBitcoinAccountGetsItAsItsLookalike() {
        val id = wallet("Savings")
        val other = wallet("Trading", otherWords)
        val target = store.bitcoinAccounts(other).single().firstReceiveAddress
        val body = target.removePrefix("bc1q")
        val imitation = "bc1q" + body.take(4) + "x".repeat(body.length - 8) + body.takeLast(4)

        val notes = assertNotNull(addressNotesOf(imitation, BITCOIN_FAMILY, internalAccountsOf(store, signingWalletId = id), emptyList()))

        assertNull(notes.internal)
        assertEquals("Trading 0", notes.lookalike?.name)
        assertEquals(addressKeyOf(target), notes.lookalike?.address)
    }

    @Test
    fun aSingleKeyWalletsAccountIsNamedByItsAutoName() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val id = store.createSingleKey(name = "Key", privateKey = key, nowMs = 1L)

        val accounts = internalAccountsOf(store, signingWalletId = null)

        assertEquals(InternalAccount(null, "Key 0", null, walletName = "Key"), accounts[addressKeyOf(store.accountAddress(id, 0))])
    }

    /** A Single Key account is named, in a review of its own wallet too, by the address its stored public key controls (#3142). */
    @Test
    fun aSingleKeyAccountIsNamedByTheAddressOfItsKey() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val id = store.createSingleKey(name = "Key", privateKey = key, nowMs = 1L)
        val real = AccountAddresses.addressOfPrivateKey(key)

        assertEquals(real, store.accountAddress(id, 0))
        assertEquals(listOf(real), store.addresses(id, 1))
        assertEquals(listOf(real), assertNotNull(store.ethereumAccounts(id)).addresses)
        assertEquals(InternalAccount(null, "Key 0", null), internalAccountsOf(store, signingWalletId = id)[addressKeyOf(real)])
        assertEquals(InternalAccount(null, "Key 0", null, walletName = "Key"), internalAccountsOf(store, signingWalletId = null)[addressKeyOf(real)])
    }

    /**
     * A Single Key META record that holds another key's address, in the form of the record before #3142 ("0x" and 40 hexadecimal digits in
     * place of the public key), is unreadable: the address is not shown or named as the account, and neither is the key's own (#3142).
     */
    @Test
    fun aSingleKeyRecordHoldingAnAddressInPlaceOfItsKeyNamesNoAccount() {
        val secret = ByteArray(32) { (it + 1).toByte() }
        val id = store.createSingleKey(name = "Key", privateKey = secret, nowMs = 1L)
        val real = AccountAddresses.addressOfPrivateKey(secret)
        val foreign = AccountAddresses.addressOfPrivateKey(ByteArray(32) { (it + 2).toByte() })
        val withAddress = WalletRecords.writeBytes { out ->
            out.writeByte(7)
            out.writeByte(WalletKind.SINGLE_KEY.wire)
            out.writeUTF("Key")
            out.writeLong(1L)
            out.writeBoolean(false)
            out.writeInt(1)
            out.writeBoolean(true)
            out.writeBoolean(true)
            out.writeByte(0)
            out.writeUTF(foreign)
        }
        session.putRecord(id, WalletRecords.META, withAddress)

        assertNull(store.meta(id))
        assertNull(store.ethereumAccounts(id))
        assertFailsWith<IllegalArgumentException> { store.accountAddress(id, 0) }
        assertFailsWith<IllegalArgumentException> { store.addresses(id, 1) }
        val accounts = internalAccountsOf(store, signingWalletId = null)
        assertNull(accounts[addressKeyOf(foreign)])
        assertNull(accounts[addressKeyOf(real)])
    }

    @Test
    fun theSigningWalletsAccountsCarryNoWalletNameAndEveryOtherWalletsDo() {
        val id = wallet("Savings")
        val other = wallet("Trading", otherWords)

        val accounts = internalAccountsOf(store, signingWalletId = id)

        assertNull(accounts[addressKeyOf(store.accountAddress(id, 0))]?.walletName)
        assertEquals("Trading", accounts[addressKeyOf(store.accountAddress(other, 0))]?.walletName)
    }

    @Test
    fun aNullSigningWalletNamesEveryWallet() {
        val id = wallet("Savings")

        val accounts = internalAccountsOf(store, signingWalletId = null)

        assertEquals("Savings", accounts[addressKeyOf(store.accountAddress(id, 0))]?.walletName)
    }
}
