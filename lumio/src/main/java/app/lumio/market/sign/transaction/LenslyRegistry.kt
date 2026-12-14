package app.lumio.market.sign.transaction

import android.content.res.AssetManager
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lensly.core.registry.update.RegistryUpdate
import app.lensly.core.registry.update.TrustedKeys
import java.io.FileNotFoundException

/** The signed package both APKs ship in the shared assets. Lensly's approved contract calls are in it, and in no catalog file. */
private const val BUNDLED_PATH = "registry/bundled.lrp"

/**
 * The registry a new install of Lensly reads a sign request against: the catalogs in the APK with the signed package [BUNDLED_PATH]
 * applied. Lumio imports no other package, so it stores nothing and verifies the package on each load. A package that is missing or
 * does not verify leaves the catalogs, which approve no mainnet contract call, so such a call is shown as unread. It reads assets, so call it off the
 * main thread.
 */
fun lenslyRegistry(assets: AssetManager): Registry = lenslyRegistry { path ->
    try {
        assets.open(path).use { it.readBytes() }
    } catch (e: FileNotFoundException) {
        null
    }
}

/** [readAsset] returns the bytes at a published asset path, or null when the asset is absent. */
internal fun lenslyRegistry(readAsset: (String) -> ByteArray?): Registry {
    val readText = { path: String -> readAsset(path)?.decodeToString() }
    val baked = RegistryLoader.load(readText)
    val bytes = readAsset(BUNDLED_PATH) ?: return baked
    val bundled = RegistryUpdate.verify(bytes, TrustedKeys.load(readText), baked).getOrNull() ?: return baked
    val merged = baked.withPackageEntries(bundled.networks, bundled.tokens).withSolanaFees(bundled.solanaFees ?: baked.solanaFees)
    // As in RegistryUpdate.withInstalled: the signed lists count only when the package is newer than the catalogs.
    if (bundled.sequence <= baked.catalogSequence) return merged
    return merged
        .withWhitelist(bundled.whitelist ?: baked.whitelistEntries())
        .withDenylist(bundled.denylist ?: baked.denylistEntries())
        .withWallets(bundled.wallets ?: baked.walletEntries())
}
