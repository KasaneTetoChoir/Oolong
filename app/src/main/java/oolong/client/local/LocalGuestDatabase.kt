package oolong.client.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        GuestFollowedForum::class,
        GuestStoredThread::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class LocalGuestDatabase : RoomDatabase() {
    abstract fun guestFollowedForumDao(): GuestFollowedForumDao

    abstract fun guestStoredThreadDao(): GuestStoredThreadDao

    companion object {
        const val NAME = "guest.db"
    }
}
