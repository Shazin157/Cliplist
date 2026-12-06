package com.cliplist.app.data

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.OkHttpClient

object CoilHelper {
    @Volatile
    private var loader: ImageLoader? = null

    fun getImageLoader(context: Context, baseClient: OkHttpClient, settingsStore: SettingsStore): ImageLoader {
        return loader ?: synchronized(this) {
            loader ?: run {
                val authedClient = baseClient.newBuilder()
                    .addInterceptor { chain ->
                        val req = chain.request()
                        val reqUrl = req.url.toString()
                        val cloudUrl = settingsStore.getCloudUrl()
                        val laptopUrl = settingsStore.getLaptopUrl()
                        val token = when {
                            cloudUrl.isNotBlank() && reqUrl.startsWith(cloudUrl, ignoreCase = true) -> settingsStore.getCloudApiKey()
                            laptopUrl.isNotBlank() && reqUrl.startsWith(laptopUrl, ignoreCase = true) -> settingsStore.getLaptopApiKey()
                            else -> ""
                        }
                        val builder = req.newBuilder()
                        if (req.header("User-Agent").isNullOrBlank()) {
                            builder.header(
                                "User-Agent",
                                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                            )
                        }
                        if (token.isNotBlank()) {
                            builder.header("Authorization", "Bearer $token")
                            builder.header("X-API-Key", token)
                        }
                        chain.proceed(builder.build())
                    }
                    .build()

                ImageLoader.Builder(context.applicationContext)
                    .okHttpClient(authedClient)
                    .respectCacheHeaders(false)
                    .memoryCache {
                        MemoryCache.Builder(context.applicationContext)
                            .maxSizePercent(0.20)
                            .build()
                    }
                    .diskCache {
                        DiskCache.Builder()
                            .directory(context.applicationContext.cacheDir.resolve("thumbnail_cache"))
                            .maxSizeBytes(64L * 1024L * 1024L)
                            .build()
                    }
                    .build()
                    .also { loader = it }
            }
        }
    }
}
