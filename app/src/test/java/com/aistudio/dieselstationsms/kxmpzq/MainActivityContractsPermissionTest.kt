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


    @Test
    fun t_c_13_stationManagerIsNotDeniedByAllTwelveContractOperations() {
        helper.writableDatabase.execSQL("UPDATE users SET role_id = 3 WHERE id = ?", arrayOf(viewerId))
        assertEquals("STATION_MANAGER", helper.readableDatabase.rawQuery(
            "SELECT role_code FROM roles WHERE id = (SELECT role_id FROM users WHERE id = ?)",
            arrayOf(viewerId.toString())
        ).use { it.moveToFirst(); it.getString(0) })
        val partyId = createContractParty()
        val contractId = insertContract(partyId, "TC13-EXISTING")
        val newContract = contractJson(partyId, 0L, "TC13-NEW")
        val calls = listOf(
            "getContracts" to { bridge.getContracts(false) },
            "getContractBundle" to { bridge.getContractBundle(contractId) },
            "getContractParties" to { bridge.getContractParties() },
            "getContractBundleAsync" to { bridge.getContractBundleAsync("tc13", contractId) },
            "saveContract" to { bridge.saveContract(newContract) },
            "deleteContract" to { bridge.deleteContract(contractId) },
            "archiveContract" to { bridge.archiveContract(contractId) },
            "restoreContract" to { bridge.restoreContract(contractId) },
            "cloneContract" to { bridge.cloneContract(contractId, contractJson(partyId, 0L, "TC13-CLONE")) },
            "changeContractStatus" to { bridge.changeContractStatus(contractId, "active", "test") },
            "generateContractReport" to { bridge.generateContractReport("{}") },
            "getContractAudit" to { bridge.getContractAudit(contractId) }
        )
        calls.forEach { (operation, invoke) -> assertNotDenied("contracts", operation, invoke()) }
    }

    @Test
    fun t_c_14_contractsCreateOnlyAllowsNewContract() {
        setPermission("contracts.create", true)
        setPermission("contracts.update", false)
        assertTrue(helper.hasPermission(viewerId, "contracts.create", stationId))
        assertFalse(helper.hasPermission(viewerId, "contracts.update", stationId))
        val partyId = createContractParty()
        val response = JSONObject(bridge.saveContract(contractJson(partyId, 0L, "TC14-CREATE")))
        assertTrue("Create-only user should save a new contract: $response", response.optBoolean("success"))
    }

    @Test
    fun t_c_15_contractsCreateOnlyCannotEditExistingContractAndAuditsUpdate() {
        setPermission("contracts.create", true)
        setPermission("contracts.update", false)
        assertTrue(helper.hasPermission(viewerId, "contracts.create", stationId))
        assertFalse(helper.hasPermission(viewerId, "contracts.update", stationId))
        val partyId = createContractParty()
        val contractId = insertContract(partyId, "TC15-IMMUTABLE")
        val before = contractSnapshot(contractId)
        val payload = contractJson(partyId, contractId, "TC15-UNAUTHORIZED-EDIT")
        val response = JSONObject(bridge.saveContract(payload))

        assertFalse("Create-only edit must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify contracts.update: $response",
            response.optString("error").contains("contracts.update"))
        assertTrue(
            "Audit must record PERMISSION_DENIED for contracts.update and not create",
            scalarLong(
                """SELECT COUNT(*) FROM audit_logs
                   WHERE user_id=? AND action_type='PERMISSION_DENIED'
                     AND table_name='Native Bridge'
                     AND new_row_json LIKE ? AND new_row_json NOT LIKE ?""",
                viewerId, "%\\"permission\\":\\"contracts.update\\"%",
                "%\\"permission\\":\\"contracts.create\\"%"
            ) >= 1L
        )
        assertEquals("Denied edit must leave the contract unchanged", before, contractSnapshot(contractId))
    }

    @Test
    fun t_c_16_contractsUpdateOnlyCannotCreateNewContractAndAuditsCreate() {
        setPermission("contracts.create", false)
        setPermission("contracts.update", true)
        assertFalse(helper.hasPermission(viewerId, "contracts.create", stationId))
        assertTrue(helper.hasPermission(viewerId, "contracts.update", stationId))
        val partyId = createContractParty()
        val response = JSONObject(bridge.saveContract(contractJson(partyId, 0L, "TC16-DENIED-CREATE")))
        assertFalse("Update-only new contract must be denied: $response", response.optBoolean("success"))
        assertTrue("Response must identify contracts.create: $response",
            response.optString("error").contains("contracts.create"))
        assertTrue("Audit must record contracts.create", scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id=? AND action_type='PERMISSION_DENIED'
                 AND table_name='Native Bridge' AND new_row_json LIKE ?""",
            viewerId, "%\\"permission\\":\\"contracts.create\\"%"
        ) >= 1L)
    }

    private fun createContractParty(): Long {
        val typeId = helper.readableDatabase.rawQuery(
            "SELECT id FROM party_types ORDER BY id LIMIT 1", null
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Seeded party type is required" }
            cursor.getLong(0)
        }
        return helper.writableDatabase.insertOrThrow("parties", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("party_code", "TC-" + UUID.randomUUID().toString().take(8))
            put("party_type_id", typeId)
            put("station_id", stationId)
            put("legal_name", "Contracts Permission Test Party")
            put("commercial_name", "Contracts Permission Test Party")
            put("is_active", 1)
            put("is_deleted", 0)
        })
    }

    private fun contractJson(partyId: Long, id: Long, code: String): String =
        JSONObject().apply {
            put("id", id)
            put("contract_code", code + "-" + UUID.randomUUID().toString().take(6))
            put("contract_name", code)
            put("party_id", partyId)
            put("contract_type", "other")
            put("start_date", "2026-01-01")
            put("status", "draft")
            put("total_value", 100.0)
        }.toString()

    private fun insertContract(partyId: Long, name: String): Long =
        helper.writableDatabase.insertOrThrow("contracts", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("contract_code", name + "-" + UUID.randomUUID().toString().take(6))
            put("contract_name", name)
            put("party_id", partyId)
            put("contract_type", "other")
            put("start_date", "2026-01-01")
            put("status", "draft")
            put("created_by", viewerId)
        })

    private fun contractSnapshot(id: Long): String =
        helper.readableDatabase.rawQuery(
            "SELECT contract_code || '|' || contract_name || '|' || status FROM contracts WHERE id=?",
            arrayOf(id.toString())
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Contract $id must exist" }
            cursor.getString(0)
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

    private fun assertNotDenied(module: String, operation: String, raw: String) {
        val response = JSONObject(raw)
        val error = response.optString("error")
        assertFalse("$operation must not be denied: $response",
            error.contains("ليس لديك صلاحية") || error.contains("$module."))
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
