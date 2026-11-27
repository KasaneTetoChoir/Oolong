package oolong.client.local

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LocalDatabaseModule {
    @Provides
    @Singleton
    fun provideLocalGuestDatabase(@ApplicationContext context: Context): LocalGuestDatabase =
        Room.databaseBuilder(context, LocalGuestDatabase::class.java, LocalGuestDatabase.NAME).build()

    @Provides
    fun provideGuestFollowedForumDao(database: LocalGuestDatabase): GuestFollowedForumDao =
        database.guestFollowedForumDao()

    @Provides
    fun provideGuestStoredThreadDao(database: LocalGuestDatabase): GuestStoredThreadDao =
        database.guestStoredThreadDao()
}
