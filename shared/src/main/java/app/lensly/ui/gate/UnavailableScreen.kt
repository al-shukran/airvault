package app.lensly.ui.gate

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.lensly.ui.components.PillButton
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.fullLine

/**
 * Neutral message for when the vault cannot be opened on this device. It does not say why, so it gives nothing away
 * about the vault. The only action is Close: on the vault notice it locks the vault and returns to the camera, and on the notice for one
 * wallet that cannot be read it returns to the wallet list with the vault open (#3026). [message] is the line under the title; a wallet
 * whose secret cannot be read gives its own.
 */
@Composable
fun UnavailableScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** A reason the build itself refuses, such as a backup-enabled build. Null for a device that cannot hold a vault. */
    detail: String? = null,
    message: String = UNAVAILABLE_MESSAGE,
    title: String = "Not Available",
) {
    GatePage {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = ClearAirSpacing.gutter),
            ) {
                Spacer(Modifier.height(LenslySpacing.lg))
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineLarge.fullLine(),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(LenslySpacing.md))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge.fullLine(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                detail?.let { reason ->
                    Spacer(Modifier.height(LenslySpacing.sm))
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodyMedium.fullLine(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            PillButton(
                text = "Close",
                onClick = onClose,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = LenslySpacing.xs, bottom = LenslySpacing.md),
                accent = true,
            )
        }
    }
}

/** The title and line of the notice after a lock cut a Duress setup short (#3820). Lensly and Lumio both show them. */
const val DURESS_UNFINISHED_TITLE = "Duress Password"
const val DURESS_UNFINISHED_MESSAGE = "Setup did not finish. The Duress Password may be set. Set up the Duress Password again."

/** The line under the title when the vault cannot open on this device. */
const val UNAVAILABLE_MESSAGE = "Lensly cannot open on this device."

/** The line under the title when one wallet's stored secret cannot be read (decision 2026-12-09, #2996). */
const val UNREADABLE_WALLET_MESSAGE = "This wallet could not be read."
