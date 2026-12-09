package com.wallet.shortcut

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Legacy SharedPreferences file; migrated into [AppPreferences] on first access, then deleted. */
internal const val WALLET_PREFS_NAME = "wallet_shortcut_prefs"

/**
 * App settings (selected shortcut target, hidden wallets, tracked apps, AI toggle), stored with
 * Jetpack DataStore. Writes are transactional and never fsync on the main thread the way
 * `SharedPreferences.apply()` does on pause.
 *
 * The tile, the notification listener and the lock-screen trampoline need settings synchronously,
 * so [read] and [edit] block. After the first load DataStore serves [read] from memory; call [edit]
 * off the main thread.
 */
internal object AppPreferences {

    private const val DATASTORE_NAME = "app_settings"

    private class Instance(val file: File, val store: DataStore<Preferences>, val scope: CoroutineScope)

    @Volatile
    private var instance: Instance? = null

    fun store(context: Context): DataStore<Preferences> {
        val app = context.applicationContext
        val file = app.preferencesDataStoreFile(DATASTORE_NAME)
        return instance?.takeIf { it.file == file }?.store
            ?: synchronized(this) {
                (instance?.takeIf { it.file == file } ?: createInstance(app, file)).store
            }
    }

    /** Called under the lock. */
    private fun createInstance(app: Context, file: File): Instance {
        // Only under tests does the file move (each test gets a fresh app directory).
        instance?.scope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + AppDispatchers.io)
        val store = PreferenceDataStoreFactory.create(
            migrations = listOf(SharedPreferencesMigration(app, WALLET_PREFS_NAME)),
            scope = scope,
            produceFile = { file }
        )
        return Instance(file, store, scope).also { instance = it }
    }

    fun read(context: Context): Preferences = runBlocking { store(context).data.first() }

    fun edit(context: Context, transform: (MutablePreferences) -> Unit) {
        runBlocking { store(context).edit { transform(it) } }
    }
}
