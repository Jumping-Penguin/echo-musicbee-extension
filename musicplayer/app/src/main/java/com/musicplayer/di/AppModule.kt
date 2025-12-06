package com.musicplayer.di

import android.content.Context
import androidx.room.Room
import com.musicplayer.data.local.MusicDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun providesMusicDatabase(@ApplicationContext context: Context): MusicDatabase {
        return Room.databaseBuilder(
            context,
            MusicDatabase::class.java,
            "music_database"
        ).build()
    }

    @Provides
    @Singleton
    fun provideTrackDao(database: MusicDatabase) = database.trackDao()

    @Provides
    @Singleton
    fun provideAlbumDao(database: MusicDatabase) = database.albumDao()

    @Provides
    @Singleton
    fun provideArtistDao(database: MusicDatabase) = database.artistDao()

    @Provides
    @Singleton
    fun provideCacheDao(database: MusicDatabase) = database.cacheDao()
}

