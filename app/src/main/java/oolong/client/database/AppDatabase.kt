package oolong.client.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        AccountEntity::class,
        DraftEntity::class,
        HistoryEntity::class,
        BlockEntity::class,
        TopForumEntity::class,
        SearchHistoryEntity::class,
        ForumSearchHistoryEntity::class,
        OfflineThreadEntity::class,
        PrivateMessageEntity::class,
        PrivateChatEntity::class,
        PrivateMessageCursorEntity::class,
        PrivateOutboxEntity::class,
        PrivateDraftEntity::class,
    ],
    version = 16,
    autoMigrations = [AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11), AutoMigration(from = 12, to = 13), AutoMigration(from = 14, to = 15), AutoMigration(from = 15, to = 16)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun draftDao(): DraftDao
    abstract fun historyDao(): HistoryDao
    abstract fun blockDao(): BlockDao
    abstract fun topForumDao(): TopForumDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun offlineThreadDao(): OfflineThreadDao
    abstract fun privateMessageDao(): PrivateMessageDao

    companion object {
        const val NAME = "app.db"
    }
}
