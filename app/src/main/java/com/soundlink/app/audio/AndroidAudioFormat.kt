package com.soundlink.app.audio

import android.media.AudioFormat

object AndroidAudioFormat {
    const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    const val CHANNEL_IN_MASK = AudioFormat.CHANNEL_IN_STEREO
    const val CHANNEL_OUT_MASK = AudioFormat.CHANNEL_OUT_STEREO
}
