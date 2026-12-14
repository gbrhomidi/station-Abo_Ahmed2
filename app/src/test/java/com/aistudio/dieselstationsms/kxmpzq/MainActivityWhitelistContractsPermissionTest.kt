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
class MainActivityWhitelistContractsPermissionTest {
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
    fun t_w_1_cashierViewerCannotReadWhitelistAndDenialIsAudited() {
        assertFalse("CASHIER fixture must not have whitelist.read",
            helper.hasPermission(viewerId, "whitelist.read", stationId))
        val response = JSONObject(bridge.getWhitelist())
        assertFalse("Viewer whitelist read must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify whitelist.read: $response",
            response.optString("error").contains("whitelist.read"))
        assertDenialAudit("whitelist.read")
    }

    @Test
    fun t_w_2_cashierViewerCannotAddWhitelistAndDatabaseRemainsUnchanged() {
        assertFalse("CASHIER fixture must not have whitelist.create",
            helper.hasPermission(viewerId, "whitelist.create", stationId))
        val before = scalarLong("SELECT COUNT(*) FROM sms_whitelist")
        val response = JSONObject(bridge.addWhitelist("""{"phone":"+967770000201","name":"Denied Add"}"""))
        assertFalse("Viewer whitelist add must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify whitelist.create: $response",
            response.optString("error").contains("whitelist.create"))
        assertEquals("Denied add must not insert a whitelist row", before,
            scalarLong("SELECT COUNT(*) FROM sms_whitelist"))
        assertDenialAudit("whitelist.create")
    }

    @Test
    fun t_w_3_cashierViewerCannotUpdateWhitelistAndExistingRowRemainsUnchanged() {
        assertFalse("CASHIER fixture must not have whitelist.update",
            helper.hasPermission(viewerId, "whitelist.update", stationId))
        assertTrue("Whitelist fixture must be inserted",
            helper.addToSmsWhitelist("+967770000202", "Original Whitelist Name"))
        // addToSmsWhitelist stores Yemen numbers in canonical 967XXXXXXXXX form.
        val before = whitelistRow("967770000202")
        val response = JSONObject(bridge.updateWhitelist(
            """{"phone":"+967770000202","name":"Unauthorized Change","enabled":0}"""
        ))
        assertFalse("Viewer whitelist update must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify whitelist.update: $response",
            response.optString("error").contains("whitelist.update"))
        assertEquals("Denied update must preserve the existing whitelist row", before,
            whitelistRow("967770000202"))
        assertDenialAudit("whitelist.update")
    }

    @Test
    fun t_w_4_cashierViewerCannotRemoveWhitelistAndExistingRowRemainsPresent() {
        assertFalse("CASHIER fixture must not have whitelist.delete",
            helper.hasPermission(viewerId, "whitelist.delete", stationId))
        assertTrue("Whitelist fixture must be inserted",
            helper.addToSmsWhitelist("+967770000203", "Protected Whitelist Row"))
        // addToSmsWhitelist stores Yemen numbers in canonical 967XXXXXXXXX form.
        val before = scalarLong("SELECT COUNT(*) FROM sms_whitelist WHERE phone = ?",
            "967770000203")
        val response = JSONObject(bridge.removeWhitelist("""{"phone":"+967770000203"}"""))
        assertFalse("Viewer whitelist remove must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify whitelist.delete: $response",
            response.optString("error").contains("whitelist.delete"))
        assertEquals("Denied remove must preserve the whitelist row", before,
            scalarLong("SELECT COUNT(*) FROM sms_whitelist WHERE phone = ?", "967770000203"))
        assertEquals(1L, before)
        assertDenialAudit("whitelist.delete")
    }


    @Test
    fun t_w_5_cashierViewerCannotReadWhitelistPageAndDenialIsAudited() {
        assertFalse("CASHIER fixture must not have whitelist.read",
            helper.hasPermission(viewerId, "whitelist.read", stationId))
        val response = JSONObject(bridge.getWhitelistPage("{}"))
        assertFalse("Viewer typed whitelist read must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify whitelist.read: $response",
            response.optString("error").contains("whitelist.read"))
        assertDenialAudit("whitelist.read")
    }

    @Test
    fun t_w_6_cashierViewerCannotAddWhitelistRecordTypedAndDatabaseRemainsUnchanged() {
        assertFalse("CASHIER fixture must not have whitelist.create",
            helper.hasPermission(viewerId, "whitelist.create", stationId))
        val before = scalarLong("SELECT COUNT(*) FROM sms_whitelist")
        val response = JSONObject(bridge.addWhitelistRecordTyped(
            """{"phone":"967770000206","name":"Denied Typed Add","enabled":1}"""
        ))
        assertFalse("Viewer typed whitelist add must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify whitelist.create: $response",
            response.optString("error").contains("whitelist.create"))
        assertEquals("Denied typed add must not insert a whitelist row", before,
            scalarLong("SELECT COUNT(*) FROM sms_whitelist"))
        assertDenialAudit("whitelist.create")
    }

