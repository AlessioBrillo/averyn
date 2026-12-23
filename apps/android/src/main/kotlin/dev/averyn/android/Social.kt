package dev.averyn.android

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.averyn.api.ActivityDetails
import dev.averyn.api.ActivitySummary
import dev.averyn.api.FollowActions
import dev.averyn.api.PublicActivity
import dev.averyn.api.Relations
import dev.averyn.api.ReportRequest
import dev.averyn.api.SocialProfile
import dev.averyn.api.UserCard
import dev.averyn.api.UserRef
import dev.averyn.api.Visibilities
import dev.averyn.client.ApiFailureKind
import dev.averyn.client.ApiResult
import dev.averyn.client.AverynClient
import dev.averyn.client.UnitFormat
import dev.averyn.client.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** The longest side of an avatar before it goes up: the server re-encodes it to 256 px anyway (TDD-0018 F9). */
private const val AVATAR_UPLOAD_PX = 1024
private const val AVATAR_JPEG_QUALITY = 85

/** A call with a fresh token; null when there is no session (the screens then say to sign in). */
internal suspend fun <T> AverynApplication.signed(call: suspend AverynClient.(String) -> ApiResult<T>): ApiResult<T>? {
    val token = runCatching { auth.freshAccessToken() }.getOrNull() ?: return null
    return social().call(token)
}

/** The picture the user chose, scaled down and re-encoded as a JPEG (so no metadata leaves the phone), or null. */
private fun avatarJpeg(
    context: Context,
    uri: Uri,
): ByteArray? =
    runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > AVATAR_UPLOAD_PX || bounds.outHeight / sample > AVATAR_UPLOAD_PX) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        bitmap?.let {
            ByteArrayOutputStream()
                .also { out ->
                    it.compress(Bitmap.CompressFormat.JPEG, AVATAR_JPEG_QUALITY, out)
                }.toByteArray()
        }
    }.getOrNull()

@Composable
internal fun AvatarImage(
    app: AverynApplication,
    userId: String,
    present: Boolean,
    version: Any? = null,
) {
    if (!present) return
    val bitmap by produceState<ImageBitmap?>(null, userId, version) {
        value =
            app.signed { avatar(it, userId) }?.value?.let { bytes ->
                withContext(
                    Dispatchers.Default,
                ) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
            }
    }
    bitmap?.let {
        Image(
            bitmap = it,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(48.dp).clip(CircleShape),
        )
    }
}

/** The outcome of a call whose value does not matter. */
private fun ApiResult<*>.asUnit(): ApiResult<Unit> =
    ApiResult(
        value =
            if (failure ==
                null
            ) {
                Unit
            } else {
                null
            },
        failure = failure,
    )

private fun targetOf(user: UserRef): String = user.handle?.let { "u:$it" } ?: "id:${user.id}"

/** The second section of the People tab (TDD-0018 S1): the public profile, a search by exact handle and the people around the account. */
@Composable
internal fun PeopleScreen(
    app: AverynApplication,
    onPending: (Int) -> Unit,
) {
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
            PeopleHome(app, onPending, open = { viewing = it })
        }
    }
}

