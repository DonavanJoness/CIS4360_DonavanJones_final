package edu.temple.motionguard

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log

class AlarmPlayer(private val context: Context) {
    private var player: MediaPlayer? = null

    fun volumeNotice(): String? = try {
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio?.getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
            "Android alarm volume is zero. Raise Alarm volume to hear MotionGuard."
        } else null
    } catch (error: RuntimeException) {
        Log.w(TAG, "Could not read alarm volume", error)
        null
    }

    fun start(onError: () -> Unit) {
        stop()
        try {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val alarm = MediaPlayer.create(context, R.raw.alarm, attributes, 0)
                ?: error("Alarm audio unavailable")
            player = alarm
            alarm.setOnErrorListener { source, what, extra ->
                if (source === player) {
                    Log.w(TAG, "Alarm playback error: $what/$extra")
                    stop()
                    onError()
                }
                true
            }
            alarm.isLooping = true
            alarm.start()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not start the alarm", error)
            stop()
            onError()
        }
    }

    fun stop() {
        val active = player ?: return
        player = null
        try {
            active.release()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not release alarm playback", error)
        }
    }
}
