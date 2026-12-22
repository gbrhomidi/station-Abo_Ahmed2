package com.aistudio.dieselstationsms.kxmpzq

import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityAttendancePermissionTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var activity: MainActivity
    private lateinit var bridge: MainActivity.WebAppInterface
    private var companyId = 0L
    private var stationId = 0L
    private var viewerId = 0L
    private val prefsName = "attendance_permission_test"
    private lateinit var token: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val sqlDb = helper.writableDatabase
        assertEquals("Database version must be V92", 92, sqlDb.version)
        val codes = listOf(
            "hr.attendance.create", "hr.attendance.update",
            "hr.attendance.delete", "hr.attendance.approve"
        )
        codes.forEach { code ->
            assertEquals("V89 must seed exactly one active $code", 1,
                scalarLong("SELECT COUNT(*) FROM permissions WHERE permission_code=? AND module='hr' AND module_name_ar='الموارد البشرية' AND is_active=1 AND is_deleted=0", code))
        }
        val attendanceScreenCount = scalarLong(
            "SELECT COUNT(*) FROM screens WHERE screen_name='attendance' AND is_active=1 AND archived=0"
        )
        if (attendanceScreenCount > 0L) {
            codes.forEach { code ->
                assertEquals("V89 must bind $code to active attendance screen", 1,
                    scalarLong("""SELECT COUNT(*) FROM screen_permissions sp
                        JOIN screens s ON s.id=sp.screen_id JOIN permissions p ON p.id=sp.permission_id
                        WHERE s.screen_name='attendance' AND p.permission_code=? AND sp.is_granted=1""", code))
            }
        }
        val roleCode = sqlDb.rawQuery(
            "SELECT role_code FROM roles WHERE id=4 AND is_active=1 AND is_deleted=0", null
        ).use { c -> require(c.moveToFirst()) { "Seeded CASHIER role id=4 must exist" }; c.getString(0) }
        assertEquals("CASHIER", roleCode.uppercase())
        companyId = sqlDb.insertOrThrow("companies", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("company_code", "T-ATT-" + UUID.randomUUID().toString().take(8))
            put("company_name", "Attendance Permission Test Company")
            put("status", "active")
            put("is_deleted", 0)
        })
        stationId = sqlDb.insertOrThrow("stations", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("station_code", "T-ATT-" + UUID.randomUUID().toString().take(8))
            put("station_name", "Attendance Permission Test Station")
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        viewerId = sqlDb.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "attendance-viewer-" + UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash")
            put("password_salt", "synthetic-test-password-salt")
            put("full_name", "Attendance Bridge Viewer")
            put("role_id", 4)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        token = "attendance-viewer-session-" + UUID.randomUUID()
        require(helper.createUserSession(viewerId, token, "2099-12-31 23:59:59") > 0L)
        require(helper.getActiveSessionUserId(token) == viewerId)
        activity = MainActivity()
        ContextWrapper::class.java.getDeclaredField("mBase").apply {
            isAccessible = true
            set(activity, context)
        }
        MainActivity::class.java.getDeclaredField("dbHelper").apply {
            isAccessible = true
            set(activity, helper)
        }
        MainActivity::class.java.getDeclaredField("geminiHelper").apply {
            isAccessible = true
            set(activity, GeminiAIHelper(context))
        }
        activity.sharedPrefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        activity.sharedPrefs.edit().clear()
            .putString("auth_token", token)
            .putLong("user_id", viewerId)
            .commit()
        bridge = activity.WebAppInterface(context, activity)
    }

    @After
    fun tearDown() {
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun t_b4_4_1_viewerCannotCreateAttendance() =
        assertDenied("hr.attendance.create") { bridge.saveAttendanceRecord("{}") }

    @Test
    fun t_b4_4_2_viewerCannotUpdateAttendance() =
        assertDenied("hr.attendance.update") { bridge.updateAttendanceRecord(1L, "{}") }

    @Test
    fun t_b4_4_3_viewerCannotDeleteAttendance() =
        assertDenied("hr.attendance.delete") { bridge.deleteAttendanceRecord(1L) }

    @Test
    fun t_b4_4_4_viewerCannotApproveAttendance() =
        assertDenied("hr.attendance.approve") { bridge.resolveAttendanceRecord(1L, "test") }

    @Test
    fun t_b4_4_11_legacyHrCreateGrantMapsToAttendanceCreate() {
        val db = helper.writableDatabase
        val legacyPermissionId = scalarLong(
            "SELECT id FROM permissions WHERE permission_code='hr.create' AND is_active=1 AND is_deleted=0"
        )
        val targetPermissionId = scalarLong(
            "SELECT id FROM permissions WHERE permission_code='hr.attendance.create'"
        )
        db.delete("role_permissions", "role_id=? AND permission_id=? AND station_id=?",
            arrayOf("4", targetPermissionId.toString(), stationId.toString()))
        db.insertOrThrow("role_permissions", null, ContentValues().apply {
            put("uuid", "T-B4-4-LEGACY-" + UUID.randomUUID())
            put("role_id", 4)
            put("permission_id", legacyPermissionId)
            put("station_id", stationId)
            put("branch_id", null as String?)
            put("can_create", 1)
            put("can_read", 0)
            put("can_update", 0)
            put("can_delete", 0)
            put("can_export", 0)
            put("can_print", 0)
            put("can_approve", 0)
            put("created_by", viewerId)
            put("is_deleted", 0)
        })
        db.beginTransaction()
        try {
            DatabaseHelper::class.java.getDeclaredMethod("migrateToV89", android.database.sqlite.SQLiteDatabase::class.java)
                .apply { isAccessible = true; invoke(helper, db) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        assertTrue("Legacy hr.create must grant hr.attendance.create",
            helper.hasPermission(viewerId, "hr.attendance.create", stationId))
    }

    @Test
    fun t_b4_4_14_stationManagerIsNotDeniedByAttendanceOperations() {
        helper.writableDatabase.execSQL("UPDATE users SET role_id=3 WHERE id=?", arrayOf(viewerId))
        val calls = listOf(
            "saveAttendanceRecord" to { bridge.saveAttendanceRecord("{}") },
            "updateAttendanceRecord" to { bridge.updateAttendanceRecord(1L, "{}") },
            "deleteAttendanceRecord" to { bridge.deleteAttendanceRecord(1L) },
            "resolveAttendanceRecord" to { bridge.resolveAttendanceRecord(1L, "test") }
        )
        calls.forEach { (operation, invoke) -> assertNotPermissionDenied(operation, invoke()) }
    }

    private fun assertDenied(permission: String, invoke: () -> String) {
        assertFalse("CASHIER fixture must not have $permission",
            helper.hasPermission(viewerId, permission, stationId))
        val response = JSONObject(invoke())
        assertFalse("Viewer operation requiring $permission must be denied: $response",
            response.optBoolean("success"))
        assertTrue("Response must identify $permission: $response",
            response.optString("error").contains(permission))
        assertTrue("Expected station-scoped PERMISSION_DENIED audit for $permission",
            scalarLong("""SELECT COUNT(*) FROM audit_logs
                WHERE user_id=? AND action_type='PERMISSION_DENIED'
                  AND table_name='Native Bridge'
                  AND CAST(json_extract(new_row_json, '$.station_id') AS INTEGER)=?
                  AND new_row_json LIKE ?""",
                viewerId, stationId, "%\"permission\":\"$permission\"%") >= 1L)
    }

    private fun assertNotPermissionDenied(operation: String, raw: String) {
        val response = JSONObject(raw)
        val error = response.optString("error")
        assertFalse("$operation must not be rejected by Attendance RBAC: $response",
            error.contains("ليس لديك صلاحية") || error.contains("hr.attendance."))
    }

    private fun scalarLong(sql: String, vararg args: Any): Long =
        helper.readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }
}
