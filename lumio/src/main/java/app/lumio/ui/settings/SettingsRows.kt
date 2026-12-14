package app.lumio.ui.settings

import app.lensly.ui.camera.EntryGesture
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.FinishSetup
import app.lumio.data.config.TransactionSettings

/**
 * What the top-level list shows, as the open vault holds it: the display and transaction settings, the chains that are on, whether Bitcoin reads
 * a server the owner set, the data providers that are on out of all of them, the paired wallets with their saved addresses, and what the Finish
 * Setting Up checklist has ticked.
 */
data class SettingsFacts(
    val display: DisplaySettings,
    val transactions: TransactionSettings,
    val chainsOn: Int,
    val customBitcoin: Boolean,
    val providersOn: Int,
    val providersTotal: Int,
    val wallets: Int,
    val addresses: Int,
    val finish: FinishSetup,
    /** The connected sites of each paired wallet, by wallet ID in the wallets' order, or null where the marketplace is not reachable. */
    val connectedSites: Map<String, Int>? = null,
)

/** The summary of the Token Approvals row (frame t-settings, #2762): what the page lists, with no count, since the list is read when it opens. */
internal const val APPROVALS_SUMMARY = "What apps can spend from your addresses"

/**
 * The rows of the top-level list, in order, each with the summary of [facts]. [gesture] and [version] complete the Security and About rows.
 * [connectedSites] is the count of the current wallet, and the Connected Sites row is listed only when it is given.
 */
fun settingsRows(facts: SettingsFacts, gesture: EntryGesture, version: String, connectedSites: Int? = null): List<SettingsRowState> = listOfNotNull(
    SettingsRowState(SettingsPage.DISPLAY, displaySummary(facts.display)),
    SettingsRowState(SettingsPage.TRANSACTIONS, transactionsSummary(facts.transactions)),
    SettingsRowState(SettingsPage.WALLETS, walletsSummary(facts.wallets)),
    SettingsRowState(SettingsPage.NETWORKS, networksSummary(facts.chainsOn, facts.customBitcoin)),
    SettingsRowState(SettingsPage.PROVIDERS, providersSummary(facts.providersOn, facts.providersTotal)),
    SettingsRowState(SettingsPage.ADDRESS_BOOK, addressBookSummary(facts.wallets, facts.addresses)),
    SettingsRowState(SettingsPage.APPROVALS, APPROVALS_SUMMARY),
    connectedSites?.let { SettingsRowState(SettingsPage.CONNECTED_SITES, connectedSitesSummary(it)) },
    SettingsRowState(SettingsPage.SECURITY, securitySummary(gesture)),
    SettingsRowState(SettingsPage.ABOUT, aboutSummary(version)),
)
