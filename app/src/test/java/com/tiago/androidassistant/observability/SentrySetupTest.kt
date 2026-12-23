package com.tiago.androidassistant.observability

import com.tiago.androidassistant.BuildConfig
import io.sentry.KeyValueCollectionBehavior
import io.sentry.android.core.SentryAndroidOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SentrySetupTest {
    private val options = SentryAndroidOptions().also { SentrySetup.configure(it, "https://key@o0.ingest.sentry.io/0") }

    @Test
    fun `sample rates, environment and release`() {
        assertEquals(1.0, options.sampleRate!!, 0.0)
        assertEquals(SentrySetup.tracesSampleRate(BuildConfig.DEBUG), options.tracesSampleRate!!, 0.0)
        assertEquals(BuildConfig.SENTRY_ENVIRONMENT, options.environment)
        assertEquals(
            "${BuildConfig.APPLICATION_ID}@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}",
            options.release,
        )
        assertTrue(options.tracePropagationTargets.isEmpty())
        assertTrue(options.logs.isEnabled)
    }

    @Test
    fun `replay, screenshot and view hierarchy are off`() {
        assertEquals(0.0, options.sessionReplay.sessionSampleRate!!, 0.0)
        assertEquals(0.0, options.sessionReplay.onErrorSampleRate!!, 0.0)
        assertFalse(options.isAttachScreenshot)
        assertFalse(options.isAttachViewHierarchy)
    }

    @Test
    fun `data collection is fully off`() {
        @Suppress("DEPRECATION")
        assertFalse(options.isSendDefaultPii)
        val dc = options.dataCollection
        assertEquals(false, dc.userInfo)
        assertEquals(false, dc.filePaths)
        assertEquals(true, dc.httpBodies?.isEmpty())
        assertEquals(false, dc.graphql.document)
        assertEquals(false, dc.graphql.variables)
        for (behavior in listOf(dc.cookies, dc.httpHeaders.request, dc.httpHeaders.response, dc.urlQueryParams)) {
            assertEquals(KeyValueCollectionBehavior.off().mode, behavior!!.mode)
        }
    }

    @Test
    fun `scrubbing callbacks are installed`() {
        assertNotNull(options.beforeSend)
        assertNotNull(options.beforeSendTransaction)
        assertNotNull(options.beforeBreadcrumb)
        assertNotNull(options.logs.beforeSend)
    }
}
