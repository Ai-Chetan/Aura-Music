package com.aura.music.di

import android.content.Context
import coil.ImageLoader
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
            .crossfade(true)
            .build()
    }
}
