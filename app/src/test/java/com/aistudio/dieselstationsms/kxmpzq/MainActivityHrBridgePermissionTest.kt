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
class MainActivityHrBridgePermissionTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var activity: MainActivity
    private lateinit var bridge: MainActivity.WebAppInterface
    private var companyId = 0L
    private var stationId = 0L
    private var viewerId = 0L
    private val roleId = 4L
    private val prefsName = "hr_bridge_permission_test"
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
            put("company_code", "T-HR-" + UUID.randomUUID().toString().take(8))
            put("company_name", "HR Permission Test Company")
            put("status", "active")
            put("is_deleted", 0)
        })
        stationId = db.insertOrThrow("stations", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("station_code", "T-HR-" + UUID.randomUUID().toString().take(8))
            put("station_name", "HR Permission Test Station")
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        viewerId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "hr-viewer-" + UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash")
            put("password_salt", "synthetic-test-password-salt")
            put("full_name", "HR Bridge Viewer")
            put("role_id", roleId)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })

        token = "hr-viewer-session-" + UUID.randomUUID()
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
    fun cashierViewerCannotCreateEmployeeAndDenialIsAudited() {
        val db = helper.writableDatabase
        assertFalse("CASHIER must not have hr.payroll.create", helper.hasPermission(viewerId, "hr.payroll.create", stationId))

        val beforeEmployees = scalarLong("SELECT COUNT(*) FROM employees")
        val response = JSONObject(
            bridge.saveEmployeeRecord(
                JSONObject()
                    .put("employee_code", "DENIED-HR-" + UUID.randomUUID().toString().take(8))
                    .put("full_name", "Must Not Be Created")
                    .put("job_title", "Operator")
                    .put("hire_date", "2026-01-01")
                    .put("station_id", stationId)
                    .toString()
            )
        )

        assertFalse("Bridge response must be unsuccessful: $response", response.optBoolean("success"))
        val error = response.optString("error") + " " + response.optString("message")
        assertTrue(
            "Denial must identify the missing permission; response=$response",
            error.contains("صلاحية") || error.contains("hr.payroll.create", ignoreCase = true)
        )

        val denialCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%"permission":"hr.create"%'""",
            viewerId
        )
        assertTrue("Expected an audited PERMISSION_DENIED for hr.create", denialCount >= 1L)
        assertEquals(
            "Denied saveEmployeeRecord must not create an employee row",
            beforeEmployees,
            scalarLong("SELECT COUNT(*) FROM employees")
        )
    }

    @Test
    fun t_b4_2_2_cashierViewerCannotUpdateEmployeeAndExistingRowRemainsUnchanged() {
        val db = helper.writableDatabase
        assertFalse(
            "CASHIER must not have hr.update",
            helper.hasPermission(viewerId, "hr.update", stationId)
        )

        val employeeId = db.insertOrThrow("employees", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("employee_code", "HR-UPD-" + UUID.randomUUID().toString().take(8))
            put("full_name", "Original Protected Employee")
            put("job_title", "Operator")
            put("hire_date", "2026-01-01")
            put("status", "active")
        })
        val beforeName = db.rawQuery(
            "SELECT full_name FROM employees WHERE id = ?",
            arrayOf(employeeId.toString())
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Employee fixture must exist before update" }
            cursor.getString(0)
        }

        val response = JSONObject(
            bridge.updateEmployeeRecord(
                employeeId,
                JSONObject()
                    .put("full_name", "Unauthorized Employee Change")
                    .put("station_id", stationId)
                    .toString()
            )
        )

        assertFalse("Bridge response must be unsuccessful: $response", response.optBoolean("success"))
        val error = response.optString("error") + " " + response.optString("message")
        assertTrue(
            "Denial must identify hr.update; response=$response",
            error.contains("صلاحية") || error.contains("hr.update", ignoreCase = true)
        )

        val afterName = db.rawQuery(
            "SELECT full_name FROM employees WHERE id = ?",
            arrayOf(employeeId.toString())
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Denied update must not delete the employee fixture" }
            cursor.getString(0)
        }
        assertEquals("Denied update must leave the employee row unchanged", beforeName, afterName)

        val denialCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%"permission":"hr.update"%'""",
            viewerId
        )
        assertTrue("Expected an audited PERMISSION_DENIED for hr.update", denialCount >= 1L)
    }

    @Test
    fun t_b4_2_3_cashierViewerCannotDeleteEmployeeAndActiveRowRemains() {
        val db = helper.writableDatabase
        assertFalse("CASHIER must not have hr.delete", helper.hasPermission(viewerId, "hr.delete", stationId))

        val employeeId = db.insertOrThrow("employees", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("employee_code", "HR-DEL-" + UUID.randomUUID().toString().take(8))
            put("full_name", "Protected Employee For Delete")
            put("job_title", "Operator")
            put("hire_date", "2026-01-01")
            put("station_id", stationId)
            put("status", "active")
            put("is_deleted", 0)
        })

        val response = JSONObject(bridge.deleteEmployeeRecord(employeeId))
        assertFalse("Bridge response must be unsuccessful: $response", response.optBoolean("success"))
        val error = response.optString("error") + " " + response.optString("message")
        assertTrue("Denial must identify hr.delete; response=$response",
            error.contains("صلاحية") || error.contains("hr.delete", ignoreCase = true))

        val remaining = db.rawQuery(
            "SELECT COUNT(*) FROM employees WHERE id = ? AND is_deleted = 0",
            arrayOf(employeeId.toString())
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
        assertEquals("Denied delete must leave the employee active and present", 1L, remaining)

        val denialCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%"permission":"hr.delete"%'""",
            viewerId
        )
        assertTrue("Expected an audited PERMISSION_DENIED for hr.delete", denialCount >= 1L)
    }

    @Test
    fun t_b4_2_4_cashierViewerCannotResolveEmployeeAndApprovalStateRemainsUnchanged() {
        val db = helper.writableDatabase
        assertFalse("CASHIER must not have hr.approve", helper.hasPermission(viewerId, "hr.approve", stationId))

        val employeeId = db.insertOrThrow("employees", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("employee_code", "HR-APR-" + UUID.randomUUID().toString().take(8))
            put("full_name", "Protected Employee For Resolve")
            put("job_title", "Operator")
            put("hire_date", "2026-01-01")
            put("station_id", stationId)
            put("status", "active")
            put("is_deleted", 0)
        })
        val beforeState = db.rawQuery(
            "SELECT status || ':' || is_deleted FROM employees WHERE id = ?",
            arrayOf(employeeId.toString())
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Employee fixture must exist before resolve" }
            cursor.getString(0)
        }

        val response = JSONObject(bridge.resolveEmployeeRecord(employeeId, "test note"))
        assertFalse("Bridge response must be unsuccessful: $response", response.optBoolean("success"))
        val error = response.optString("error") + " " + response.optString("message")
        assertTrue("Denial must identify hr.approve; response=$response",
            error.contains("صلاحية") || error.contains("hr.approve", ignoreCase = true))

        val afterState = db.rawQuery(
            "SELECT status || ':' || is_deleted FROM employees WHERE id = ?",
            arrayOf(employeeId.toString())
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Denied resolve must not remove the employee fixture" }
            cursor.getString(0)
        }
        assertEquals("Denied resolve must leave the employee state unchanged", beforeState, afterState)

        val denialCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%"permission":"hr.approve"%'""",
            viewerId
        )
        assertTrue("Expected an audited PERMISSION_DENIED for hr.approve", denialCount >= 1L)
    }

    @Test
    fun t_b4_2_5_cashierViewerCannotSaveAttendanceAndNoRowIsInserted() {
        val db = helper.writableDatabase
        assertFalse("CASHIER must not have hr.attendance.create", helper.hasPermission(viewerId, "hr.attendance.create", stationId))

        val beforeAttendance = scalarLong("SELECT COUNT(*) FROM attendance")
        val response = JSONObject(
            bridge.saveAttendanceRecord(
                JSONObject()
                    .put("employee_id", 1)
                    .put("attendance_date", "2026-12-13")
                    .toString()
            )
        )

        assertFalse("Bridge response must be unsuccessful: $response", response.optBoolean("success"))
        val error = response.optString("error") + " " + response.optString("message")
        assertTrue(
            "Denial must identify hr.attendance.create; response=$response",
            error.contains("صلاحية") || error.contains("hr.attendance.create", ignoreCase = true)
        )
        assertEquals(
            "Denied saveAttendanceRecord must not insert an attendance row",
            beforeAttendance,
            scalarLong("SELECT COUNT(*) FROM attendance")
        )
        val denialCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%"permission":"hr.attendance.create"%'""",
            viewerId
        )
        assertTrue("Expected an audited PERMISSION_DENIED for attendance hr.attendance.create", denialCount >= 1L)
    }

    @Test
    fun t_b4_2_6_cashierViewerCannotSavePayrollAndNoRowIsInserted() {
        val db = helper.writableDatabase
        assertFalse("CASHIER must not have hr.create", helper.hasPermission(viewerId, "hr.create", stationId))

        val beforePayroll = scalarLong("SELECT COUNT(*) FROM payroll")
        val response = JSONObject(
            bridge.savePayrollRecord(
                JSONObject()
                    .put("payroll_year", 2026)
                    .put("payroll_month", 12)
                    .put("period_start", "2026-12-01")
                    .put("period_end", "2026-12-31")
                    .toString()
            )
        )

        assertFalse("Bridge response must be unsuccessful: $response", response.optBoolean("success"))
        val error = response.optString("error") + " " + response.optString("message")
        assertTrue(
            "Denial must identify hr.payroll.create; response=$response",
            error.contains("صلاحية") || error.contains("hr.create", ignoreCase = true)
        )
        assertEquals(
            "Denied savePayrollRecord must not insert a payroll row",
            beforePayroll,
            scalarLong("SELECT COUNT(*) FROM payroll")
        )
        val denialCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%"permission":"hr.payroll.create"%'""",
            viewerId
        )
        assertTrue("Expected an audited PERMISSION_DENIED for payroll hr.payroll.create", denialCount >= 1L)
    }


    @Test
    fun t_b4_2_7_stationManagerPrivilegedBypassAcrossAllTwelveHrOperations() {
        val db = helper.writableDatabase
        val stationManagerRoleId = 3L
        val roleCode = db.rawQuery(
            "SELECT role_code FROM roles WHERE id = ? AND is_active = 1 AND is_deleted = 0",
            arrayOf(stationManagerRoleId.toString())
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Seeded role_id=3 must exist" }
            cursor.getString(0)
        }
        assertEquals("role_id=3 must be STATION_MANAGER", "STATION_MANAGER", roleCode)

        val managerId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "station-manager-pending-" + UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash")
            put("password_salt", "synthetic-test-password-salt")
            put("full_name", "HR Privileged Bypass Test Manager")
            put("role_id", stationManagerRoleId)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        val managerUsername = "test_station_manager_$managerId"
        assertEquals(
            1,
            db.update("users", ContentValues().apply { put("username", managerUsername) },
                "id = ?", arrayOf(managerId.toString()))
        )

        val managerToken = "hr-station-manager-session-" + UUID.randomUUID()
        val managerSessionId = helper.createUserSession(
            managerId, managerToken, "2099-12-31 23:59:59"
        )
        assertTrue("STATION_MANAGER session must be persisted", managerSessionId > 0L)
        assertEquals(managerId, helper.getActiveSessionUserId(managerToken))
        activity.sharedPrefs.edit()
            .putString("auth_token", managerToken)
            .putLong("user_id", managerId)
            .commit()

        val responses = listOf(
            bridge.saveEmployeeRecord("""{"full_name":"X","role_id":4,"station_id":$stationId}"""),
            bridge.updateEmployeeRecord(1L, """{"full_name":"X"}"""),
            bridge.deleteEmployeeRecord(999L),
            bridge.resolveEmployeeRecord(1L, "note"),
            bridge.saveAttendanceRecord("""{"employee_id":1,"attendance_date":"2026-12-13"}"""),
            bridge.updateAttendanceRecord(999L, "{}"),
            bridge.deleteAttendanceRecord(999L),
            bridge.resolveAttendanceRecord(999L, "note"),
            bridge.savePayrollRecord("""{"payroll_year":2026,"payroll_month":12,"period_start":"2026-12-01","period_end":"2026-12-31"}"""),
            bridge.updatePayrollRecord(999L, "{}"),
            bridge.deletePayrollRecord(999L),
            bridge.resolvePayrollRecord(999L, "note")
        )

        assertEquals("Exactly 12 HR bridge operations must be exercised", 12, responses.size)
        responses.forEachIndexed { index, rawResponse ->
            val response = JSONObject(rawResponse)
            assertFalse(
                "Op ${index + 1}: STATION_MANAGER must not receive PERMISSION_DENIED; response=$response",
                response.optString("error", "").contains("صلاحية")
            )
        }

        val deniedCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%hr.%'"""
        )
        assertEquals("Privileged STATION_MANAGER operations must not create HR permission denials", 0L, deniedCount)

        assertEquals(
            "Persisted manager fixture must retain role_id=3",
            stationManagerRoleId,
            scalarLong("SELECT role_id FROM users WHERE id = ?", managerId)
        )
    }


    @Test
    fun t_b4_2_8_cashierWithExplicitHrCreateGrantIsNotDenied() {
        val db = helper.writableDatabase
        val permissionId = db.rawQuery(
            "SELECT id FROM permissions WHERE permission_code = 'hr.create' AND is_active = 1 AND is_deleted = 0", null
        ).use { cursor -> require(cursor.moveToFirst()) { "Seeded hr.create permission must exist" }; cursor.getLong(0) }
        db.insertOrThrow("user_permissions", null, ContentValues().apply {
            put("user_id", viewerId); put("permission_id", permissionId); put("is_granted", 1)
            put("reason", "T-B4.2-8 explicit grant fixture"); put("set_by", viewerId)
        })
        assertTrue("Explicit hr.create grant must be effective for CASHIER", helper.hasPermission(viewerId, "hr.create", stationId))
        val beforeEmployees = scalarLong("SELECT COUNT(*) FROM employees")
        val response = JSONObject(bridge.saveEmployeeRecord(
            JSONObject().put("employee_code", "GRANT-HR-" + UUID.randomUUID().toString().take(8))
                .put("full_name", "Explicit Grant Test Employee").put("job_title", "فني")
                .put("hire_date", "2026-12-14").put("role_id", 4).put("station_id", stationId).toString()
        ))
        val error = response.optString("error", "")
        assertFalse("Explicit hr.create grant must not be DENIED; response=$response",
            error.contains("صلاحية") || error.contains("hr.create", ignoreCase = true))
        assertEquals("Explicit grant must not create a PERMISSION_DENIED audit for hr.create", 0L, scalarLong(
            """SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE '%hr.create%'""", viewerId))
        val successCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'OPERATION_SUCCESS' AND new_row_json LIKE '%hr.create%'""", viewerId)
        if (response.optBoolean("success")) {
            assertEquals("Successful granted save must be audited exactly once", 1L, successCount)
            assertEquals("Successful granted save must persist one employee", beforeEmployees + 1L, scalarLong("SELECT COUNT(*) FROM employees"))
        } else {
            assertEquals("A failed validation/FK save must not emit operation-success audit", 0L, successCount)
        }
    }

    @Test
    fun t_b4_2_9_oldWarehouseSaveSignatureDoesNotRequireHrCreate() {
        assertFalse("CASHIER fixture must not have hr.create", helper.hasPermission(viewerId, "hr.create", stationId))
        val beforeWarehouses = scalarLong("SELECT COUNT(*) FROM warehouses")
        val response = JSONObject(bridge.saveWarehouseRecord(
            JSONObject().put("warehouse_name", "WH1-" + UUID.randomUUID().toString().take(6))
                .put("station_id", stationId).toString()
        ))
        val error = response.optString("error", "")
        assertFalse("Legacy inventory save must not require hr.create; response=$response", error.contains("hr.create", ignoreCase = true))
        assertFalse("Legacy inventory save must not require any hr.* permission; response=$response", error.contains("صلاحية hr.", ignoreCase = true))
        assertEquals("Legacy inventory wrapper must not write an HR permission denial", 0L, scalarLong(
            """SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE '%hr.%'""", viewerId))
        val afterWarehouses = scalarLong("SELECT COUNT(*) FROM warehouses")
        assertEquals("Warehouse DB state must reflect only an actual successful save",
            if (response.optBoolean("success")) beforeWarehouses + 1L else beforeWarehouses, afterWarehouses)
    }

    @Test
    fun t_b4_2_10_oldVehicleUpdateSignatureDoesNotRequireHrUpdate() {
        assertFalse("CASHIER fixture must not have hr.update", helper.hasPermission(viewerId, "hr.update", stationId))
        val beforeTarget = scalarLong("SELECT COUNT(*) FROM vehicles WHERE id = 999")
        val response = JSONObject(bridge.updateVehicleRecord(999L, """{"plate":"X"}"""))
        val error = response.optString("error", "")
        assertFalse("Legacy vehicle update must not require hr.update; response=$response", error.contains("hr.update", ignoreCase = true))
        assertFalse("Legacy vehicle update must not require any hr.* permission; response=$response", error.contains("صلاحية hr.", ignoreCase = true))
        assertEquals("Legacy vehicle wrapper must not write an HR permission denial", 0L, scalarLong(
            """SELECT COUNT(*) FROM audit_logs WHERE user_id = ? AND action_type = 'PERMISSION_DENIED' AND new_row_json LIKE '%hr.%'""", viewerId))
        assertEquals("Updating nonexistent vehicle 999 must not mutate vehicle rows", beforeTarget,
            scalarLong("SELECT COUNT(*) FROM vehicles WHERE id = 999"))
    }


    @Test
    fun t_b4_2_11_cashierViewerCannotCheckInAttendanceAndDenialIsAudited() {
        val db = helper.writableDatabase
        assertFalse(
            "CASHIER must not have hr.attendance.clock",
            helper.hasPermission(viewerId, "hr.attendance.clock", stationId)
        )
        val beforeAttendance = scalarLong("SELECT COUNT(*) FROM attendance")
        val response = JSONObject(bridge.checkInEmployee("""{"employee_id":1}"""))

        assertFalse("Viewer check-in must be unsuccessful: $response", response.optBoolean("success"))
        val error = response.optString("error") + " " + response.optString("message")
        assertTrue(
            "Denial must identify hr.attendance.clock; response=$response",
            error.contains("صلاحية") || error.contains("hr.attendance.clock", ignoreCase = true)
        )
        assertEquals(
            "Denied check-in must not insert an attendance row",
            beforeAttendance,
            scalarLong("SELECT COUNT(*) FROM attendance")
        )
        val denialCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%hr.attendance.clock%'""",
            viewerId
        )
        assertTrue("Expected PERMISSION_DENIED audit for hr.attendance.clock", denialCount >= 1L)
    }

    @Test
    fun t_b4_2_12_cashierWithAttendanceClockGrantIsNotDenied() {
        val db = helper.writableDatabase
        val permissionId = db.rawQuery(
            "SELECT id FROM permissions WHERE permission_code = 'hr.attendance.clock' AND is_active = 1 AND is_deleted = 0",
            null
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Seeded hr.attendance.clock permission must exist" }
            cursor.getLong(0)
        }
        db.insertOrThrow("user_permissions", null, ContentValues().apply {
            put("user_id", viewerId)
            put("permission_id", permissionId)
            put("is_granted", 1)
            put("reason", "T-B4.2-12 explicit attendance clock grant")
            put("set_by", viewerId)
        })
        assertTrue(
            "Explicit hr.attendance.clock grant must be effective for CASHIER",
            helper.hasPermission(viewerId, "hr.attendance.clock", stationId)
        )

        val response = JSONObject(bridge.checkInEmployee("""{"employee_id":1}"""))
        val error = response.optString("error", "") + " " + response.optString("message", "")
        assertFalse(
            "Clock grant must not be rejected as a permission denial; response=$response",
            error.contains("صلاحية")
        )
        assertFalse(
            "Error must not identify hr.attendance.clock after explicit grant; response=$response",
            error.contains("hr.attendance.clock", ignoreCase = true)
        )
        assertEquals(
            "Explicit clock grant must not emit PERMISSION_DENIED",
            0L,
            scalarLong(
                """SELECT COUNT(*) FROM audit_logs
                   WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                     AND new_row_json LIKE '%hr.attendance.clock%'""",
                viewerId
            )
        )
        // A downstream validation or FK failure (for example, a required shift_id)
        // is acceptable; this test specifically proves the permission gate was passed.
    }

    @Test
    fun t_b4_2_13_cashierViewerCannotCreateEmployeePerformanceAndDenialIsAudited() {
        assertFalse(
            "CASHIER must not have hr.performance.create",
            helper.hasPermission(viewerId, "hr.performance.create", stationId)
        )
        val beforePerformance = scalarLong("SELECT COUNT(*) FROM employee_performance")
        val response = JSONObject(
            bridge.saveEmployeePerformance(
                """{"subject_type":"employee","id":0,"review_month":"2026-12"}"""
            )
        )

        assertFalse("Viewer performance creation must be unsuccessful: $response", response.optBoolean("success"))
        val error = response.optString("error") + " " + response.optString("message")
        assertTrue(
            "Denial must identify hr.performance.create; response=$response",
            error.contains("صلاحية") || error.contains("hr.performance.create", ignoreCase = true)
        )
        assertEquals(
            "Denied performance creation must not insert a row",
            beforePerformance,
            scalarLong("SELECT COUNT(*) FROM employee_performance")
        )
        val denialCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%hr.performance.create%'""",
            viewerId
        )
        assertTrue("Expected PERMISSION_DENIED audit for hr.performance.create", denialCount >= 1L)
    }


    @Test
    fun t_b4_2_14_stationManagerCanAttemptNewEmployeePerformanceWithoutCreateGrant() {
        val db = helper.writableDatabase
        val managerId = createStationManagerSession("t-b4-2-14")

        val explicitGrantCount = scalarLong(
            """SELECT COUNT(*) FROM user_permissions up
               JOIN permissions p ON p.id = up.permission_id
               WHERE up.user_id = ? AND p.permission_code = 'hr.performance.create'
                 AND up.is_granted = 1""",
            managerId
        )
        assertEquals("T-B4.2-14 manager fixture must have no explicit hr.performance.create grant", 0L, explicitGrantCount)

        val response = JSONObject(
            bridge.saveEmployeePerformance(
                """{"subject_type":"employee","id":0,"review_month":"2026-12"}"""
            )
        )
        val error = response.optString("error", "") + " " + response.optString("message", "")
        assertFalse("STATION_MANAGER must not be denied by the performance-create gate: $response",
            error.contains("صلاحية") || error.contains("hr.performance.create", ignoreCase = true))
        assertEquals(
            "Privileged STATION_MANAGER must not emit PERMISSION_DENIED for hr.performance.create",
            0L,
            scalarLong(
                """SELECT COUNT(*) FROM audit_logs
                   WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                     AND new_row_json LIKE '%"permission":"hr.performance.create"%'""",
                managerId
            )
        )
        // Missing employee_id / score may fail downstream validation. The contract here
        // is that the privileged role passes the permission gate without an explicit grant.
        assertTrue("The response must be either a successful save or a downstream validation error",
            response.has("success") || response.has("error"))
    }

    @Test
    fun t_b4_2_15_cashierWithCreateOnlyGrantCannotUpdateExistingEmployeePerformance() {
        val db = helper.writableDatabase
        val createPermissionId = db.rawQuery(
            "SELECT id FROM permissions WHERE permission_code = 'hr.performance.create' AND is_active = 1 AND is_deleted = 0",
            null
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Seeded hr.performance.create permission must exist" }
            cursor.getLong(0)
        }
        db.insertOrThrow("user_permissions", null, ContentValues().apply {
            put("user_id", viewerId)
            put("permission_id", createPermissionId)
            put("is_granted", 1)
            put("reason", "T-B4.2-15 create-only permission fixture")
            put("set_by", viewerId)
        })
        assertTrue("CASHIER must have the explicit create grant",
            helper.hasPermission(viewerId, "hr.performance.create", stationId))
        assertFalse("Create-only CASHIER must not have hr.performance.update",
            helper.hasPermission(viewerId, "hr.performance.update", stationId))

        val employeeId = db.insertOrThrow("employees", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("employee_code", "HR-PERF-" + UUID.randomUUID().toString().take(8))
            put("full_name", "Performance Split Fixture")
            put("job_title", "Operator")
            put("hire_date", "2026-01-01")
            put("station_id", stationId)
            put("status", "active")
            put("is_deleted", 0)
        })
        val performanceId = db.insertOrThrow("employee_performance", null, ContentValues().apply {
            put("uuid", "PERF-TEST-" + UUID.randomUUID().toString())
            put("employee_id", employeeId)
            put("review_month", "2026-11")
            put("score", 4)
            put("status", "draft")
            put("created_by", viewerId)
        })
        val beforeScore = scalarLong(
            "SELECT CAST(score AS INTEGER) FROM employee_performance WHERE id = ?",
            performanceId
        )
        assertEquals("Performance fixture must start at score=4", 4L, beforeScore)

        val response = JSONObject(
            bridge.saveEmployeePerformance(
                JSONObject()
                    .put("subject_type", "employee")
                    .put("id", performanceId)
                    .put("employee_id", employeeId)
                    .put("review_month", "2026-11")
                    .put("score", 2)
                    .put("notes", "Unauthorized update attempt")
                    .toString()
            )
        )
        assertFalse("Create-only grant must not authorize an existing performance update: $response",
            response.optBoolean("success", true))
        val error = response.optString("error", "") + " " + response.optString("message", "")
        assertTrue("Denied update must identify hr.performance.update: $response",
            error.contains("hr.performance.update", ignoreCase = true) || error.contains("صلاحية"))

        val updateDenials = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%"permission":"hr.performance.update"%'""",
            viewerId
        )
        assertTrue("Audit must record hr.performance.update denial, not hr.performance.create", updateDenials >= 1L)
        assertEquals(
            "The create-only user must not change the existing performance score",
            4L,
            scalarLong("SELECT CAST(score AS INTEGER) FROM employee_performance WHERE id = ?", performanceId)
        )
        assertEquals(
            "The denied update must not be misclassified as hr.performance.create",
            0L,
            scalarLong(
                """SELECT COUNT(*) FROM audit_logs
                   WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                     AND new_row_json LIKE '%"permission":"hr.performance.create"%'""",
                viewerId
            )
        )
    }

    @Test
    fun t_b4_2_16_auditRecordsHrCreateDeniedAndPrivilegedOutcome() {
        val db = helper.writableDatabase
        assertFalse("CASHIER fixture must not have hr.create",
            helper.hasPermission(viewerId, "hr.create", stationId))

        val deniedResponse = JSONObject(
            bridge.saveEmployeeRecord(
                JSONObject()
                    .put("employee_code", "AUDIT-DENIED-" + UUID.randomUUID().toString().take(8))
                    .put("full_name", "Must Remain Denied")
                    .put("job_title", "Operator")
                    .put("hire_date", "2026-01-01")
                    .put("role_id", 4)
                    .put("station_id", stationId)
                    .toString()
            )
        )
        assertFalse("CASHIER saveEmployeeRecord must be denied: $deniedResponse",
            deniedResponse.optBoolean("success"))
        val deniedError = deniedResponse.optString("error", "") + " " + deniedResponse.optString("message", "")
        assertTrue("CASHIER denial must identify hr.create",
            deniedError.contains("صلاحية") || deniedError.contains("hr.create", ignoreCase = true))

        val deniedAuditCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                 AND new_row_json LIKE '%"permission":"hr.create"%'
                 AND new_row_json LIKE '%"success":false%'""",
            viewerId
        )
        assertTrue("Audit must persist DENIED + permission=hr.create + success=false", deniedAuditCount >= 1L)

        val managerId = createStationManagerSession("t-b4-2-16")
        val managerResponse = JSONObject(
            bridge.saveEmployeeRecord(
                JSONObject()
                    .put("employee_code", "AUDIT-MANAGER-" + UUID.randomUUID().toString().take(8))
                    .put("full_name", "Privileged Audit Test Employee")
                    .put("job_title", "Operator")
                    .put("hire_date", "2026-01-01")
                    .put("role_id", 4)
                    .put("station_id", stationId)
                    .toString()
            )
        )
        val managerError = managerResponse.optString("error", "") + " " + managerResponse.optString("message", "")
        assertFalse("STATION_MANAGER save must not be rejected by hr.create permission gate: $managerResponse",
            managerError.contains("صلاحية") || managerError.contains("hr.create", ignoreCase = true))
        assertEquals(
            "STATION_MANAGER attempt must not produce a PERMISSION_DENIED audit for hr.create",
            0L,
            scalarLong(
                """SELECT COUNT(*) FROM audit_logs
                   WHERE user_id = ? AND action_type = 'PERMISSION_DENIED'
                     AND new_row_json LIKE '%"permission":"hr.create"%'""",
                managerId
            )
        )

        val successAuditCount = scalarLong(
            """SELECT COUNT(*) FROM audit_logs
               WHERE user_id = ? AND action_type = 'OPERATION_SUCCESS'
                 AND new_row_json LIKE '%"permission":"hr.create"%'
                 AND new_row_json LIKE '%"success":true%'""",
            managerId
        )
        if (managerResponse.optBoolean("success")) {
            assertTrue("Successful privileged save must have an OPERATION_SUCCESS audit", successAuditCount >= 1L)
        } else {
            // A non-permission FK/validation error is acceptable; it must not become DENIED.
            assertEquals("A failed non-permission save must not claim OPERATION_SUCCESS", 0L, successAuditCount)
        }
    }

    private fun createStationManagerSession(label: String): Long {
        val db = helper.writableDatabase
        val roleId = 3L
        val roleCode = db.rawQuery(
            "SELECT role_code FROM roles WHERE id = ? AND is_active = 1 AND is_deleted = 0",
            arrayOf(roleId.toString())
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Seeded STATION_MANAGER role_id=3 must exist" }
            cursor.getString(0)
        }
        assertEquals("role_id=3 must be STATION_MANAGER", "STATION_MANAGER", roleCode)

        val managerId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "$label-manager-" + UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash")
            put("password_salt", "synthetic-test-password-salt")
            put("full_name", "HR Privileged Test Manager")
            put("role_id", roleId)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        val managerToken = "$label-session-" + UUID.randomUUID()
        val sessionId = helper.createUserSession(managerId, managerToken, "2099-12-31 23:59:59")
        require(sessionId > 0L) { "STATION_MANAGER session must be persisted" }
        assertEquals("Persisted manager session must resolve to its principal",
            managerId, helper.getActiveSessionUserId(managerToken))
        activity.sharedPrefs.edit()
            .putString("auth_token", managerToken)
            .putLong("user_id", managerId)
            .commit()
        return managerId
    }

    private fun scalarLong(sql: String, vararg args: Any): Long =
        helper.readableDatabase.rawQuery(
            sql,
            args.map { it.toString() }.toTypedArray()
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
}
