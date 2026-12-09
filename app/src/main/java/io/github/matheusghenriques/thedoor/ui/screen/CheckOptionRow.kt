package io.github.matheusghenriques.thedoor.ui.screen

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The Door's option row: a filled check-circle when active, an empty stroked
 * circle when not, on the standard surfaceVariant card.
 *
 * This is the app's visual language for boolean choices (19 protection toggles,
 * the config checklist, the Redirect toast, the recovery settings, the App
 * Limits sheet) — no switches anywhere in configuration screens. The
 * check-circle is ALWAYS on the left: one standard position across the app.
 */
@Composable
internal fun CheckOptionRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        CheckOptionRowContent(
            checked = checked,
            onCheckedChange = onCheckedChange,
            title = title,
            subtitle = subtitle
        )
    }
}

/**
 * The row's CONTENT without the card: for screens that already wrap several
 * controls in one card (the Redirect toast block, for example) and must keep a
 * single card with uniform margins, identical to the cards above it.
 *
 * @param inset false when the caller already pads its card (the Redirect block
 *   pads its whole Column): the row then adds NO padding of its own, so the
 *   content never sits 32 dp from the card edge.
 */
@Composable
internal fun CheckOptionRowContent(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    subtitle: String? = null,
    inset: Boolean = true,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .then(if (inset) Modifier.padding(16.dp) else Modifier),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OptionCheck(checked)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                )
            }
        }
    }
}

/** Filled check-circle when active, empty stroked circle when not. */
@Composable
private fun OptionCheck(checked: Boolean) {
    if (checked) {
        Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
    } else {
        Box(
            modifier = Modifier
                .size(24.dp)
                .border(
                    2.dp,
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                    CircleShape
                )
        )
    }
}