@Composable
private fun PeopleHome(
    app: AverynApplication,
    onPending: (Int) -> Unit,
    open: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf<SocialProfile?>(null) }
    var requests by remember { mutableStateOf<List<UserRef>>(emptyList()) }
    var followers by remember { mutableStateOf<List<UserRef>>(emptyList()) }
    var following by remember { mutableStateOf<List<UserRef>>(emptyList()) }
    var blocked by remember { mutableStateOf<List<UserRef>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var avatarVersion by remember { mutableStateOf(0) }
    var loadFailed by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.social_failed)
    val avatarFailed = stringResource(R.string.social_avatar_failed)

    suspend fun load() {
        var ok = true

        // What could not be read stays as it was: an empty list would read as "nobody is blocked".
        suspend fun <T> read(call: suspend AverynClient.(String) -> ApiResult<T>): T? =
            app.signed(call)?.value.also { if (it == null) ok = false }
        val mine = read { publicProfile(it) }
        if (mine != null) profile = mine
        read { followRequests(it) }?.let {
            requests = it.items
            onPending(it.count)
        }
        mine?.id?.let { id ->
            read { followers(it, id) }?.let { followers = it }
            read { following(it, id) }?.let { following = it }
        }
        read { blocks(it) }?.let { blocked = it }
        loadFailed = !ok
    }

    LaunchedEffect(Unit) { load() }

    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val bytes = withContext(Dispatchers.IO) { avatarJpeg(context, uri) }
                val saved = bytes?.let { app.signed { uploadAvatar(it, bytes) } }?.value
                if (saved == null) {
                    message = avatarFailed
                } else {
                    profile = saved
                    avatarVersion++
                }
            }
        }

    fun act(call: suspend AverynClient.(String) -> ApiResult<Unit>) {
        scope.launch {
            val result = app.signed(call)
            message = if (result?.isSuccess == true) null else failed
            load()
        }
    }

    if (loadFailed) {
        Text(failed)
        TextButton(onClick = { scope.launch { load() } }) { Text(stringResource(R.string.social_retry)) }
    }
    profile?.let { mine ->
        ProfileEditor(
            app = app,
            initial = mine,
            avatarVersion = avatarVersion,
            onSaved = { profile = it },
            onPickAvatar = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onRemoveAvatar = {
                scope.launch {
                    app.signed { deleteAvatar(it) }
                    load()
                    avatarVersion++
                }
            },
        )
    }

    HandleSearch(app, open)
    message?.let { Text(it) }

    Text(stringResource(R.string.social_requests))
    if (requests.isEmpty()) Text(stringResource(R.string.social_none))
    requests.forEach { user ->
        UserRow(app, user, open = { open(targetOf(user)) }) {
            TextButton(
                onClick = { act { acceptFollower(it, user.id) } },
            ) { Text(stringResource(R.string.social_accept)) }
            TextButton(
                onClick = { act { declineFollower(it, user.id) } },
            ) { Text(stringResource(R.string.social_decline)) }
        }
    }
    Text(stringResource(R.string.social_followers))
    followers.forEach { user ->
        UserRow(app, user, open = { open(targetOf(user)) }) {
            TextButton(
                onClick = { act { removeFollower(it, user.id) } },
            ) { Text(stringResource(R.string.social_remove)) }
        }
    }
    Text(stringResource(R.string.social_following))
    following.forEach { user -> UserRow(app, user, open = { open(targetOf(user)) }) }
    Text(stringResource(R.string.social_blocked))
    blocked.forEach { user ->
        UserRow(app, user, open = { open(targetOf(user)) }) {
            TextButton(onClick = { act { unblock(it, user.id) } }) { Text(stringResource(R.string.social_unblock)) }
        }
    }
}

/** Opens the page of a person by exact handle. No suggestions: nothing is profiled (ADR-0036). */
@Composable
internal fun HandleSearch(
    app: AverynApplication,
    open: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.social_failed)
    val notFound = stringResource(R.string.social_not_found)
    val typeHandle = stringResource(R.string.social_type_handle)
    Text(stringResource(R.string.social_find))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("@name") },
        )
        Button(onClick = {
            scope.launch {
                val result = app.signed { userByHandle(it, query) }
                val card = result?.value
                when {
                    card != null -> open("u:${card.handle ?: query.trim().removePrefix("@").lowercase()}")
                    result?.failure?.kind == ApiFailureKind.NOT_FOUND ->
                        message = if (query.isBlank()) typeHandle else notFound
                    else -> message = failed
                }
            }
        }) { Text(stringResource(R.string.social_open)) }
    }
    message?.let { Text(it) }
}

@Composable
private fun UserRow(
    app: AverynApplication,
    user: UserRef,
    open: () -> Unit,
    actions: @Composable () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AvatarImage(app, user.id, user.hasAvatar)
        TextButton(onClick = open) {
            Text(user.displayName ?: user.handle?.let { "@$it" } ?: stringResource(R.string.social_someone))
        }
        actions()
    }
}

