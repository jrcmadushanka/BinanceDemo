@file:Suppress("MatchingDeclarationName") // Shared components; StatusTone is only their parameter.

package com.civdevops.binancedemo.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.civdevops.binancedemo.core.designsystem.R
import com.civdevops.binancedemo.core.designsystem.theme.LocalTradeColors

/** How serious a status is; never shown by colour alone (the chip always has a label). */
enum class StatusTone { POSITIVE, NEUTRAL, WARNING, NEGATIVE }

/** The connection status chip (spec §10): a coloured dot and a label. */
@Composable
fun StatusChip(label: String, tone: StatusTone, modifier: Modifier = Modifier) {
    val color = toneColor(tone)
    Row(
        modifier
            // One node for TalkBack: the label is the whole meaning; the dot is decoration.
            .semantics(mergeDescendants = true) {}
            .background(color.copy(alpha = 0.15f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun toneColor(tone: StatusTone): Color = when (tone) {
    StatusTone.POSITIVE -> LocalTradeColors.current.buy
    StatusTone.NEGATIVE -> LocalTradeColors.current.sell
    StatusTone.WARNING -> MaterialTheme.colorScheme.primary
    StatusTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Up/down direction: an arrow plus colour, so it never relies on colour alone (spec §1.3). */
@Composable
fun DirectionIcon(up: Boolean, description: String?, modifier: Modifier = Modifier) {
    val colors = LocalTradeColors.current
    Icon(
        painter = painterResource(if (up) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down),
        contentDescription = description,
        tint = if (up) colors.buy else colors.sell,
        modifier = modifier.size(16.dp),
    )
}

/** Text with an explicit spoken description, e.g. a price read as "Bitcoin price $65,210.45, up". */
@Composable
fun DescribedText(
    text: String,
    description: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge,
) {
    Text(
        text = text,
        color = color,
        style = style,
        modifier = modifier.semantics { contentDescription = description },
    )
}
