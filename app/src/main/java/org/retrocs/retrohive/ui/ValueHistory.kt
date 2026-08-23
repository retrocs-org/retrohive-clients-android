package org.retrocs.retrohive.ui

import androidx.compose.foundation.Canvas
// The wildcard, because this file uses `weight`.
//
// Naming imports one by one is fine and two other files here do it - but not for
// `weight`, which is marked internal in that package and reached as a
// RowScope/ColumnScope extension, through the receiver. An explicit import asks
// for the internal declaration by name and Kotlin refuses:
// "Cannot access 'weight': it is internal". The message names the import line,
// not the call, which is the part worth knowing when it happens again.
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import org.retrocs.retrohive.data.PricePoint

/**
 * Where the lines go, worked out once.
 *
 * Its own type rather than arithmetic inside the canvas, because three things
 * have to agree about it - the market line, the flat purchase line and the sale
 * marker - and three copies of "which y is this amount" is how they come to
 * disagree.
 *
 * The web client's `templates/items/show.php` and the iOS client's
 * `ValueHistoryScale` draw the same picture from the same rules, deliberately: a
 * chart that means one thing on a phone and another in a browser is a difference
 * somebody has to work out for themselves.
 */
class ValueHistoryScale(amounts: List<Double>) {
    val step: Double
    val top: Double get() = step * 4

    init {
        val highest = amounts.maxOrNull() ?: 0.0
        step = if (highest <= 0.0) {
            1.0
        } else {
            // A round number above the tallest thing drawn, so the top gridline
            // is a figure somebody can hold in their head rather than 1,873.40.
            //
            // 1.25 is in the list because without it a ceiling of 45,000 jumps
            // to a top gridline of 80,000 and draws the whole series in the
            // bottom half of the picture.
            val magnitude = 10.0.pow(floor(log10(highest / 4)))
            var chosen = magnitude
            for (multiplier in listOf(1.0, 1.25, 2.0, 2.5, 5.0, 10.0)) {
                chosen = magnitude * multiplier
                if (chosen * 4 >= highest) break
            }
            chosen
        }
    }

    /**
     * Zero at the bottom, not the cheapest quote.
     *
     * The old sparkline scaled low-to-high, which makes a 5% drift look like a
     * collapse - and this chart exists to be read as two heights compared, which
     * only works from a common floor.
     */
    fun y(amount: Double, height: Float): Float =
        if (top <= 0.0) height else height - (amount / top).toFloat() * height
}

/** One row of the little table under the chart. */
data class ValueHistoryRow(
    val label: String,
    val amount: String,
    val on: String,
    /** Green like the purchase line, or the accent like the market one. */
    val good: Boolean,
)

/**
 * The value history: what a copy has been quoted at, against what this one cost.
 *
 * This was a 34dp canvas with no axis at all - a shape, with no way to say what
 * any point on it was worth or when it happened, and the figures in a sentence
 * underneath. Reading a trend meant looking at a shape in one place and its
 * scale in another.
 */