@Composable
private fun ProfileEditor(
    app: AverynApplication,
    initial: SocialProfile,
    avatarVersion: Int,
    onSaved: (SocialProfile) -> Unit,
    onPickAvatar: () -> Unit,
    onRemoveAvatar: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var handle by remember(initial) { mutableStateOf(initial.handle.orEmpty()) }
    var name by remember(initial) { mutableStateOf(initial.displayName.orEmpty()) }
    var bio by remember(initial) { mutableStateOf(initial.bio.orEmpty()) }
    var sport by remember(initial) { mutableStateOf(initial.sport.orEmpty()) }
    var isPrivate by remember(initial) { mutableStateOf(initial.profilePrivate) }
    var age by remember(initial) { mutableStateOf(initial.ageConfirmed) }
    var visibility by remember(initial) { mutableStateOf(initial.defaultVisibility) }
    var message by remember { mutableStateOf<String?>(null) }
    val taken = stringResource(R.string.social_handle_taken)
    val refused = stringResource(R.string.social_refused)
    val failed = stringResource(R.string.social_failed)
    val saved = stringResource(R.string.social_saved)

    val clean = handle.trim().removePrefix("@").lowercase()
    // An empty handle removes it.
    val candidate = initial.copy(handle = clean, ageConfirmed = age)
    val problem = candidate.problem()
    val needsAge = (clean.isNotEmpty() || visibility != Visibilities.PRIVATE) && !age

    Text(stringResource(R.string.social_profile_title))
    Text(stringResource(R.string.social_intro))
    initial.id?.let { AvatarImage(app, it, initial.hasAvatar, avatarVersion) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onPickAvatar) { Text(stringResource(R.string.social_pick_avatar)) }
        if (initial.hasAvatar) {
            TextButton(
                onClick = onRemoveAvatar,
            ) { Text(stringResource(R.string.social_remove_avatar)) }
        }
    }
    OutlinedTextField(
        value = handle,
        onValueChange = { handle = it },
        label = { Text(stringResource(R.string.social_handle)) },
        singleLine = true,
    )
    if (clean.isNotEmpty() && problem != null && !needsAge) {
        Text(
            if (clean in SocialProfile.RESERVED_HANDLES) {
                stringResource(R.string.social_handle_reserved)
            } else {
                stringResource(R.string.social_handle_format)
            },
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = age, onCheckedChange = { age = it })
        Text(stringResource(R.string.social_age))
    }
    if (needsAge) Text(stringResource(R.string.social_age_needed))
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(SocialProfile.MAX_NAME) },
        label = { Text(stringResource(R.string.social_name)) },
        singleLine = true,
    )
    OutlinedTextField(
        value = bio,
        onValueChange = { bio = it.take(SocialProfile.MAX_BIO) },
        label = { Text(stringResource(R.string.social_bio)) },
    )
    OutlinedTextField(
        value = sport,
        onValueChange = { sport = it.take(SocialProfile.MAX_SPORT) },
        label = { Text(stringResource(R.string.social_sport)) },
        singleLine = true,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = isPrivate, onCheckedChange = { isPrivate = it })
        Text(stringResource(R.string.social_private_profile))
    }
    Text(stringResource(R.string.social_default_visibility))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Visibilities.PRIVATE to R.string.vis_private,
            Visibilities.FOLLOWERS to R.string.vis_followers,
            Visibilities.PUBLIC to R.string.vis_public,
        ).forEach { (value, label) ->
            FilterChip(
                selected = visibility == value,
                onClick = { visibility = value },
                label = { Text(stringResource(label)) },
            )
        }
    }
    Button(
        enabled = problem == null && !needsAge,
        onClick = {
            scope.launch {
                val body =
                    candidate.copy(
                        displayName = name.trim().ifEmpty { null },
                        bio = bio.trim().ifEmpty { null },
                        sport = sport.trim().ifEmpty { null },
                        profilePrivate = isPrivate,
                        defaultVisibility = visibility,
                    )
                val result = app.signed { savePublicProfile(it, body) }
                val value = result?.value
                if (value != null) {
                    onSaved(value)
                    message = saved
                } else {
                    message =
                        when (result?.failure?.status) {
                            409 -> taken
                            422 -> refused
                            else -> failed
                        }
                }
            }
        },
    ) { Text(stringResource(R.string.social_save)) }
    message?.let { Text(it) }
    initial.handle?.let { own ->
        TextButton(onClick = { shareText(context, "${app.auth.serverUrl.orEmpty().trimEnd('/')}/u/$own") }) {
            Text(stringResource(R.string.social_share_page))
        }
    }
}

