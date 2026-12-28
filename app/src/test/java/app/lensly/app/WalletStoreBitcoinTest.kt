package app.lensly.app

import app.airvault.core.islands.Islands
import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.islands.Verdict
import app.airvault.core.model.Curve
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.KeyScopeViolation
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKeyAccess
import app.lensly.BuildConfig
import app.lensly.app.export.LabelledPairingGolden
import app.lensly.app.export.PairingAccount
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcRefusal
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import app.lensly.core.btc.BtcUnsignedPsbt
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy.STRICT
import app.lensly.core.btc.ScriptType
import app.lensly.core.btc.pathRequestAccounts
import app.lensly.core.btc.pathRequestClaims
import app.airvault.chains.bitcoin.signer.SigningSourcePolicy
import app.lensly.core.ur.PathStep
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletRecordNames
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.BulkCap
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.Mnemonic
import app.lensly.core.wallet.WalletKeyAccess
import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.SigHash
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.KeyPathWithMaster
import fr.acinq.bitcoin.psbt.Psbt
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The Bitcoin accounts of a wallet: the first receive address against the published vectors, one account per Script Type, network
 * and index, a Single Key refused with its reason, and the watch-only export.
 */
class WalletStoreBitcoinTest {
    /** An account key for a record that is never written, so it is never read back. */
    private val fixtureKey = ByteVector(ByteArray(BITCOIN_ACCOUNT_KEY_BYTES))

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

    private fun newWallet(): String = store.create(
        name = "Test",
        deviceGenerated = false,
        words = words,
        passphrase = null,
        nowMs = 1L,
    ).also { store.installAll(it) }

    @Test
    fun firstReceiveAddressesMatchThePublishedVectors() {
        // The BIP39 seed of the published "abandon abandon ... about" mnemonic, with no passphrase. The BIP84 and BIP86 vectors
        // are derived from it.
        val seed = hex(PUBLISHED_SEED)
        val native = bitcoinAccountRecords(seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 0..0).single()
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", native.firstReceiveAddress)
        val taproot = bitcoinAccountRecords(seed, BtcNetwork.MAINNET, ScriptType.TAPROOT, 0..0).single()
        assertEquals("bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr", taproot.firstReceiveAddress)
        // The testnet4 Nested Segwit row of the shared vectors file.
        val nested = bitcoinAccountRecords(seed, BtcNetwork.TESTNET4, ScriptType.NESTED_SEGWIT, 0..0).single()
        assertEquals("2Mww8dCYPUpKHofjgcXcBCEGmniw9CoaiD2", nested.firstReceiveAddress)
    }

    @Test
    fun aStoredAddressIsTheFirstReceiveAddressOfTheWalletsOwnAccount() {
        val id = newWallet()

        val added = assertNotNull(store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap))

