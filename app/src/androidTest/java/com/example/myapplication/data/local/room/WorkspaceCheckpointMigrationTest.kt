package com.example.myapplication.data.local.room

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the genuine exported v1 Room schema, not a freshly constructed v2 database.
 * The v1 schema is committed at app/schemas/.../1.json.
 */
@RunWith(AndroidJUnit4::class)
class WorkspaceCheckpointMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        LocalWorkspaceDatabase::class.java
    )

    @Test
    fun migrationFromV1PreservesDocumentStrokeAndPendingOutboxWithoutInventingAck() {
        val name = "workspace-upgrade-${UUID.randomUUID()}.db"
        val session = "550e8400-e29b-41d4-a716-446655440000"

        helper.createDatabase(name, 1).apply {
            execSQL(
                """INSERT INTO documents
                (documentId, workSessionId, revision, formatVersion, coordinateProfileId,
                 coordinateProfileVersion, coordinateUnit)
                VALUES ('document-old', '$session', 3, 1, 'legacy-raw-canvas-v1', 1, 'canvas-px')"""
            )
            execSQL("INSERT INTO workspace_anchor (id, documentId) VALUES (1, 'document-old')")
            execSQL(
                """INSERT INTO pages
                (pageId, documentId, position, formatVersion, coordinateProfileId,
                 coordinateProfileVersion, coordinateUnit)
                VALUES ('page-old', 'document-old', 0, 1, 'legacy-raw-canvas-v1', 1, 'canvas-px')"""
            )
            execSQL(
                """INSERT INTO strokes
                (strokeId, pageId, position, codecVersion, encodedStroke)
                VALUES ('stroke-old', 'page-old', 0, 1, X'010203')"""
            )
            execSQL(
                """INSERT INTO outbox_batches
                (workSessionId, revision, batchId, eventCount, payloadSha256)
                VALUES ('$session', 3, 'batch-old', 1, 'legacy-digest')"""
            )
            execSQL(
                """INSERT INTO outbox_events
                (workSessionId, revision, position, eventType, payloadJson)
                VALUES ('$session', 3, 0, 'document_cleared', '{"type":"document_cleared"}')"""
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            name, 2, true, LocalWorkspaceDatabase.MIGRATION_1_2
        )
        migrated.query(
            "SELECT revision, lastConfirmedServerRevision FROM documents WHERE documentId = 'document-old'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(3L, cursor.getLong(0))
            assertTrue("Old installations cannot invent a remote acknowledgment", cursor.isNull(1))
        }
        migrated.query("SELECT hex(encodedStroke) FROM strokes WHERE strokeId = 'stroke-old'").use {
            assertTrue(it.moveToFirst())
            assertEquals("010203", it.getString(0))
        }
        migrated.query(
            "SELECT revision, batchId, eventCount FROM outbox_batches WHERE workSessionId = '$session'"
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals(3L, it.getLong(0))
            assertEquals("batch-old", it.getString(1))
            assertEquals(1, it.getInt(2))
        }
        migrated.query(
            "SELECT payloadJson FROM outbox_events WHERE workSessionId = '$session' AND revision = 3"
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals("""{"type":"document_cleared"}""", it.getString(0))
        }
        migrated.close()
    }
}
