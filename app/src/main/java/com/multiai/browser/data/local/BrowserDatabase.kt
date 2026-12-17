package com.multiai.browser.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ChatTranscriptEntity::class, TopicEntity::class, TabVisitedSiteEntity::class],
    version = 8,
    exportSchema = false
)
abstract class BrowserDatabase : RoomDatabase() {

    abstract fun chatTranscriptDao(): ChatTranscriptDao
    abstract fun topicDao(): TopicDao
    abstract fun tabVisitedSitesDao(): TabVisitedSitesDao

    companion object {
        @Volatile
        private var INSTANCE: BrowserDatabase? = null

        /**
         * v4 -> v5: replace TEXT markdownContent column with
         * transcriptFilePath TEXT NOT NULL ('' default) and
         * previewText TEXT NOT NULL ('' default).
         *
         * Uses table-reconstruction (compatible with all Android SQLite versions)
         * rather than DROP COLUMN (requires SQLite 3.35+ / Android 12+).
         * Existing rows get empty strings for the new columns; transcript content
         * is already on disk at rawTranscriptPath so nothing is lost.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Create the new table without markdownContent.
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS chat_transcripts_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        providerId TEXT NOT NULL,
                        providerLabel TEXT NOT NULL,
                        sourceUrl TEXT NOT NULL,
                        pageTitle TEXT NOT NULL,
                        messageCount INTEGER NOT NULL,
                        codeBlockCount INTEGER NOT NULL,
                        transcriptFilePath TEXT NOT NULL DEFAULT '',
                        previewText TEXT NOT NULL DEFAULT '',
                        rawTranscriptPath TEXT NOT NULL,
                        handoffBriefPath TEXT,
                        handoffBriefContent TEXT,
                        publicDownloadUri TEXT,
                        publicHandoffUri TEXT,
                        chainId TEXT NOT NULL DEFAULT '',
                        hopNumber INTEGER NOT NULL DEFAULT 1,
                        createdAtEpochMs INTEGER NOT NULL
                    )
                """.trimIndent())
                // 2. Copy existing rows; transcriptFilePath gets rawTranscriptPath as a
                //    sensible default so the file share path still works for old records.
                db.execSQL("""
                    INSERT INTO chat_transcripts_new
                        (id, providerId, providerLabel, sourceUrl, pageTitle, messageCount,
                         codeBlockCount, transcriptFilePath, previewText, rawTranscriptPath,
                         handoffBriefPath, handoffBriefContent, publicDownloadUri,
                         publicHandoffUri, chainId, hopNumber, createdAtEpochMs)
                    SELECT id, providerId, providerLabel, sourceUrl, pageTitle, messageCount,
                           codeBlockCount,
                           rawTranscriptPath,
                           SUBSTR(COALESCE(markdownContent, ''), 1, 500),
                           rawTranscriptPath,
                           handoffBriefPath, handoffBriefContent, publicDownloadUri,
                           publicHandoffUri,
                           COALESCE(chainId, 'chain_' || id),
                           COALESCE(hopNumber, 1),
                           createdAtEpochMs
                    FROM chat_transcripts
                """.trimIndent())
                // 3. Swap tables.
                db.execSQL("DROP TABLE chat_transcripts")
                db.execSQL("ALTER TABLE chat_transcripts_new RENAME TO chat_transcripts")
            }
        }

        /**
         * v5 -> v6: intentionally empty.
         *
         * An earlier build of this app stamped the database at v6 and v7 (see
         * implementation-verification.md) while the code in this tree stayed at v5 with the same
         * two entities. Opening a v6/v7 file with a v5 Room definition throws
         * "Room cannot verify the data integrity" on every launch, which is unrecoverable for the
         * user short of clearing app data. These no-op steps let any of those files open cleanly.
         * Nothing in the registered entities changed, so there is no schema work to do.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) = Unit
        }

        /** v6 -> v7: intentionally empty. See [MIGRATION_5_6]. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) = Unit
        }

        /**
         * v7 -> v8: records which sites each tab has visited, so a per-tab clear knows what to
         * delete. DDL matches what Room generates for [TabVisitedSiteEntity].
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tab_visited_sites` (" +
                        "`tabId` TEXT NOT NULL, `domain` TEXT NOT NULL, PRIMARY KEY(`tabId`, `domain`))"
                )
            }
        }

        fun getInstance(context: Context): BrowserDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BrowserDatabase::class.java,
                    "multi_ai_browser.db"
                )
                    .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                    // Belt and braces: a database from a newer build than this one would
                    // otherwise crash on launch. Recreating it is the only recovery Room offers.
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
