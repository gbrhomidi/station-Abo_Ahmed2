package com.aistudio.dieselstationsms.kxmpzq

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EmployeeAccountingStatementRobolectricTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var db: android.database.sqlite.SQLiteDatabase
    private var employeeId = 0L

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        db = helper.writableDatabase
        db.setForeignKeyConstraintsEnabled(false)
        employeeId = helper.addEmployee(
            JSONObject()
                .put("employee_code", "EMP-STATEMENT-${UUID.randomUUID()}")
                .put("full_name", "Statement Employee")
                .put("full_name_ar", "موظف كشف"),
            1,
            1L
        )
    }

    @After fun tearDown() {
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
    }

    private fun journal(number: String, status: String, reversedId: Long = 0L): Long =
        db.insertOrThrow("journal_entries", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("entry_number", number)
            put("entry_date", "2026-12-01")
            put("entry_type", "payroll")
            put("description", number)
            put("description_ar", number)
            put("total_debit", 100.0)
            put("total_credit", 100.0)
            put("is_balanced", 1)
            put("status", status)
            put("station_id", 1)
            put("is_deleted", 0)
            if (reversedId > 0) put("reversed_entry_id", reversedId)
        })

    private fun line(entryId: Long, lineNo: Int, accountId: Long, debit: Double, credit: Double, employee: Long? = null) {
        db.insertOrThrow("journal_entry_items", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("journal_entry_id", entryId)
            put("line_number", lineNo)
            put("account_id", accountId)
            put("debit", debit)
            put("credit", credit)
            if (employee != null) put("employee_id", employee)
        })
    }

    @Test fun postedEmployeeLinesIncludeCounterpartsAndDoNotDoubleCountReversedOriginal() {
        val original = journal("EMP-ORIGINAL", "reversed")
        line(original, 1, 101, 100.0, 0.0, employeeId)
        line(original, 2, 202, 0.0, 100.0)
        val reversal = journal("EMP-REVERSAL", "posted", original)
        // Mirrors the corrected production reversal: employee dimension is preserved.
        line(reversal, 1, 101, 0.0, 100.0, employeeId)
        line(reversal, 2, 202, 100.0, 0.0)
        val normal = journal("EMP-NORMAL", "posted")
        line(normal, 1, 101, 75.0, 0.0, employeeId)
        line(normal, 2, 202, 0.0, 75.0)
        val draft = journal("EMP-DRAFT", "draft")
        line(draft, 1, 101, 500.0, 0.0, employeeId)
        line(draft, 2, 202, 0.0, 500.0)

        val report = helper.getEmployeeAccountingStatement(employeeId, 1)
        assertEquals(2, report.getInt("entry_count"))
        // The reversed original is intentionally excluded. Only the posted reversal
        // (credit 100) and the independent posted employee entry (debit 75) count.
        assertEquals(75.0, report.getDouble("debit_total"), 0.000001)
        assertEquals(100.0, report.getDouble("credit_total"), 0.000001)
        assertEquals(0.0, report.getDouble("net_debit"), 0.000001)
        assertEquals(25.0, report.getDouble("net_credit"), 0.000001)
        assertEquals(-25.0, report.getDouble("net_balance"), 0.000001)
        assertEquals(1, report.getInt("pending_or_cancelled_entry_count"))
        val entries = report.getJSONArray("entries")
        assertTrue((0 until entries.length()).any { entries.getJSONObject(it).getLong("id") == reversal })
        assertTrue((0 until entries.length()).none { entries.getJSONObject(it).getLong("id") == original })
        val reversalRow = (0 until entries.length()).map { entries.getJSONObject(it) }.first { it.getLong("id") == reversal }
        assertEquals(1, reversalRow.getJSONArray("employee_lines").length())
        assertEquals(1, reversalRow.getJSONArray("counterpart_lines").length())
    }

    @Test fun employeeStatementRejectsEmployeeFromAnotherStation() {
        try {
            helper.getEmployeeAccountingStatement(employeeId, 2)
            throw AssertionError("Cross-station employee statement must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("الموظف غير موجود"))
        }
    }

    @Test fun performanceReadCanBeScopedToStationAndSaveRejectsForeignEmployee() {
        val foreignEmployeeId = helper.addEmployee(
            JSONObject().put("full_name", "Foreign Station Employee").put("full_name_ar", "موظف محطة أخرى"),
            2,
            1L
        )
        helper.saveEmployeePerformance(
            JSONObject().put("employee_id", employeeId).put("review_month", "2026-12").put("score", 4.5),
            1L,
            1
        )
        helper.saveEmployeePerformance(
            JSONObject().put("employee_id", foreignEmployeeId).put("review_month", "2026-12").put("score", 2.0),
            1L
        )
        val scoped = helper.getEmployeePerformance(0L, "2026-12", 1)
        assertEquals(1, scoped.length())
        assertEquals(employeeId, scoped.getJSONObject(0).getLong("employee_id"))
        try {
            helper.saveEmployeePerformance(
                JSONObject().put("employee_id", foreignEmployeeId).put("review_month", "2026-11").put("score", 3.0),
                1L,
                1
            )
            throw AssertionError("Cross-station performance write must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("الموظف خارج نطاق المحطة"))
        }
    }

    @Test fun legacyReversalWithoutEmployeeDimensionRecoversAndOffsetsOriginalOnce() {
        val original = journal("EMP-LEGACY-ORIGINAL", "reversed")
        line(original, 1, 101, 40.0, 0.0, employeeId)
        line(original, 2, 202, 0.0, 40.0)
        val reversal = journal("EMP-LEGACY-REVERSAL", "posted", original)
        db.update("journal_entries", ContentValues().apply { put("reversed_entry_id", reversal) }, "id=?", arrayOf(original.toString()))
        line(reversal, 1, 101, 0.0, 40.0) // legacy missing employee_id
        line(reversal, 2, 202, 40.0, 0.0)
        db.insertOrThrow("employee_payments", null, ContentValues().apply {
            put("employee_id", employeeId)
            put("station_id", 1)
            put("journal_entry_id", original)
            put("amount", 40.0)
            put("type", "salary")
            put("status", "reversed")
            put("is_deleted", 0)
        })

        val report = helper.getEmployeeAccountingStatement(employeeId, 1)
        assertEquals(1, report.getInt("entry_count"))
        assertEquals(0.0, report.getDouble("debit_total"), 0.000001)
        assertEquals(40.0, report.getDouble("credit_total"), 0.000001)
        val reversalRow = report.getJSONArray("entries").getJSONObject(0)
        assertTrue(reversalRow.getJSONArray("employee_lines").getJSONObject(0).getBoolean("is_legacy_reversal_employee_line"))
    }

    @Test fun driverPerformanceRoundTripsAndDriverReportStayWithinStation() {
        fun insertDriver(code: String, stationId: Int): Long =
            db.insertOrThrow("drivers", null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString())
                put("driver_code", code)
                put("station_id", stationId)
                put("full_name", "Driver $code")
                put("full_name_ar", "السائق $code")
                put("status", "active")
                put("is_deleted", 0)
                put("updated_at", System.currentTimeMillis())
            })

        val localDriverId = insertDriver("EMP-DRV-LOCAL", 1)
        val foreignDriverId = insertDriver("EMP-DRV-FOREIGN", 2)
        helper.saveEmployeePerformance(
            JSONObject()
                .put("subject_type", "driver")
                .put("driver_id", localDriverId)
                .put("review_month", "2026-12")
                .put("score", 4.75)
                .put("status", "draft"),
            1L,
            1
        )
        try {
            helper.saveEmployeePerformance(
                JSONObject()
                    .put("subject_type", "driver")
                    .put("driver_id", foreignDriverId)
                    .put("review_month", "2026-12")
                    .put("score", 2.0),
                1L,
                1
            )
            throw AssertionError("Cross-station driver performance write must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("السائق خارج نطاق المحطة"))
        }

        val reviews = helper.getEmployeePerformance(
            employeeId = 0L,
            month = "2026-12",
            stationScopeId = 1,
            includeEmployees = false,
            includeDrivers = true
        )
        assertEquals(1, reviews.length())
        assertEquals("driver", reviews.getJSONObject(0).getString("subject_type"))
        assertEquals(localDriverId, reviews.getJSONObject(0).getLong("subject_id"))
        assertEquals(4.75, reviews.getJSONObject(0).getDouble("score"), 0.000001)

        val report = helper.getOperationalReport(
            "drivers",
            JSONObject().put("station_id", 1).put("limit", 100).put("offset", 0)
        )
        val reportIds = (0 until report.getJSONArray("rows").length())
            .map { report.getJSONArray("rows").getJSONObject(it).getLong("id") }
        assertTrue(reportIds.contains(localDriverId))
        assertTrue(!reportIds.contains(foreignDriverId))
    }

}
