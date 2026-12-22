package com.aistudio.dieselstationsms.kxmpzq
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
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
class MainActivityPayrollPermissionTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var activity: MainActivity
    private lateinit var bridge: MainActivity.WebAppInterface
    private var companyId = 0L
    private var stationId = 0L
    private var viewerId = 0L
    private val prefsName = "payroll_permission_test"
    private lateinit var token: String

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val db = helper.writableDatabase
        assertEquals("V92 migration must be active", 92, db.version)
        val role = db.rawQuery("SELECT role_code FROM roles WHERE id=4 AND is_active=1 AND is_deleted=0", null)
            .use { c -> require(c.moveToFirst()); c.getString(0) }
        assertEquals("CASHIER", role.uppercase())
        companyId = db.insertOrThrow("companies", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("company_code", "T-PAY-"+UUID.randomUUID().toString().take(8))
            put("company_name", "Payroll Permission Test"); put("status", "active"); put("is_deleted", 0)
        })
        stationId = db.insertOrThrow("stations", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("station_code", "T-PAY-"+UUID.randomUUID().toString().take(8))
            put("station_name", "Payroll Permission Test"); put("company_id", companyId); put("status", "active"); put("is_deleted", 0)
        })
        viewerId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("username", "payroll-viewer-"+UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash"); put("password_salt", "synthetic-test-password-salt")
            put("full_name", "Payroll Bridge Viewer"); put("role_id", 4); put("station_id", stationId)
            put("company_id", companyId); put("status", "active"); put("is_deleted", 0)
        })
        token = "payroll-viewer-session-"+UUID.randomUUID()
        require(helper.createUserSession(viewerId, token, "2099-12-31 23:59:59") > 0L)
        require(helper.getActiveSessionUserId(token) == viewerId)
        activity = MainActivity()
        ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible=true; set(activity, context) }
        MainActivity::class.java.getDeclaredField("dbHelper").apply { isAccessible=true; set(activity, helper) }
        MainActivity::class.java.getDeclaredField("geminiHelper").apply { isAccessible=true; set(activity, GeminiAIHelper(context)) }
        activity.sharedPrefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        activity.sharedPrefs.edit().clear().putString("auth_token", token).putLong("user_id", viewerId).commit()
        bridge = activity.WebAppInterface(context, activity)
    }

    @After fun tearDown() {
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun t_b4_4_5_viewerCannotSavePayrollRecord() = assertDenied("hr.payroll.create") { bridge.savePayrollRecord("{}") }
    @Test fun t_b4_4_6_viewerCannotUpdatePayrollRecord() = assertDenied("hr.payroll.update") { bridge.updatePayrollRecord(1L, "{}") }
    @Test fun t_b4_4_7_viewerCannotDeletePayrollRecord() = assertDenied("hr.payroll.delete") { bridge.deletePayrollRecord(1L) }
    @Test fun t_b4_4_8_viewerCannotResolvePayrollRecord() = assertDenied("hr.payroll.approve") { bridge.resolvePayrollRecord(1L, "test") }
    @Test fun t_b4_4_9_viewerCannotCreatePayrollRun() = assertDenied("hr.payroll.create") { bridge.createPayroll("{}") }
    @Test fun t_b4_4_10_viewerCannotPostPayrollAccrual() = assertDenied("hr.payroll.approve") { bridge.postPayrollAccrual(1L) }

    @Test fun t_b4_4_12_legacyHrCreateGrantAllowsPayrollCreateAfterV90Upgrade() {
        val db = helper.writableDatabase
        val oldId = db.rawQuery("SELECT id FROM permissions WHERE permission_code='hr.create' AND is_active=1 AND is_deleted=0", null)
            .use { c -> require(c.moveToFirst()); c.getLong(0) }
        db.insertOrThrow("role_permissions", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("role_id", 4L); put("permission_id", oldId)
            put("station_id", stationId); putNull("branch_id")
            put("can_create",1); put("can_read",0); put("can_update",0); put("can_delete",0)
            put("can_export",0); put("can_print",0); put("can_approve",0)
            put("created_at","2026-12-16 00:00:00"); put("updated_at","2026-12-16 00:00:00")
            put("created_by",viewerId); put("is_deleted",0)
        })
        db.version = 89
        DatabaseHelper.closeInstance(context)
        helper = DatabaseHelper.getInstance(context)
        assertEquals("V92 migration must also run after the V89 legacy fixture", 92, helper.writableDatabase.version)
        MainActivity::class.java.getDeclaredField("dbHelper").apply {
            isAccessible = true
            set(activity, helper)
        }
        assertTrue("hr.create must backfill to hr.payroll.create", helper.hasPermission(viewerId,"hr.payroll.create",stationId))
        val response = JSONObject(bridge.savePayrollRecord("{}"))
        assertFalse("Legacy grant must not be denied: $response", response.optString("error").contains("hr.payroll.create"))
    }

    private fun assertDenied(permission: String, invoke: () -> String) {
        assertFalse("CASHIER must not have $permission", helper.hasPermission(viewerId, permission, stationId))
        val before = scalar("SELECT COUNT(*) FROM payroll")
        val response = JSONObject(invoke())
        assertFalse("Operation must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify $permission: $response", response.optString("error").contains(permission))
        assertEquals("Denied operation must not change payroll rows", before, scalar("SELECT COUNT(*) FROM payroll"))
        assertTrue("Expected station-scoped denial audit for $permission", scalar(
            """SELECT COUNT(*) FROM audit_logs WHERE user_id=? AND action_type='PERMISSION_DENIED'
               AND table_name='Native Bridge'
               AND CAST(json_extract(new_row_json, '$.station_id') AS INTEGER)=?
               AND new_row_json LIKE ?""",
            viewerId, stationId, "%\"permission\":\"$permission\"%") >= 1L)
    }

    private fun scalar(sql: String, vararg args: Any): Long =
        helper.readableDatabase.rawQuery(sql,args.map{it.toString()}.toTypedArray()).use{c->if(c.moveToFirst())c.getLong(0)else 0L}
}
