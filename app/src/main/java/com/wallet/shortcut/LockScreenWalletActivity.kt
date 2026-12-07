package com.wallet.shortcut

import android.app.Activity
import android.os.Bundle

/**
 * Dedicated exported activity with a separate pure-monochrome SystemUI icon
 * for Android 18 custom lock screen shortcuts and static app shortcuts.
 */
class LockScreenWalletActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PaymentSettingsRouter.handleTrampoline(this)
    }
}