@Composable
fun ValueHistoryChart(
    series: List<PricePoint>,
    paid: Double?,
    sold: Double?,
    soldDay: Long?,
    axisLabel: (Double) -> String,
) {
    val scale = ValueHistoryScale(series.map { it.amount } + listOfNotNull(paid, sold))
    val accent = MaterialTheme.colorScheme.primary
    val good = MaterialTheme.colorScheme.tertiary
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    val line = MaterialTheme.colorScheme.outline
    val base = MaterialTheme.colorScheme.surface

    val days = series.mapNotNull { it.day }
    val from = days.minOrNull()
    val to = days.maxOrNull()

    Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        // The money axis, outside the plot rather than drawn over it: a figure
        // sitting on a gridline is a figure somebody has to read around.
        Column(
            modifier = Modifier.height(150.dp).width(52.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End,
        ) {
            for (rung in 4 downTo 0) {
                Text(
                    axisLabel(scale.step * rung),
                    style = MaterialTheme.typography.labelSmall,
                    color = faint,
                    textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().height(150.dp)) {
                fun xOf(index: Int, day: Long?): Float {
                    val width = if (from != null && to != null) (to - from) else 0L
                    if (width <= 0L || day == null) {
                        // Everything on one day: spaced evenly, because a series
                        // squeezed to one x is a dot pretending to be a trend.
                        return if (series.size > 1) {
                            index.toFloat() / (series.size - 1) * size.width
                        } else {
                            size.width / 2
                        }
                    }
                    return ((day - from!!).toFloat() / width.toFloat()) * size.width
                }

                // Gridlines, dashed and dim: there to be read off, not looked at.
                for (rung in 0..4) {
                    val y = scale.y(scale.step * rung, size.height)
                    drawLine(
                        line, Offset(0f, y), Offset(size.width, y),
                        strokeWidth = 1f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                    )
                }

                // What was paid, level across the whole width.
                //
                // It was a dashed rule, which reads as a note scribbled on the
                // market's line rather than the other half of the comparison.
                // The price never moved, and a flat line is what that looks like
                // beside one that did.
                paid?.let {
                    val y = scale.y(it, size.height)
                    drawLine(good, Offset(0f, y), Offset(size.width, y), strokeWidth = 4f)
                }

                var previous: Offset? = null
                series.forEachIndexed { index, point ->
                    val here = Offset(xOf(index, point.day), scale.y(point.amount, size.height))
                    previous?.let { drawLine(accent, it, here, strokeWidth = 5f) }
                    previous = here
                }
                // A mark at each observation, so two of them read as two moments
                // rather than as a line somebody drew.
                series.forEachIndexed { index, point ->
                    drawCircle(
                        accent,
                        radius = 6f,
                        center = Offset(xOf(index, point.day), scale.y(point.amount, size.height)),
                    )
                }

                // Where the sale actually happened, against what the market was
                // saying at the time. Hollow, because it is one settled fact
                // rather than a series - and dropped to the axis, so "sold
                // early" is visible rather than inferred.
                if (sold != null && soldDay != null && from != null && to != null && to > from) {
                    val x = ((soldDay - from).toFloat() / (to - from).toFloat()) * size.width
                    drawLine(
                        faint.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height),
                        strokeWidth = 1f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)),
                    )
                    val y = scale.y(sold, size.height)
                    drawCircle(base, radius = 9f, center = Offset(x, y))
                    drawCircle(good, radius = 9f, center = Offset(x, y), style = Stroke(width = 4f))
                }
            }

            // The years spanned, and never more than can be read: a decade of
            // observations is not ten legible labels on a phone.
            if (from != null && to != null && to > from) {
                val first = java.time.LocalDate.ofEpochDay(from).year
                val last = java.time.LocalDate.ofEpochDay(to).year
                val every = maxOf(1, ceil((last - first + 1) / 4.0).toInt())
                val years = buildList {
                    var y = first
                    while (y <= last) { add(y); y += every }
                    // The last year always, so the right-hand end is dated.
                    if (lastOrNull() != last) add(last)
                }
                Box(Modifier.fillMaxWidth().height(14.dp)) {
                    years.forEach { year ->
                        // January, or the start of the series when it begins
                        // mid-year: a label placed before the first point would
                        // sit off the plot.
                        val at = maxOf(java.time.LocalDate.of(year, 1, 1).toEpochDay(), from)
                        val fraction = (at - from).toFloat() / (to - from).toFloat()
                        Text(
                            year.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = faint,
                            modifier = Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)),
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The key, under the picture rather than in it.
 *
 * Two lines of the same weight in different colours need one; the shapes alone
 * were doing that work before, and a hollow dot meaning "this is the one you
 * paid" is a convention somebody has to be told.
 */
@Composable
fun ValueHistoryKey(showsPaid: Boolean, showsSold: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        keyItem(MaterialTheme.colorScheme.primary, "Market value")
        if (showsPaid) {
            Spacer(Modifier.width(12.dp))
            keyItem(MaterialTheme.colorScheme.tertiary, "Purchase price")
        }
        if (showsSold) {
            Spacer(Modifier.width(12.dp))
            keyItem(MaterialTheme.colorScheme.tertiary, "Sold")
        }
    }
}

@Composable
private fun keyItem(colour: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(7.dp)) { drawCircle(colour, radius = size.minDimension / 2) }
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The figures with the dates they belong to, under the chart.
 *
 * The same rows the web client's table shows, in the same order and the same
 * colours - so the key above is the table, and there is nothing to remember
 * between looking at the line and looking at the numbers.
 */
@Composable
fun ValueHistoryRows(rows: List<ValueHistoryRow>) {
    // Read here, not inside the canvas: a DrawScope lambda is not composable
    // scope and cannot reach MaterialTheme at all.
    val good = MaterialTheme.colorScheme.tertiary
    val accent = MaterialTheme.colorScheme.primary
    Column(modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
        rows.forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val dot = if (row.good) good else accent
                Canvas(Modifier.size(6.dp)) {
                    drawCircle(dot, radius = size.minDimension / 2)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    row.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(row.amount, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.width(8.dp))
                Text(
                    row.on,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
