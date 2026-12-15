package com.bluedeck.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** "just now", "4 min ago", "2 h ago", "over a day ago": how old a reading is. */
fun freshnessLabel(ms: Long): String {
    val min = (ms / 60_000L).coerceAtLeast(0L)
    return when {
        min < 1 -> "just now"
        min < 60 -> "$min min ago"
        min < 24 * 60 -> "${min / 60} h ago"
        else -> "over a day ago"
    }
}

/** What the freshness line says: when the car last reported if the payload says, else when the app last checked. */
class StatusFreshness(val age: String?, val verb: String)

fun statusFreshness(status: com.bluedeck.data.models.VehicleStatusData?, lastRefresh: Long, now: Long): StatusFreshness {
    val reported = status?.reportedAtMillis
    return when {
        reported != null -> StatusFreshness(freshnessLabel(now - reported), "Car reported")
        lastRefresh > 0L -> StatusFreshness(freshnessLabel(now - lastRefresh), "Checked")
        else -> StatusFreshness(null, "Checked")
    }
}

/**
 * The one line under a screen's headline that says how fresh the data is, or that the last
 * refresh failed. [age] is already formatted by [freshnessLabel].
 */
@Composable
fun FreshnessLine(
    age: String?,
    stale: Boolean,
    loading: Boolean,
    emptyText: String = "",
    verb: String = "Updated",
    loadingText: String = "Checking…",
    onRetry: (() -> Unit)? = null
) {
    if (stale) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CloudOff, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "Couldn't reach Hyundai" + (age?.let { ". Last known $it" } ?: ""),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (onRetry != null) TextButton(onClick = onRetry) { Text("Retry") }
        }
    } else {
        Text(
            when {
                loading -> loadingText
                age != null -> "$verb $age"
                else -> emptyText
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Asking the car itself (not Hyundai's copy) wakes it and uses a little of the 12V battery, so it is
 * always an explicit, confirmed action. Everything else in the app reads Hyundai's cached copy.
 */
@Composable
fun AskCarDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ask the car?") },
        text = {
            Text(
                "This wakes the car to get its state right now and uses a little of the 12V battery. " +
                    "BlueDeck already checks Hyundai's copy in the background, so only do this when you need it."
            )
        },
        confirmButton = { DialogButton(onClick = { onDismiss(); onConfirm() }) { Text("Ask the car") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Full-width 56dp action. Filled = the recommended action in its section; outlined = the alternative. */
@Composable
fun ActionButton(
    label: String,
    icon: ImageVector?,
    primary: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit
) {
    val m = modifier.heightIn(min = 56.dp)
    val content: @Composable RowScope.() -> Unit = {
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else if (icon != null) Icon(icon, null, modifier = Modifier.size(22.dp))
        if (loading || icon != null) Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
    }
    if (primary) {
        Button(
            onClick = onClick, enabled = enabled, modifier = m, shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.onSurface,
                contentColor = MaterialTheme.colorScheme.surface
            ),
            content = content
        )
    } else {
        OutlinedButton(
            onClick = onClick, enabled = enabled, modifier = m, shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            content = content
        )
    }
}


/** Dialog action: same 8dp, 48dp vocabulary as ActionButton, instead of the default pill. */
@Composable
fun DialogButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.onSurface,
        contentColor = MaterialTheme.colorScheme.surface
    ),
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled,
        shape = RoundedCornerShape(8.dp), colors = colors, content = content
    )
}

@OptIn(ExperimentalMaterial3Api::class)
/** Thin neutral slider: 4dp track, round thumb. The one slider style in the app (EV limits use the same shape in green). */
@Composable
fun QuietSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    description: String,
    modifier: Modifier = Modifier,
    activeColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val colors = SliderDefaults.colors(
        thumbColor = activeColor,
        activeTrackColor = activeColor,
        inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant,
        activeTickColor = Color.Transparent,
        inactiveTickColor = Color.Transparent
    )
    Slider(
        value = value, onValueChange = onValueChange, valueRange = valueRange, steps = steps,
        colors = colors,
        modifier = modifier.semantics { contentDescription = description },
        thumb = { Box(Modifier.size(22.dp).background(activeColor, CircleShape)) },
        track = { state ->
            SliderDefaults.Track(
                sliderState = state, colors = colors,
                modifier = Modifier.height(4.dp),
                thumbTrackGapSize = 0.dp, trackInsideCornerSize = 0.dp,
                drawStopIndicator = null, drawTick = { _, _ -> }
            )
        }
    )
}