private fun shareText(
    context: Context,
    text: String,
) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    context.startActivity(Intent.createChooser(send, null))
}

/** Someone else's page: the card as the server lets this viewer see it, their activities and the report form. */
@Composable
internal fun UserPageView(
    app: AverynApplication,
    target: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var card by remember(target) { mutableStateOf<UserCard?>(null) }
    var items by remember(target) { mutableStateOf<List<PublicActivity>>(emptyList()) }
    var next by remember(target) { mutableStateOf<String?>(null) }
    var message by remember(target) { mutableStateOf<String?>(null) }
    var reporting by remember(target) { mutableStateOf<ReportTarget?>(null) }
    val format = remember(app.units) { UnitFormat(app.units) }
    val missing = stringResource(R.string.social_page_missing)
    val failed = stringResource(R.string.social_failed)
    val ageRequired = stringResource(R.string.social_age_required)

    suspend fun load() {
        val result =
            if (target.startsWith("u:")) {
                app.signed { userByHandle(it, target.removePrefix("u:")) }
            } else {
                app.signed { userCard(it, target.removePrefix("id:")) }
            }
        val loaded = result?.value
        card = loaded
        if (loaded == null) {
            // Hidden and missing look the same on purpose (TDD-0018 F3): one message for both.
            message = if (result?.failure?.kind == ApiFailureKind.NOT_FOUND) missing else failed
            return
        }
        if (loaded.relation == Relations.BLOCKED) {
            items = emptyList()
            next = null
        } else {
            app.signed { userActivities(it, loaded.id) }?.value?.let {
                items = it.items
                next = it.nextCursor
            }
        }
    }

    LaunchedEffect(target) { load() }

    fun act(call: suspend AverynClient.(String) -> ApiResult<Unit>) {
        scope.launch {
            val result = app.signed(call)
            message =
                when {
                    result?.isSuccess == true -> null
                    result?.failure?.status == 403 -> ageRequired
                    else -> failed
                }
            load()
        }
    }

    TextButton(onClick = onBack) { Text(stringResource(R.string.social_back)) }
    val shown = card
    if (shown == null) {
        message?.let { Text(it) }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AvatarImage(app, shown.id, shown.hasAvatar)
        Text(shown.displayName ?: shown.handle?.let { "@$it" } ?: stringResource(R.string.social_someone))
    }
    if (shown.displayName != null && shown.handle != null) Text("@${shown.handle}")
    shown.sport?.let { Text(it) }
    shown.bio?.let { Text(it) }
    message?.let { Text(it) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (FollowActions.forRelation(shown.relation)) {
            FollowActions.FOLLOW ->
                Button(onClick = {
                    act { follow(it, shown.id).asUnit() }
                }) { Text(stringResource(R.string.social_follow)) }
            FollowActions.CANCEL ->
                Button(
                    onClick = { act { unfollow(it, shown.id) } },
                ) { Text(stringResource(R.string.social_cancel_request)) }
            FollowActions.UNFOLLOW ->
                Button(onClick = { act { unfollow(it, shown.id) } }) { Text(stringResource(R.string.social_unfollow)) }
        }
        if (shown.relation == Relations.BLOCKED) {
            TextButton(onClick = { act { unblock(it, shown.id) } }) { Text(stringResource(R.string.social_unblock)) }
        } else if (shown.relation != Relations.SELF) {
            TextButton(onClick = { act { block(it, shown.id) } }) { Text(stringResource(R.string.social_block)) }
        }
        if (shown.relation != Relations.SELF) {
            TextButton(onClick = { reporting = ReportTarget(null) }) { Text(stringResource(R.string.social_report)) }
        }
    }
    reporting?.let {
        // Keyed by the target: a "sent" of one report must not show on the next.
        key(it) { ReportForm(app, shown.id, it.activityId, onDone = { reporting = null }) }
    }
    if (shown.restricted) Text(stringResource(R.string.social_restricted))
    if (shown.relation != Relations.BLOCKED) {
        Text(stringResource(R.string.social_activities))
        if (items.isEmpty()) Text(stringResource(R.string.social_nothing))
        items.forEach { activity ->
            Column(Modifier.fillMaxWidth()) {
                activity.title?.let { Text(it) }
                Text("${format.distance(activity.distanceM)} — ${formatDuration(activity.movingMs)}")
                activity.paceSecPerKm?.let { Text(format.pace(it)) }
                if (shown.relation != Relations.SELF) {
                    TextButton(
                        onClick = { reporting = ReportTarget(activity.id) },
                    ) { Text(stringResource(R.string.social_report)) }
                }
            }
        }
        next?.let { cursor ->
            Button(onClick = {
                scope.launch {
                    app.signed { userActivities(it, shown.id, cursor) }?.value?.let {
                        items = items + it.items
                        next = it.nextCursor
                    }
                }
            }) { Text(stringResource(R.string.social_load_more)) }
        }
    }
}

