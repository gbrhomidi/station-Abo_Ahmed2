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
class MainActivityEmployeePaymentsPermissionTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var activity: MainActivity
    private lateinit var bridge: MainActivity.WebAppInterface
    private var companyId = 0L
    private var stationId = 0L
    private var viewerId = 0L
    private val prefsName = "employee_payments_permission_test"
    private lateinit var token: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val sqlDb = helper.writableDatabase
        assertEquals("V88 migration must be active", 88, sqlDb.version)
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
            put("username", "employee-payments-viewer-" + UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash")
            put("password_salt", "synthetic-test-password-salt")
            put("full_name", "Employee Payments Bridge Viewer")
            put("role_id", 4)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        token = "employee-payments-viewer-session-" + UUID.randomUUID()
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
    fun t_ep_1_viewerCannotReadEmployeePaymentsPage() =
        assertDenied { bridge.getEmployeePaymentsPage("{}") }

    @Test
    fun t_ep_2_viewerCannotReadEmployeePaymentRecords() =
        assertDenied { bridge.getEmployeePaymentRecords("{}") }

    @Test
    fun t_ep_3_viewerCannotReadEmployeePaymentOperators() =
        assertDenied { bridge.getEmployeePaymentOperators() }

    @Test
    fun t_ep_4_viewerCannotReadEmployeePaymentSummary() =
        assertDenied { bridge.getEmployeePaymentSummary() }

    @Test
    fun t_ep_5_stationManagerIsNotDeniedByAnyEmployeePaymentRead() {
        helper.writableDatabase.execSQL("UPDATE users SET role_id=3 WHERE id=?", arrayOf(viewerId))
        val calls = listOf(
            "getEmployeePaymentsPage" to { bridge.getEmployeePaymentsPage("{}") },
            "getEmployeePaymentRecords" to { bridge.getEmployeePaymentRecords("{}") },
            "getEmployeePaymentOperators" to { bridge.getEmployeePaymentOperators() },
            "getEmployeePaymentSummary" to { bridge.getEmployeePaymentSummary() }
        )
        calls.forEach { (operation, invoke) -> assertNotPermissionDenied(operation, invoke()) }
    }

    private fun assertDenied(invoke: () -> String) {
        assertFalse("CASHIER fixture must not have hr.read",
            helper.hasPermission(viewerId, "hr.read", stationId))
        val response = JSONObject(invoke())
        assertFalse("Viewer employee payment read must be denied: $response",
            response.optBoolean("success"))
        assertTrue("Response must identify hr.read: $response",
            response.optString("error").contains("hr.read"))
        assertTrue("Expected station-scoped PERMISSION_DENIED audit",
            scalarLong("""SELECT COUNT(*) FROM audit_logs
                WHERE user_id=? AND action_type='PERMISSION_DENIED'
                  AND table_name='Native Bridge'
                  AND CAST(json_extract(new_row_json, '$.station_id') AS INTEGER)=?
                  AND new_row_json LIKE ?""",
                viewerId, stationId, "%\\\"permission\\\":\\\"hr.read\\\"%") >= 1L)
    }

    private fun assertNotPermissionDenied(operation: String, raw: String) {
        val response = JSONObject(raw)
        val error = response.optString("error")
        assertFalse("$operation must not be rejected by HR RBAC: $response",
            error.contains("ليس لديك صلاحية") || error.contains("hr."))
    }

    private fun scalarLong(sql: String, vararg args: Any): Long =
        helper.readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }
}
