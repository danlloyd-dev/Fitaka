package com.pitakaview.app.assistant

import com.pitakaview.app.di.AppContainer
import kotlinx.coroutines.runBlocking

/** A key of the right shape. Never a real one: tests never reach Cloudflare. */
val TEST_CLOUD_KEY = CloudKey("0123456789abcdef0123456789abcdef", "tok_abcdefghijklmnopqrstuvwxyz0123456789")

/**
 * The assistant as the owner set it up on 2026-11-30, online with Cloudflare: switched on, with a key saved.
 * [brain], when given, stands in for Cloudflare.
 */
fun AppContainer.onlineAssistantReady(brain: Brain? = null) {
    brain?.let { assistantCloudBrain = it }
    runBlocking {
        cloudKeys.save(TEST_CLOUD_KEY)
        settings.setAssistantOn(true)
    }
}