private data class ReportTarget(
    val activityId: String?,
)

private val REPORT_REASON_LABELS =
    listOf(
        "spam" to R.string.report_spam,
        "abuse" to R.string.report_abuse,
        "impersonation" to R.string.report_impersonation,
        "privacy" to R.string.report_privacy,
        "minor" to R.string.report_minor,
        "illegal" to R.string.report_illegal,
        "other" to R.string.report_other,
    )

@Composable
internal fun ReportForm(
    app: AverynApplication,
    userId: String,
    activityId: String?,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var reason by remember { mutableStateOf("spam") }
    var note by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.report_failed)
    val tooMany = stringResource(R.string.report_too_many)
    val ageRequired = stringResource(R.string.social_age_required)

    Text(stringResource(if (activityId == null) R.string.report_person else R.string.report_activity))
    if (sent) {
        Text(stringResource(R.string.report_sent))
        TextButton(onClick = onDone) { Text(stringResource(R.string.social_back)) }
        return
    }
    REPORT_REASON_LABELS.forEach { (value, label) ->
        FilterChip(selected = reason == value, onClick = { reason = value }, label = { Text(stringResource(label)) })
    }
    OutlinedTextField(
        value = note,
        onValueChange = { note = it.take(ReportRequest.MAX_NOTE) },
        label = { Text(stringResource(R.string.report_note)) },
    )
    message?.let { Text(it) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            scope.launch {
                val request = ReportRequest(userId, activityId, reason, note.trim().ifEmpty { null })
                val result = app.signed { report(it, request) }
                if (result?.isSuccess == true) {
                    sent = true
                } else {
                    message =
                        when (result?.failure?.status) {
                            429 -> tooMany
                            403 -> ageRequired
                            else -> failed
                        }
                }
            }
        }) { Text(stringResource(R.string.report_send)) }
        TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) }
    }
}

/**
 * Who can see an activity of the account. Going `public` or `link` asks first, in plain words, what the other
 * person sees (TDD-0018 R11). The owner's share link is shown and shared from here.
 */
