package eu.darken.amply.stats.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import eu.darken.amply.R
import eu.darken.amply.battery.core.BatteryReadout
import eu.darken.amply.battery.ui.BatteryEffect
import eu.darken.amply.battery.ui.chargePowerFallbackRes
import eu.darken.amply.common.compose.AmplyCard
import eu.darken.amply.common.compose.AmplyCardDefaults
import eu.darken.amply.common.compose.AmplyPreview
import eu.darken.amply.common.compose.PreviewWrapper
import eu.darken.amply.stats.core.ChargeCurvePoint
import eu.darken.amply.stats.core.ChargeSessionSummary
import eu.darken.amply.stats.core.ChargingType
import eu.darken.amply.stats.core.StatsPowerCalculator
import eu.darken.amply.stats.core.StatsSealReason

/**
 * One session's charge curve (percent / power / temperature over time) plus its numeric summary.
 * State-hoisted; a null [state] shows a spinner while the ViewModel resolves the selection, and a
 * resolved state without a summary means the session no longer exists (discarded or cleared) — a
 * notice, never an eternal spinner. An open session's curve/summary keep updating live.
 *
 * [readout] is the *live* battery reading, and only the caller can say whether it belongs to the
 * session being viewed — pass null for any session that isn't the one currently charging, or the
 * current charge's wattage would be attributed to someone else's history.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsSessionDetailScreen(
    state: StatsDetailState?,
    readout: BatteryReadout?,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.stats_detail_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (state == null) {
            Box(
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        val summary = state.summary
        if (summary == null) {
            Box(
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.stats_detail_missing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { CurveCard(state.curve) }
            item { SummaryCard(summary, readout) }
            if (summary.partial) {
                item {
                    Text(
                        stringResource(R.string.stats_detail_partial_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CurveCard(curve: List<ChargeCurvePoint>) {
    AmplyCard {
        Text(
            stringResource(R.string.stats_detail_curve_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        StatsCurveChart(curve = curve)
    }
}

@Composable
private fun SummaryCard(summary: ChargeSessionSummary, readout: BatteryReadout?) {
    val notReported = stringResource(R.string.battery_value_not_reported)
    AmplyCard(verticalArrangement = Arrangement.spacedBy(AmplyCardDefaults.ItemSpacing)) {
        DetailRow(stringResource(R.string.stats_detail_started), StatsFormat.dateTime(summary.startedAtWallMillis))
        summary.endedAtWallMillis?.let { ended ->
            DetailRow(stringResource(R.string.stats_detail_ended), StatsFormat.dateTime(ended))
        }
        DetailRow(stringResource(R.string.stats_detail_level), StatsFormat.percentRange(summary.startPercent, summary.endPercent))
        DetailRow(stringResource(R.string.stats_detail_duration), StatsFormat.duration(summary.durationMillis, durationUnits()) ?: notReported)
        DetailRow(stringResource(R.string.stats_detail_charging_type), stringResource(chargingTypeLabel(summary.chargingType)))
        // Live, and only for the still-open session the caller vouched for: a closed session's numbers
        // are all history, and a "now" row beside them would belong to a different charge.
        if (readout != null && summary.endedAtWallMillis == null) {
            DetailRow(
                stringResource(R.string.stats_detail_power_now),
                StatsFormat.power(StatsPowerCalculator.chargeMilliwatts(readout))
                    ?: stringResource(chargePowerFallbackRes(BatteryEffect.from(readout))),
            )
        }
        DetailRow(stringResource(R.string.stats_detail_avg_power), StatsFormat.power(summary.avgPowerMilliwatts) ?: notReported)
        DetailRow(stringResource(R.string.stats_detail_peak_power), StatsFormat.power(summary.peakPowerMilliwatts) ?: notReported)
        DetailRow(
            stringResource(R.string.stats_detail_temperature),
            StatsFormat.temperatureRange(summary.minTemperatureTenthsC, summary.maxTemperatureTenthsC) ?: notReported,
        )
        DetailRow(
            stringResource(R.string.stats_detail_limit_likely),
            stringResource(if (summary.limitHit) R.string.stats_value_yes else R.string.stats_value_no),
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        // Weighted + end-aligned so a long value (e.g. an absolute date) wraps instead of clipping.
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

private val previewCurve = (0..20).map { i ->
    ChargeCurvePoint(
        elapsedFromStartMillis = i * 180_000L,
        percent = (42 + i * 3).coerceAtMost(100),
        powerMilliwatts = (25_000 - i * 900).coerceAtLeast(1_500),
        temperatureTenthsC = 300 + i * 2,
    )
}

private val previewSummary = ChargeSessionSummary(
    id = 1,
    startedAtWallMillis = System.currentTimeMillis() - 3_600_000,
    endedAtWallMillis = System.currentTimeMillis(),
    durationMillis = 3_600_000,
    startPercent = 42,
    endPercent = 100,
    chargingType = ChargingType.AC,
    avgPowerMilliwatts = 12_000,
    peakPowerMilliwatts = 25_000,
    minTemperatureTenthsC = 300,
    avgTemperatureTenthsC = 320,
    maxTemperatureTenthsC = 340,
    limitHit = false,
    partial = false,
    fullReachedAtWallMillis = System.currentTimeMillis() - 60_000,
    sealReason = StatsSealReason.UNPLUGGED,
)

@AmplyPreview
@Composable
private fun StatsSessionDetailScreenPreview() = PreviewWrapper {
    StatsSessionDetailScreen(
        state = StatsDetailState(summary = previewSummary, curve = previewCurve),
        readout = null,
        onBack = {},
    )
}

@AmplyPreview
@Composable
private fun StatsSessionDetailScreenLivePreview() = PreviewWrapper {
    // The open session that is charging right now: only here does the summary carry a "Power now".
    StatsSessionDetailScreen(
        state = StatsDetailState(
            summary = previewSummary.copy(
                endedAtWallMillis = null,
                endPercent = 78,
                fullReachedAtWallMillis = null,
                sealReason = null,
            ),
            curve = previewCurve,
        ),
        readout = BatteryReadout(
            levelPercent = 78,
            status = android.os.BatteryManager.BATTERY_STATUS_CHARGING,
            plugged = android.os.BatteryManager.BATTERY_PLUGGED_AC,
            voltageMillivolts = 4_100,
            currentNowMicroamps = 2_050_000,
        ),
        onBack = {},
    )
}
