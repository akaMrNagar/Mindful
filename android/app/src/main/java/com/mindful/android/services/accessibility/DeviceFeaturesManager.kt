package com.mindful.android.services.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.mindful.android.AppConstants.SETTINGS_PACKAGE
import com.mindful.android.R
import com.mindful.android.helpers.device.PermissionsHelper
import com.mindful.android.helpers.storage.SharedPrefsHelper
import com.mindful.android.utils.ThreadUtils
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tamper protection: while device admin is active, leaves any Settings screen that can
 * turn off Mindful's accessibility service or device admin.
 */
class DeviceFeaturesManager(
    private val service: AccessibilityService,
) {
    companion object {
        private const val TAG = "Mindful.DeviceFeaturesManager"
        private const val EXIT_DEBOUNCE_MS = 300L
    }

    // Own thread, so that content blocking cannot delay these checks
    private val executor = Executors.newSingleThreadExecutor()
    private val checkQueued = AtomicBoolean(false)

    // Only touched on the main thread
    private var lastExitTime = 0L

    @Volatile
    private var settingsTitles: List<String>? = null

    /**
     * Queues a check. At most one waits in the queue, and an event arriving while a
     * check runs queues one more.
     */
    fun onSettingsEvent() {
        if (executor.isShutdown || !checkQueued.compareAndSet(false, true)) return

        executor.execute {
            checkQueued.set(false)
            try {
                if (PermissionsHelper.getAndAskAdminPermission(service, false) &&
                    isTamperScreenOpen()
                ) leaveScreen()
            } catch (e: Exception) {
                Log.e(TAG, "onSettingsEvent: Tamper check failed", e)
                SharedPrefsHelper.insertCrashLogToPrefs(service, e)
            }
        }
    }

    /** Cached Settings strings are language dependent. */
    fun onConfigurationChanged() {
        settingsTitles = null
    }

    fun shutdown() {
        executor.shutdownNow()
    }

    /** Looks at the active window first, then the others (split screen). */
    private fun isTamperScreenOpen(): Boolean = sequence {
        yield(service.rootInActiveWindow)
        service.windows.forEach { yield(it.root) }
    }
        .filterNotNull()
        .any { it.packageName?.toString() == SETTINGS_PACKAGE && isTamperScreen(it) }

    private fun isTamperScreen(root: AccessibilityNodeInfo): Boolean {
        val appName = service.getString(R.string.app_name)

        // Device admin page
        if (root.findAccessibilityNodeInfosByViewId("$SETTINGS_PACKAGE:id/admin_name")
                .any { it.text?.toString() == appName }
        ) return true

        // Main switch near the top of the service page, and the turn-off dialog
        val titles = settingsTitles ?: loadSettingsTitles(appName).also { settingsTitles = it }
        if (titles.any { hasExactText(root, it) }) return true

        // Fallback: service description in the page footer
        return root.findAccessibilityNodeInfosByText(
            service.getString(R.string.accessibility_description)
        ).isNotEmpty() && hasExactText(root, appName)
    }

    private fun hasExactText(root: AccessibilityNodeInfo, text: String): Boolean =
        root.findAccessibilityNodeInfosByText(text).any { it.text?.toString() == text }

    /** Reads the Settings app's own strings, so that wording and language match. */
    private fun loadSettingsTitles(appName: String): List<String> = try {
        val res = service.packageManager.getResourcesForApplication(SETTINGS_PACKAGE)
        listOf(
            "accessibility_service_primary_switch_title", // "Use Mindful"
            "disable_service_title", // "Turn off Mindful?"
        ).mapNotNull { name ->
            val id = res.getIdentifier(name, "string", SETTINGS_PACKAGE)
            if (id == 0) {
                Log.w(TAG, "loadSettingsTitles: Settings string not found: $name")
                null
            } else res.getString(id, appName)
        }
    } catch (e: Exception) {
        Log.w(TAG, "loadSettingsTitles: Cannot read Settings strings", e)
        emptyList()
    }

    private fun leaveScreen() {
        ThreadUtils.runOnMainThread {
            val now = SystemClock.elapsedRealtime()
            if (now - lastExitTime >= EXIT_DEBOUNCE_MS) {
                lastExitTime = now

                // HOME rather than BACK, which would only close the turn-off dialog
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                Toast.makeText(
                    service,
                    service.getString(R.string.toast_blocked_content),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
}
