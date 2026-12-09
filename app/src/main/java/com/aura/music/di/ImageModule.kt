package com.aura.music.di

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.aura.music.data.network.DynamicHttp
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

/**
 * Coil-dedicated network stack. Local files (downloaded vault artwork) never
 * touch this interceptor's network path — only http(s) artwork is gated, so
 * "data off" truly means zero bytes off-device while the vault still shows
 * its covers.
 *
 * No global crossfade: row art appears in lists where a crossfade per image
 * meant dozens of concurrent alpha animations (and visible flicker) while
 * scrolling. The large player art opts into its own short crossfade via
 * [com.aura.music.ui.components.AlbumArt].
 *
 * Explicit cache budgets: artwork is the most re-decoded thing in the app,
 * so memory holds a quarter of the heap budget and disk keeps recent covers
 * across launches — returning to a list shows art instantly from cache
 * instead of refetching thumbnails.
 */
@Module
@InstallIn(SingletonComponent::class)
object ImageModule {

    @Provides
    @Singleton
    fun provideCoilImageLoader(
        @ApplicationContext context: Context,
        @DynamicHttp client: OkHttpClient
    ): ImageLoader {
        return ImageLoader.Builder(context)
            .okHttpClient(client)
            .memoryCache {
                MemoryCache.Builder(context)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("coil_art"))
                    .maxSizePercent(0.02)
                    .build()
            }
            .build()
    }
}
