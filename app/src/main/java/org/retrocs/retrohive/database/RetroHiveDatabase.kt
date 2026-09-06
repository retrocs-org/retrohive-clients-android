package org.retrocs.retrohive.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [ItemEntity::class, PendingWrite::class, SyncMetadata::class], version = 3, exportSchema = false)
abstract class RetroHiveDatabase : RoomDatabase() {
    abstract fun itemDao(): ItemDao
    abstract fun pendingWriteDao(): PendingWriteDao
    abstract fun syncMetadataDao(): SyncMetadataDao

    companion object {
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Item ids are only unique inside one RetroHive instance. Rebuild
                // the cache with a composite key so switching servers cannot make
                // identically numbered items overwrite each other.
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS items_new (
                        instanceId TEXT NOT NULL,
                        serverId INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        subtitle TEXT,
                        releaseYear INTEGER,
                        kind TEXT,
                        domain TEXT,
                        condition TEXT,
                        status TEXT,
                        syncState TEXT NOT NULL DEFAULT 'synced',
                        notes TEXT,
                        tags TEXT,
                        barcode TEXT,
                        body TEXT,
                        platformId INTEGER,
                        platformName TEXT,
                        categoryId INTEGER,
                        categoryName TEXT,
                        developerId INTEGER,
                        developerName TEXT,
                        publisherId INTEGER,
                        publisherName TEXT,
                        locationId INTEGER,
                        locationName TEXT,
                        coverThumb TEXT,
                        coverDisplay TEXT,
                        coverSource TEXT,
                        acquiredPrice REAL,
                        acquiredOn TEXT,
                        currency TEXT,
                        soldPrice REAL,
                        soldOn TEXT,
                        soldCurrency TEXT,
                        lastModified TEXT,
                        etag TEXT,
                        fetchedAt INTEGER NOT NULL,
                        PRIMARY KEY(instanceId, serverId)
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO items_new (
                        instanceId, serverId, title, subtitle, releaseYear, kind, domain,
                        condition, status, syncState, notes, tags, barcode, body,
                        platformId, platformName, categoryId, categoryName, developerId,
                        developerName, publisherId, publisherName, locationId, locationName,
                        coverThumb, coverDisplay, coverSource, acquiredPrice, acquiredOn,
                        currency, soldPrice, soldOn, soldCurrency, lastModified, etag, fetchedAt
                    )
                    SELECT
                        'legacy', serverId, title, subtitle, releaseYear, kind, domain,
                        condition, status, 'synced', notes, tags, barcode, body,
                        platformId, platformName, categoryId, categoryName, developerId,
                        developerName, publisherId, publisherName, locationId, locationName,
                        coverThumb, coverDisplay, coverSource, acquiredPrice, acquiredOn,
                        currency, soldPrice, soldOn, soldCurrency, lastModified, etag, fetchedAt
                    FROM items
                """.trimIndent())
                db.execSQL("DROP TABLE items")
                db.execSQL("ALTER TABLE items_new RENAME TO items")

                // Preserve queued writes. Rows created by older versions did not
                // know which server they belonged to; `legacy` rows are replayed
                // only against the currently selected instance.
                db.execSQL("ALTER TABLE pending_writes ADD COLUMN instanceId TEXT NOT NULL DEFAULT 'legacy'")
            }
        }

        @Volatile
        private var INSTANCE: RetroHiveDatabase? = null

        fun getDatabase(context: Context): RetroHiveDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    RetroHiveDatabase::class.java,
                    "retrohive_database"
                )
                    .addMigrations(MIGRATION_2_3)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
