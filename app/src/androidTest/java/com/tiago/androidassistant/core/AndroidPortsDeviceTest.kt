package com.tiago.androidassistant.core

import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.audio.log
import com.tiago.androidassistant.audio.targetContext
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Portas Android do controlador no device: tons (bipe e erro), wake lock e foco de áudio.
 * Conferir o som: `adb shell dumpsys audio | grep -i "new player"` mostra o AudioTrack do
 * ToneGenerator; o wake lock aparece em `adb shell dumpsys power` como AndroidAssistant:listening.
 */
@RunWith(AndroidJUnit4::class)
class AndroidPortsDeviceTest {

    @Test
    fun tonsDeWakeEErroTocamSemErro() {
        val cues = ToneAudioCues()
        cues.onWake()
        Thread.sleep(400)
        cues.onError()
        Thread.sleep(600)
        log("tons de wake e erro tocados")
    }

    @Test
    fun wakeLockIdempotente() {
        val lock = AndroidCpuWakeLock(targetContext, maxHoldMs = 5_000)
        lock.acquire()
        lock.acquire() // não empilha
        lock.release()
        lock.release() // sem posse: não lança
    }

    @Test
    fun focoConcedidoSemDisputaESoltoDepois() {
        val focus = AndroidAudioFocus(targetContext)
        val am = targetContext.getSystemService(AudioManager::class.java)
        log("modo de áudio: ${am.mode}")
        // Fora de ligação o foco transitório com ducking é concedido.
        if (am.mode == AudioManager.MODE_NORMAL) assertTrue(focus.acquire(onLost = {}))
        focus.release()
    }
}
