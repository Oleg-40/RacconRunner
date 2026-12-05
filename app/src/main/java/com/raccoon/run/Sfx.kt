package com.raccoon.run

import android.media.AudioManager
import android.media.ToneGenerator

class Sfx(context: android.content.Context) {

    private val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 70)

    fun coin() = beep(ToneGenerator.TONE_PROP_BEEP2, 40)
    fun jump() = beep(ToneGenerator.TONE_PROP_ACK, 28)
    fun hurt() = beep(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 90)
    fun win() = beep(ToneGenerator.TONE_CDMA_ALERT_NETWORK_LITE, 150)
    fun lose() = beep(ToneGenerator.TONE_CDMA_ABBR_ALERT, 200)
    fun buy() = beep(ToneGenerator.TONE_PROP_BEEP, 60)

    private fun beep(t: Int, ms: Int) {
        try {
            tone.startTone(t, ms)
        } catch (e: Exception) {
        }
    }

    fun release() {
        try {
            tone.release()
        } catch (e: Exception) {
        }
    }
}