    @Test
    fun t_w_7_cashierViewerCannotUpdateWhitelistRecordTypedAndExistingRowRemainsUnchanged() {
        assertFalse("CASHIER fixture must not have whitelist.update",
            helper.hasPermission(viewerId, "whitelist.update", stationId))
        val id = helper.addWhitelistRecordTyped(JSONObject().apply {
            put("phone", "967770000207")
            put("name", "Original Typed Whitelist Name")
            put("enabled", 1)
        })
        assertTrue("Typed whitelist fixture must be inserted", id > 0L)
        val before = whitelistRow("967770000207")
        val response = JSONObject(bridge.updateWhitelistRecordTyped(
            """{"id":$id,"phone":"967770000207","name":"Unauthorized Typed Change","enabled":0}"""
        ))
        assertFalse("Viewer typed whitelist update must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify whitelist.update: $response",
            response.optString("error").contains("whitelist.update"))
        assertEquals("Denied typed update must preserve the existing whitelist row", before,
            whitelistRow("967770000207"))
        assertDenialAudit("whitelist.update")
    }

    @Test
    fun t_w_8_cashierViewerCannotDeleteWhitelistRecordTypedAndExistingRowRemainsPresent() {
        assertFalse("CASHIER fixture must not have whitelist.delete",
            helper.hasPermission(viewerId, "whitelist.delete", stationId))
        val id = helper.addWhitelistRecordTyped(JSONObject().apply {
            put("phone", "967770000208")
            put("name", "Protected Typed Whitelist Row")
            put("enabled", 1)
        })
        assertTrue("Typed whitelist fixture must be inserted", id > 0L)
        val before = scalarLong("SELECT COUNT(*) FROM sms_whitelist WHERE id = ?", id)
        val response = JSONObject(bridge.deleteWhitelistRecordTyped(id))
        assertFalse("Viewer typed whitelist delete must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify whitelist.delete: $response",
            response.optString("error").contains("whitelist.delete"))
        assertEquals("Denied typed delete must preserve the whitelist row", before,
            scalarLong("SELECT COUNT(*) FROM sms_whitelist WHERE id = ?", id))
        assertEquals(1L, before)
        assertDenialAudit("whitelist.delete")
    }


    @Test
    fun t_w_9_stationManagerIsNotDeniedByAllEightWhitelistOperations() {
        helper.writableDatabase.execSQL("UPDATE users SET role_id = 3 WHERE id = ?", arrayOf(viewerId))
        val calls = listOf(
            "getWhitelist" to { bridge.getWhitelist() },
            "addWhitelist" to { bridge.addWhitelist("""{"phone":"967770000209","name":"Manager Add"}""") },
            "updateWhitelist" to { bridge.updateWhitelist("""{"phone":"967770000209","name":"Manager Updated","enabled":1}""") },
            "removeWhitelist" to { bridge.removeWhitelist("""{"phone":"967770000209"}""") },
            "getWhitelistPage" to { bridge.getWhitelistPage("{}") },
            "addWhitelistRecordTyped" to { bridge.addWhitelistRecordTyped("""{"phone":"967770000210","name":"Manager Typed Add","enabled":1}""") },
            "updateWhitelistRecordTyped" to { bridge.updateWhitelistRecordTyped("""{"id":1,"phone":"967770000210","name":"Manager Typed Update","enabled":1}""") },
            "deleteWhitelistRecordTyped" to { bridge.deleteWhitelistRecordTyped(1L) }
        )
        calls.forEach { (operation, invoke) ->
            val response = JSONObject(invoke())
            val error = response.optString("error")
            assertFalse("$operation must not be permission-denied: $response",
                error.contains("ليس لديك صلاحية") || error.contains("whitelist."))
        }
    }

    @Test
    fun t_w_10_whitelistReadOnlyAllowsGetWhitelist() {
        setPermission("whitelist.read", true)
        setPermission("whitelist.create", false)
        assertTrue(helper.hasPermission(viewerId, "whitelist.read", stationId))
        assertFalse(helper.hasPermission(viewerId, "whitelist.create", stationId))
        val response = JSONObject(bridge.getWhitelist())
        assertTrue("Read-only permission must allow getWhitelist: $response",
            response.optBoolean("success"))
    }

    @Test
    fun t_w_11_whitelistReadOnlyCannotAddAndDenialIsAudited() {
        setPermission("whitelist.read", true)
        setPermission("whitelist.create", false)
        assertTrue(helper.hasPermission(viewerId, "whitelist.read", stationId))
        assertFalse(helper.hasPermission(viewerId, "whitelist.create", stationId))
        val before = scalarLong("SELECT COUNT(*) FROM sms_whitelist")
        val response = JSONObject(bridge.addWhitelist(
            """{"phone":"967770000211","name":"Read Only Denied"}"""
        ))
        assertFalse("Read-only user must not add whitelist rows: $response", response.optBoolean("success"))
        assertTrue("Response must identify whitelist.create: $response",
            response.optString("error").contains("whitelist.create"))
        assertEquals(before, scalarLong("SELECT COUNT(*) FROM sms_whitelist"))
        assertDenialAudit("whitelist.create")
    }

    private fun setPermission(code: String, granted: Boolean) {
        val permissionId = helper.readableDatabase.rawQuery(
            "SELECT id FROM permissions WHERE permission_code=?",
            arrayOf(code)
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Permission $code must exist" }
            cursor.getLong(0)
        }
        helper.writableDatabase.delete("user_permissions", "user_id=? AND permission_id=?",
            arrayOf(viewerId.toString(), permissionId.toString()))
        helper.writableDatabase.insertOrThrow("user_permissions", null, ContentValues().apply {
            put("user_id", viewerId)
            put("permission_id", permissionId)
            put("is_granted", if (granted) 1 else 0)
            put("reason", "B4.2b permission boundary test")
            put("set_by", viewerId)
        })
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
