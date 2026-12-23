package dev.averyn.android

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import dev.averyn.tracking.ProcessExit

/**
 * Why the app's process ended, from the platform's own record (Android 11+, no SDK, nothing leaves the phone). A
 * crash, an ANR or a kill by the manufacturer's battery manager during a recording is otherwise invisible in a
 * sideloaded build, where no store collects crashes (ADR-0019). Only the fixed name and the importance are kept: the
 * platform's description is free text and is never read.
 */
internal fun processExits(context: Context): List<ProcessExit>? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
    return runCatching {
        manager.getHistoricalProcessExitReasons(context.packageName, 0, 0).map {
            ProcessExit(atMs = it.timestamp, reason = exitReasonName(it.reason), importance = it.importance)
        }
    }.getOrNull()
}

/**
 * The `ApplicationExitInfo.REASON_*` values as literals: the newer ones are not constants of the minimum SDK, and
 * a name that is not known stays `OTHER` instead of a number nobody can read.
 */
internal fun exitReasonName(reason: Int): String =
    when (reason) {
        1 -> "EXIT_SELF"
        2 -> "SIGNALED"
        3 -> "LOW_MEMORY"
        4 -> "CRASH"
        5 -> "CRASH_NATIVE"
        6 -> "ANR"
        7 -> "INITIALIZATION_FAILURE"
        8 -> "PERMISSION_CHANGE"
        9 -> "EXCESSIVE_RESOURCE_USAGE"
        10 -> "USER_REQUESTED"
        11 -> "USER_STOPPED"
        12 -> "DEPENDENCY_DIED"
        14 -> "FREEZER"
        15 -> "PACKAGE_STATE_CHANGE"
        16 -> "PACKAGE_UPDATED"
        0 -> "UNKNOWN"
        else -> "OTHER"
    }
