package com.parctube.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.parctube.app.data.PlaybackQueue
import com.parctube.app.data.Settings

class ParcTubeApp : Application(), ImageLoaderFactory {
    companion object {
        lateinit var instance: ParcTubeApp
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashReporter.install(this)
        // MediaServiceCore reads its settings and stored accounts through GlobalPreferences;
        // initialising it here also restores the signed-in account.
        GlobalPreferences.instance(this)
        Settings.init(this)
        PlaybackQueue.init(this)
        // Fetch YouTube's player script and deciphering data now, in the background, so the
        // first video doesn't wait for it (SmartTube does the same on its splash screen).
        com.parctube.app.data.YouTubeRepository.warmUp()
        // Listen for phones linked with "Link with TV code".
        com.parctube.app.remote.RemoteControl.start()
    }

    /**
     * The JVC TV (MediaTek M7632) has 1.74 GB RAM with ~0.57 GB free and a 192 MB app heap,
     * so thumbnails are kept small: RGB_565 bitmaps, a capped memory cache, and a disk cache
     * so scrolling back doesn't refetch.
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .allowRgb565(true)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("thumbs")).maxSizeBytes(150L * 1024 * 1024).build() }
        .crossfade(false)
        .build()
}
