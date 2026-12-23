package com.kuhy.focus_owner

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.provider.MediaStore
import android.util.Log

/** What an app sends when it wants a camera to take the picture or the video for it. */
internal val CAPTURE_ACTIONS = listOf(
    MediaStore.ACTION_IMAGE_CAPTURE,
    MediaStore.ACTION_IMAGE_CAPTURE_SECURE,
    MediaStore.ACTION_VIDEO_CAPTURE,
)

/** The default-camera calls, behind an interface so [pinCamera] is checkable without a device. */
internal interface CameraDefaults {
    /** The activity in [packageName] that handles [action]; null when it has none, is hidden or is not installed. */
    fun activityFor(packageName: String, action: String): String?

    /** The package Android would hand [action] to now, or null when none answers. */
    fun answeringPackage(action: String): String?

    /** Drops every default pinned to [packageName]. */
    fun clear(packageName: String)

    /** Makes [activity] the fixed answer to [action]; false when Android refused. */
    fun pin(packageName: String, activity: String, action: String): Boolean
}

/**
 * Makes the policy's camera answer other apps' photo and video requests, and
 * returns the requests pinned by this pass (none when they already were).
 * While that camera is hidden the fallback answers: a pin to a hidden app
 * leaves every request unanswered, whatever other camera is on the phone
 * (measured on Android 16, 2026-12-23). So this runs after the pass has hidden
 * and shown its apps.
 *
 * Since Android 11 only a preinstalled camera may answer them, except when the
 * device owner has set a default. With Pixel Camera switched off (2026-12-23)
 * nothing answered.
 *
 * Checked before it is set because Android may keep each copy of a pin, and a
 * pass runs every 15 minutes. With every camera hidden (a workday lockdown) the
 * pin stays, and works again once its camera is shown.
 */
internal fun pinCamera(policy: FocusPolicy?, defaults: CameraDefaults): List<String> {
    val cameras = policy?.cameraPackages.orEmpty()
    val (camera, activities) = cameras.firstNotNullOfOrNull { candidate ->
        CAPTURE_ACTIONS
            .mapNotNull { action -> defaults.activityFor(candidate, action)?.let { action to it } }
            .takeIf { it.isNotEmpty() }
            ?.let { candidate to it }
    } ?: return emptyList()
    if (activities.all { (action, _) -> defaults.answeringPackage(action) == camera }) return emptyList()
    cameras.forEach(defaults::clear)
    return activities.filter { (action, activity) -> defaults.pin(camera, activity, action) }.map { it.first }
}

/** [CameraDefaults] over [DevicePolicyManager]; the writes are no-ops unless device owner. */
internal class DevicePolicyCamera(
    private val context: Context,
    private val dpm: DevicePolicyManager,
    private val admin: ComponentName,
    private val isDeviceOwner: () -> Boolean,
) : CameraDefaults {

    override fun activityFor(packageName: String, action: String): String? =
        resolve(Intent(action).setPackage(packageName))?.name

    override fun answeringPackage(action: String): String? = resolve(Intent(action))?.packageName

    private fun resolve(intent: Intent) = runCatching {
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
    }.getOrNull()

    override fun clear(packageName: String) {
        if (!isDeviceOwner()) return
        runCatching { dpm.clearPackagePersistentPreferredActivities(admin, packageName) }
            .onFailure { Log.w(FocusDeviceAdminReceiver.TAG, "could not clear defaults of $packageName", it) }
    }

    override fun pin(packageName: String, activity: String, action: String): Boolean {
        if (!isDeviceOwner()) return false
        return runCatching {
            val filter = IntentFilter(action).apply { addCategory(Intent.CATEGORY_DEFAULT) }
            dpm.addPersistentPreferredActivity(admin, filter, ComponentName(packageName, activity))
            true
        }.getOrElse { error ->
            Log.w(FocusDeviceAdminReceiver.TAG, "$action not pinned to $packageName", error)
            false
        }
    }
}
