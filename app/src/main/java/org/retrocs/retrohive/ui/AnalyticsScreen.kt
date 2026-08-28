package org.retrocs.retrohive.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.*
import org.retrocs.retrohive.net.ApiClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(
    session: Session,
    onBack: () -> Unit,
    onSignedOut: () -> Unit,
) {
    var analytics by remember { mutableStateOf<AnalyticsData?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        scope.launch {
            try {
                analytics = withContext(Dispatchers.IO) { session.client()!!.analytics() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                problem = e.message ?: "That did not work."
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Analytics") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Default.ArrowBack, "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (problem != null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text(problem ?: "Unknown error", color = MaterialTheme.colorScheme.error)
            }
        } else if (analytics == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            val data = analytics!!
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                item {
                    TotalCards(data.totals, data.currency)
                }
                item {
                    Text(
                        "Inventory Growth",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                item {
                    LineChart(
                        data = data.inventory,
                        title = "Total Items Owned",
                        icon = Icons.Default.Inventory,
                        color = MaterialTheme.colorScheme.primary,
                        formatValue = { "Items: ${it.total}" },
                        formatXAxis = { it },
                    )
                }
                item {
                    Text(
                        "Collection Value",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                item {
                    LineChart(
                        data = data.value,
                        title = "Total Collection Value",
                        icon = Icons.Default.AttachMoney,
                        color = MaterialTheme.colorScheme.tertiary,
                        formatValue = { "Value: ${data.currency} ${String.format("%.2f", it.value)}" },
                        formatXAxis = { it },
                        isDualAxis = true,
                    )
                }
                item {
                    Text(
                        "Status Breakdown",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                item {
                    StackedBarChart(data.status, data.currency)
                }
            }
        }
    }
}

@Composable
fun TotalCards(totals: AnalyticsTotals, currency: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TotalCard("Total", "${totals.items}", Modifier.weight(1f))
        TotalCard("Owned", "${totals.owned}", Modifier.weight(1f))
        TotalCard("Wishlist", "${totals.wishlist}", Modifier.weight(1f))
        TotalCard("Sold", "${totals.sold}", Modifier.weight(1f))
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TotalCard(
            "Value",
            "$currency ${if (totals.total_value != null) String.format("%.0f", totals.total_value) else "—" }",
            Modifier.weight(1f),
        )
        TotalCard(
            "Spend",
            "$currency ${if (totals.total_spend != null) String.format("%.0f", totals.total_spend) else "—" }",
            Modifier.weight(1f),
        )
        Spacer(Modifier.weight(2f))
    }
}

@Composable
fun TotalCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun LineChart(
    data: List<TimeSeriesPoint>,
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    color: Color,
    formatValue: (TimeSeriesPoint) -> String,
    formatXAxis: (String) -> String,
    isDualAxis: Boolean = false,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, title, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            if (data.isEmpty()) {
                Text(
                    "No data yet. Add some items to see trends.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                CustomLineChart(data, formatValue, formatXAxis, isDualAxis)
            }
        }
    }
}

@Composable
fun CustomLineChart(
    data: List<TimeSeriesPoint>,
    formatValue: (TimeSeriesPoint) -> String,
    formatXAxis: (String) -> String,
    isDualAxis: Boolean = false,
) {
    val chartHeight = 200.dp
    val labelsWidth = 70.dp
    val axisHeight = 30.dp
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Column {
        Row {
            Spacer(Modifier.width(labelsWidth))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(chartHeight),
            ) {
                val drawWidth = size.width.toFloat()
                val drawHeight = size.height.toFloat()
                val padding = 10.dp.toPx().toFloat()

                val values = data.map { it.value }.takeIf { isDualAxis } ?: data.map { it.total.toDouble() }
                val maxVal = values.maxOrNull() ?: 1.0
                val scale = ValueHistoryScale(values)

                // Grid lines
                for (i in 0..3) {
                    val y = padding + i * (drawHeight - 2 * padding) / 3f
                    drawLine(
                        color = outlineVariant.copy(alpha = 0.4f),
                        start = Offset(padding, y),
                        end = Offset(drawWidth - padding, y),
                        strokeWidth = 1f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                    )
                }

                if (data.size < 2) return@Canvas

                // Line segments using drawLine
                val prevPoints = mutableListOf<Offset>()

                for ((i, point) in data.withIndex()) {
                    val x = padding + i * (drawWidth - 2 * padding) / (data.size - 1).coerceAtLeast(1)
                    val value = if (isDualAxis) point.value else point.total.toDouble()
                    val y = padding + scale.y(value, (drawHeight - 2 * padding).toFloat())
                    prevPoints.add(Offset(x, y))

                    if (i > 0) {
                        val prev = prevPoints[i - 1]
                        drawLine(
                            color = primaryColor,
                            start = prev,
                            end = Offset(x, y),
                            strokeWidth = 3f,
                        )
                    }
                }

                // Data points
                for (point in prevPoints) {
                    drawCircle(
                        color = primaryColor,
                        radius = 4f,
                        center = point,
                    )
                }
            }

            // Y-axis labels
            Column {
                for (i in 0..3) {
                    Text(
                        "–",
                        modifier = Modifier.width(labelsWidth).height(40.dp),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.End,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // X-axis labels
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(axisHeight),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (data.isNotEmpty()) {
                Text(
                    formatXAxis(data.first().month),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (data.size > 1) {
                Text(
                    formatXAxis(data.last().month),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun StackedBarChart(
    statusData: List<StatusTrendPoint>,
    currency: String,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "Items by Status Over Time",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))

            if (statusData.isEmpty()) {
                Text(
                    "No data yet. Add some items to see trends.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val chartHeight = 180.dp
                val labelsWidth = 70.dp
                val outlineVariant = MaterialTheme.colorScheme.outlineVariant
                val primary = MaterialTheme.colorScheme.primary
                val secondary = MaterialTheme.colorScheme.secondary
                val tertiary = MaterialTheme.colorScheme.tertiary

                Row {
                    Spacer(Modifier.width(labelsWidth))
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(chartHeight),
                    ) {
                        val dw: Float = size.width.toFloat()
                        val dh: Float = size.height.toFloat()
                        val bp: Float = 10.dp.toPx()
                        val bg: Float = 2.dp.toPx()
                        val bw: Float = (dw - 2f * bp) / statusData.size.coerceAtLeast(1)
                        val mcF: Float = (statusData.maxOfOrNull { it.owned + it.wishlist + it.sold } ?: 1).toFloat()

                        // Grid lines
                        for (i in 0..3) {
                            val fi = i.toFloat()
                            val gy = bp + fi * (dh - 2f * bp) / 3f
                            drawLine(
                                color = outlineVariant.copy(alpha = 0.4f),
                                start = Offset(bp, gy),
                                end = Offset(dw - bp, gy),
                                strokeWidth = 1f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                            )
                        }

                        val fullH: Float = dh - 2f * bp

                        for ((i, point) in statusData.withIndex()) {
                            val fi = i.toFloat()
                            val bx = bp + fi * bw

                            val of: Float = point.owned.toFloat() / mcF
                            val wf: Float = point.wishlist.toFloat() / mcF
                            val sf: Float = point.sold.toFloat() / mcF
                            val oh: Float = of * fullH
                            val wh: Float = wf * fullH
                            val sh: Float = sf * fullH
                            val base: Float = dh - bp
                            val oy: Float = base - oh
                            val wy: Float = base - oh - wh
                            val sy: Float = base - oh - wh - sh

                            drawRect(
                                color = primary,
                                topLeft = Offset(bx, oy),
                                size = Size(bw - bg, oh),
                            )

                            drawRect(
                                color = secondary,
                                topLeft = Offset(bx, wy),
                                size = Size(bw - bg, wh),
                            )

                            drawRect(
                                color = tertiary,
                                topLeft = Offset(bx, sy),
                                size = Size(bw - bg, sh),
                            )
                        }
                    }

                    // Y-axis labels
                    Column {
                        for (i in 0..3) {
                            Text(
                                "–",
                                modifier = Modifier.width(labelsWidth).height(40.dp),
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.End,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // X-axis labels
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (statusData.isNotEmpty()) {
                        Text(
                            statusData.first().month,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (statusData.size > 1) {
                        Text(
                            statusData.last().month,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Legend
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    LegendItem("Owned", MaterialTheme.colorScheme.primary)
                    LegendItem("Wishlist", MaterialTheme.colorScheme.secondary)
                    LegendItem("Sold", MaterialTheme.colorScheme.tertiary)
                }
            }
        }
    }
}

@Composable
fun LegendItem(label: String, color: Color) {
    Row(
        modifier = Modifier.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .background(color, RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
