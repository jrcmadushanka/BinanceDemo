package com.civdevops.binancedemo.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Makes sure the migration setup works. The exported v1 schema has to match what Room generates
 * from the entities. When v2 comes, add a `runMigrationsAndValidate(NAME, 2, true, MIGRATION_1_2)`
 * test.
 */
@RunWith(AndroidJUnit4::class)
class SchemaTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), BinanceDemoDatabase::class.java)

    @Test
    fun exportedV1Schema_matchesTheEntities() {
        helper.createDatabase(NAME, 1).close()
        helper.runMigrationsAndValidate(NAME, 1, true).close()
    }

    private companion object {
        const val NAME = "schema-test.db"
    }
}
