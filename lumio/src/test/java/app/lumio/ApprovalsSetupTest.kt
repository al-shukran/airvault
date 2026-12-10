package app.lumio

import app.lensly.app.AddressBookEntry
import app.lumio.pair.PairedAccount
import app.lumio.pair.PairedWallet
import org.junit.Assert.assertEquals
import org.junit.Test

/** The names the Token Approvals screen reads from the paired wallets (#2762 T5): plain text only, as on Send. */
class ApprovalsSetupTest {
    private val spender = "0x66a9893cC07D91D95644AEDD05D03f95e1dBA8Af"
    private val other = "0x111111125421cA6dc452d289314280a0f8842A65"
    private val own = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    private val second = "0x52908400098527886E0F7030069857D2E4169EE7"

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
}
