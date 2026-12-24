package dev.averyn.android

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.averyn.client.CivilDate
import dev.averyn.client.HistorySnapshot
import dev.averyn.client.PeriodTotals
import dev.averyn.client.ProgressPeriod
import dev.averyn.client.UnitFormat
import dev.averyn.client.activityDays
import dev.averyn.client.formatDuration
import dev.averyn.client.progressTotals
import dev.averyn.client.recentPeriods
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.TimeZone

/**
 * The Progress tab (TDD-0015 U5): the totals by week or month and the days of a calendar, computed on the phone. With
 * no account it counts the activities of this phone.
 */
@Composable
internal fun ProgressScreen(app: AverynApplication) {
    var history by remember { mutableStateOf<HistorySnapshot?>(null) }
    var period by rememberSaveable { mutableStateOf(ProgressPeriod.WEEK) }

    LaunchedEffect(Unit) {
        val repository = app.history()
        history = repository.loadCached()
        app.units = repository.cachedUnits()
        // Every page, not only the first: the totals would be too small.
        val token = runCatching { app.auth.freshAccessToken() }.getOrNull()
        if (token != null) history = repository.refreshAll(token)
    }

    val shown = history ?: return
    val format = UnitFormat(app.units)
    val offsetMsAt = { atMs: Long -> TimeZone.getDefault().getOffset(atMs).toLong() }
    val periods =
        remember(shown, period) {
            recentPeriods(
                progressTotals(shown.items, period, offsetMsAt),
                period,
                System.currentTimeMillis(),
                offsetMsAt,
            )
        }
    val days = remember(shown) { activityDays(shown.items, offsetMsAt) }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = period == ProgressPeriod.WEEK,
                onClick = { period = ProgressPeriod.WEEK },
                label = { Text(stringResource(R.string.progress_weeks)) },
            )
            FilterChip(
                selected = period == ProgressPeriod.MONTH,
                onClick = { period = ProgressPeriod.MONTH },
                label = { Text(stringResource(R.string.progress_months)) },
            )
        }
        if (app.auth.isSignedIn && (shown.fromCache || shown.nextCursor != null)) {
            Text(stringResource(R.string.progress_partial))
        }
        CurrentPeriod(periods.last(), period, format)
        DistanceBars(periods)
        periods.reversed().forEach { PeriodRow(it, period, format) }
        ActiveDays(days)
    }
}

@Composable
private fun CurrentPeriod(
    totals: PeriodTotals,
    period: ProgressPeriod,
    format: UnitFormat,
) {
    Text(
        stringResource(
            if (period == ProgressPeriod.WEEK) R.string.progress_this_week else R.string.progress_this_month,
        ),
    )
    Text(format.distance(totals.distanceM), style = MaterialTheme.typography.displayLarge)
    Text(countAndTime(totals))
}

@Composable
private fun countAndTime(totals: PeriodTotals): String =
    pluralStringResource(R.plurals.progress_activities, totals.activities, totals.activities) +
        " · " + formatDuration(totals.movingMs)

/** One bar per period, on a baseline. The rows under it hold every number, for a screen reader and for the exact value. */
@Composable
private fun DistanceBars(periods: List<PeriodTotals>) {
    val current = MaterialTheme.colorScheme.primary
    val past = MaterialTheme.colorScheme.tertiary
    val baseline = MaterialTheme.colorScheme.outlineVariant
    val description = stringResource(R.string.progress_chart)
    val heights = barHeights(periods.map { it.distanceM })
    Canvas(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = description }) {
        val slot = size.width / heights.size
        val width = minOf(slot - 2.dp.toPx(), 24.dp.toPx())
        val corner = CornerRadius(4.dp.toPx())
        heights.forEachIndexed { index, part ->
            if (part > 0f) {
                val height = maxOf(part * size.height, 2.dp.toPx())
                val left = slot * index + (slot - width) / 2
                val rect = Rect(Offset(left, size.height - height), Size(width, height))
                val shape = RoundRect(rect, topLeft = corner, topRight = corner)
                drawPath(Path().apply { addRoundRect(shape) }, if (index == heights.lastIndex) current else past)
            }
        }
        drawLine(baseline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
    }
}

/** The bars as parts of the highest one, from zero; all zero when nothing was done. */
internal fun barHeights(values: List<Double>): List<Float> {
    val highest = values.maxOrNull() ?: 0.0
    return values.map { if (highest > 0.0) (it / highest).toFloat() else 0f }
}

@Composable
private fun PeriodRow(
    totals: PeriodTotals,
    period: ProgressPeriod,
    format: UnitFormat,
) {
    val label = localized(if (period == ProgressPeriod.WEEK) "dMMM" else "MMMy").format(totals.start.toLocalDate())
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(label)
            Text(countAndTime(totals), style = MaterialTheme.typography.bodySmall)
        }
        Text(format.distance(totals.distanceM))
    }
}

/** A month with the active days marked: a filled circle for the eye, a word for the screen reader. */
@Composable
private fun ActiveDays(days: Map<CivilDate, Int>) {
    val current = YearMonth.now()
    var monthsBack by rememberSaveable { mutableStateOf(0L) }
    val month = current.minusMonths(monthsBack)
    val dayLabel = localized("dMMMM")
    val colors = MaterialTheme.colorScheme

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(localized("MMMMy").format(month.atDay(1)), Modifier.weight(1f))
        val previous = stringResource(R.string.progress_previous_month)
        val next = stringResource(R.string.progress_next_month)
        TextButton(onClick = { monthsBack++ }) {
            Text("‹", Modifier.clearAndSetSemantics { contentDescription = previous })
        }
        TextButton(onClick = { monthsBack-- }, enabled = monthsBack > 0) {
            Text("›", Modifier.clearAndSetSemantics { contentDescription = next })
        }
    }
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        DayOfWeek.entries.forEach {
            Text(
                it.getDisplayName(TextStyle.NARROW, appLocale()),
                Modifier.weight(1f),
                textAlign = TextAlign.Center,
            )
        }
    }
    monthWeeks(month).forEach { week ->
        Row(Modifier.fillMaxWidth()) {
            week.forEach { day ->
                Box(Modifier.weight(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                    if (day != null) {
                        val active = CivilDate(day.year, day.monthValue, day.dayOfMonth) in days
                        val spoken = stringResource(R.string.progress_active_day, dayLabel.format(day))
                        Text(
                            day.dayOfMonth.toString(),
                            color = if (active) colors.onPrimary else colors.onSurface,
                            modifier =
                                if (active) {
                                    Modifier
                                        .background(colors.primary, CircleShape)
                                        .padding(8.dp)
                                        .clearAndSetSemantics { contentDescription = spoken }
                                } else {
                                    Modifier.padding(8.dp).clearAndSetSemantics {}
                                },
                        )
                    }
                }
            }
        }
    }
}

/** The days of a month in rows of seven, Monday first; null where the row belongs to another month. */
internal fun monthWeeks(month: YearMonth): List<List<LocalDate?>> {
    val before = List<LocalDate?>(month.atDay(1).dayOfWeek.value - 1) { null }
    val all = before + (1..month.lengthOfMonth()).map { month.atDay(it) }
    return all.chunked(7) { week -> week + List(7 - week.size) { null } }
}

private fun CivilDate.toLocalDate(): LocalDate = LocalDate.of(year, month, day)

@Composable
private fun appLocale(): Locale = LocalConfiguration.current.locales[0]

/** A date written in the order of the user's language, from a skeleton of its fields. */
@Composable
private fun localized(skeleton: String): DateTimeFormatter {
    val locale = appLocale()
    return remember(skeleton, locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }
}
