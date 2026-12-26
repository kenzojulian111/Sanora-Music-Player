package com.sonora

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache

class SonoraApplication : Application(), ImageLoaderFactory {
    // Coil creates this singleton on first use. Local/embedded artwork already
    // has its own cache, so reserve at most 6% of the heap or 16 MiB for Coil.
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            val budget = minOf(Runtime.getRuntime().maxMemory() * 6 / 100, 16L * 1024 * 1024)
            MemoryCache.Builder(this).maxSizeBytes(budget.toInt()).build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache"))
                .maxSizeBytes(64L * 1024 * 1024)
                .build()
        }
        .bitmapFactoryMaxParallelism(2)
        .build()
}
