package com.wallet.shortcut

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The background dispatcher for components that Android creates itself (services, composables,
 * process-wide singletons), where there is no constructor to inject one through. Classes the app
 * constructs, such as the ViewModel and the sync engine, take a dispatcher parameter instead.
 */
internal object AppDispatchers {
    @Suppress("InjectDispatcher") // This object is the injection point for framework-created components.
    val io: CoroutineDispatcher = Dispatchers.IO
}
