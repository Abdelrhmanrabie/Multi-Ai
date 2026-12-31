package com.multiai.browser

import com.multiai.browser.data.local.BrowserDatabase
import com.multiai.browser.data.local.MemoryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R08's schema change, checked as far as a JVM test honestly can.
 *
 * What this test does: asserts the migration is registered for 8 -> 9, and that the DDL it runs names the
 * same table and every column the entity declares, by reading the entity's own fields. That catches the
 * failure that actually happens here — adding a column to the entity and forgetting the DDL, or the reverse.
 *
 * What it does NOT do, stated rather than implied: it does not execute the migration. A real migration test
 * needs Room's `MigrationTestHelper`, which lives in `androidx.room:room-testing` and wants an
 * instrumentation context; the build here is offline against a fixed dependency cache, so adding it would
 * fail to resolve rather than fail the test. The migration is therefore shipped with this consistency check
 * and no execution test, and `exportSchema` stays false because there is no schema file in the tree to
 * export into and inventing one would be half a migration story.
 */
class MemorySchemaTest {

    @Test
    fun theMigrationIsRegisteredFromEightToNine() {
        assertEquals(8, BrowserDatabase.MIGRATION_8_9.startVersion)
        assertEquals(9, BrowserDatabase.MIGRATION_8_9.endVersion)
    }

    @Test
    fun theDdlNamesEveryColumnTheEntityDeclares() {
        val ddl = BrowserDatabase.MEMORY_TABLE_DDL

        assertTrue("table name", ddl.contains("`memories`"))
        // Synthetic fields are not columns: the Kotlin/Compose compilers add a stability field to a
        // class's declared fields, and asserting the DDL names it would be asserting nonsense.
        val fields = MemoryEntity::class.java.declaredFields
            .filter { !it.isSynthetic && !it.name.startsWith("$") && it.name != "Companion" }
            .map { it.name }
        assertTrue("entity declares nothing", fields.isNotEmpty())
        for (field in fields) {
            assertTrue("the DDL is missing column " + field, ddl.contains("`" + field + "`"))
        }
    }

    @Test
    fun theDdlMarksThePrimaryKeyAndKeepsTheProvenanceColumnsNotNull() {
        val ddl = BrowserDatabase.MEMORY_TABLE_DDL

        assertTrue(ddl.contains("PRIMARY KEY"))
        assertTrue(ddl.contains("AUTOINCREMENT"))
        for (column in listOf("content", "providerId", "providerLabel", "tabId", "turnIndex", "sourceUrl", "createdAtEpochMs")) {
            val marker = "`" + column + "` TEXT NOT NULL"
            val integerMarker = "`" + column + "` INTEGER NOT NULL"
            assertTrue(
                "column " + column + " must be declared NOT NULL",
                ddl.contains(marker) || ddl.contains(integerMarker)
            )
        }
    }
}
