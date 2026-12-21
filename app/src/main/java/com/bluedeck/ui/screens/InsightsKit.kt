package com.bluedeck.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bluedeck.ui.theme.ErrorRed
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shared frame for the insight screens: top bar, centered 560dp column, scrolling list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsightScreen(title: String, onBack: () -> Unit, content: LazyListScope.() -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
                content = content
            )
        }
    }
}

/** The state line every data screen opens with: a headline and one gray line under it. */
@Composable
fun InsightHeader(headline: String, sub: String? = null) {
    Column(Modifier.padding(top = 4.dp, bottom = 12.dp)) {
        Text(headline, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
fun InsightSectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp, bottom = 4.dp).semantics { heading() })
}

/** Label left, value right. Numbers use tabular figures so columns line up. */
@Composable
fun StatLine(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"), color = valueColor)
    }
}

/** A tappable row: title, gray subtitle, chevron. */
@Composable
fun NavLine(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (key, label) ->
            SegmentedButton(
                selected = key == selected,
                onClick = { onSelect(key) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                modifier = Modifier.heightIn(min = 48.dp),
                label = { Text(label, maxLines = 1) }
            )
        }
    }
}

/** Single-series line over time. Neutral stroke, optional dashed threshold in error red. Labels min and max on the y axis. */
@Composable
fun TimeLineChart(
    points: List<Pair<Long, Double>>,
    description: String,
    modifier: Modifier = Modifier,
    yMin: Double? = null,
    yMax: Double? = null,
    unit: String = "",
    threshold: Double? = null,
    decimals: Int = 0
) {
    val measurer = rememberTextMeasurer()
    val line = MaterialTheme.colorScheme.onSurface
    val grid = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val red = ErrorRed
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = label, fontSize = 12.sp)
    Canvas(modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = description }) {
        if (points.size < 2) return@Canvas
        val lo0 = yMin ?: points.minOf { it.second }
        val hi0 = yMax ?: points.maxOf { it.second }
        val pad = if (hi0 - lo0 < 1e-6) 1.0 else (hi0 - lo0) * 0.08
        val lo = if (yMin != null) yMin else lo0 - pad
        val hi = if (yMax != null) yMax else hi0 + pad
        val left = 44.dp.toPx(); val bottom = 22.dp.toPx(); val top = 6.dp.toPx(); val right = 6.dp.toPx()
        val w = size.width - left - right; val h = size.height - top - bottom
        val t0 = points.first().first; val t1 = points.last().first
        fun x(t: Long) = left + (if (t1 == t0) 0f else (t - t0).toFloat() / (t1 - t0)) * w
        fun y(v: Double) = top + (1f - ((v - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f)) * h
        fun fmt(v: Double) = String.format(Locale.US, "%.${decimals}f", v) + unit
        for (i in 0..2) {
            val gy = top + h * i / 2f
            drawLine(grid, Offset(left, gy), Offset(size.width - right, gy), strokeWidth = 1.dp.toPx())
            val v = hi - (hi - lo) * i / 2.0
            drawText(measurer, fmt(v), Offset(0f, gy - 8.dp.toPx()), style = labelStyle)
        }
        threshold?.takeIf { it in lo..hi }?.let { th ->
            drawLine(red, Offset(left, y(th)), Offset(size.width - right, y(th)), strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
        val path = Path()
        points.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
        drawPath(path, line, style = Stroke(width = 2.dp.toPx()))
        drawCircle(line, 4.dp.toPx(), Offset(x(points.last().first), y(points.last().second)))
        val df = SimpleDateFormat("d MMM", Locale.getDefault())
        drawText(measurer, df.format(Date(t0)), Offset(left, size.height - 18.dp.toPx()), style = labelStyle)
        val endLabel = df.format(Date(t1))
        val m = measurer.measure(endLabel, labelStyle)
        drawText(m, topLeft = Offset(size.width - right - m.size.width, size.height - 18.dp.toPx()))
    }
}

/** Plain vertical bars, one per value. */
@Composable
fun BarChart(values: List<Double>, description: String, modifier: Modifier = Modifier, firstLabel: String = "", lastLabel: String = "") {
    val bar = MaterialTheme.colorScheme.onSurface
    val dim = MaterialTheme.colorScheme.outlineVariant
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    Canvas(modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = description }) {
        if (values.isEmpty()) return@Canvas
        val max = (values.maxOrNull() ?: 1.0).coerceAtLeast(1e-6)
        val bottom = 20.dp.toPx(); val h = size.height - bottom
        val slot = size.width / values.size
        val bw = (slot * 0.62f).coerceAtLeast(2f)
        drawLine(dim, Offset(0f, h), Offset(size.width, h), strokeWidth = 1.dp.toPx())
        values.forEachIndexed { i, v ->
            val bh = (v / max).toFloat() * (h - 4.dp.toPx())
            drawRect(bar, Offset(i * slot + (slot - bw) / 2, h - bh), Size(bw, bh))
        }
        drawText(measurer, firstLabel, Offset(0f, size.height - 16.dp.toPx()), style = labelStyle)
        val m = measurer.measure(lastLabel, labelStyle)
        drawText(m, topLeft = Offset(size.width - m.size.width, size.height - 16.dp.toPx()))
    }
}

/** Share bar: a track with a filled fraction. */
@Composable
fun ShareBar(fraction: Float, modifier: Modifier = Modifier) {
    val fill = MaterialTheme.colorScheme.onSurface
    val track = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        drawRect(track, size = size)
        drawRect(fill, size = Size(size.width * fraction.coerceIn(0f, 1f), size.height))
    }
}

fun fmtDist(mi: Double, unit: String): String =
    if (unit == "KM") String.format(Locale.US, "%.1f km", mi * 1.609344) else String.format(Locale.US, "%.1f mi", mi)

fun fmtDistShort(mi: Double, unit: String): String =
    if (unit == "KM") String.format(Locale.US, "%,.0f km", mi * 1.609344) else String.format(Locale.US, "%,.0f mi", mi)

/** Efficiency in the user's unit: mi/kWh, or kWh/100 km. Null when there is nothing to divide. */
fun fmtEfficiency(miles: Double, kwh: Double, unit: String): String? {
    if (miles <= 0.0 || kwh <= 0.0) return null
    return if (unit == "KM") String.format(Locale.US, "%.1f kWh/100 km", kwh / (miles * 1.609344) * 100)
    else String.format(Locale.US, "%.1f mi/kWh", miles / kwh)
}

fun fmtDateTime(ms: Long): String = SimpleDateFormat("EEE d MMM, h:mm a", Locale.getDefault()).format(Date(ms))
fun fmtDay(ms: Long): String = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(ms))
fun fmtMonth(ms: Long): String = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date(ms))
fun fmtMoney(v: Double): String = String.format(Locale.US, "$%.2f", v)
fun fmtDuration(seconds: Long): String {
    val m = seconds / 60
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}
