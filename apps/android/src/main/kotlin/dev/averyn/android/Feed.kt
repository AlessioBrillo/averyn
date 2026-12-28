package dev.averyn.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.averyn.api.FeedItem
import dev.averyn.client.DayPart
import dev.averyn.client.UnitFormat
import dev.averyn.client.formatDuration
import dev.averyn.client.routeDrawing
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date

/** The feed section of the People tab (TDD-0019): the account's activities and those of the people it follows, newest first. */
@Composable
internal fun FeedScreen(app: AverynApplication) {
    var viewing by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!app.auth.isSignedIn) {
            Text(stringResource(R.string.social_sign_in))
            return@Column
        }
        val target = viewing
        if (target != null) {
            UserPageView(app, target, onBack = { viewing = null })
        } else {
            FeedList(app, open = { viewing = it })
        }
    }
}

@Composable
private fun FeedList(
    app: AverynApplication,
    open: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<FeedItem>?>(null) }
    var next by remember { mutableStateOf<String?>(null) }
    var me by remember { mutableStateOf<String?>(null) }
    var alone by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf<String?>(null) }
    val format = remember(app.units) { UnitFormat(app.units) }

    suspend fun load(cursor: String?) {
        val page = app.signed { feed(it, cursor) }?.value
        failed = page == null
        if (page == null) return
        items = if (cursor == null) page.items else items.orEmpty() + page.items
        next = page.nextCursor
    }

    LaunchedEffect(Unit) {
        load(null)
        me = app.signed { publicProfile(it) }?.value?.id
        // Only a list that was read can say "you follow nobody".
        me?.let { id -> alone = app.signed { following(it, id) }?.value?.isEmpty() == true }
    }

    if (failed) {
        Text(stringResource(R.string.social_failed))
        TextButton(onClick = { scope.launch { load(if (items == null) null else next) } }) {
            Text(stringResource(R.string.social_retry))
        }
    }
    if (alone) {
        Text(stringResource(R.string.feed_follow_someone))
        HandleSearch(app, open)
    }
    if (items?.isEmpty() == true) Text(stringResource(R.string.social_nothing))
    items.orEmpty().forEach { item ->
        val activity = item.activity
        val owner = item.owner
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AvatarImage(app, owner.id, owner.hasAvatar)
            TextButton(onClick = { open(owner.handle?.let { "u:$it" } ?: "id:${owner.id}") }) {
                Text(owner.displayName ?: owner.handle?.let { "@$it" } ?: stringResource(R.string.social_someone))
            }
        }
        Text(
            activity.title ?: defaultTitle(activity.sport, activity.startedAt),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(DateFormat.getDateTimeInstance().format(Date.from(Instant.parse(activity.startedAt))))
        activity.description?.let { Text(it) }
        Text(
            listOfNotNull(
                format.distance(activity.distanceM),
                formatDuration(activity.movingMs),
                activity.paceSecPerKm?.let { format.pace(it) },
            ).joinToString(" — "),
        )
        RouteDrawing(item.line)
        if (me != null && owner.id != me) {
            TextButton(onClick = { reporting = activity.id }) { Text(stringResource(R.string.social_report)) }
        }
        if (reporting == activity.id) {
            key(activity.id) { ReportForm(app, owner.id, activity.id, onDone = { reporting = null }) }
        }
    }
    next?.let { cursor ->
        Button(onClick = { scope.launch { load(cursor) } }) { Text(stringResource(R.string.social_load_more)) }
    }
}

@Composable
internal fun RouteDrawing(
    line: List<List<List<Double>>>,
    modifier: Modifier = Modifier.width(120.dp).height(80.dp),
) {
    if (line.isEmpty()) return
    val color = LocalContentColor.current
    Canvas(modifier) {
        val path = Path()
        routeDrawing(line, size.width, size.height).forEach { points ->
            points.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        }
        drawPath(path, color = color, style = Stroke(width = 2.dp.toPx()))
    }
}

/** The title shown when the owner wrote none (F6): in the viewer's language and time zone, never stored. */
@Composable
internal fun defaultTitle(
    sport: String,
    startedAt: String,
): String {
    val name =
        when (sport) {
            "RUN" -> stringResource(R.string.sport_run)
            "RIDE" -> stringResource(R.string.sport_ride)
            "WALK" -> stringResource(R.string.sport_walk)
            "INDOOR" -> stringResource(R.string.sport_indoor)
            "HIKE" -> stringResource(R.string.sport_hike)
            else -> sport
        }
    val part =
        when (DayPart.of(Instant.parse(startedAt).atZone(ZoneId.systemDefault()).hour)) {
            DayPart.MORNING -> R.string.day_morning
            DayPart.AFTERNOON -> R.string.day_afternoon
            DayPart.EVENING -> R.string.day_evening
            DayPart.NIGHT -> R.string.day_night
        }
    return "$name · ${stringResource(part)}"
}
