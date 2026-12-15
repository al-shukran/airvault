package app.lumio.market.sign.tradingkey

import app.lumio.BuildConfig
import app.lumio.market.ListedOrigins
import app.lumio.market.MarketApp
import app.lumio.market.MarketApps
import app.lumio.market.provider.SiteOrigin

/** What Lumio does with a sign request, as far as a trading key decides it. */
sealed interface TradingKeyDecision {
    /** Not a recorded trading-key request: it goes on as a normal sign request. */
    data object NotTradingKey : TradingKeyDecision

    /** The document cannot be read. It does not go to Lensly. */
    data object Unreadable : TradingKeyDecision

    /** The warning sheet is shown, and the request goes to Lensly only if the sheet is accepted. */
    data class Warn(val sheet: TradingKeyWarning) : TradingKeyDecision

    /** The request is refused: nothing goes to Lensly. */
    data class Refused(val notice: TradingKeyRefusal) : TradingKeyDecision
}

/** What the "Allow Trading Without Lensly?" sheet shows. [key] is the whole address or public key; the sheet groups it. */
data class TradingKeyWarning(val host: String, val accountName: String, val key: String, val onSolana: Boolean = false) {
    val title: String get() = "Allow Trading Without Lensly?"
    val requestedBy: String get() = "Requested by $host"
    val warning: String
        get() = "After you sign, whoever holds this key can trade for your account without asking Lensly. Those trades can lose your funds."
    val accountLabel: String get() = "Account"
    val keyLabel: String get() = "Trading key"
    val notes: List<String>
        get() = listOf(
            "Lumio has not checked what else this key can do.",
            // Lensly shows a Solana grant as raw instruction data, so it names no key to check there.
            if (onSolana) "Lensly shows this request as raw data and does not name the key." else "Check the key address on Lensly before you sign.",
        )
}

/** What the "Trading Key Refused" sheet shows. [listed] says whether the site is in Lumio's list. */
data class TradingKeyRefusal(val host: String, val listed: Boolean) {
    val title: String get() = "Trading Key Refused"
    val from: String get() = "From $host"
    val body: String
        get() = "$host asked to let a key trade without Lensly. " +
            if (listed) {
                "Lumio does not allow that request from this site, so it did not pass the request to Lensly."
            } else {
                "Lumio does not allow that for a site that is not in its list, so it did not pass the request to Lensly."
            }
}

/**
 * The trading-key rule. A key is allowed only on a listed site with [MarketApp.tradingKeyAllowed], for the kind of key recorded for that site,
 * when the bytes name the key and no withdrawal switch of it is on. Every other recorded request is refused.
 */
object TradingKeyCheck {
    fun decide(
        origin: SiteOrigin,
        accountName: String,
        payload: SignPayload,
        apps: List<MarketApp> = MarketApps.listed(BuildConfig.DEBUG),
    ): TradingKeyDecision {
        val found = when (val reading = TradingKeyReading.of(payload)) {
            TradingKeyReading.None -> return TradingKeyDecision.NotTradingKey
            TradingKeyReading.Unreadable -> return TradingKeyDecision.Unreadable
            is TradingKeyReading.Found -> reading
        }
        val app = ListedOrigins.appOf(origin.value, apps)
        val key = found.key
        return if (app != null && app.tradingKeyAllowed && app.domain == found.kind.domain && key != null && !found.canWithdraw) {
            TradingKeyDecision.Warn(TradingKeyWarning(origin.shown, accountName, key, onSolana = payload is SignPayload.SolanaTransaction))
        } else {
            TradingKeyDecision.Refused(TradingKeyRefusal(origin.shown, listed = app != null))
        }
    }
}
