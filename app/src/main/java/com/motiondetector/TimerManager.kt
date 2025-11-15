package com.motiondetector

import android.os.Handler
import android.os.Looper

/**
 * Manages timer functionality triggered by motion detection
 */
class TimerManager(private val onTimerUpdate: (String) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var startTime: Long = 0
    private var isRunning = false
    private var elapsedTime: Long = 0

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isRunning) {
                elapsedTime = System.currentTimeMillis() - startTime
                onTimerUpdate(formatTime(elapsedTime))
                handler.postDelayed(this, 100)  // Update every 100ms
            }
        }
    }

    /**
     * Start the timer
     */
    fun start() {
        if (!isRunning) {
            startTime = System.currentTimeMillis()
            isRunning = true
            handler.post(timerRunnable)
        }
    }

    /**
     * Stop the timer
     */
    fun stop() {
        isRunning = false
        handler.removeCallbacks(timerRunnable)
    }

    /**
     * Reset the timer to 00:00
     */
    fun reset() {
        stop()
        elapsedTime = 0
        startTime = 0
        onTimerUpdate(formatTime(0))
    }

    /**
     * Get current running state
     */
    fun isTimerRunning(): Boolean = isRunning

    /**
     * Get elapsed time in milliseconds
     */
    fun getElapsedTime(): Long = elapsedTime

    /**
     * Format time in 0s 000ms format
     */
    private fun formatTime(millis: Long): String {
        val seconds = millis / 1000
        val remainingMillis = millis % 1000
        return String.format("%ds %03dms", seconds, remainingMillis)
    }

    /**
     * Clean up resources
     */
    fun cleanup() {
        stop()
        handler.removeCallbacksAndMessages(null)
    }
}
