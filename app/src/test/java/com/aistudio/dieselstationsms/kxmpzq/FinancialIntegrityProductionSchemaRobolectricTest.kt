package com.aistudio.dieselstationsms.kxmpzq

import android.content.Context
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

/**
 * Exercises the read-only financial auditor against DatabaseHelper's complete
 * production SQLite schema, rather than a hand-built subset of tables.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DatabaseLifecycleTestApplication::class)
class FinancialIntegrityProductionSchemaRobolectricTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
    }

    @After
    fun tearDown() {
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
    }

    @Test
    fun auditorRecognizesProductionFinanceSchemaAndRemainsReadOnly() {
        val db = helper.writableDatabase
        val beforeJournalCount = scalar(db, "SELECT COUNT(*) FROM journal_entries")
        val beforePaymentCount = scalar(db, "SELECT COUNT(*) FROM payments")
        val beforeCashMovementCount = scalar(db, "SELECT COUNT(*) FROM cash_movements")
        val beforeBankLedgerCount = scalar(db, "SELECT COUNT(*) FROM bank_ledger")
        val beforeCashBalance = scalar(db, "SELECT COALESCE(SUM(current_balance),0) FROM cash_boxes")
        val beforeBankBalance = scalar(db, "SELECT COALESCE(SUM(current_balance),0) FROM bank_accounts")

        val result = FinancialIntegrityAuditor(db).audit(1)
        val checked = result.getJSONObject("checked")
        val issues = result.getJSONArray("issues")
        val issueCodes = (0 until issues.length()).map { issues.getJSONObject(it).optString("code") }

        assertEquals(1, result.getInt("station_id"))
        assertTrue("Production journal table should be audited", checked.has("posted_journals"))
        assertTrue("Production journal lines should be audited", checked.has("journal_item_mismatches"))
        assertTrue("Production cash boxes should be audited", checked.has("cash_box_reconciliation"))
        assertTrue("Production bank accounts should be audited", checked.has("bank_account_reconciliation"))
        assertTrue("Historical reconciliation audit should run", checked.has("historical_reconciliation_status"))

        val unavailable = issueCodes.filter {
            it in setOf(
                "audit_schema_unavailable",
                "journal_items_schema_unavailable",
                "journal_reference_schema_unavailable",
                "cash_reconciliation_schema_unavailable",
                "bank_reconciliation_schema_unavailable"
            )
        }
        assertTrue("Production schema unexpectedly rejected by auditor: $unavailable", unavailable.isEmpty())

        assertEquals(beforeJournalCount, scalar(db, "SELECT COUNT(*) FROM journal_entries"))
        assertEquals(beforePaymentCount, scalar(db, "SELECT COUNT(*) FROM payments"))
        assertEquals(beforeCashMovementCount, scalar(db, "SELECT COUNT(*) FROM cash_movements"))
        assertEquals(beforeBankLedgerCount, scalar(db, "SELECT COUNT(*) FROM bank_ledger"))
        assertEquals(beforeCashBalance, scalar(db, "SELECT COALESCE(SUM(current_balance),0) FROM cash_boxes"), 0.000001)
        assertEquals(beforeBankBalance, scalar(db, "SELECT COALESCE(SUM(current_balance),0) FROM bank_accounts"), 0.000001)
    }

    private fun scalar(db: android.database.sqlite.SQLiteDatabase, sql: String): Double =
        db.rawQuery(sql, null).use { cursor ->
            assertTrue("Expected scalar query result: $sql", cursor.moveToFirst())
            cursor.getDouble(0)
        }
}