@Composable
internal fun VisibilityControl(
    app: AverynApplication,
    summary: ActivitySummary,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var visibility by remember(summary.id) { mutableStateOf(summary.visibility) }
    var token by remember(summary.id) { mutableStateOf(summary.shareToken) }
    var asking by remember { mutableStateOf<String?>(null) }
    var noZone by remember { mutableStateOf(false) }
    val ageRequired = stringResource(R.string.social_age_required)
    var message by remember { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.vis_change_failed)

    fun apply(next: String) {
        scope.launch {
            val response = app.signed { setVisibility(it, summary.id, next) }
            val result = response?.value
            if (result == null) {
                message = if (response?.failure?.status == 403) ageRequired else failed
            } else {
                visibility = result.visibility
                token = result.shareToken
                message = null
            }
        }
    }

    Text(stringResource(R.string.vis_title))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(
            Visibilities.PRIVATE to R.string.vis_private,
            Visibilities.FOLLOWERS to R.string.vis_followers,
            Visibilities.PUBLIC to R.string.vis_public,
            Visibilities.LINK to R.string.vis_link,
        ).forEach { (value, label) ->
            FilterChip(
                selected = visibility == value,
                onClick = {
                    if (value == visibility) return@FilterChip
                    if (value == Visibilities.PRIVATE) {
                        apply(value)
                        return@FilterChip
                    }
                    scope.launch {
                        // Unreadable zones count as none: the warning is the safe side.
                        noZone =
                            app
                                .signed { privacyZones(it) }
                                ?.value
                                ?.zones
                                .isNullOrEmpty()
                        if (value == Visibilities.FOLLOWERS && !noZone) apply(value) else asking = value
                    }
                },
                label = { Text(stringResource(label)) },
            )
        }
    }
    if (visibility == Visibilities.LINK) {
        val url = token?.let { "${app.auth.serverUrl.orEmpty().trimEnd('/')}/shared/$it" }
        if (url != null) {
            Text(url)
            TextButton(onClick = { shareText(context, url) }) { Text(stringResource(R.string.vis_share_link)) }
        } else {
            // A summary cached before the token existed: setting `link` again keeps or makes the token.
            TextButton(onClick = { apply(Visibilities.LINK) }) { Text(stringResource(R.string.vis_show_link)) }
        }
    }
    message?.let { Text(it) }
    asking?.let { next ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(R.string.vis_title)) },
            text = {
                val base =
                    when (next) {
                        Visibilities.LINK -> stringResource(R.string.vis_confirm_link)
                        Visibilities.PUBLIC -> stringResource(R.string.vis_confirm_public)
                        else -> null
                    }
                val warning = if (noZone) stringResource(R.string.vis_no_zone) else null
                Text(listOfNotNull(warning, base).joinToString("\n\n"))
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = null
                    apply(next)
                }) { Text(stringResource(R.string.social_continue)) }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Title and description of an own activity (TDD-0019 F5): plain text, saved online, they follow its visibility. */
@Composable
internal fun DetailsEditor(
    app: AverynApplication,
    summary: ActivitySummary,
) {
    val scope = rememberCoroutineScope()
    var title by remember(summary.id, summary.title) { mutableStateOf(summary.title.orEmpty()) }
    var description by
        remember(summary.id, summary.description) { mutableStateOf(summary.description.orEmpty()) }
    var message by remember(summary.id) { mutableStateOf<String?>(null) }
    val saved = stringResource(R.string.social_saved)
    val failed = stringResource(R.string.details_failed)
    val ageRequired = stringResource(R.string.social_age_required)

    OutlinedTextField(
        value = title,
        onValueChange = { title = it.take(ActivityDetails.MAX_TITLE) },
        label = { Text(stringResource(R.string.details_title)) },
        singleLine = true,
    )
    OutlinedTextField(
        value = description,
        onValueChange = { description = it.take(ActivityDetails.MAX_DESCRIPTION) },
        label = { Text(stringResource(R.string.details_description)) },
    )
    Button(onClick = {
        scope.launch {
            val result = app.signed { saveActivityDetails(it, summary.id, ActivityDetails(title, description)) }
            val stored = result?.value
            if (stored == null) {
                message = if (result?.failure?.status == 403) ageRequired else failed
            } else {
                title = stored.title.orEmpty()
                description = stored.description.orEmpty()
                message = saved
            }
        }
    }) { Text(stringResource(R.string.social_save)) }
    message?.let { Text(it) }
}
