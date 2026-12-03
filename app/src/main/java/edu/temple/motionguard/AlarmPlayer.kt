package edu.temple.motionguard

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log

class AlarmPlayer(private val context: Context) {
    private var player: MediaPlayer? = null

    fun start(onError: () -> Unit) {
        if (player != null) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        try {
            val alarm = MediaPlayer.create(context, R.raw.alarm, attributes, 0)
                ?: error("Alarm audio unavailable")
            player = alarm
            alarm.setOnErrorListener { source, what, extra ->
                if (source == player) {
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
        player?.release()
        player = null
    }
}
