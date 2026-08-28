package org.retrocs.retrohive.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [ItemEntity::class, PendingWrite::class, SyncMetadata::class], version = 2, exportSchema = false)
abstract class RetroHiveDatabase : RoomDatabase() {
    abstract fun itemDao(): ItemDao
    abstract fun pendingWriteDao(): PendingWriteDao
    abstract fun syncMetadataDao(): SyncMetadataDao
    
    companion object {
        @Volatile
        private var INSTANCE: RetroHiveDatabase? = null
        
        fun getDatabase(context: Context): RetroHiveDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    RetroHiveDatabase::class.java,
                    "retrohive_database"
                )
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        // Tables are created automatically by Room
                    }
                })
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
