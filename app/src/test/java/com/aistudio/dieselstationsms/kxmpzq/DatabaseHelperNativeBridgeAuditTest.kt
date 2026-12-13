package com.aistudio.dieselstationsms.kxmpzq

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DatabaseHelperNativeBridgeAuditTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private var userId = 0L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val db = helper.writableDatabase
        val roleId = db.rawQuery("SELECT id FROM roles WHERE is_deleted=0 ORDER BY id LIMIT 1", null).use { c ->
            assertTrue("An active role fixture is required", c.moveToFirst())
            c.getLong(0)
        }
        userId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "native-audit-${UUID.randomUUID().toString().take(10)}")
            put("password_hash", "test-only")
            put("password_salt", "test-only")
            put("full_name", "Native Bridge Audit Test")
            put("role_id", roleId)
            put("station_id", 5)
            put("status", "active")
            put("is_deleted", 0)
        })
    }

    @After
    fun tearDown() {
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
    }

    @Test
    fun auditWriterPersistsNativeBridgePermissionAndResultFields() {
        val id = helper.logAudit(userId, "TEST_ACTION", "test.permission", 10L, 5L, true, "details")
        assertTrue(id > 0L)
        helper.readableDatabase.rawQuery(
            "SELECT uuid,user_id,action_type,table_name,record_id,new_row_json FROM audit_logs WHERE id=?",
            arrayOf(id.toString())
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertTrue(c.getString(0).isNotBlank())
            assertEquals(userId, c.getLong(1))
            assertEquals("TEST_ACTION", c.getString(2))
            assertEquals("Native Bridge", c.getString(3))
            assertEquals(10L, c.getLong(4))
            val payload = JSONObject(c.getString(5))
            assertEquals("test.permission", payload.getString("permission"))
            assertEquals(5L, payload.getLong("station_id"))
            assertTrue(payload.getBoolean("success"))
            assertEquals("details", payload.getString("details"))
        }
        assertEquals(1L, scalar("SELECT COUNT(*) FROM audit_logs WHERE id=?", id))
    }

    @Test
    fun auditRowsRemainAppendOnlyAfterInsertion() {
        val id = helper.logAudit(userId, "TEST_ACTION", "test.permission", 10L, 5L, true, "details")
        val before = scalar("SELECT COUNT(*) FROM audit_logs")
        try {
            helper.writableDatabase.execSQL("UPDATE audit_logs SET action_type='TAMPERED' WHERE id=?", arrayOf(id))
            fail("The append-only UPDATE trigger must reject mutation")
        } catch (_: SQLiteException) { }
        try {
            helper.writableDatabase.execSQL("DELETE FROM audit_logs WHERE id=?", arrayOf(id))
            fail("The append-only DELETE trigger must reject deletion")
        } catch (_: SQLiteException) { }
        assertEquals(before, scalar("SELECT COUNT(*) FROM audit_logs"))
        assertEquals(1L, scalar("SELECT COUNT(*) FROM audit_logs WHERE id=? AND action_type='TEST_ACTION'", id))
    }

    private fun scalar(sql: String, vararg args: Any): Long =
        helper.readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c ->
            assertTrue("Expected scalar row for $sql", c.moveToFirst())
            c.getLong(0)
        }
}
