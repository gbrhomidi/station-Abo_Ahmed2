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
class MainActivityFinancePermissionTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var activity: MainActivity
    private lateinit var bridge: MainActivity.WebAppInterface
    private var companyId = 0L
    private var stationId = 0L
    private var viewerId = 0L
    private val roleId = 4L
    private val prefsName = "finance_bridge_permission_test"
    private lateinit var token: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val db = helper.writableDatabase

        val roleCode = db.rawQuery(
            "SELECT role_code FROM roles WHERE id = ? AND is_active = 1 AND is_deleted = 0",
            arrayOf(roleId.toString())
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Seeded CASHIER role id=4 must exist" }
            cursor.getString(0)
        }
        require(roleCode.equals("CASHIER", ignoreCase = true)) {
            "Expected role_id=4 to be CASHIER, found $roleCode"
        }

        companyId = db.insertOrThrow("companies", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("company_code", "T-FIN-" + UUID.randomUUID().toString().take(8))
            put("company_name", "Finance Permission Test Company")
            put("status", "active")
            put("is_deleted", 0)
        })
        stationId = db.insertOrThrow("stations", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("station_code", "T-FIN-" + UUID.randomUUID().toString().take(8))
            put("station_name", "Finance Permission Test Station")
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        viewerId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "finance-viewer-" + UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash")
            put("password_salt", "synthetic-test-password-salt")
            put("full_name", "Finance Bridge Viewer")
            put("role_id", roleId)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })

        token = "finance-viewer-session-" + UUID.randomUUID()
        val sessionId = helper.createUserSession(viewerId, token, "2099-12-31 23:59:59")
        require(sessionId > 0L) { "Viewer session must be persisted in SQLite" }
        require(helper.getActiveSessionUserId(token) == viewerId) {
            "Persisted session must resolve to the CASHIER principal"
        }

        // Match the established Robolectric bridge-test harness: attach the application
        // context and inject only the real database dependency, without running onCreate().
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
    fun cashierCannotExchangeRateRead() {
        assertFalse("CASHIER must not have accounting.read", helper.hasPermission(viewerId, "accounting.read", stationId))
        val response = JSONObject(bridge.getExchangeRateRecords())
        assertFalse("Denied operation accounting.read: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.read", message.contains("صلاحية") || message.contains("accounting.read", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.read%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.read", denied >= 1L)
    }

    @Test
    fun cashierCannotExchangeRateCreate() {
        assertFalse("CASHIER must not have accounting.create", helper.hasPermission(viewerId, "accounting.create", stationId))
        val response = JSONObject(bridge.saveExchangeRateRecord("{}"))
        assertFalse("Denied operation accounting.create: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.create", message.contains("صلاحية") || message.contains("accounting.create", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.create%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.create", denied >= 1L)
    }

    @Test
    fun cashierCannotExchangeRateUpdate() {
        assertFalse("CASHIER must not have accounting.update", helper.hasPermission(viewerId, "accounting.update", stationId))
        val response = JSONObject(bridge.updateExchangeRateRecord(999L, "{}"))
        assertFalse("Denied operation accounting.update: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.update", message.contains("صلاحية") || message.contains("accounting.update", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.update%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.update", denied >= 1L)
    }

    @Test
    fun cashierCannotExchangeRateDelete() {
        assertFalse("CASHIER must not have accounting.delete", helper.hasPermission(viewerId, "accounting.delete", stationId))
        val response = JSONObject(bridge.deleteExchangeRateRecord(999L))
        assertFalse("Denied operation accounting.delete: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.delete", message.contains("صلاحية") || message.contains("accounting.delete", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.delete%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.delete", denied >= 1L)
    }

    @Test
    fun cashierCannotExchangeRateResolve() {
        assertFalse("CASHIER must not have accounting.update", helper.hasPermission(viewerId, "accounting.update", stationId))
        val response = JSONObject(bridge.resolveExchangeRateRecord(999L, "test"))
        assertFalse("Denied operation accounting.update: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.update", message.contains("صلاحية") || message.contains("accounting.update", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.update%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.update", denied >= 1L)
    }

    @Test
    fun cashierCannotBadDebtRead() {
        assertFalse("CASHIER must not have accounting.read", helper.hasPermission(viewerId, "accounting.read", stationId))
        val response = JSONObject(bridge.getBadDebtRecords())
        assertFalse("Denied operation accounting.read: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.read", message.contains("صلاحية") || message.contains("accounting.read", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.read%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.read", denied >= 1L)
    }

    @Test
    fun cashierCannotBadDebtCreate() {
        assertFalse("CASHIER must not have accounting.create", helper.hasPermission(viewerId, "accounting.create", stationId))
        val response = JSONObject(bridge.saveBadDebtRecord("{}"))
        assertFalse("Denied operation accounting.create: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.create", message.contains("صلاحية") || message.contains("accounting.create", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.create%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.create", denied >= 1L)
    }

    @Test
    fun cashierCannotBadDebtUpdate() {
        assertFalse("CASHIER must not have accounting.update", helper.hasPermission(viewerId, "accounting.update", stationId))
        val response = JSONObject(bridge.updateBadDebtRecord(999L, "{}"))
        assertFalse("Denied operation accounting.update: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.update", message.contains("صلاحية") || message.contains("accounting.update", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.update%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.update", denied >= 1L)
    }

    @Test
    fun cashierCannotBadDebtDelete() {
        assertFalse("CASHIER must not have accounting.delete", helper.hasPermission(viewerId, "accounting.delete", stationId))
        val response = JSONObject(bridge.deleteBadDebtRecord(999L))
        assertFalse("Denied operation accounting.delete: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.delete", message.contains("صلاحية") || message.contains("accounting.delete", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.delete%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.delete", denied >= 1L)
    }

    @Test
    fun cashierCannotBadDebtResolve() {
        assertFalse("CASHIER must not have accounting.update", helper.hasPermission(viewerId, "accounting.update", stationId))
        val response = JSONObject(bridge.resolveBadDebtRecord(999L, "test"))
        assertFalse("Denied operation accounting.update: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.update", message.contains("صلاحية") || message.contains("accounting.update", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.update%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.update", denied >= 1L)
    }

    @Test
    fun cashierCannotExpenseCategoryRead() {
        assertFalse("CASHIER must not have accounting.read", helper.hasPermission(viewerId, "accounting.read", stationId))
        val response = JSONObject(bridge.getExpenseCategoryRecords())
        assertFalse("Denied operation accounting.read: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.read", message.contains("صلاحية") || message.contains("accounting.read", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.read%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.read", denied >= 1L)
    }

    @Test
    fun cashierCannotExpenseCategoryCreate() {
        assertFalse("CASHIER must not have accounting.create", helper.hasPermission(viewerId, "accounting.create", stationId))
        val response = JSONObject(bridge.saveExpenseCategoryRecord("{}"))
        assertFalse("Denied operation accounting.create: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.create", message.contains("صلاحية") || message.contains("accounting.create", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.create%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.create", denied >= 1L)
    }

    @Test
    fun cashierCannotExpenseCategoryUpdate() {
        assertFalse("CASHIER must not have accounting.update", helper.hasPermission(viewerId, "accounting.update", stationId))
        val response = JSONObject(bridge.updateExpenseCategoryRecord(999L, "{}"))
        assertFalse("Denied operation accounting.update: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.update", message.contains("صلاحية") || message.contains("accounting.update", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.update%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.update", denied >= 1L)
    }

    @Test
    fun cashierCannotExpenseCategoryDelete() {
        assertFalse("CASHIER must not have accounting.delete", helper.hasPermission(viewerId, "accounting.delete", stationId))
        val response = JSONObject(bridge.deleteExpenseCategoryRecord(999L))
        assertFalse("Denied operation accounting.delete: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.delete", message.contains("صلاحية") || message.contains("accounting.delete", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.delete%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.delete", denied >= 1L)
    }

    @Test
    fun cashierCannotExpenseCategoryResolve() {
        assertFalse("CASHIER must not have accounting.update", helper.hasPermission(viewerId, "accounting.update", stationId))
        val response = JSONObject(bridge.resolveExpenseCategoryRecord(999L, "test"))
        assertFalse("Denied operation accounting.update: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.update", message.contains("صلاحية") || message.contains("accounting.update", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.update%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.update", denied >= 1L)
    }

    @Test
    fun cashierCannotBudgetRead() {
        assertFalse("CASHIER must not have accounting.read", helper.hasPermission(viewerId, "accounting.read", stationId))
        val response = JSONObject(bridge.getBudgetRecords())
        assertFalse("Denied operation accounting.read: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.read", message.contains("صلاحية") || message.contains("accounting.read", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.read%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.read", denied >= 1L)
    }

    @Test
    fun cashierCannotBudgetCreate() {
        assertFalse("CASHIER must not have accounting.create", helper.hasPermission(viewerId, "accounting.create", stationId))
        val response = JSONObject(bridge.saveBudgetRecord("{}"))
        assertFalse("Denied operation accounting.create: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.create", message.contains("صلاحية") || message.contains("accounting.create", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.create%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.create", denied >= 1L)
    }

    @Test
    fun cashierCannotBudgetUpdate() {
        assertFalse("CASHIER must not have accounting.update", helper.hasPermission(viewerId, "accounting.update", stationId))
        val response = JSONObject(bridge.updateBudgetRecord(999L, "{}"))
        assertFalse("Denied operation accounting.update: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.update", message.contains("صلاحية") || message.contains("accounting.update", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.update%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.update", denied >= 1L)
    }

    @Test
    fun cashierCannotBudgetDelete() {
        assertFalse("CASHIER must not have accounting.delete", helper.hasPermission(viewerId, "accounting.delete", stationId))
        val response = JSONObject(bridge.deleteBudgetRecord(999L))
        assertFalse("Denied operation accounting.delete: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.delete", message.contains("صلاحية") || message.contains("accounting.delete", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.delete%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.delete", denied >= 1L)
    }

    @Test
    fun cashierCannotBudgetResolve() {
        assertFalse("CASHIER must not have accounting.update", helper.hasPermission(viewerId, "accounting.update", stationId))
        val response = JSONObject(bridge.resolveBudgetRecord(999L, "test"))
        assertFalse("Denied operation accounting.update: $response", response.optBoolean("success", false))
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denial must identify accounting.update", message.contains("صلاحية") || message.contains("accounting.update", ignoreCase = true))
        val denied = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE ?", arrayOf(viewerId.toString(), "%accounting.update%")).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        assertTrue("Expected audited denial for accounting.update", denied >= 1L)
    }
    @Test
    fun explicitAccountingReadGrantPassesFinanceListGate() {
        val db = helper.writableDatabase
        val permissionId = db.rawQuery("SELECT id FROM permissions WHERE permission_code = 'accounting.read' AND is_active = 1 AND is_deleted = 0", null).use { c -> require(c.moveToFirst()) { "accounting.read must be seeded" }; c.getLong(0) }
        db.insertOrThrow("user_permissions", null, ContentValues().apply { put("user_id", viewerId); put("permission_id", permissionId); put("is_granted", 1); put("reason", "B4.5 Finance read test"); put("set_by", viewerId) })
        assertTrue(helper.hasPermission(viewerId, "accounting.read", stationId))
        val response = JSONObject(bridge.getExchangeRateRecords())
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertFalse("Explicit accounting.read must pass the permission gate: $response", message.contains("لا تملك صلاحية accounting.read"))
    }

    @Test
    fun legacyVehicleListDoesNotAcquireFinancePermissionRequirement() {
        val response = JSONObject(bridge.getVehicleRecords())
        val message = response.optString("error", "") + " " + response.optString("message", "")
        assertFalse("Legacy vehicle call must not require accounting permission: $response", message.contains("accounting."))
    }


    @Test
    fun t_v91_1_expensesScreenExistsAndIsActive() {
        assertEquals(1L, scalarLong("SELECT COUNT(*) FROM screens WHERE screen_name='expenses' AND is_active=1 AND archived=0"))
    }

    @Test
    fun t_v91_2_fiveExpensesPermissionsExistAndAreActive() {
        assertEquals(5L, scalarLong("""SELECT COUNT(*) FROM permissions
            WHERE permission_code IN ('expenses.read','expenses.create','expenses.update','expenses.delete','expenses.approve')
              AND is_active=1 AND is_deleted=0"""))
    }

    @Test
    fun t_v91_3_fiveExpensesPermissionsAreLinkedToScreen() {
        assertEquals(5L, scalarLong("""SELECT COUNT(*) FROM screen_permissions
            WHERE screen_id=(SELECT id FROM screens WHERE screen_name='expenses')
              AND permission_id IN (SELECT id FROM permissions
                WHERE permission_code IN ('expenses.read','expenses.create','expenses.update','expenses.delete','expenses.approve'))
              AND is_granted=1"""))
    }

    @Test
    fun t_v91_4_stationManagerHasExpensesApprove() {
        val managerRoleId = helper.readableDatabase.rawQuery(
            "SELECT id FROM roles WHERE role_code='STATION_MANAGER' AND is_active=1 AND is_deleted=0 ORDER BY id LIMIT 1", null
        ).use { c -> assertTrue("STATION_MANAGER role must exist", c.moveToFirst()); c.getLong(0) }
        val managerId = createV91User(managerRoleId, "expenses-manager")
        assertTrue("STATION_MANAGER should have expenses.approve (privileged)", helper.hasPermission(managerId, "expenses.approve", stationId))
    }

    @Test
    fun t_v91_5_viewerHasNoExpensesApprove() {
        // The production role catalogue has no VIEWER role; CASHIER is the least-privileged
        // seeded role and is used here as the read-only Viewer fixture.
        val viewerRoleId = 4L
        assertEquals("Viewer fixture must use the seeded CASHIER role", "CASHIER",
            helper.readableDatabase.rawQuery("SELECT role_code FROM roles WHERE id=?", arrayOf(viewerRoleId.toString()))
                .use { c -> assertTrue("CASHIER role must exist", c.moveToFirst()); c.getString(0) })
        val testViewerId = createV91User(viewerRoleId, "expenses-viewer")
        assertFalse("Viewer should NOT have expenses.approve", helper.hasPermission(testViewerId, "expenses.approve", stationId))
    }

    @Test
    fun t_v91_6_noAutomaticExpensesRoleGrants() {
        assertEquals(0L, scalarLong("""SELECT COUNT(*) FROM role_permissions
            WHERE permission_id IN (SELECT id FROM permissions
              WHERE permission_code IN ('expenses.read','expenses.create','expenses.update','expenses.delete','expenses.approve'))"""))
    }

    @Test
    fun t_v91_7_migrationIsIdempotent() {
        val db = helper.writableDatabase
        val before = listOf(
            scalarLong("SELECT COUNT(*) FROM screens WHERE screen_name='expenses'"),
            scalarLong("SELECT COUNT(*) FROM permissions WHERE permission_code LIKE 'expenses.%'"),
            scalarLong("SELECT COUNT(*) FROM screen_permissions WHERE screen_id=(SELECT id FROM screens WHERE screen_name='expenses')")
        )
        db.beginTransaction()
        try {
            DatabaseHelper::class.java.getDeclaredMethod("migrateToV91", android.database.sqlite.SQLiteDatabase::class.java).apply {
                isAccessible = true
                invoke(helper, db)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val after = listOf(
            scalarLong("SELECT COUNT(*) FROM screens WHERE screen_name='expenses'"),
            scalarLong("SELECT COUNT(*) FROM permissions WHERE permission_code LIKE 'expenses.%'"),
            scalarLong("SELECT COUNT(*) FROM screen_permissions WHERE screen_id=(SELECT id FROM screens WHERE screen_name='expenses')")
        )
        assertEquals("V91 rerun must not change screen/permission/link counts", before, after)
    }

    private fun createV91User(roleId: Long, prefix: String): Long =
        helper.writableDatabase.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "$prefix-" + UUID.randomUUID().toString().take(10))
            put("password_hash", "test-only")
            put("password_salt", "test-only")
            put("full_name", "V91 $prefix fixture")
            put("role_id", roleId)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })

    private fun scalarLong(sql: String, vararg args: Any): Long = helper.readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
}