package app.lensly.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.update.RegistryPackage
import app.lensly.core.registry.update.RegistryUpdateException
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.ChainIcon
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.DotProgress
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.TokenIcon
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalLumenPalette

/** What the import screen shows: nothing chosen yet, a package being checked, an accepted package, or a refusal. */
sealed interface ImportState {
    data object Idle : ImportState
    data object Checking : ImportState
    /** [chains] is every network in the registry now, so a token's logo can show its chain's badge. */
    data class Installed(
        val sequence: Long,
        val networks: List<NetworkEntry>,
        val tokens: List<TokenEntry>,
        val chains: List<NetworkEntry> = emptyList(),
    ) : ImportState
    data class Refused(val reason: String) : ImportState
}

/** The state for an accepted package: its sequence, the networks and tokens it carries, new or built in, and the registry's [chains]. */
fun importedState(pkg: RegistryPackage, chains: List<NetworkEntry> = emptyList()): ImportState.Installed = ImportState.Installed(
    sequence = pkg.sequence,
    networks = pkg.networks,
    tokens = pkg.tokens,
    chains = chains,
)

/** The reason to show for a refused package. Anything that is not a [RegistryUpdateException] is a read or storage error. */
fun refusalReason(error: Throwable): String = when (error) {
    is RegistryUpdateException.BadSignature -> "Signature check failed. The file was altered, or it was not signed with the release key."
    is RegistryUpdateException.UnknownKey ->
        "Signed with a key this application does not trust (key ${error.keyId}). Only packages signed with the release key are accepted."
    is RegistryUpdateException.RevokedKey ->
        "Signed with a revoked key (key ${error.keyId}). Get a package signed with a current key."
    is RegistryUpdateException.Incompatible -> "This phone cannot read this package. It was made for a newer Lensly."
    is RegistryUpdateException.SequenceUnknown ->
        "The installed catalog package is damaged and its sequence is not recorded, so no package can be shown to be newer."
    is RegistryUpdateException.KeystoreReset ->
        "This phone lost the record that keeps the catalog from rolling back. Only a package signed with the recovery key can be installed now."
    is RegistryUpdateException.NotNewer ->
        "Sequence ${error.offered} is not newer than the installed sequence ${error.installed}. " +
            "An older package cannot roll the catalog back."
    is RegistryUpdateException.Conflict -> "Conflict: ${error.message}."
    is RegistryUpdateException.InvalidEntry -> "Invalid entry: ${error.message}."
    is RegistryUpdateException.UnsupportedFormat ->
        "Registry format version ${error.version} is not supported. This application reads format version ${error.supported}."
    is RegistryUpdateException.Malformed -> "Not a registry package: ${error.message}."
    else -> "The package could not be read or stored."
}

/**
 * Installs a signed registry package from removable storage. The owner picks the file with [onChooseFile]; the result
 * is shown here, either what the package carries or the reason it was refused. While the package is checked a progress
 * row shows, and Choose file is off. Nothing needs a network connection.
 */
@Composable
fun RegistryImportScreen(
    state: ImportState,
    onChooseFile: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        DetailTopBar(title = "Update Catalog", onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs),
        ) {
            Eyebrow("Offline Catalog")
            Text(
                text = "Catalog",
                style = ClearAirType.titleXL,
                color = colors.onSurface,
                modifier = Modifier.padding(top = ClearAirSpacing.xxs),
            )
            Text(
                text = "Insert removable storage with a signed package.",
                style = ClearAirType.body,
                color = colors.onSurface,
                modifier = Modifier.padding(top = ClearAirSpacing.sm),
            )
            Text(
                text = "A package adds networks and tokens, and sets the approved contracts. It cannot remove a built-in " +
                    "network or token, or change its name, symbol or decimals. Other details can change.",
                style = ClearAirType.small,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = ClearAirSpacing.xs),
            )
            when (state) {
                ImportState.Idle -> Unit
                ImportState.Checking -> CheckingRow(modifier = Modifier.padding(top = ClearAirSpacing.md))
                is ImportState.Installed -> InstalledResult(state, modifier = Modifier.padding(top = ClearAirSpacing.gutter))
                is ImportState.Refused -> InlineBanner(
                    message = state.reason,
                    tone = BannerTone.Error,
                    modifier = Modifier.padding(top = ClearAirSpacing.md),
                    title = "Refused",
                )
            }
            Spacer(Modifier.height(ClearAirSpacing.md))
        }
        PillButton(
            text = "Choose File",
            onClick = onChooseFile,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs, bottom = ClearAirSpacing.md),
            accent = true,
            enabled = state !is ImportState.Checking,
        )
    }
}

/** A small muted label above a block, in capitals. */
@Composable
private fun Eyebrow(text: String, modifier: Modifier = Modifier) {
    Text(text = text.uppercase(), style = ClearAirType.eyebrow, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** The progress dots in the spark, and what is being checked. */
@Composable
private fun CheckingRow(modifier: Modifier = Modifier) {
    val spark = LocalLenslyClearPalette.current?.spark ?: LocalLumenPalette.current.warning
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        DotProgress(description = "Checking the Package", color = spark, diameter = 5.dp, pitch = 9.dp)
        Spacer(Modifier.width(ClearAirSpacing.sm))
        Text(
            text = "Checking the Package",
            style = ClearAirType.label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun InstalledResult(state: ImportState.Installed, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = "INSTALLED · SEQUENCE ${state.sequence}",
            style = ClearAirType.eyebrow,
            color = LocalLumenPalette.current.positive,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(
            text = "${state.networks.size} NETWORKS  ${state.tokens.size} TOKENS",
            style = ClearAirType.rowValue,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = ClearAirSpacing.xxs).semantics { liveRegion = LiveRegionMode.Polite },
        )
        NetworkList(networks = state.networks)
        TokenList(tokens = state.tokens, chains = state.chains)
    }
}

@Composable
private fun NetworkList(networks: List<NetworkEntry>) {
    if (networks.isEmpty()) return
    Column {
        Eyebrow("Networks", modifier = Modifier.padding(top = ClearAirSpacing.md))
        networks.forEach { network ->
            LogoLine(text = "${network.name} · chain ${network.chainId}") {
                ChainIcon(network = network, size = 20.dp)
            }
        }
    }
}

@Composable
private fun TokenList(tokens: List<TokenEntry>, chains: List<NetworkEntry>) {
    if (tokens.isEmpty()) return
    Column {
        Eyebrow("Tokens", modifier = Modifier.padding(top = ClearAirSpacing.sm))
        tokens.forEach { token ->
            LogoLine(text = "${token.symbol} · chain ${token.chainId}") {
                TokenIcon(token = token, size = 20.dp, chain = chains.firstOrNull { it.chainId == token.chainId })
            }
        }
    }
}

/** One catalog entry: its logo, then its label, in a row at least 40 dp high. */
@Composable
private fun LogoLine(text: String, logo: @Composable () -> Unit) {
    Row(
        modifier = Modifier.heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        logo()
        Spacer(Modifier.width(ClearAirSpacing.xs))
        Text(
            text = text,
            style = ClearAirType.small,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
