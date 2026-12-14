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
class MainActivityContractsPermissionTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var activity: MainActivity
    private lateinit var bridge: MainActivity.WebAppInterface
    private var companyId = 0L
    private var stationId = 0L
    private var viewerId = 0L
    private val prefsName = "whitelist_contracts_permission_test"
    private lateinit var token: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val db = helper.writableDatabase
        val roleCode = db.rawQuery(
            "SELECT role_code FROM roles WHERE id = 4 AND is_active = 1 AND is_deleted = 0",
            null
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Seeded CASHIER role id=4 must exist" }
            cursor.getString(0)
        }
        assertEquals("CASHIER", roleCode.uppercase())

        companyId = db.insertOrThrow("companies", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("company_code", "T-WL-" + UUID.randomUUID().toString().take(8))
            put("company_name", "Whitelist Permission Test Company")
            put("status", "active")
            put("is_deleted", 0)
        })
        stationId = db.insertOrThrow("stations", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("station_code", "T-WL-" + UUID.randomUUID().toString().take(8))
            put("station_name", "Whitelist Permission Test Station")
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        viewerId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "wl-viewer-" + UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash")
            put("password_salt", "synthetic-test-password-salt")
            put("full_name", "Whitelist Bridge Viewer")
            put("role_id", 4)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        token = "wl-viewer-session-" + UUID.randomUUID()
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
    fun t_c_1_cashierViewerCannotReadContractsAndDenialIsAudited() {
        assertFalse("CASHIER fixture must not have contracts.read",
            helper.hasPermission(viewerId, "contracts.read", stationId))
        val response = JSONObject(bridge.getContracts(false))
        assertFalse("Viewer contracts read must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify contracts.read: $response",
            response.optString("error").contains("contracts.read"))
        assertDenialAudit("contracts.read")
    }

    @Test
    fun t_c_2_cashierViewerCannotReadContractBundleAndDenialIsAudited() {
        assertFalse("CASHIER fixture must not have contracts.read",
            helper.hasPermission(viewerId, "contracts.read", stationId))
        val response = JSONObject(bridge.getContractBundle(1L))
        assertFalse("Viewer contract bundle read must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify contracts.read: $response",
            response.optString("error").contains("contracts.read"))
        assertDenialAudit("contracts.read")
    }

    @Test
    fun t_c_3_cashierViewerCannotReadContractPartiesAndDenialIsAudited() {
        assertFalse("CASHIER fixture must not have contracts.read",
            helper.hasPermission(viewerId, "contracts.read", stationId))
        val response = JSONObject(bridge.getContractParties())
        assertFalse("Viewer contract parties read must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify contracts.read: $response",
            response.optString("error").contains("contracts.read"))
        assertDenialAudit("contracts.read")
    }

    @Test
    fun t_c_4_cashierViewerCannotScheduleAsyncContractBundleReadAndDenialIsAudited() {
        assertFalse("CASHIER fixture must not have contracts.read",
            helper.hasPermission(viewerId, "contracts.read", stationId))
        val response = JSONObject(bridge.getContractBundleAsync("tc-4", 1L))
        assertFalse("Viewer async contract bundle read must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify contracts.read: $response",
            response.optString("error").contains("contracts.read"))
        assertDenialAudit("contracts.read")
    }


    @Test
    fun t_c_5_viewerCannotSaveContractAndDenialIsAudited() {
        assertDenied("contracts.create") { bridge.saveContract("""{"id":0,"contract_number":"DENIED-CREATE"}""") }
    }

    @Test
    fun t_c_6_viewerCannotDeleteContractAndDenialIsAudited() {
        assertDenied("contracts.delete") { bridge.deleteContract(1L) }
    }

    @Test
    fun t_c_7_viewerCannotArchiveContractAndDenialIsAudited() {
        assertDenied("contracts.update") { bridge.archiveContract(1L) }
    }

    @Test
    fun t_c_8_viewerCannotRestoreContractAndDenialIsAudited() {
        assertDenied("contracts.update") { bridge.restoreContract(1L) }
    }

    @Test
    fun t_c_9_viewerCannotCloneContractAndDenialIsAudited() {
        assertDenied("contracts.create") { bridge.cloneContract(1L, "{}") }
    }

    @Test
    fun t_c_10_viewerCannotChangeContractStatusAndDenialIsAudited() {
        assertDenied("contracts.update") { bridge.changeContractStatus(1L, "active", "test") }
    }

    @Test
    fun t_c_11_viewerCannotGenerateContractReportAndDenialIsAudited() {
        assertDenied("contracts.export") { bridge.generateContractReport("{}") }
    }

    @Test
    fun t_c_12_viewerCannotReadContractAuditAndDenialIsAudited() {
        assertDenied("contracts.audit") { bridge.getContractAudit(1L) }
    }

    private fun assertDenied(permission: String, invoke: () -> String) {
        assertFalse("CASHIER fixture must not have $permission",
            helper.hasPermission(viewerId, permission, stationId))
        val response = JSONObject(invoke())
        assertFalse("Viewer request must be denied for $permission: $response", response.optBoolean("success"))
        assertTrue("Response must identify $permission: $response",
            response.optString("error").contains(permission))
        assertDenialAudit(permission)
    }

    private fun assertDenialAudit(permission: String) {
        assertTrue(
            "Expected PERMISSION_DENIED audit for $permission",
            scalarLong(
                """SELECT COUNT(*) FROM audit_logs
                   WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                     AND table_name = 'Native Bridge'
                     AND new_row_json LIKE ?""",
                viewerId, "%\"permission\":\"$permission\"%"
            ) >= 1L
        )
    }

    private fun whitelistRow(phone: String): String =
        helper.readableDatabase.rawQuery(
            "SELECT phone || ':' || COALESCE(name,'') || ':' || enabled FROM sms_whitelist WHERE phone = ?",
            arrayOf(phone)
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Expected whitelist fixture for $phone" }
            cursor.getString(0)
        }

    private fun scalarLong(sql: String, vararg args: Any): Long =
        helper.readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
}
