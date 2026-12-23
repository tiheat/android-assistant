package com.tiago.androidassistant.core

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLockPolicyTest {
    @Test
    fun `desbloqueado so com keyguard livre, sem credencial pendente e tela ligada`() {
        assertFalse(DeviceLockPolicy.isLocked(keyguardLocked = false, deviceLocked = false, interactive = true))
    }

    @Test
    fun `qualquer sinal de bloqueio conta como bloqueado`() {
        assertTrue(DeviceLockPolicy.isLocked(keyguardLocked = true, deviceLocked = false, interactive = true))
        assertTrue(DeviceLockPolicy.isLocked(keyguardLocked = false, deviceLocked = true, interactive = true))
        assertTrue("tela apagada", DeviceLockPolicy.isLocked(keyguardLocked = false, deviceLocked = false, interactive = false))
    }

    @Test
    fun `valor desconhecido conta como bloqueado`() {
        assertTrue(DeviceLockPolicy.isLocked(keyguardLocked = null, deviceLocked = false, interactive = true))
        assertTrue(DeviceLockPolicy.isLocked(keyguardLocked = false, deviceLocked = null, interactive = true))
        assertTrue(DeviceLockPolicy.isLocked(keyguardLocked = false, deviceLocked = false, interactive = null))
        assertTrue(DeviceLockPolicy.isLocked(keyguardLocked = null, deviceLocked = null, interactive = null))
    }

    @Test
    fun `desbloqueio real e tela apagada encerram o periodo de bloqueio`() {
        assertTrue(DeviceLockPolicy.endsLockPeriod(Intent.ACTION_USER_PRESENT))
        assertTrue(DeviceLockPolicy.endsLockPeriod(Intent.ACTION_SCREEN_OFF))
        assertFalse(DeviceLockPolicy.endsLockPeriod(Intent.ACTION_SCREEN_ON))
        assertFalse(DeviceLockPolicy.endsLockPeriod(null))
    }
}
