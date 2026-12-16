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
class MainActivityDocumentsPermissionTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var activity: MainActivity
    private lateinit var bridge: MainActivity.WebAppInterface
    private var companyId = 0L
    private var stationId = 0L
    private var viewerId = 0L
    private val prefsName = "documents_permission_test"
    private lateinit var token: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val sqlDb = helper.writableDatabase
        assertEquals("V88 migration must be active", 88, sqlDb.version)
        val codes = listOf("documents.read", "documents.create", "documents.update", "documents.delete")
        codes.forEach { code ->
            assertEquals("V88 must seed exactly one active $code", 1,
                scalarLong("SELECT COUNT(*) FROM permissions WHERE permission_code=? AND module='documents' AND module_name_ar='المستندات' AND is_active=1 AND is_deleted=0", code))
            assertEquals("V88 must bind $code to documents screen", 1,
                scalarLong("""SELECT COUNT(*) FROM screen_permissions sp
                    JOIN screens s ON s.id=sp.screen_id JOIN permissions p ON p.id=sp.permission_id
                    WHERE s.screen_name='documents' AND s.module='documents'
                      AND p.permission_code=? AND sp.is_granted=1""", code))
        }
        val roleCode = sqlDb.rawQuery(
            "SELECT role_code FROM roles WHERE id=4 AND is_active=1 AND is_deleted=0", null
        ).use { c -> require(c.moveToFirst()) { "Seeded CASHIER role id=4 must exist" }; c.getString(0) }
        assertEquals("CASHIER", roleCode.uppercase())
        companyId = sqlDb.insertOrThrow("companies", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("company_code", "T-DOC-" + UUID.randomUUID().toString().take(8))
            put("company_name", "Documents Permission Test Company")
            put("status", "active")
            put("is_deleted", 0)
        })
        stationId = sqlDb.insertOrThrow("stations", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("station_code", "T-DOC-" + UUID.randomUUID().toString().take(8))
            put("station_name", "Documents Permission Test Station")
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        viewerId = sqlDb.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "documents-viewer-" + UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash")
            put("password_salt", "synthetic-test-password-salt")
            put("full_name", "Documents Bridge Viewer")
            put("role_id", 4)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        token = "documents-viewer-session-" + UUID.randomUUID()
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
    fun t_d_1_viewerCannotReadOperationalDocuments() =
        assertDenied("documents.read") { bridge.getDocumentRecords("{}") }

    @Test
    fun t_d_2_viewerCannotCreateOperationalDocument() =
        assertDenied("documents.create") { bridge.saveDocumentRecord("{}") }

    @Test
    fun t_d_3_viewerCannotUpdateOperationalDocument() =
        assertDenied("documents.update") { bridge.updateDocumentRecord(1L, "{}") }

    @Test
    fun t_d_4_viewerCannotDeleteOperationalDocument() =
        assertDenied("documents.delete") { bridge.deleteDocumentRecord(1L) }

    @Test
    fun t_d_5_viewerCannotResolveOperationalDocument() =
        assertDenied("documents.update") { bridge.resolveDocumentRecord(1L, "test") }

    @Test
    fun t_d_6_viewerCannotGenerateOperationalDocumentReport() =
        assertDenied("documents.read") { bridge.generateDocumentReport("{}") }

    @Test
    fun t_d_7_viewerCannotReadTypedDocuments() =
        assertDenied("documents.read") { bridge.getDocumentsPageTyped("{}") }

    @Test
    fun t_d_8_viewerCannotCreateTypedDocument() =
        assertDenied("documents.create") { bridge.addDocumentTyped("{}") }

    @Test
    fun t_d_9_viewerCannotUpdateTypedDocument() =
        assertDenied("documents.update") { bridge.updateDocumentTyped("""{"id":1}""") }

    @Test
    fun t_d_10_viewerCannotDeleteTypedDocument() =
        assertDenied("documents.delete") { bridge.deleteDocumentTyped(1L) }

    @Test
    fun t_d_11_stationManagerIsNotDeniedByAnyOfTheTenDocumentsOperations() {
        helper.writableDatabase.execSQL("UPDATE users SET role_id=3 WHERE id=?", arrayOf(viewerId))
        val calls = listOf(
            "getDocumentRecords" to { bridge.getDocumentRecords("{}") },
            "generateDocumentReport" to { bridge.generateDocumentReport("{}") },
            "saveDocumentRecord" to { bridge.saveDocumentRecord("{}") },
            "updateDocumentRecord" to { bridge.updateDocumentRecord(1L, "{}") },
            "deleteDocumentRecord" to { bridge.deleteDocumentRecord(1L) },
            "resolveDocumentRecord" to { bridge.resolveDocumentRecord(1L, "test") },
            "getDocumentsPageTyped" to { bridge.getDocumentsPageTyped("{}") },
            "addDocumentTyped" to { bridge.addDocumentTyped("{}") },
            "updateDocumentTyped" to { bridge.updateDocumentTyped("""{"id":1}""") },
            "deleteDocumentTyped" to { bridge.deleteDocumentTyped(1L) }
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
        assertFalse("$operation must not be rejected by Documents RBAC: $response",
            error.contains("ليس لديك صلاحية") || error.contains("documents."))
    }

    private fun scalarLong(sql: String, vararg args: Any): Long =
        helper.readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }
}
