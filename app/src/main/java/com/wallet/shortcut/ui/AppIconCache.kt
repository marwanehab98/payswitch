package com.wallet.shortcut.ui

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.wallet.shortcut.AppDispatchers
import com.wallet.shortcut.R
import com.wallet.shortcut.WalletDiscoveryRepository
import kotlinx.coroutines.withContext

/**
 * Process-wide cache of rasterized launcher icons keyed by package name, so long lists don't
 * repeat PackageManager IPC and bitmap decoding for every row (or every recomposition).
 */
internal object AppIconCache {
    private const val ICON_PX = 96
    private const val MAX_BYTES = 8 * 1024 * 1024

    private val cache = object : LruCache<String, ImageBitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    /** Packages known to have no loadable icon, so we don't retry them on every bind. */
    private val missing = object : LruCache<String, Boolean>(512) {}

    fun peek(packageName: String): ImageBitmap? = cache[packageName]

    fun isKnownMissing(packageName: String): Boolean = missing[packageName] == true

    /** Loads and caches an icon. Blocking: call from a background dispatcher. */
    fun load(context: Context, packageName: String): ImageBitmap? {
        cache[packageName]?.let { return it }
        val bitmap = runCatching {
            WalletDiscoveryRepository.loadAppIcon(context, packageName)
                ?.toBitmap(width = ICON_PX, height = ICON_PX)
                ?.asImageBitmap()
        }.getOrNull()
        if (bitmap != null) cache.put(packageName, bitmap) else missing.put(packageName, true)
        return bitmap
    }
}

@Composable
internal fun AppIconOrFallback(packageName: String) {
    val context = LocalContext.current.applicationContext
    // Keyed on packageName so a recycled row never shows the previous app's icon
    val bitmapState = remember(packageName) { mutableStateOf(AppIconCache.peek(packageName)) }
    LaunchedEffect(packageName) {
        if (bitmapState.value == null && !AppIconCache.isKnownMissing(packageName)) {
            bitmapState.value = withContext(AppDispatchers.io) { AppIconCache.load(context, packageName) }
        }
    }

    val loaded = bitmapState.value
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = null,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
        )
    } else {
        IconBadge(
            iconRes = R.drawable.ic_wallet_monochrome,
            containerColor = MaterialTheme.colorScheme.primaryFixed,
            contentColor = MaterialTheme.colorScheme.onPrimaryFixed
        )
    }
}
