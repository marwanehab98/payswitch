package com.wallet.shortcut

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Dedicated exported activity with a separate pure-monochrome SystemUI icon
 * for Android 18 custom lock screen shortcuts and static app shortcuts.
 */
class LockScreenWalletActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Exported without an intent filter: only act on the launch shapes our own shortcuts and the
        // lock screen use, so other apps can't drive this trampoline with arbitrary intents.
        if (isExpectedLaunch(intent)) {
            PaymentSettingsRouter.handleTrampoline(this)
        } else {
            finish()
        }
    }

    internal companion object {
        private val ALLOWED_ACTIONS = setOf(null, Intent.ACTION_MAIN, Intent.ACTION_VIEW)

        fun isExpectedLaunch(intent: Intent?): Boolean {
            if (intent == null) return true
            if (intent.action !in ALLOWED_ACTIONS) return false
            // Our shortcuts carry no data URI; reject anything trying to smuggle one in.
            return intent.data == null
        }
    }
}
