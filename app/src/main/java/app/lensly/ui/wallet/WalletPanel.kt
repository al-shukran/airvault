package app.lensly.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette

/**
 * A raised block for a value the owner reads or copies, such as a hash, a key or an address. It sits one step up from the
 * page, with the standard padding and radius. [modifier] can add a tap action. Under LenslyClearTheme it takes the raised fill,
 * 16 dp corners and 14 by 12 dp of padding, with 4 dp between its lines.
 */
@Composable
internal fun WalletPanel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val clear = LocalLenslyClearPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(clear?.raised ?: MaterialTheme.colorScheme.surfaceContainer)
            .padding(if (clear != null) PaddingValues(horizontal = 14.dp, vertical = 12.dp) else PaddingValues(LenslySpacing.md)),
        verticalArrangement = Arrangement.spacedBy(if (clear != null) 4.dp else LenslySpacing.xs),
        content = content,
    )
}
