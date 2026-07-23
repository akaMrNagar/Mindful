package com.mindful.android.utils.executors

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.util.concurrent.TimeUnit

class PreciseCountDownExecutor(
    private val duration: Long,
    private val interval: Long,
    private val timeUnit: TimeUnit,
    private val onTick: ((Long) -> Unit)? = null,
    private val onFinish: (() -> Unit)? = null,
) {
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null

    // Store the start time
    private var startTime: Long = 0L
    private val durationMs = timeUnit.toMillis(duration)
    private val intervalMs = timeUnit.toMillis(interval)

    fun start() {
        // Cancel previous executor and reset
        cancel()

        handlerThread = HandlerThread("PreciseCountDownThread")
        handlerThread?.start()
        handler = Handler(handlerThread!!.looper)
        startTime = SystemClock.elapsedRealtime()

        scheduleNextTick()
    }

    private fun scheduleNextTick() {
        val elapsedMs = SystemClock.elapsedRealtime() - startTime
        val remainingMs = durationMs - elapsedMs

        if (remainingMs <= 0L) {
            onFinish?.invoke()
            cancel()
            return
        }

        handler?.postDelayed({
            val updatedElapsedMs = SystemClock.elapsedRealtime() - startTime
            if (updatedElapsedMs >= durationMs) {
                onFinish?.invoke()
                cancel()
            } else {
                onTick?.invoke(timeUnit.convert(updatedElapsedMs, TimeUnit.MILLISECONDS))
                scheduleNextTick()
            }
        }, minOf(intervalMs, remainingMs))
    }

    fun cancel() {
        handler?.removeCallbacksAndMessages(null)
        handlerThread?.quitSafely()
        handlerThread = null
        handler = null
    }
}
