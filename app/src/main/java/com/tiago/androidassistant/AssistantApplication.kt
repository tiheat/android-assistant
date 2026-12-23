package com.tiago.androidassistant

import android.app.Application
import com.tiago.androidassistant.observability.SentrySetup

/** Sobe o Sentry antes de qualquer Activity, Service ou Receiver do processo (ADR 0018). */
class AssistantApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SentrySetup.init(this)
    }
}
