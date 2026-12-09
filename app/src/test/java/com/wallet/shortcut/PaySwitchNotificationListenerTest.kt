package com.wallet.shortcut

import android.app.Notification
import android.content.Context
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.TrackedAppsPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PaySwitchNotificationListenerTest {

    private lateinit var context: Context
    private lateinit var db: PaySwitchDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = PaySwitchDatabase(context, "test_listener_${System.nanoTime()}.db")
        TrackedAppsPreferences.setPackageTracked(context, "com.cib.pay", true)
        TrackedAppsPreferences.setPackageTracked(context, "com.whatsapp", false)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun queuesTrackedPurchaseNotificationAndIgnoresUntrackedOrOngoing() {
        val trackedSbn = buildSbn(
            pkg = "com.cib.pay",
            title = "Purchase approved",
            text = "You spent EGP 120.00 at Starbucks",
            flags = 0
        )
        assertTrue(PaySwitchNotificationListener.processNotification(context, trackedSbn, db))
        assertEquals(1, db.getPendingRawNotifications().size)

        val untrackedSbn = buildSbn(
            pkg = "com.whatsapp",
            title = "Ahmed",
            text = "I spent EGP 120.00 at Starbucks",
            flags = 0
        )
        assertFalse(PaySwitchNotificationListener.processNotification(context, untrackedSbn, db))

        val ongoingSbn = buildSbn(
            pkg = "com.cib.pay",
            title = "Syncing",
            text = "Balance EGP 5000",
            flags = Notification.FLAG_ONGOING_EVENT
        )
        assertFalse(PaySwitchNotificationListener.processNotification(context, ongoingSbn, db))

        val otpSbn = buildSbn(
            pkg = "com.cib.pay",
            title = "Verification",
            text = "Your OTP code is 123456",
            flags = 0
        )
        assertFalse(PaySwitchNotificationListener.processNotification(context, otpSbn, db))
        assertEquals(1, db.getPendingRawNotifications().size)
    }

    // Tests need a concrete StatusBarNotification; only this (deprecated) constructor is public.
    @Suppress("DEPRECATION")
    private fun buildSbn(pkg: String, title: String, text: String, flags: Int): StatusBarNotification {
        val notification = Notification.Builder(context, "test")
            .setContentTitle(title)
            .setContentText(text)
            .build()
        notification.flags = flags
        return StatusBarNotification(
            pkg,
            pkg,
            1,
            null,
            0,
            0,
            0,
            notification,
            UserHandle.getUserHandleForUid(0),
            1_733_500_000_000L
        )
    }
}