        val expected = BtcAccount.fromSeed(Mnemonic.toSeed(words), BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 1)
            .receiveAddress(0)
        assertEquals(expected, added.single().firstReceiveAddress)
        assertEquals(added, store.bitcoinAccounts(id).takeLast(added.size))
    }

    @Test
    fun aStoredAccountIsNamedByItsPathOfPurposeCoinAndAccountInTheOrderItWasAdded() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        store.addBitcoinAccounts(id, ScriptType.TAPROOT, BtcNetwork.MAINNET, 2, cap)

        assertEquals(
            listOf(
                Path(listOf(PathStep(84, true), PathStep(0, true), PathStep(0, true))),
                Path(listOf(PathStep(84, true), PathStep(1, true), PathStep(0, true))),
                Path(listOf(PathStep(86, true), PathStep(0, true), PathStep(0, true))),
                Path(listOf(PathStep(86, true), PathStep(0, true), PathStep(1, true))),
            ),
            store.storedAccountPaths(id),
        )
    }

    @Test
    fun aNewWalletHasOneBitcoinAccountAtIndexZeroOfNativeSegwitOnMainnet() {
        val id = newWallet()

        val account = store.bitcoinAccounts(id).single()
        assertEquals(0, account.index)
        assertEquals(ScriptType.NATIVE_SEGWIT, account.scriptType)
        assertEquals(BtcNetwork.MAINNET, account.network)
        assertEquals(1, pairingOf(store.pairingParts(id, null)).onChain("bip122").size)
    }

    @Test
    fun aRunNumbersEachScriptTypeAndNetworkFromZeroAndHoldsEachKeyOnce() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 3, cap)
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 2, cap)
        store.addBitcoinAccounts(id, ScriptType.TAPROOT, BtcNetwork.MAINNET, 1, cap)
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 2, cap)

        val held = store.bitcoinAccounts(id)
        assertEquals(
            listOf(0, 1, 2, 3, 4, 5),
            held.filter { it.scriptType == ScriptType.NATIVE_SEGWIT && it.network == BtcNetwork.MAINNET }.map { it.index },
        )
        assertEquals(listOf(0, 1), held.filter { it.network == BtcNetwork.TESTNET4 }.map { it.index })
        assertEquals(listOf(0), held.filter { it.scriptType == ScriptType.TAPROOT }.map { it.index })
        assertEquals(held.size, held.map { it.key }.toSet().size)
    }

    @Test
    fun aRecordNeverHoldsOneKeyTwice() {
        val account = bitcoinAccountRecords(hex(PUBLISHED_SEED), BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 0..0).single()
        val twin = account.copy(profile = AccountProfile(name = "Twin"))
        assertFailsWith<IllegalArgumentException> { WalletRecords.encodeBitcoinRecord(BitcoinRecord(listOf(account, twin))) }

        // A record that a writer put together with a repeated key is refused when it is read too. Its account key is a valid one, so only the
        // repeated key is wrong.
        fun record(count: Int) = WalletRecords.writeBytes { out ->
            out.writeByte(4)
            out.writeInt(count)
            repeat(count) {
                out.writeByte(BtcNetwork.MAINNET.coinType)
                out.writeByte(ScriptType.NATIVE_SEGWIT.purpose)
                out.writeInt(0)
                out.write(account.accountKey.toByteArray())
                out.writeBoolean(false)
            }
            out.writeInt(0)
        }
        assertEquals(BitcoinRecord(listOf(account)), WalletRecords.decodeBitcoinRecord(record(1)))
        assertFailsWith<IllegalArgumentException> { WalletRecords.decodeBitcoinRecord(record(2)) }
    }

    /**
     * #3103: the record stores each account's key and no address, and a reader derives the first receive address from the key. A key whose
     * first 33 bytes are not a compressed public key on the curve is refused on read, as #2995 refused a malformed address.
     */
    @Test
    fun aStoredKeyThatIsNotAPublicKeyIsRefusedOnRead() {
        val seed = hex(PUBLISHED_SEED)
        fun first(network: BtcNetwork, scriptType: ScriptType) = bitcoinAccountRecords(seed, network, scriptType, 0..0).single()
        // The account of every Script Type on each network reads back as it was written, with the first receive address of its key.
        for (network in BtcNetwork.entries) {
            for (scriptType in ScriptType.entries) {
                val record = BitcoinRecord(listOf(first(network, scriptType)))
                assertEquals(record, WalletRecords.decodeBitcoinRecord(WalletRecords.encodeBitcoinRecord(record)))
            }
        }
        // The key starts at offset 11, after the version, the count, the network, the Script Type and the index.
        val written = WalletRecords.encodeBitcoinRecord(BitcoinRecord(listOf(first(BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT))))
        val notKeys = listOf(
            byteArrayOf(4) + ByteArray(32) { 1 }, // the prefix of an uncompressed key
            byteArrayOf(0) + ByteArray(32) { 1 }, // no prefix
            byteArrayOf(2) + ByteArray(32) { -1 }, // an x past the field size
        )
        for ((position, notKey) in notKeys.withIndex()) {
            val bytes = written.copyOf().also { notKey.copyInto(it, 11) }
            assertFailsWith<IllegalArgumentException>("key $position") { WalletRecords.decodeBitcoinRecord(bytes) }
        }
        // A record of the layout before the key (version 3, with an address) is not read.
        assertFailsWith<IllegalArgumentException> { WalletRecords.decodeBitcoinRecord(written.copyOf().also { it[0] = 3 }) }
    }

    /**
     * #3103: an account that a writer gives another address, of another network, of another Script Type or of another key of the same network
     * and Script Type, is written as its key. It reads back with the first receive address of that key, so no stored text is shown or used.
     */
    @Test
    fun anAccountGivenAnotherAddressReadsBackWithTheAddressOfItsKey() {
        val seed = hex(PUBLISHED_SEED)
        fun first(network: BtcNetwork, scriptType: ScriptType) = bitcoinAccountRecords(seed, network, scriptType, 0..0).single()
        val native = first(BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT)
        val others = listOf(
            first(BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT).firstReceiveAddress, // another network
            first(BtcNetwork.MAINNET, ScriptType.TAPROOT).firstReceiveAddress, // another Script Type
            BtcAccount.fromSeed(Mnemonic.toSeed(otherWords), BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 0).receiveAddress(0), // another key
            native.firstReceiveAddress.uppercase(),
        )
        for (other in others) {
            val bytes = WalletRecords.encodeBitcoinRecord(BitcoinRecord(listOf(native.copy(firstReceiveAddress = other))))
            assertEquals(native, WalletRecords.decodeBitcoinRecord(bytes).accounts.single(), other)
        }
    }

    @Test
    fun aBitcoinRecordThatCannotBeReadRefusesOnlyBitcoinAndNoWriteReplacesIt() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        val second = store.bitcoinAccounts(id)[1]
        store.saveBitcoinProfile(id, second, AccountProfile(name = "Savings"))
        // Account 0's key with the prefix of an uncompressed key, at offset 11: not a public key, so the record is refused on read.
        val record = WalletRecords.decodeBitcoinRecord(requireNotNull(session.getRecord(id, WalletRecords.BITCOIN)))
        val damaged = WalletRecords.encodeBitcoinRecord(record).also { it[11] = 4 }
        session.putRecord(id, WalletRecords.BITCOIN, damaged)

        // Only the Bitcoin App is refused (#3045): the wallet stays listed with Bitcoin named as unreadable, and not as a wallet with no
        // Bitcoin account. Opening the vault keeps it.
        assertEquals(setOf(WalletApp.BITCOIN), store.meta(id)?.unreadableApps)
        assertTrue(store.list().any { it.id == id })
        store.dropIncomplete()
        assertTrue(id in session.listWallets())

        // No writer replaces the record it cannot read, so the other account and its profile are never lost.
        assertFailsWith<IllegalArgumentException> { store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap) }
        assertFailsWith<IllegalArgumentException> { store.installApp(id, WalletApp.BITCOIN) }
        assertFailsWith<IllegalArgumentException> { store.uninstallApp(id, WalletApp.BITCOIN) }
        // The profile writer reads the record itself, not through the wallet's metadata, and refuses because it cannot read it.
        val refused = assertFailsWith<IllegalArgumentException> { store.saveBitcoinProfile(id, second, AccountProfile(name = "Spending")) }
        assertEquals("The Bitcoin record of wallet $id cannot be read.", refused.message)
        assertContentEquals(damaged, session.getRecord(id, WalletRecords.BITCOIN))
    }

    @Test
    fun aWalletKeepsAtMostOneHundredBitcoinAccounts() {
        val id = newWallet()
        val hundred = BulkCap.HUNDRED.accounts
        assertEquals(99, store.addBitcoinAccounts(id, ScriptType.TAPROOT, BtcNetwork.MAINNET, 99, hundred)?.size)

        // The refusal names the cap, so the Bulk Run can tell the owner why nothing was saved.
        val refusal = assertFailsWith<BitcoinCapReached> {
            store.addBitcoinAccounts(id, ScriptType.TAPROOT, BtcNetwork.MAINNET, 1, hundred)
        }
        assertEquals("A wallet keeps at most 100 Bitcoin accounts.", refusal.message)
        assertEquals(100, store.bitcoinAccounts(id).size)
        // #3103: each account takes 72 bytes with its 65-byte key, so the most accounts fit the record with 983 bytes left for profiles.
        val bytes = assertNotNull(session.getRecord(id, WalletRecords.BITCOIN))
        assertEquals(9 + 100 * 72, bytes.size)
        assertEquals(983, WalletRecordNames.BITCOIN_CAPACITY - bytes.size)
        val seed = Mnemonic.toSeed(words)
        store.bitcoinAccounts(id).forEach { account ->
            val derived = BtcAccount.fromSeed(seed, account.network, account.scriptType, account.index).receiveAddress(0)
            assertEquals(derived, account.firstReceiveAddress, "${account.key}")
        }
    }

    /** A Bitcoin account is stored under the purpose of its Script Type, the coin type of its network and its index, each hardened. */
    @Test
    fun aBitcoinAccountIsStoredUnderItsPurposeCoinTypeAndIndex() {
        val testnetSegwit = BitcoinAccountRecord(BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0, fixtureKey, "tb1q")
        val mainnetTaproot = BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.TAPROOT, 3, fixtureKey, "bc1p")

        assertEquals(Path(listOf(PathStep(84, true), PathStep(1, true), PathStep(0, true))), testnetSegwit.storedPath)
        assertEquals(Path(listOf(PathStep(86, true), PathStep(0, true), PathStep(3, true))), mainnetTaproot.storedPath)
    }

    @Test
    fun aSingleKeyWalletRefusesBitcoinAndSaysWhy() {
        val id = store.createSingleKey(name = "Key", privateKey = ByteArray(32) { 1 }, nowMs = 1L)

        val refusal = assertFailsWith<IllegalArgumentException> {
            store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        }
        assertEquals(SINGLE_KEY_NO_BITCOIN, refusal.message)
        assertTrue(store.bitcoinAccounts(id).isEmpty())
        assertFailsWith<IllegalArgumentException> { store.pairingParts(id, null) }
    }

    @Test
    fun aRunAboveTheBulkCapIsRefusedAndSavesNothing() {
        val id = newWallet()

        assertFailsWith<IllegalArgumentException> {
            store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 21, cap = 20)
        }
        assertEquals(1, store.bitcoinAccounts(id).size)
    }

    @Test
    fun thePairingCarriesOnlyTheStoredScriptTypeAndNetworkOfEachAccount() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        store.addBitcoinAccounts(id, ScriptType.TAPROOT, BtcNetwork.TESTNET4, 1, cap)

        val keys = bitcoinKeysOf(id)

        // The pairing carries the accounts the wallet stores, not every Script Type of each index: three stored accounts, three keys.
        assertEquals(3, keys.size)
        assertEquals(
            setOf(ScriptType.NATIVE_SEGWIT to BtcNetwork.MAINNET, ScriptType.TAPROOT to BtcNetwork.TESTNET4),
            keys.map { scriptTypeOf(it) to networkOf(it) }.toSet(),
        )
    }

    @Test
    fun thePairingCarriesEveryStoredAccountIndex() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 3, cap)

        // Indices 0 to 3 on mainnet, one key each: the Script Type and the network are the stored ones only.
        val keys = bitcoinKeysOf(id)

        assertEquals(4, keys.size)
        assertEquals(setOf(0, 1, 2, 3), keys.map { it.export.signer.path[2].index }.toSet())
    }

    @Test
    fun thePairingNamesEveryEthereumAccountAsLenslyShowsIt() {
        val id = store.create(name = "Savings", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(id)
        store.addAccount(id)
        store.saveAccountProfile(id, 0, AccountProfile(name = "Cold", label = "vault", group = "Long term"))

        val pairing = pairingOf(store.pairingParts(id, null))

        assertEquals("Savings", pairing.name)
        val ethereum = pairing.onChain("eip155")
        val seed = Mnemonic.of(words).use { it.deriveSeed("") }
        assertEquals(2, ethereum.size)
        // The Ethereum key of each account is its compressed public key, which Lumio turns into the account's address.
        for (account in 0..1) {
            assertEquals(
                AccountAddresses.addressXpub(HdWallet(seed).accountXpub(account), 0).publicKey.toList(),
                ethereum[account].export.publicKey.bytes.toList(),
            )
        }
        assertEquals(listOf(Triple("Cold", "vault", "Long term"), Triple("Savings 1", null, null)), ethereum.map { it.labelled() })
    }

    /** A new Bitcoin account name that reads as an address is refused with the reason, and nothing is saved (#3316). */
    @Test
    fun aNewAddressLikeBitcoinAccountNameIsRefusedWithTheReason() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        val account = store.bitcoinAccounts(id)[1]

        val refused = assertFailsWith<IllegalArgumentException> { store.saveBitcoinProfile(id, account, AccountProfile(name = "0x71C7 656E \u2026 976F")) }

        assertEquals(ADDRESS_LIKE_NAME_REASON, refused.message)
        assertEquals(AccountProfile(), store.bitcoinAccounts(id)[1].profile)
    }

    @Test
    fun aBitcoinProfileIsStoredWithItsAccountAndReadBack() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 2, cap)
        val profile = AccountProfile(name = "Cold", colour = ProfileColour.TEAL, icon = ProfileIcon.BANK, label = "vault", group = "Long term")

        store.saveBitcoinProfile(id, store.bitcoinAccounts(id)[1], profile)

        // A new store over the same session reads what was written, and the account that has no profile keeps its defaults.
        val read = WalletStore(session).bitcoinAccounts(id)
        assertEquals(listOf(AccountProfile(), profile, AccountProfile()), read.map { it.profile })
        // The record reads back to the same accounts and profiles.
        assertEquals(BitcoinRecord(read), WalletRecords.decodeBitcoinRecord(WalletRecords.encodeBitcoinRecord(BitcoinRecord(read))))
    }

    @Test
    fun renamingLabellingAndGroupingABitcoinAccountChangesOnlyTheFieldAsked() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.TAPROOT, BtcNetwork.MAINNET, 1, cap)
        // The Taproot account is the one added last, after the wallet's own Native Segwit account 0.
        val address = store.bitcoinAccounts(id).last().firstReceiveAddress
        fun current(): AccountProfile = store.bitcoinAccounts(id).last().profile
        fun save(profile: AccountProfile) = store.saveBitcoinProfile(id, store.bitcoinAccounts(id).last(), profile)

        save(current().copy(name = "Cold"))
        assertEquals(AccountProfile(name = "Cold"), current())
        save(current().copy(label = "vault"))
        assertEquals(AccountProfile(name = "Cold", label = "vault"), current())
        save(current().copy(group = "Long term"))
        assertEquals(AccountProfile(name = "Cold", label = "vault", group = "Long term"), current())
        // A rename keeps the label and the group.
        save(current().copy(name = "Hot"))
        assertEquals(AccountProfile(name = "Hot", label = "vault", group = "Long term"), current())
        // Clearing the label keeps the name and the group.
        save(current().copy(label = null))
        assertEquals(AccountProfile(name = "Hot", group = "Long term"), current())
        // A name that is only blank is refused, and a null name is the Auto-Name again.
        assertFailsWith<IllegalArgumentException> { save(current().copy(name = "  ")) }
        save(current().copy(name = null))
        assertEquals(AccountProfile(group = "Long term"), current())

        assertEquals(address, store.bitcoinAccounts(id).last().firstReceiveAddress)
    }

    @Test
    fun aProfileOfABitcoinAccountTheWalletDoesNotHoldIsRefused() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        val stranger = BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 7, fixtureKey, "bc1qstranger")

        assertFailsWith<IllegalArgumentException> { store.saveBitcoinProfile(id, stranger, AccountProfile(name = "Ghost")) }
        assertTrue(store.bitcoinAccounts(id).all { it.profile.isEmpty })
    }

    @Test
    fun aSavedBitcoinProfileSurvivesMoreAccountsBeingAdded() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        val named = AccountProfile(name = "Cold", label = "vault")
        store.saveBitcoinProfile(id, store.bitcoinAccounts(id).last(), named)

        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 2, cap)

        val held = store.bitcoinAccounts(id)
        assertEquals(listOf(0, 1, 2, 3), held.map { it.index })
        assertEquals(listOf(AccountProfile(), named, AccountProfile(), AccountProfile()), held.map { it.profile })
    }

    @Test
    fun aProfileThatDoesNotFitTheBitcoinRecordIsRefusedAndTheAccountKeepsItsOwn() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.TAPROOT, BtcNetwork.MAINNET, 99, BulkCap.HUNDRED.accounts)
        // A name at the limit that does not read as an address (#3316).
        val long = AccountProfile(name = "Savings for the family home trip", label = "L".repeat(16), group = "G".repeat(16))

        // Each account takes a long profile in turn, until the record of the wallet has no room for one more.
        val refusal = (0 until 100).firstNotNullOfOrNull { position ->
            try {
                store.saveBitcoinProfile(id, store.bitcoinAccounts(id)[position], long)
                null
            } catch (e: IllegalArgumentException) {
                e
            }
        }

        val refused = assertNotNull(refusal, "a full record refuses one more profile")
        assertTrue(refused.message.orEmpty().contains("too much room"), refused.message)
        val saved = store.bitcoinAccounts(id).count { it.profile == long }
        assertTrue(saved in 10 until 100, "a record holds more than ten long profiles, and fewer than a hundred: $saved")
        assertEquals(100, store.bitcoinAccounts(id).size)
        assertEquals(AccountProfile(), store.bitcoinAccounts(id)[saved].profile)
    }

    @Test
    fun theBitcoinPairingCarriesTheNamesLabelsAndGroupsOfItsAccounts() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 2, cap)
        store.saveBitcoinProfile(id, store.bitcoinAccounts(id)[0], AccountProfile(name = "Cold", label = "vault", group = "Long term"))

        val bitcoin = pairingOf(store.pairingParts(id, null)).onChain("bip122")

        // The named account carries its profile. An account with none carries its Auto-Name, as an Ethereum account does.
        assertEquals(Triple("Cold", "vault", "Long term"), bitcoinAccountOf(bitcoin, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 0).labelled())
        assertEquals(Triple("Test 1", null, null), bitcoinAccountOf(bitcoin, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1).labelled())
        assertEquals(3, bitcoin.size)
    }

    @Test
    fun theLabelledPairingIsTheFixtureLumioReads() {
        // Lumio reads these same frames in its own pairing test. A change here is a change to what Lumio is sent, so re-record the fixture
        // only when the pairing itself changes.
        val id = store.create(name = "Savings", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(id)
        store.addAccount(id)
        store.saveAccountProfile(id, 0, AccountProfile(name = "Cold", label = "vault", group = "Long term"))
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 2, cap)
        store.saveBitcoinProfile(
            id,
            store.bitcoinAccounts(id)[0],
            AccountProfile(name = "Cold BTC", colour = ProfileColour.TEAL, label = "vault", group = "Long term"),
        )

        // The fixture carries no version, so a new version of Lensly does not change it.
        val sent = pairingOf(store.pairingParts(id, null))
        assertEquals(BuildConfig.VERSION_NAME, sent.lenslyVersion)
        assertEquals(LabelledPairingGolden.FRAMES, PairingCodec.urParts(sent.copy(lenslyVersion = null), null))
    }

    /** The pairing account of the Bitcoin key on [scriptType], [network] and account [index], among the Bitcoin accounts [accounts]. */
    private fun bitcoinAccountOf(accounts: List<PairingAccount>, scriptType: ScriptType, network: BtcNetwork, index: Int): PairingAccount {
        val found = accounts.firstOrNull { account ->
            scriptTypeOf(account) == scriptType && networkOf(account) == network && account.export.signer.path[2].index == index
        }
        return requireNotNull(found) { "the pairing holds the key of $scriptType on $network at $index" }
    }

    private fun PairingAccount.labelled(): Triple<String?, String?, String?> = Triple(name, label, group)

    private fun PairingPayload.onChain(namespace: String): List<PairingAccount> = accounts.filter { it.export.chain.namespace == namespace }

    /** The Bitcoin accounts of wallet [id], from the pairing that Lensly builds for it. */
    private fun bitcoinKeysOf(id: String): List<PairingAccount> = pairingOf(store.pairingParts(id, null)).onChain("bip122")

    private fun networkOf(account: PairingAccount): BtcNetwork =
        BtcNetwork.entries.single { it.coinType == account.export.signer.path[1].index }

    private fun scriptTypeOf(account: PairingAccount): ScriptType =
        ScriptType.entries.single { it.purpose == account.export.signer.path[0].index }

    /** The pairing that [parts] carry, read as the online companion reads it. */
    private fun pairingOf(parts: List<String>): PairingPayload {
        val scanner = UrScanner()
        parts.forEach { scanner.receive(it) }
        return PairingCodec.fromUr(assertNotNull(scanner.result()), null)
    }

    @Test
    fun aReviewNamesTheStoredAccountTheRequestSpendsFromAndItsFee() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        val reviewed = store.bitcoinReview(id, requestFrom(walletAccount(BtcNetwork.TESTNET4, 0)), STRICT, SigningSourcePolicy.ANY)

        assertEquals(BtcNetwork.TESTNET4, reviewed.account.network)
        assertEquals(ScriptType.NATIVE_SEGWIT, reviewed.account.scriptType)
        assertEquals(0, reviewed.account.index)
        assertEquals(100_000L, reviewed.review.inputs.single().amountSats)
        // The inputs hold 100,000 sat, the outputs 90,000 sat, so the fee is 10,000 sat.
        assertEquals(10_000L, reviewed.review.feeSats)
    }

    /**
     * The key access a Bitcoin review hands to `BtcSigner` refuses every curve and path outside the Bitcoin key scopes
     * (purposes 44, 49, 84 and 86, coin types 0 and 1, a hardened account, on secp256k1) with `KeyScopeViolation`, and answers a path inside them with the wallet's own key (#2656).
     */
    @Test
    fun theReviewReadsKeysOnlyInsideTheBitcoinKeyScope() {
        val seed = Mnemonic.toSeed(words)
        val keys = bitcoinReviewKeys(seed)
        val outside = listOf(
            Curve.ED25519_SLIP10 to "m/44'/501'/0'", // a Solana key
            Curve.ED25519_BIP32 to "m/44'/283'/0'/0/0", // an Algorand key
            Curve.ED25519_SLIP10 to "m/84'/0'/0'", // a Bitcoin path on another curve
            Curve.SECP256K1 to "m/44'/60'/0'/0/0", // an Ethereum key
            Curve.SECP256K1 to "m/85'/0'/0'", // a purpose outside 44, 49, 84 and 86
            Curve.SECP256K1 to "m/84'/2'/0'", // a coin type outside 0 and 1
            Curve.SECP256K1 to "m/84'/0'/0/0/0", // an unhardened account level
            Curve.SECP256K1 to "m/84'/0'", // one level short of an account
        )
        for ((curve, text) in outside) {
            assertFailsWith<KeyScopeViolation>("$curve $text") { keys.publicKey(curve, keyPath(text)) }
        }
        // No false refusal: a receive and a change key of each purpose and coin type are the wallet's own keys.
        val wallet = WalletKeyAccess(seed)
        for (purpose in listOf(44, 49, 84, 86)) {
            for (coin in 0..1) {
                for (text in listOf("m/$purpose'/$coin'/0'/0/0", "m/$purpose'/$coin'/7'/1/3")) {
                    val path = keyPath(text)
                    assertTrue(wallet.publicKey(Curve.SECP256K1, path).bytes.contentEquals(keys.publicKey(Curve.SECP256K1, path).bytes), text)
                }
            }
        }
    }

    /**
     * The keys a Bitcoin review hands to `BtcSigner` are not a `KeyAccess`: they have no signing member, and a cast to `KeyAccess` throws, so
     * the review cannot make a signature before an approval exists (#2658). They still read the wallet's own public key.
     */
    @Test
    fun theReviewKeysCannotSign() {
        val seed = Mnemonic.toSeed(words)
        val keys: Any = bitcoinReviewKeys(seed)

        assertFalse(keys is KeyAccess, "the review keys are a KeyAccess")
        assertFailsWith<ClassCastException> { keys as KeyAccess }
        val path = keyPath("m/84'/1'/0'/0/0")
        assertTrue(WalletKeyAccess(seed).publicKey(Curve.SECP256K1, path).bytes.contentEquals((keys as PublicKeyAccess).publicKey(Curve.SECP256K1, path).bytes))
    }

    /** A key path such as `m/84'/1'/0'/1/3`. */
    private fun keyPath(text: String): Path = Path(
        text.removePrefix("m/").split('/').map { PathStep(it.removeSuffix("'").toInt(), hardened = it.endsWith("'")) },
    )

    /**
     * The request the Lumio companion builds from an account of the pairing, for each Script Type at index 0 of a vault that stores only a
     * Native Segwit account there. Only the stored Script Type is an account of the wallet: its request is reviewed and signed, and a request
     * from any other Script Type is refused, since the pairing carries the stored accounts alone.
     */
    @Test
    fun aRequestFromTheStoredScriptTypeIsReviewedAndAnotherScriptTypeIsRefused() {
        val id = store.create(name = "Lumio", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        val seed = Mnemonic.toSeed(words)
        for (type in ScriptType.entries) {
            val account = BtcAccount.fromSeed(seed, BtcNetwork.TESTNET4, type, 0)
            val coin = BtcCoin(BtcFixtures.funding(account, 0, 0, 100_000L), 0, 0, 0)
            val built = BtcUnsignedPsbt.build(
                account.watchOnly(),
                listOf(coin),
                BtcFixtures.paying(account, paid = 30_000L, change = 60_000L),
            )
            // The request as the scanner reads it back from the QR code.
            val request = BtcPsbt.decode(BtcPsbt.encodeUr(built))

            if (type != ScriptType.NATIVE_SEGWIT) {
                // The wallet stores no account of this Script Type, so the request names none of the wallet's accounts.
                val refused = assertFailsWith<BtcRefusedException> { store.bitcoinReview(id, request, STRICT, SigningSourcePolicy.ANY) }
                assertEquals(BtcRefusal.NoStoredAccount, refused.refusal, type.name)
                continue
            }
            val reviewed = store.bitcoinReview(id, request, STRICT, SigningSourcePolicy.ANY)
            assertEquals(type, reviewed.account.scriptType, type.name)
            assertEquals(10_000L, reviewed.review.feeSats, type.name)

        }
    }

    @Test
    fun aRequestSpendingFromAnAccountTheWalletDoesNotHoldIsRefused() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        val refused = assertFailsWith<BtcRefusedException> {
            store.bitcoinReview(id, requestFrom(walletAccount(BtcNetwork.MAINNET, 4)), STRICT, SigningSourcePolicy.ANY)
        }
        assertEquals(BtcRefusal.NoStoredAccount, refused.refusal)
    }

    @Test
    fun aRequestOnANetworkTheWalletHoldsNoAccountOnIsRefused() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        val refused = assertFailsWith<BtcRefusedException> {
            store.bitcoinReview(id, requestFrom(walletAccount(BtcNetwork.TESTNET4, 0)), STRICT, SigningSourcePolicy.ANY)
        }
        assertEquals(BtcRefusal.NetworkMismatch, refused.refusal)
    }

    @Test
    fun aRequestSpendingFromTwoAccountsOfTheWalletIsRefused() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 2, cap)
        val first = walletAccount(BtcNetwork.MAINNET, 0)
        val second = walletAccount(BtcNetwork.MAINNET, 1)
        val psbt = BtcFixtures.psbt(
            listOf(
                BtcFixtures.Spend(BtcFixtures.funding(first, 0, 0, 100_000L, salt = 1), first, 0, 0),
                BtcFixtures.Spend(BtcFixtures.funding(second, 0, 0, 100_000L, salt = 2), second, 0, 0),
            ),
            BtcFixtures.paying(first, paid = 30_000L, change = 60_000L),
        )
        val refused = assertFailsWith<BtcRefusedException> { store.bitcoinReview(id, psbt, STRICT, SigningSourcePolicy.ANY) }
        assertEquals(BtcRefusal.SeveralAccounts, refused.refusal)
    }

    /**
     * A refusal that the request gives alone opens no seed: `bitcoinReview` runs the key-free checks of `BtcSigner` for the stored account
     * the request names before it reads the wallet's secret (#2961, #2977). The same request without its fault reads the secret once, so the
     * count sees a read.
     */
    @Test
    fun aRefusalThatNeedsNoKeyOpensNoSeed() {
        val id = newWallet()
        val account = walletAccount(BtcNetwork.MAINNET, 0)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val pays = BtcFixtures.paying(account, paid = 30_000L, change = 60_000L)
        val cases = listOf(
            Triple("Lumio's mark missing", BtcFixtures.psbt(listOf(spend), pays), BtcRefusal.SourceExcluded),
            Triple("one output spent by two inputs", BtcFixtures.psbt(listOf(spend, spend), pays), BtcRefusal.DuplicateInput(1)),
            Triple("an input without its previous transaction", BtcFixtures.psbt(listOf(spend), pays, withPreviousTransaction = false), BtcRefusal.MissingPreviousTransaction(0)),
            Triple("a sighash other than ALL", BtcFixtures.psbt(listOf(spend), pays, sighash = SigHash.SIGHASH_NONE), BtcRefusal.SighashNotAll(0)),
            Triple("outputs worth more than the inputs", BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 50_000L, change = 60_000L)), BtcRefusal.OutputsExceedInputs),
        )
        val reads = mutableListOf<String>()
        secretReadSeam = { wallet -> synchronized(reads) { reads += wallet } }
        try {
            for ((name, psbt, refusal) in cases) {
                val source = if (refusal == BtcRefusal.SourceExcluded) SigningSourcePolicy.COMPANION_ONLY else SigningSourcePolicy.ANY
                val refused = assertFailsWith<BtcRefusedException>(name) { store.bitcoinReview(id, psbt, STRICT, source) }
                assertEquals(refusal, refused.refusal, name)
                assertEquals(emptyList(), synchronized(reads) { reads.toList() }, "$name opened the seed")
            }
            store.bitcoinReview(id, BtcFixtures.psbt(listOf(spend), pays), STRICT, SigningSourcePolicy.ANY)
            assertEquals(listOf(id), synchronized(reads) { reads.toList() }, "the review of a request it accepts reads the secret once")
        } finally {
            secretReadSeam = null
        }
    }

    /**
     * A derivation whose master fingerprint does not fit in four bytes is not one a PSBT can hold, so the request is refused as not a PSBT
     * before the island, which reads 32 bits, is asked (#2195). The low 32 bits of the fingerprint are the wallet's own and its path is on
     * branch 2, so an island that read them refused for the address while the review, which reads the whole fingerprint, accepted.
     */
    @Test
    fun aFingerprintWiderThanFourBytesIsRefusedAsNotAPsbt() {
        val id = newWallet()
        val account = walletAccount(BtcNetwork.MAINNET, 0)
        val spends = listOf(
            BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0),
            BtcFixtures.Spend(BtcFixtures.funding(account, 0, 1, 50_000L, salt = 2), account, 0, 1),
        )
        val psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(account, paid = 30_000L, change = 110_000L))
        val wide = KeyPathWithMaster(account.masterFingerprint + (1L shl 32), account.path.derive(2L).derive(0L))

        val refused = assertFailsWith<BtcRefusedException> {
            store.bitcoinReview(id, psbt.withDerivation(1, wide), STRICT, SigningSourcePolicy.ANY)
        }

        assertEquals(BtcRefusal.NotAPsbt, refused.refusal)
    }

    /**
     * An island refusal that the review did not give is a refusal about the request, never an unreadable wallet (#2195). The claim names
     * the wallet's account on branch 2, which holds no address of it, so the island refuses it for the address alone.
     */
    @Test
    fun anIslandRefusalTheReviewDidNotGiveIsARefusalAboutTheRequest() {
        val verdict = islandVerdict(walletAccount(BtcNetwork.MAINNET, 0), branch = 2L)
        assertEquals(Islands.ADDRESS_MISMATCH, assertIs<Verdict.Refused>(verdict).reasons)

        val refused = assertFailsWith<BtcRefusedException> { acceptanceOf(verdict) }

        assertEquals(BtcRefusal.KeyOutsideAccount, refused.refusal)
        assertEquals("An input of this request names a key that is not in this Bitcoin account.", refused.message)
    }

    /** The island's acceptance of a claim on the receive branch of the account is the acceptance returned, so nothing is refused falsely. */
    @Test
    fun anIslandAcceptanceIsTheAcceptanceReturned() {
        val verdict = islandVerdict(walletAccount(BtcNetwork.MAINNET, 0), branch = 0L)

        assertSame(assertIs<Verdict.Accepted<*>>(verdict).acceptance, acceptanceOf(verdict))
    }

    /**
     * The claim of #2195 at `bitcoinReview` itself: an island refusal for the address, on a request the review accepts, is a refusal about
     * the request, never an IllegalStateException that reads as an unreadable wallet. No request reaches this through the review's own
     * checks, so the refusal comes in through the seam.
     */
    @Test
    fun anAddressRefusalOnlyTheIslandGivesIsARefusalAboutTheRequestFromTheReview() {
        val id = newWallet()
        val account = walletAccount(BtcNetwork.MAINNET, 0)
        val refusal = assertIs<Verdict.Refused>(islandVerdict(account, branch = 2L))
        assertEquals(Islands.ADDRESS_MISMATCH, refusal.reasons)

        val refused = assertFailsWith<BtcRefusedException> {
            WalletStore(session, islandRefusalSeam = { refusal }).bitcoinReview(id, requestFrom(account), STRICT, SigningSourcePolicy.ANY)
        }

        assertEquals(BtcRefusal.KeyOutsideAccount, refused.refusal)
    }

    /**
     * The claim of #2195 at `bitcoinReview` itself, for a wallet or account refusal: when the island refuses the account and the selection
     * gives no refusal of its own, the request is refused about the request, never with an IllegalStateException. The refusal comes in
     * through the seam, from an island asked with no stored account.
     */
    @Test
    fun anAccountRefusalTheSelectionDidNotGiveIsARefusalAboutTheRequestFromTheReview() {
        val id = newWallet()
        val account = walletAccount(BtcNetwork.MAINNET, 0)
        val verdict = RequestAcceptance.decideForPaths(account.masterFingerprint.toInt(), IntArray(0), pathRequestClaims(requestFrom(account)))
        val refusal = assertIs<Verdict.Refused>(verdict)
        assertEquals(Islands.UNKNOWN_ACCOUNT, refusal.reasons)

        val refused = assertFailsWith<BtcRefusedException> {
            WalletStore(session, islandRefusalSeam = { refusal }).bitcoinReview(id, requestFrom(account), STRICT, SigningSourcePolicy.ANY)
        }

        assertEquals(BtcRefusal.KeyOutsideAccount, refused.refusal)
    }

    /** Without the seam the same request is accepted, so the two tests above fail only on the island's refusal. */
    @Test
    fun theSeamRequestIsAcceptedByTheIsland() {
        val id = newWallet()
        val reviewed = store.bitcoinReview(id, requestFrom(walletAccount(BtcNetwork.MAINNET, 0)), STRICT, SigningSourcePolicy.ANY)
        assertNotNull(reviewed.acceptance)
    }

    @Test
    fun aWalletWithNoBitcoinAccountRefusesEveryRequest() {
        val id = newWallet()
        // The wallet's Bitcoin record is missing, so every request is refused.
        session.deleteRecord(id, WalletRecords.BITCOIN)
        val refused = assertFailsWith<BtcRefusedException> {
            store.bitcoinReview(id, requestFrom(walletAccount(BtcNetwork.MAINNET, 0)), STRICT, SigningSourcePolicy.ANY)
        }
        assertEquals(BtcRefusal.NoStoredAccount, refused.refusal)
    }

    /**
     * #3032, #3103: a stored account key that is another seed's, on the account's network and in its Script Type, reads back with that key's
     * address, so the review checks each stored key against the seed. Each account of the wallet is checked, the signing one and the others
     * the review names, and the review is refused as unreadable.
     */
    @Test
    fun aStoredKeyOfAnotherSeedIsRefusedByTheReview() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        val record = WalletRecords.decodeBitcoinRecord(requireNotNull(session.getRecord(id, WalletRecords.BITCOIN)))
        val request = requestFrom(walletAccount(BtcNetwork.MAINNET, 0))
        assertNotNull(store.bitcoinReview(id, request, STRICT, SigningSourcePolicy.ANY))
        for (position in record.accounts.indices) {
            val account = record.accounts[position]
            val foreign = BtcAccount.fromSeed(Mnemonic.toSeed(otherWords), account.network, account.scriptType, account.index)
            val swapped = record.accounts.toMutableList().also { it[position] = account.copy(accountKey = accountKeyOf(foreign)) }
            session.putRecord(id, WalletRecords.BITCOIN, WalletRecords.encodeBitcoinRecord(record.copy(accounts = swapped)))
            assertEquals(foreign.receiveAddress(0), store.bitcoinAccounts(id)[position].firstReceiveAddress)

            assertFailsWith<UnreadableWallet>(account.network.name) { store.bitcoinReview(id, request, STRICT, SigningSourcePolicy.ANY) }
        }
    }

    /**
     * #3105: another wallet's Bitcoin account is named, with that wallet's name, by the first receive address of its stored key. Its record was
     * given the address of a seed no wallet of the vault holds, of the same network and Script Type (#3032): the record stores no address, so
     * an output paying that address is not named, and one paying the wallet's real first receive address is.
     */
    @Test
    fun anOutputPayingTheFirstReceiveAddressOfAnotherWalletIsNamedWithThatWallet() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        val savings = store.create(name = "Savings", deviceGenerated = false, words = otherWords, passphrase = null, nowMs = 2L)
        store.addBitcoinAccounts(savings, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        val other = BtcAccount.fromSeed(Mnemonic.toSeed(otherWords), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
        val outsider = BtcAccount.fromSeed(Mnemonic.toSeed(otherWords, passphrase = "outside"), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
        val record = WalletRecords.decodeBitcoinRecord(requireNotNull(session.getRecord(savings, WalletRecords.BITCOIN)))
        val swapped = record.accounts.map { if (it.network == BtcNetwork.TESTNET4) it.copy(firstReceiveAddress = outsider.receiveAddress(0)) else it }
        session.putRecord(savings, WalletRecords.BITCOIN, WalletRecords.encodeBitcoinRecord(record.copy(accounts = swapped)))
        assertEquals(other.receiveAddress(0), store.bitcoinAccounts(savings).last().firstReceiveAddress)
        val account = walletAccount(BtcNetwork.TESTNET4, 0)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val psbt = BtcFixtures.psbt(
            listOf(spend),
            listOf(
                payingAddress(outsider.receiveAddress(0), 30_000L),
                payingAddress(other.receiveAddress(0), 5_000L),
                payingAddress(account.changeAddress(0), 60_000L),
            ),
        )

        val reviewed = store.bitcoinReview(id, psbt, STRICT, SigningSourcePolicy.ANY)

        assertNull(reviewed.addressNotes.notesOf(outsider.receiveAddress(0))?.internal)
        val named = assertNotNull(reviewed.addressNotes.notesOf(other.receiveAddress(0))?.internal)
        assertEquals("Savings", named.walletName)
        assertEquals(autoAccountName(assertNotNull(store.meta(savings)).autoNameBase, 0), named.autoName)
        assertEquals(account.receiveAddress(0), reviewed.signer.address)
    }

    @Test
    fun anOutputPayingTheSigningWalletsOwnAccountIsNamedWithoutAnotherWallet() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        val savings = store.create(name = "Savings", deviceGenerated = false, words = otherWords, passphrase = null, nowMs = 2L)
        store.addBitcoinAccounts(savings, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        val account = walletAccount(BtcNetwork.TESTNET4, 0)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val psbt = BtcFixtures.psbt(
            listOf(spend),
            listOf(payingAddress(account.receiveAddress(0), 30_000L), payingAddress(account.changeAddress(0), 60_000L)),
        )

        val reviewed = store.bitcoinReview(id, psbt, STRICT, SigningSourcePolicy.ANY)

        val own = assertNotNull(reviewed.addressNotes.notesOf(account.receiveAddress(0))?.internal)
        assertNull(own.walletName)
    }

    @Test
    fun aChangeOutputToTheSigningWalletsOwnAccountIsNamedWithTheAccount() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        val account = walletAccount(BtcNetwork.TESTNET4, 0)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val psbt = BtcFixtures.psbt(
            listOf(spend),
            listOf(payingAddress(account.receiveAddress(0), 30_000L), payingAddress(account.changeAddress(0), 60_000L)),
        )

        val reviewed = store.bitcoinReview(id, psbt, STRICT, SigningSourcePolicy.ANY)

        val change = assertNotNull(reviewed.addressNotes.notesOf(account.changeAddress(0))?.internal)
        assertNull(change.walletName)
        assertEquals(autoAccountName("Test", 0), change.autoName)
    }

    /**
     * #3032: with no Bitcoin account in [internalAccountsOf], a review names the signing wallet's accounts only through the addresses its
     * open seed derives. Every stored account is named, not only the one that signs: another index and another Script Type of the same
     * wallet, by a receive address and by a change address.
     */
    @Test
    fun everyAccountOfTheSigningWalletIsNamedByTheAddressesItsSeedDerives() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 2, cap)
        store.addBitcoinAccounts(id, ScriptType.NESTED_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        val account = walletAccount(BtcNetwork.TESTNET4, 0)
        val second = walletAccount(BtcNetwork.TESTNET4, 1)
        val nested = BtcAccount.fromSeed(Mnemonic.toSeed(words), BtcNetwork.TESTNET4, ScriptType.NESTED_SEGWIT, 0)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val psbt = BtcFixtures.psbt(
            listOf(spend),
            listOf(
                payingAddress(second.receiveAddress(0), 20_000L),
                payingAddress(nested.changeAddress(1), 20_000L),
                payingAddress(account.changeAddress(0), 50_000L),
            ),
        )

        val reviewed = store.bitcoinReview(id, psbt, STRICT, SigningSourcePolicy.ANY)

        listOf(second.receiveAddress(0) to 1, nested.changeAddress(1) to 0, account.changeAddress(0) to 0).forEach { (address, index) ->
            val named = assertNotNull(reviewed.addressNotes.notesOf(address)?.internal, address)
            assertNull(named.walletName, address)
            assertEquals(autoAccountName("Test", index), named.autoName, address)
        }
    }

    @Test
    fun anOutputToAnAddressNoAccountOfTheVaultHoldsIsNotNamed() {
        val id = newWallet()
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, cap)
        // A seed no wallet of the vault holds: the same words with another passphrase.
        val outsider = BtcAccount.fromSeed(Mnemonic.toSeed(otherWords, passphrase = "outside"), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
        val account = walletAccount(BtcNetwork.TESTNET4, 0)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val psbt = BtcFixtures.psbt(
            listOf(spend),
            listOf(payingAddress(outsider.receiveAddress(0), 30_000L), payingAddress(account.changeAddress(0), 60_000L)),
        )

        val reviewed = store.bitcoinReview(id, psbt, STRICT, SigningSourcePolicy.ANY)

        assertNull(reviewed.addressNotes.notesOf(outsider.receiveAddress(0)))
    }

    /** An output of [amount] sat that pays [address] on Testnet4, the way a request names the address it pays. */
    private fun payingAddress(address: String, amount: Long): TxOut {
        val script = Bitcoin.addressToPublicKeyScript(BtcNetwork.TESTNET4.chain.chainHash, address).right
        return TxOut(Satoshi(amount), ByteVector(Script.write(checkNotNull(script))))
    }

    /** The account [index] of the wallet's own seed, on [network] and in Native Segwit. */
    private fun walletAccount(network: BtcNetwork, index: Int): BtcAccount =
        BtcAccount.fromSeed(Mnemonic.toSeed(words), network, ScriptType.NATIVE_SEGWIT, index)

    /** A request that spends the first output of [account] and pays a receive address and the change of the same account. */
    private fun requestFrom(account: BtcAccount): Psbt {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        return BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L))
    }

    /** The island's verdict, as bitcoinReview asks for it, on a request from [account] whose input names the key at [branch]/0 of it. */
    private fun islandVerdict(account: BtcAccount, branch: Long): Verdict<RequestAcceptance> {
        val psbt = requestFrom(account).withDerivation(0, KeyPathWithMaster(account.masterFingerprint, account.path.derive(branch).derive(0L)))
        return RequestAcceptance.decideForPaths(account.masterFingerprint.toInt(), pathRequestAccounts(listOf(account)), pathRequestClaims(psbt))
    }

    /** [this] with every derivation of input [index] replaced by [derivation], as a request built in code can carry it. */
    private fun Psbt.withDerivation(index: Int, derivation: KeyPathWithMaster): Psbt = copy(
        inputs = inputs.mapIndexed { i, input ->
            if (i != index) {
                input
            } else {
                assertIs<Input.WitnessInput.PartiallySignedWitnessInput>(input).copy(derivationPaths = input.derivationPaths.mapValues { derivation })
            }
        },
    )

    private fun hex(text: String): ByteArray = ByteArray(text.length / 2) { i ->
        text.substring(2 * i, 2 * i + 2).toInt(16).toByte()
    }

    private companion object {
        /** The 64-byte BIP39 seed of the "abandon ... about" mnemonic, as app.lensly.core.btc's vectors file has it. */
        const val PUBLISHED_SEED =
            "5eb00bbddcf069084889a8ab9155568165f5c453ccb85e70811aaed6f6da5fc19a5ac40b389cd370d086206dec8aa6c43daea6690f20ad3d8d48b2d2ce9e38e4"
    }
}
