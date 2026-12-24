package dev.averyn.android

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.averyn.client.FinishedSummary
import dev.averyn.client.UnitFormat
import dev.averyn.client.formatDuration
import dev.averyn.client.routeDrawing
import dev.averyn.domain.Sport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date

/**
 * The share card (TDD-0015 U4, S43): an image made on the phone and shown before it is shared by the user's tap. The
 * route has the private zones cut and is a plain shape; the user can put it on the map of their server, or leave it
 * out. The map starts off: it needs the network and names the place. The heart rate is never on the card, as on every
 * page other people see, and the date has no time of day.
 */
@Composable
internal fun ShareCardDialog(
    summary: FinishedSummary,
    format: UnitFormat,
    mapStyleUrl: String?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var withRoute by rememberSaveable { mutableStateOf(true) }
    var withMap by rememberSaveable { mutableStateOf(false) }
    var map by remember(summary) { mutableStateOf<Bitmap?>(null) }
    var mapFailed by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val hasRoute = summary.route != null
    val drawing = withRoute && withMap && map == null

    LaunchedEffect(drawing) {
        val track = summary.route
        if (!drawing || track == null || mapStyleUrl == null) return@LaunchedEffect
        mapFailed = false
        map = trackMapPicture(context, track, mapStyleUrl, ROUTE_WIDTH, ROUTE_HEIGHT)
        if (map == null) {
            mapFailed = true
            withMap = false
        }
    }

    val sport = sportName(summary.sport)
    val date = DateFormat.getDateInstance(DateFormat.LONG).format(Date(summary.startedAtMs))
    val numbers = cardNumbers(summary, format)
    val card =
        remember(summary, numbers, withRoute, withMap, map) {
            drawCard(
                "$sport · $date",
                numbers,
                if (withRoute) summary.routeLines else emptyList(),
                map.takeIf { withRoute && withMap },
            )
        }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.card_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Image(
                    card.asImageBitmap(),
                    contentDescription = (listOf(sport, date) + numbers).joinToString(", "),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                )
                if (hasRoute) {
                    Choice(stringResource(R.string.card_with_route), withRoute) { withRoute = it }
                    Choice(
                        stringResource(R.string.card_with_map),
                        withRoute && withMap,
                        enabled = withRoute && mapStyleUrl != null,
                    ) { withMap = it }
                    if (mapStyleUrl == null) Text(stringResource(R.string.card_map_needs_server))
                    if (drawing) Text(stringResource(R.string.card_map_loading))
                    if (mapFailed) Text(stringResource(R.string.card_map_failed))
                }
                if (withRoute && hasRoute) {
                    Text(
                        stringResource(
                            if (summary.routeHidden) R.string.summary_route_hidden else R.string.card_whole_route,
                        ),
                    )
                }
                if (failed) Text(stringResource(R.string.card_failed))
            }
        },
        confirmButton = {
            TextButton(enabled = !drawing, onClick = {
                scope.launch {
                    failed = !shareCard(context, card)
                    if (!failed) onClose()
                }
            }) { Text(stringResource(R.string.card_share)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A checkbox with its text: the whole row answers the tap, and a screen reader reads one thing. */
@Composable
private fun Choice(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.padding(start = 8.dp))
    }
}

/** The numbers of the card: the distance first, then the moving time and the pace (the speed for a ride). */
internal fun cardNumbers(
    summary: FinishedSummary,
    format: UnitFormat,
): List<String> {
    val rate =
        if (summary.sport == Sport.RIDE) {
            if (summary.movingMs > 0) format.speed(summary.distanceM * 1000 / summary.movingMs) else null
        } else {
            summary.paceSecPerKm?.let { format.pace(it) }
        }
    return listOfNotNull(format.distance(summary.distanceM), formatDuration(summary.movingMs), rate)
}

private const val CARD_WIDTH = 1080
private const val CARD_HEIGHT = 1350
private const val MARGIN = 80f

/** The box of the route, under the numbers and above the name of the app. */
private const val ROUTE_TOP = 500f
private const val ROUTE_WIDTH = CARD_WIDTH - 160
private const val ROUTE_HEIGHT = CARD_HEIGHT - 670

private fun drawCard(
    heading: String,
    numbers: List<String>,
    route: List<List<List<Double>>>,
    map: Bitmap?,
): Bitmap {
    val bitmap = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.WHITE)
    val inner = CARD_WIDTH - 2 * MARGIN

    fun text(
        value: String,
        baseline: Float,
        size: Float,
        bold: Boolean = false,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.BLACK
        paint.textSize = size
        if (bold) paint.typeface = Typeface.DEFAULT_BOLD
        // A long value gets smaller instead of leaving the card.
        val width = paint.measureText(value)
        if (width > inner) paint.textSize = size * inner / width
        canvas.drawText(value, MARGIN, baseline, paint)
    }

    text(heading, 130f, 48f)
    text(numbers.first(), 320f, 170f, bold = true)
    text(numbers.drop(1).joinToString(" · "), 420f, 68f)

    if (map != null) {
        canvas.drawBitmap(map, MARGIN, ROUTE_TOP, null)
    } else {
        val line = Paint(Paint.ANTI_ALIAS_FLAG)
        line.color = Color.BLACK
        line.style = Paint.Style.STROKE
        line.strokeWidth = 10f
        line.strokeJoin = Paint.Join.ROUND
        line.strokeCap = Paint.Cap.ROUND
        val path = Path()
        routeDrawing(route, ROUTE_WIDTH.toFloat(), ROUTE_HEIGHT.toFloat()).forEach { points ->
            points.forEachIndexed { i, (x, y) ->
                if (i == 0) path.moveTo(MARGIN + x, ROUTE_TOP + y) else path.lineTo(MARGIN + x, ROUTE_TOP + y)
            }
        }
        canvas.drawPath(path, line)
    }
    text("Averyn", CARD_HEIGHT - 70f, 48f, bold = true)
    return bitmap
}

/** Writes the card in the cache and opens the system's share sheet; false when it could not be written. */
private suspend fun shareCard(
    context: Context,
    card: Bitmap,
): Boolean {
    val file =
        withContext(Dispatchers.IO) {
            try {
                val file = File(context.cacheDir, "share/averyn.png")
                file.parentFile?.mkdirs()
                file.outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
                file
            } catch (_: IOException) {
                null
            }
        } ?: return false
    shareFile(context, file, "image/png")
    return true
}

/** Lends [file], which must be in the `share` folder of the cache (share_paths.xml), to the app the user picks. */
internal fun shareFile(
    context: Context,
    file: File,
    mimeType: String,
) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri) // the read grant follows the clip data through the chooser
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    context.startActivity(Intent.createChooser(send, null))
}
