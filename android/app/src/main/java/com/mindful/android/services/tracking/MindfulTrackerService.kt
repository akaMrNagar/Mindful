package com.mindful.android.services.tracking

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.annotation.WorkerThread
import com.mindful.android.AppConstants
import com.mindful.android.R
import com.mindful.android.generics.ServiceBinder
import com.mindful.android.helpers.device.NotificationHelper
import com.mindful.android.helpers.storage.SharedPrefsHelper
import com.mindful.android.utils.JsonUtils

class MindfulTrackerService : Service() {
    companion object {
        private const val TAG = "Mindful.MindfulTrackerService"

        // Unlike ActivityManager's list, this is false while the service only waits for a restart
        @Volatile
        private var isAlive = false

        private fun loadSavedRestrictions(context: Context) = Pair(
            JsonUtils.parseAppRestrictionsMap(
                SharedPrefsHelper.getSetAppRestrictionsJson(context, null)
            ),
            JsonUtils.parseRestrictionGroupsMap(
                SharedPrefsHelper.getSetRestrictionGroupsJson(context, null)
            ),
        )

        /**
         * Starts the service if there are saved restrictions but it is not running, which happens
         * when the system kills the process and never restarts the service.
         *
         * @return True if the service was missing and is being started.
         */
        fun startIfMissing(context: Context): Boolean {
            if (isAlive) return false

            val (apps, groups) = loadSavedRestrictions(context)
            if (apps.isEmpty() && groups.isEmpty()) return false

            return try {
                context.startForegroundService(
                    Intent(context, MindfulTrackerService::class.java)
                        .setAction(ServiceBinder.ACTION_START_MINDFUL_SERVICE)
                )
                Log.d(TAG, "startIfMissing: TRACKER service was not running, starting it")
                true
            } catch (e: Exception) {
                Log.e(TAG, "startIfMissing: Failed to start TRACKER service", e)
                SharedPrefsHelper.insertCrashLogToPrefs(context, e)
                false
            }
        }
    }

    private val mBinder = ServiceBinder(this@MindfulTrackerService)

    private lateinit var overlayManager: OverlayManager
    private lateinit var reminderManager: ReminderManager

    private lateinit var restrictionManager: RestrictionManager
    val getRestrictionManager get() = restrictionManager

    private lateinit var launchTrackingManager: LaunchTrackingManager
    val getLaunchTrackingManager get() = launchTrackingManager

    override fun onCreate() {
        overlayManager = OverlayManager(this)
        reminderManager = ReminderManager(overlayManager, ::onNewAppLaunch)
        restrictionManager = RestrictionManager(this, ::stopIfNoUsage)
        launchTrackingManager = LaunchTrackingManager(
            context = this,
            onNewAppLaunched = ::onNewAppLaunch,
            dismissOverlay = { overlayManager.dismissSheetOverlay() },
            cancelReminders = { reminderManager.cancelReminders() },
        )
        restoreRestrictions()
        isAlive = true
        super.onCreate()
    }

    /**
     * Restrictions live only in memory, so they are lost when the system kills the process.
     * Load the last known ones, otherwise the restarted service is idle and stops itself.
     */
    private fun restoreRestrictions() {
        val (apps, groups) = loadSavedRestrictions(this)
        if (apps.isEmpty() && groups.isEmpty()) return

        restrictionManager.updateRestrictions(apps, groups)
        Log.d(TAG, "restoreRestrictions: Restored ${apps.size} apps and ${groups.size} groups")
        launchTrackingManager.checkForegroundApp()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The system restarts a killed sticky service without the original intent
        val isSystemRestart = intent?.action == null && !restrictionManager.isIdle

        if (intent?.action == ServiceBinder.ACTION_START_MINDFUL_SERVICE || isSystemRestart) {
            startFgService()
            return START_STICKY
        }

        stopIfNoUsage()
        return START_NOT_STICKY
    }

    private fun startFgService() {
        try {
            val notification = NotificationHelper.buildFgServiceNotification(
                this,
                getString(R.string.app_blocker_running_notification_info)
            )
            startForeground(AppConstants.TRACKER_SERVICE_NOTIFICATION_ID, notification)
            Log.d(TAG, "startFgService: TRACKER service started successfully")
        } catch (e: Exception) {
            Log.e(TAG, "startFgService: Failed to start TRACKER service", e)
            SharedPrefsHelper.insertCrashLogToPrefs(this, e)
            stopIfNoUsage()
        }
    }

    fun onMidnightReset() {
        restrictionManager.resetCache()
        overlayManager.dismissSheetOverlay()
        val reminderAwaiting = reminderManager.cancelReminders()

        // Means app is active but timer is not over and now it is reset so re-launch same event again
        if (reminderAwaiting) launchTrackingManager.reInvokeLastLaunchEvent()
    }


    @WorkerThread
    private fun onNewAppLaunch(packageName: String) {
        try {
            reminderManager.cancelReminders()
            overlayManager.dismissSheetOverlay()

            /// check current restrictions
            val currentOrFutureState = restrictionManager.isAppRestricted(packageName)
            Log.d(TAG, "onNewAppLaunch: $packageName's evaluated state => $currentOrFutureState")

            currentOrFutureState?.let {
                /// Already restricted
                if (it.timeLeftMillis <= 0L) {
                    overlayManager.showSheetOverlay(
                        packageName = packageName,
                        restrictionState = it,
                    )
                }
                /// Under limit but will be exhausted in some time
                else {
                    reminderManager.scheduleReminders(
                        packageName = packageName,
                        state = it,
                    )
                }
            }
        } catch (e: Exception) {
            SharedPrefsHelper.insertCrashLogToPrefs(this, e)
            Log.e(TAG, "onNewAppLaunch: Failed to process new app launch event", e)
        }
    }

    private fun stopIfNoUsage() {
        if (restrictionManager.isIdle) {
            Log.d(TAG, "Service no longer needed, stopping")
            launchTrackingManager.dispose()
            reminderManager.cancelReminders()
            overlayManager.dismissSheetOverlay()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        isAlive = false
        Log.d(TAG, "onDestroy: TRACKER service destroyed successfully")
        super.onDestroy()
    }


    override fun onBind(intent: Intent): IBinder? {
        return if (intent.action == ServiceBinder.ACTION_BIND_TO_MINDFUL) mBinder else null
    }
}