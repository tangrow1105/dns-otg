package com.controldmanager.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.CacheStrategy
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.Options
import coil3.svg.SvgDecoder

/**
 * Control D's icons change now and then. Coil keeps a downloaded image for good by default, so an icon seen once would
 * never update; this asks for it again after a week (as long as Control D lets browsers keep them). Offline, the saved
 * one is used whatever its age.
 */
@OptIn(coil3.annotation.ExperimentalCoilApi::class)
private object WeeklyIcons : CacheStrategy {
    private const val WEEK_MS = 7 * 86_400_000L

    override suspend fun read(cacheResponse: NetworkResponse, networkRequest: NetworkRequest, options: Options): CacheStrategy.ReadResult {
        val fresh = System.currentTimeMillis() - cacheResponse.responseMillis in 0 until WEEK_MS
        // How Coil marks a request made without a connection.
        val offline = networkRequest.headers["Cache-Control"]?.contains("only-if-cached") == true
        return if (fresh || offline) CacheStrategy.ReadResult(cacheResponse) else CacheStrategy.ReadResult(networkRequest)
    }

    override suspend fun write(
        cacheResponse: NetworkResponse?, networkRequest: NetworkRequest, networkResponse: NetworkResponse, options: Options,
    ) = CacheStrategy.DEFAULT.write(cacheResponse, networkRequest, networkResponse, options)
}

@OptIn(coil3.annotation.ExperimentalCoilApi::class)
class ControlDManagerApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { okhttp3.OkHttpClient() }, cacheStrategy = { WeeklyIcons }))
                add(SvgDecoder.Factory())
            }
            .diskCache {
                // "icons" held images saved for good (up to 1.0.8): start clean, so outdated ones go straight away.
                context.cacheDir.resolve("icons").deleteRecursively()
                DiskCache.Builder().directory(context.cacheDir.resolve("web_icons")).maxSizeBytes(20L * 1024 * 1024).build()
            }
            .build()
}
