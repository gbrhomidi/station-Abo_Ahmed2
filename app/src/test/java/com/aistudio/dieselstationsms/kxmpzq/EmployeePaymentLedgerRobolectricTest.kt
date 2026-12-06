package com.aistudio.dieselstationsms.kxmpzq

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.content.ContentValues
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
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DatabaseLifecycleTestApplication::class)
class EmployeePaymentLedgerRobolectricTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var database: SQLiteDatabase
    private var stationId = 0L
    private var employeeId = 0L
    private var actorId = 0L

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val root = File(app.cacheDir, "employee-payments-${UUID.randomUUID()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String): File = File(root, "databases/$name").also { it.parentFile?.mkdirs() }
            override fun getExternalFilesDir(type: String?): File = File(root, "external").also { it.mkdirs() }
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase {
                var flags = SQLiteDatabase.CREATE_IF_NECESSARY
                if (mode and Context.MODE_ENABLE_WRITE_AHEAD_LOGGING != 0) flags = flags or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
                return SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath, factory, flags)
            }
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase {
                var flags = SQLiteDatabase.CREATE_IF_NECESSARY
                if (mode and Context.MODE_ENABLE_WRITE_AHEAD_LOGGING != 0) flags = flags or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
                return SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath, factory, flags, errorHandler)
            }
        }
        val constructor = DatabaseHelper::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
        helper = constructor.newInstance(context)
        database = helper.writableDatabase

        stationId = database.insertOrThrow("stations", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("station_code", "PAY-${UUID.randomUUID().toString().take(8)}")
            put("station_name", "Payment test station")
            put("station_name_ar", "محطة اختبار الدفعات")
        })
        employeeId = database.insertOrThrow("employees", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("employee_code", "EMP-${UUID.randomUUID().toString().take(8)}")
            put("full_name", "Payment Test Employee")
            put("full_name_ar", "موظف اختبار")
            put("job_title", "Tester")
            put("hire_date", "2026-01-01")
            put("station_id", stationId)
            put("status", "active")
            put("is_deleted", 0)
        })
        actorId = database.rawQuery("SELECT id FROM users WHERE is_deleted=0 LIMIT 1", null).use { c ->
            if (c.moveToFirst()) c.getLong(0) else {
                val role = database.rawQuery("SELECT id FROM roles LIMIT 1", null).use { r -> check(r.moveToFirst()); r.getLong(0) }
                database.insertOrThrow("users", null, ContentValues().apply {
                    put("uuid", UUID.randomUUID().toString()); put("username", "payroll-test-${UUID.randomUUID()}")
                    put("password_hash", "test"); put("full_name", "Payroll Test Actor"); put("role_id", role)
                })
            }
        }
    }

    @After
    fun tearDown() {
        helper.close()
        DatabaseHelper.closeInstance(context)
    }

    @Test
    fun failedReversalAfterCashBalanceUpdateRollsBackEveryFinancialWrite() {
        installPayrollAccounts(includeWithholding = true)
        val cashBoxId = database.insertOrThrow("cash_boxes", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("box_code", "ATOMIC-CASH-" + UUID.randomUUID().toString().take(6))
            put("box_name", "Atomicity Cash")
            put("station_id", stationId)
            put("opening_balance", 1000.0)
            put("current_balance", 1000.0)
            put("status", "active")
            put("is_deleted", 0)
        })
        database.insertOrThrow("accounts", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("account_code", "ATOMIC-SETTLE-" + UUID.randomUUID().toString().take(6))
            put("account_name", "Atomicity settlement")
            put("account_name_ar", "تسوية اختبار الذرية")
            put("level", 5)
            put("account_type", "asset")
            put("normal_balance", "debit")
            put("cash_box_id", cashBoxId)
            put("is_cash_account", 1)
            put("is_active", 1)
            put("is_deleted", 0)
        })
        val paymentId = helper.insertEmployeePayment(JSONObject().apply {
            put("employee_id", employeeId)
            put("amount", 125.0)
            put("type", "bonus")
            put("status", "completed")
            put("reference", "ATOMIC-ORIGINAL-" + UUID.randomUUID())
            put("cash_box_id", cashBoxId)
        }, stationId.toInt(), actorId)
        val originalJournalId = scalar("SELECT journal_entry_id FROM employee_payments WHERE id=?", paymentId).toLong()
        assertTrue(originalJournalId > 0L)
        assertEquals(875.0, scalarDouble("SELECT current_balance FROM cash_boxes WHERE id=?", cashBoxId), 0.001)

        // Force a deterministic failure after the reversal row and cash balance
        // update have occurred, but before the compensating cash movement is inserted.
        database.execSQL("""
            CREATE TRIGGER test_fail_employee_payment_reversal
            BEFORE INSERT ON cash_movements
            WHEN NEW.reference_type='employee_payment_reversal'
            BEGIN
                SELECT RAISE(ABORT, 'injected reversal cash movement failure');
            END
        """.trimIndent())

        val failure = runCatching {
            helper.reverseEmployeePaymentRecord(paymentId, stationId.toInt(), actorId, "اختبار التراجع الذري")
        }.exceptionOrNull()
        assertTrue("Injected failure must abort the reversal", failure != null)

        assertEquals("completed", scalarString("SELECT status FROM employee_payments WHERE id=?", paymentId))
        assertEquals(0, scalar("SELECT COUNT(*) FROM employee_payments WHERE id<>? AND reference LIKE 'EMP-PAY-REV-%'", paymentId))
        assertEquals(0, scalar("SELECT COALESCE(reversed_payment_id,0) FROM employee_payments WHERE id=?", paymentId))
        assertEquals("posted", scalarString("SELECT status FROM journal_entries WHERE id=?", originalJournalId))
        assertEquals(0, scalar("SELECT COALESCE(reversed_entry_id,0) FROM journal_entries WHERE id=?", originalJournalId))
        assertEquals(875.0, scalarDouble("SELECT current_balance FROM cash_boxes WHERE id=?", cashBoxId), 0.001)
        assertEquals(1, scalar("SELECT COUNT(*) FROM cash_movements WHERE reference_type='employee_payment' AND reference_id=?", paymentId))
        assertEquals(0, scalar("SELECT COUNT(*) FROM cash_movements WHERE reference_type='employee_payment_reversal'"))
    }

    @Test
    fun failedCashMovementDuringEmployeePaymentRollsBackPaymentJournalAndBalance() {
        val cashBoxId = createPayrollCashBox()
        database.insertOrThrow("accounts", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("account_code", "PAY-BONUS-" + UUID.randomUUID().toString().take(8))
            put("account_name", "Employee bonus expense")
            put("account_name_ar", "مصروف مكافآت الموظفين")
            put("level", 5); put("account_type", "expense"); put("normal_balance", "debit")
            put("is_active", 1); put("is_deleted", 0)
        })
        val beforePayments = scalar("SELECT COUNT(*) FROM employee_payments WHERE station_id=?", stationId)
        val beforeJournals = scalar("SELECT COUNT(*) FROM journal_entries WHERE station_id=?", stationId)
        val beforeMovements = scalar("SELECT COUNT(*) FROM cash_movements WHERE cash_box_id=?", cashBoxId)
        val beforeBalance = scalarDouble("SELECT current_balance FROM cash_boxes WHERE id=?", cashBoxId)

        database.execSQL("""
            CREATE TRIGGER test_fail_employee_payment_cash_movement
            BEFORE INSERT ON cash_movements
            WHEN NEW.reference_type='employee_payment'
            BEGIN
                SELECT RAISE(ABORT, 'injected employee payment cash movement failure');
            END
        """.trimIndent())

        val failure = runCatching {
            helper.insertEmployeePayment(JSONObject().apply {
                put("employee_id", employeeId)
                put("amount", 125.0)
                put("type", "bonus")
                put("status", "completed")
                put("reference", "ATOMIC-POST-" + UUID.randomUUID())
                put("cash_box_id", cashBoxId)
            }, stationId.toInt(), actorId)
        }.exceptionOrNull()

        assertTrue("Injected cash movement failure must abort the financial posting", failure != null)
        assertEquals(beforePayments, scalar("SELECT COUNT(*) FROM employee_payments WHERE station_id=?", stationId))
        assertEquals(beforeJournals, scalar("SELECT COUNT(*) FROM journal_entries WHERE station_id=?", stationId))
        assertEquals(beforeMovements, scalar("SELECT COUNT(*) FROM cash_movements WHERE cash_box_id=?", cashBoxId))
        assertEquals(beforeBalance, scalarDouble("SELECT current_balance FROM cash_boxes WHERE id=?", cashBoxId), 0.000001)
        assertEquals(0, scalar("SELECT COUNT(*) FROM journal_entries WHERE reference_type='employee_payment' AND reference_code LIKE 'ATOMIC-POST-%'"))
    }

    @Test
    fun pendingPaymentPersistsWithoutJournalCashOrBankMovement() {
        val reference = "PENDING-${UUID.randomUUID()}"
        val id = helper.insertEmployeePayment(JSONObject().apply {
            put("employee_id", employeeId)
            put("amount", 123.45)
            put("type", "bonus")
            put("status", "pending")
            put("reference", reference)
            put("date", "2026-11-28")
        }, stationId.toInt(), 9001L)

        database.rawQuery(
            "SELECT status, journal_entry_id, cash_box_id, bank_account_id, amount FROM employee_payments WHERE id=? AND station_id=?",
            arrayOf(id.toString(), stationId.toString())
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("pending", cursor.getString(0))
            assertTrue(cursor.isNull(1))
            assertTrue(cursor.isNull(2))
            assertTrue(cursor.isNull(3))
            assertEquals(123.45, cursor.getDouble(4), 0.001)
        }
        assertEquals(0, scalar("SELECT COUNT(*) FROM cash_movements WHERE reference_type='employee_payment' AND reference_id=?", id))
        assertEquals(0, scalar("SELECT COUNT(*) FROM bank_ledger WHERE transaction_type='employee_payment' AND transaction_id=?", id))
        assertEquals(0, scalar("SELECT COUNT(*) FROM journal_entries WHERE reference_type='employee_payment' AND reference_id=?", id))
    }

    @Test
    fun pendingPaymentUpdatePersistsEditableFieldsAndPayrollRelationship() {
        val secondEmployeeId = database.insertOrThrow("employees", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("employee_code", "EMP-" + UUID.randomUUID().toString().take(8))
            put("full_name", "Second Payment Employee")
            put("full_name_ar", "موظف ثان")
            put("job_title", "Tester")
            put("hire_date", "2026-01-01")
            put("station_id", stationId)
            put("status", "active")
            put("is_deleted", 0)
        })
        val paymentId = helper.insertEmployeePayment(JSONObject().apply {
            put("employee_id", employeeId); put("amount", 100.0); put("type", "bonus")
            put("status", "pending"); put("reference", "EDIT-" + UUID.randomUUID())
        }, stationId.toInt(), actorId)

        val newReference = "EDITED-" + UUID.randomUUID()
        assertEquals(1, helper.updateEmployeePayment(paymentId, JSONObject().apply {
            put("employee_id", secondEmployeeId); put("amount", 234.56); put("payment_type", "allowance")
            put("reference", newReference); put("description", "updated description")
            put("payment_date", "2026-11-29"); put("period_from", "2026-11-01"); put("period_to", "2026-11-30")
            put("notes", "updated notes"); put("operator", actorId.toString()); put("status", "under_review")
        }, stationId.toInt(), actorId))

        database.rawQuery(
            "SELECT employee_id,amount,type,reference,description,date,period_from,period_to,notes,status FROM employee_payments WHERE id=? AND station_id=?",
            arrayOf(paymentId.toString(), stationId.toString())
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(secondEmployeeId, c.getLong(0))
            assertEquals(234.56, c.getDouble(1), 0.001)
            assertEquals("allowance", c.getString(2))
            assertEquals(newReference, c.getString(3))
            assertEquals("updated description", c.getString(4))
            assertEquals("2026-11-29", c.getString(5))
            assertEquals("2026-11-01", c.getString(6))
            assertEquals("2026-11-30", c.getString(7))
            assertEquals("updated notes", c.getString(8))
            assertEquals("under_review", c.getString(9))
        }

        val payrollId = insertPayrollFixture()
        assertEquals(1, helper.updateEmployeePayment(paymentId, JSONObject().apply {
            put("employee_id", employeeId); put("amount", 250.0); put("type", "salary")
            put("payroll_id", payrollId); put("reference", "PAYROLL-EDIT-" + UUID.randomUUID())
            put("date", "2026-11-30"); put("status", "pending")
        }, stationId.toInt(), actorId))
        database.rawQuery("SELECT employee_id,amount,type,payroll_id,date,status FROM employee_payments WHERE id=?", arrayOf(paymentId.toString())).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(employeeId, c.getLong(0)); assertEquals(250.0, c.getDouble(1), 0.001)
            assertEquals("salary", c.getString(2)); assertEquals(payrollId, c.getLong(3))
            assertEquals("2026-11-30", c.getString(4)); assertEquals("pending", c.getString(5))
        }
        assertEquals(0, scalar("SELECT COUNT(*) FROM journal_entries WHERE reference_type='employee_payment' AND reference_id=?", paymentId))
    }

    @Test
    fun employeePaymentReversalCreatesLinkedReversalPaymentAndJournalAtomically() {
        installPayrollAccounts(includeWithholding = true)
        val cashBoxId = database.insertOrThrow("cash_boxes", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("box_code", "PAY-CASH-" + UUID.randomUUID().toString().take(6))
            put("box_name", "Payroll Cash"); put("station_id", stationId); put("opening_balance", 1000.0)
            put("current_balance", 1000.0); put("status", "active"); put("is_deleted", 0)
        })
        database.insertOrThrow("accounts", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("account_code", "PAY-CASH-" + UUID.randomUUID().toString().take(6))
            put("account_name", "Payroll cash settlement"); put("account_name_ar", "صندوق الرواتب")
            put("level", 5); put("account_type", "asset"); put("normal_balance", "debit")
            put("cash_box_id", cashBoxId); put("is_cash_account", 1); put("is_active", 1); put("is_deleted", 0)
        })
        val paymentId = helper.insertEmployeePayment(JSONObject().apply {
            put("employee_id", employeeId); put("amount", 125.0); put("type", "bonus")
            put("status", "completed"); put("reference", "REVERSAL-ORIG-" + UUID.randomUUID())
            put("cash_box_id", cashBoxId)
        }, stationId.toInt(), actorId)

        assertEquals(875.0, scalarDouble("SELECT current_balance FROM cash_boxes WHERE id=?", cashBoxId), 0.001)
        assertEquals(1, helper.reverseEmployeePaymentRecord(paymentId, stationId.toInt(), actorId, "اختبار عكس مضبوط"))
        val linkedReversalId = scalar("SELECT reversed_payment_id FROM employee_payments WHERE id=?", paymentId).toLong()
        assertTrue(linkedReversalId > 0L)
        val reversalJournalId = scalar("SELECT journal_entry_id FROM employee_payments WHERE id=?", linkedReversalId).toLong()
        assertTrue(reversalJournalId > 0L)
        assertEquals(125.0, scalarDouble("SELECT amount FROM employee_payments WHERE id=?", linkedReversalId), 0.001)
        assertEquals("reversed", scalarString("SELECT status FROM employee_payments WHERE id=?", linkedReversalId))
        assertEquals("reversed", scalarString("SELECT status FROM employee_payments WHERE id=?", paymentId))
        assertEquals(reversalJournalId, scalar("SELECT reversed_entry_id FROM journal_entries WHERE id=(SELECT journal_entry_id FROM employee_payments WHERE id=?)", paymentId).toLong())
        assertEquals(1, scalar("SELECT COUNT(*) FROM cash_movements WHERE reference_type='employee_payment_reversal' AND reference_id=?", linkedReversalId))
        assertEquals(1000.0, scalarDouble("SELECT current_balance FROM cash_boxes WHERE id=?", cashBoxId), 0.001)
        assertEquals(1L, (helper.getEmployeePaymentSummary(stationScopeId = stationId.toInt())["total_count"] as Number).toLong())
        assertTrue(runCatching { helper.reverseEmployeePaymentRecord(paymentId, stationId.toInt(), actorId, "عكس مكرر") }.isFailure)
        assertEquals(1, scalar("SELECT COUNT(*) FROM employee_payments WHERE id=? AND status='reversed'", linkedReversalId))
    }

    @Test
    fun pendingPaymentCannotBeMarkedPaidWithoutAtomicSettlement() {
        val reference = "SETTLE-GUARD-${UUID.randomUUID()}"
        val id = helper.insertEmployeePayment(JSONObject().apply {
            put("employee_id", employeeId)
            put("amount", 75.0)
            put("type", "bonus")
            put("status", "pending")
            put("reference", reference)
        }, stationId.toInt(), actorId)

        val failure = runCatching {
            helper.updateEmployeePayment(id, JSONObject().apply {
                put("status", "completed")
                put("reference", reference)
            }, stationId.toInt(), actorId)
        }.exceptionOrNull()

        assertTrue("a pending payment must not become paid without one valid cash/bank source", failure != null)
        database.rawQuery(
            "SELECT status,journal_entry_id,cash_box_id,bank_account_id FROM employee_payments WHERE id=? AND station_id=?",
            arrayOf(id.toString(), stationId.toString())
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("pending", c.getString(0))
            assertTrue(c.isNull(1))
            assertTrue(c.isNull(2))
            assertTrue(c.isNull(3))
        }
        assertEquals(0, scalar("SELECT COUNT(*) FROM journal_entries WHERE reference_type='employee_payment' AND reference_id=?", id))
        assertEquals(0, scalar("SELECT COUNT(*) FROM cash_movements WHERE reference_type='employee_payment' AND reference_id=?", id))
        assertEquals(0, scalar("SELECT COUNT(*) FROM bank_ledger WHERE transaction_type='employee_payment' AND transaction_id=?", id))
    }

    @Test
    fun paidPaymentWithoutSettlementSourceIsRejectedAndLeavesNoRecord() {
        val before = scalar("SELECT COUNT(*) FROM employee_payments WHERE station_id=?", stationId)
        val failure = runCatching {
            helper.insertEmployeePayment(JSONObject().apply {
                put("employee_id", employeeId)
                put("amount", 50.0)
                put("type", "bonus")
                put("status", "completed")
                put("reference", "NO-SOURCE-${UUID.randomUUID()}")
            }, stationId.toInt(), 9001L)
        }.exceptionOrNull()
        assertTrue("a completed payment must require exactly one valid settlement source", failure != null)
        assertEquals(before, scalar("SELECT COUNT(*) FROM employee_payments WHERE station_id=?", stationId))
    }

    @Test
    fun employeePaymentsCannotCrossStationScope() {
        val otherStationId = database.insertOrThrow("stations", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("station_code", "OTH-${UUID.randomUUID().toString().take(8)}")
            put("station_name", "Other test station")
        })
        val failure = runCatching {
            helper.insertEmployeePayment(JSONObject().apply {
                put("employee_id", employeeId)
                put("amount", 10.0)
                put("type", "salary")
                put("status", "pending")
            }, otherStationId.toInt(), 9001L)
        }.exceptionOrNull()
        assertTrue("an employee from another station must not be accepted", failure != null)
    }

    @Test
    fun payrollAccrualPostsBalancedLedgerOnceAndLinksPayroll() {
        installPayrollAccounts(includeWithholding = true)
        val payrollId = insertPayrollFixture()
        val journalId = helper.postPayrollAccrual(payrollId, stationId.toInt(), actorId)
        assertTrue(journalId > 0)
        assertEquals(journalId, helper.postPayrollAccrual(payrollId, stationId.toInt(), actorId))
        assertEquals(1, scalar("SELECT COUNT(*) FROM journal_entries WHERE id=? AND reference_type='payroll' AND reference_id=? AND station_id=? AND status='posted'", journalId, payrollId, stationId))
        assertEquals(1, scalar("SELECT COUNT(*) FROM payroll WHERE id=? AND journal_entry_id=? AND status='approved'", payrollId, journalId))
        database.rawQuery("SELECT total_debit,total_credit,entry_date,fiscal_year,fiscal_period FROM journal_entries WHERE id=?", arrayOf(journalId.toString())).use { c ->
            assertTrue(c.moveToFirst()); assertEquals(130.0, c.getDouble(0), 0.001); assertEquals(130.0, c.getDouble(1), 0.001)
            assertEquals("2026-11-30", c.getString(2)); assertEquals(2026, c.getInt(3)); assertEquals(11, c.getInt(4))
        }
        database.rawQuery("SELECT a.account_code,SUM(ji.debit),SUM(ji.credit) FROM journal_entry_items ji JOIN accounts a ON a.id=ji.account_id WHERE ji.journal_entry_id=? GROUP BY a.account_code", arrayOf(journalId.toString())).use { c ->
            val entries = mutableMapOf<String, Pair<Double, Double>>()
            while (c.moveToNext()) entries[c.getString(0)] = c.getDouble(1) to c.getDouble(2)
            assertEquals(100.0, entries["6110"]!!.first, 0.001)
            assertEquals(20.0, entries["6120"]!!.first, 0.001)
            assertEquals(10.0, entries["6140"]!!.first, 0.001)
            assertEquals(3.0, entries["6150"]!!.second, 0.001)
            assertEquals(115.0, entries["2210"]!!.second, 0.001)
            assertEquals(5.0, entries["1241"]!!.second, 0.001)
            assertEquals(7.0, entries["2620"]!!.second, 0.001)
        }
        val editFailure = runCatching { helper.updateOperationalRecord("payroll", payrollId, JSONObject().put("status", "calculated"), actorId) }.exceptionOrNull()
        assertTrue("posted payroll may not be edited through generic CRUD", editFailure != null)
        val deleteFailure = runCatching { helper.deleteOperationalRecord("payroll", payrollId, actorId, stationId.toInt()) }.exceptionOrNull()
        assertTrue("posted payroll may not be deleted through generic CRUD", deleteFailure != null)
    }

    @Test
    fun missingWithholdingAccountRollsBackAccrualAndPayrollStatus() {
        installPayrollAccounts(includeWithholding = false)
        val payrollId = insertPayrollFixture()
        val failure = runCatching { helper.postPayrollAccrual(payrollId, stationId.toInt(), actorId) }.exceptionOrNull()
        assertTrue("missing configured deduction liability account must block accrual", failure != null)
        assertEquals(0, scalar("SELECT COUNT(*) FROM journal_entries WHERE reference_type='payroll' AND reference_id=? AND station_id=?", payrollId, stationId))
        database.rawQuery("SELECT status,COALESCE(journal_entry_id,0) FROM payroll WHERE id=?", arrayOf(payrollId.toString())).use { c ->
            assertTrue(c.moveToFirst()); assertEquals("calculated", c.getString(0)); assertEquals(0L, c.getLong(1))
        }
    }

    @Test
    fun payrollAccrualRejectsHeaderTotalsThatDoNotMatchImmutableEmployeeSnapshots() {
        installPayrollAccounts(includeWithholding = true)
        val payrollId = insertPayrollFixture()
        database.execSQL("UPDATE payroll SET total_net_salary=total_net_salary+1 WHERE id=?", arrayOf(payrollId))

        val failure = runCatching { helper.postPayrollAccrual(payrollId, stationId.toInt(), actorId) }.exceptionOrNull()

        assertTrue("a mismatched payroll header must not be posted", failure != null)
        assertEquals(0, scalar("SELECT COUNT(*) FROM journal_entries WHERE reference_type='payroll' AND reference_id=? AND station_id=?", payrollId, stationId))
        database.rawQuery("SELECT status,COALESCE(journal_entry_id,0) FROM payroll WHERE id=?", arrayOf(payrollId.toString())).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("calculated", c.getString(0))
            assertEquals(0L, c.getLong(1))
        }
    }


    @Test
    fun approvedPayrollDeductionUsesImmutableAdjustmentLedgerAndReversesExactlyOnce() {
        installPayrollAccounts(includeWithholding = true)
        val payrollId = insertPayrollFixture()
        helper.postPayrollAccrual(payrollId, stationId.toInt(), actorId)
        val itemId = scalar("SELECT id FROM payroll_items WHERE payroll_id=?", payrollId).toLong()

        val originalNet = scalarDouble("SELECT net_salary FROM payroll_items WHERE id=?", itemId)
        val originalDeductions = scalarDouble("SELECT total_deductions FROM payroll_items WHERE id=?", itemId)
        val originalPaid = scalarDouble("SELECT paid_amount FROM payroll_items WHERE id=?", itemId)
        val originalPaymentStatus = scalarString("SELECT payment_status FROM payroll_items WHERE id=?", itemId)
        val originalHeaderNet = scalarDouble("SELECT total_net_salary FROM payroll WHERE id=?", payrollId)
        val originalHeaderDeductions = scalarDouble("SELECT total_deductions FROM payroll WHERE id=?", payrollId)

        val deductionId = helper.insertEmployeePayment(JSONObject().apply {
            put("employee_id", employeeId); put("payroll_id", payrollId); put("amount", 10.0)
            put("type", "deduction"); put("status", "completed")
            put("reference", "POST-APPROVAL-DED-" + UUID.randomUUID())
            put("deduction_reason", "salary_reduction"); put("date", "2026-11-30")
        }, stationId.toInt(), actorId)

        assertEquals(originalNet, scalarDouble("SELECT net_salary FROM payroll_items WHERE id=?", itemId), 0.001)
        assertEquals(originalDeductions, scalarDouble("SELECT total_deductions FROM payroll_items WHERE id=?", itemId), 0.001)
        assertEquals(originalHeaderNet, scalarDouble("SELECT total_net_salary FROM payroll WHERE id=?", payrollId), 0.001)
        assertEquals(originalHeaderDeductions, scalarDouble("SELECT total_deductions FROM payroll WHERE id=?", payrollId), 0.001)
        assertEquals(-10.0, scalarDouble("SELECT SUM(signed_net_delta) FROM payroll_adjustments WHERE source_employee_payment_id=?", deductionId), 0.001)
        assertEquals(105.0, scalarDouble("SELECT net_salary + COALESCE((SELECT SUM(signed_net_delta) FROM payroll_adjustments WHERE payroll_item_id=?),0) FROM payroll_items WHERE id=?", itemId, itemId), 0.001)
        assertEquals(originalPaid, scalarDouble("SELECT paid_amount FROM payroll_items WHERE id=?", itemId), 0.001)
        assertEquals(originalPaymentStatus, scalarString("SELECT payment_status FROM payroll_items WHERE id=?", itemId))

        assertEquals(1, helper.reverseEmployeePaymentRecord(deductionId, stationId.toInt(), actorId, "عكس خصم الاختبار"))
        assertEquals(0.0, scalarDouble("SELECT SUM(signed_net_delta) FROM payroll_adjustments WHERE payroll_item_id=?", itemId), 0.001)
        assertEquals(2, scalar("SELECT COUNT(*) FROM payroll_adjustments WHERE payroll_item_id=?", itemId))
        assertEquals(originalPaid, scalarDouble("SELECT paid_amount FROM payroll_items WHERE id=?", itemId), 0.001)
        assertEquals(originalPaymentStatus, scalarString("SELECT payment_status FROM payroll_items WHERE id=?", itemId))
        assertEquals(originalNet, scalarDouble("SELECT net_salary FROM payroll_items WHERE id=?", itemId), 0.001)
        assertEquals(originalDeductions, scalarDouble("SELECT total_deductions FROM payroll_items WHERE id=?", itemId), 0.001)
        assertEquals(originalHeaderNet, scalarDouble("SELECT total_net_salary FROM payroll WHERE id=?", payrollId), 0.001)
        assertEquals(originalHeaderDeductions, scalarDouble("SELECT total_deductions FROM payroll WHERE id=?", payrollId), 0.001)
        assertTrue(runCatching { helper.reverseEmployeePaymentRecord(deductionId, stationId.toInt(), actorId, "عكس مكرر") }.isFailure)
        assertEquals(2, scalar("SELECT COUNT(*) FROM payroll_adjustments WHERE payroll_item_id=?", itemId))

        assertTrue(runCatching {
            database.execSQL("UPDATE payroll_items SET net_salary=net_salary+1 WHERE id=?", arrayOf(itemId))
        }.isFailure)
        assertTrue(runCatching {
            database.execSQL("UPDATE payroll SET total_net_salary=total_net_salary+1 WHERE id=?", arrayOf(payrollId))
        }.isFailure)
        database.execSQL("UPDATE payroll_items SET payment_status='pending' WHERE id=?", arrayOf(itemId))
    }

    @Test
    fun payrollPartialSettlementsReverseAndRepayAgainstTheEffectiveBalance() {
        installPayrollAccounts(includeWithholding = true)
        val payrollId = insertPayrollFixture()
        helper.postPayrollAccrual(payrollId, stationId.toInt(), actorId)
        val cashBoxId = createPayrollCashBox()

        fun pay(amount: Double, reference: String): Long = helper.insertEmployeePayment(JSONObject().apply {
            put("employee_id", employeeId); put("payroll_id", payrollId); put("amount", amount)
            put("type", "salary"); put("status", "completed"); put("reference", reference)
            put("cash_box_id", cashBoxId); put("date", "2026-11-30")
        }, stationId.toInt(), actorId)

        val firstPayment = pay(60.0, "PAYROLL-PART-1-" + UUID.randomUUID())
        assertEquals("approved", scalarString("SELECT status FROM payroll WHERE id=?", payrollId))
        pay(55.0, "PAYROLL-PART-2-" + UUID.randomUUID())
        assertEquals("paid", scalarString("SELECT status FROM payroll WHERE id=?", payrollId))
        assertEquals(0.0, scalarDouble("SELECT paid_amount FROM payroll_items WHERE payroll_id=?", payrollId), 0.001)
        assertEquals("pending", scalarString("SELECT payment_status FROM payroll_items WHERE payroll_id=?", payrollId))

        val overpayment = runCatching { pay(0.01, "PAYROLL-OVER-" + UUID.randomUUID()) }.exceptionOrNull()
        assertTrue("salary settlement beyond effective net must be rejected", overpayment != null)
        assertEquals(2, scalar("SELECT COUNT(*) FROM employee_payments WHERE payroll_id=? AND type='salary' AND status='completed'", payrollId))

        assertEquals(1, helper.reverseEmployeePaymentRecord(firstPayment, stationId.toInt(), actorId, "عكس دفعة جزئية"))
        assertEquals("approved", scalarString("SELECT status FROM payroll WHERE id=?", payrollId))
        assertEquals(55.0, scalarDouble(
            "SELECT COALESCE(SUM(amount),0) FROM employee_payments WHERE payroll_id=? AND employee_id=? AND type='salary' AND status IN ('completed','paid') AND COALESCE(reversed_payment_id,0)=0 AND is_deleted=0",
            payrollId, employeeId
        ), 0.001)
        pay(60.0, "PAYROLL-REPAY-" + UUID.randomUUID())
        assertEquals("paid", scalarString("SELECT status FROM payroll WHERE id=?", payrollId))
        assertEquals(1, scalar("SELECT COUNT(*) FROM employee_payments WHERE id=? AND status='reversed' AND reversed_payment_id IS NOT NULL", firstPayment))
        assertEquals(3, scalar("SELECT COUNT(*) FROM journal_entries WHERE reference_type='employee_payment' AND reference_id IN (SELECT id FROM employee_payments WHERE payroll_id=?)", payrollId))
    }

    @Test
    fun closedPayrollCannotBeReopenedByReversingItsSalaryPayment() {
        installPayrollAccounts(includeWithholding = true)
        val payrollId = insertPayrollFixture()
        helper.postPayrollAccrual(payrollId, stationId.toInt(), actorId)
        val cashBoxId = createPayrollCashBox()
        val paymentId = helper.insertEmployeePayment(JSONObject().apply {
            put("employee_id", employeeId); put("payroll_id", payrollId); put("amount", 25.0)
            put("type", "salary"); put("status", "completed"); put("reference", "CLOSED-PAY-" + UUID.randomUUID())
            put("cash_box_id", cashBoxId); put("date", "2026-11-30")
        }, stationId.toInt(), actorId)
        database.update("payroll", ContentValues().apply { put("status", "closed") }, "id=?", arrayOf(payrollId.toString()))

        val failure = runCatching {
            helper.reverseEmployeePaymentRecord(paymentId, stationId.toInt(), actorId, "محاولة عكس بعد الإغلاق")
        }.exceptionOrNull()

        assertTrue("closed payroll reversal must require an explicit administrative reopen", failure != null)
        assertEquals("closed", scalarString("SELECT status FROM payroll WHERE id=?", payrollId))
        assertEquals("completed", scalarString("SELECT status FROM employee_payments WHERE id=?", paymentId))
        assertEquals(0, scalar("SELECT COUNT(*) FROM employee_payments WHERE payroll_id=? AND status='reversed'", payrollId))
    }

    @Test
    fun sequentialPayrollDeductionsCannotConsumeMoreThanTheRemainingNetAndReverseCleanly() {
        installPayrollAccounts(includeWithholding = true)
        val payrollId = insertPayrollFixture()
        helper.postPayrollAccrual(payrollId, stationId.toInt(), actorId)
        val deductionId = helper.insertEmployeePayment(JSONObject().apply {
            put("employee_id", employeeId); put("payroll_id", payrollId); put("amount", 110.0)
            put("type", "deduction"); put("status", "completed")
            put("reference", "PAYROLL-DEDUCTION-LIMIT-" + UUID.randomUUID())
            put("deduction_reason", "salary_reduction"); put("date", "2026-11-30")
        }, stationId.toInt(), actorId)
        assertEquals(-110.0, scalarDouble("SELECT SUM(signed_net_delta) FROM payroll_adjustments WHERE payroll_id=?", payrollId), 0.001)

        val excess = runCatching {
            helper.insertEmployeePayment(JSONObject().apply {
                put("employee_id", employeeId); put("payroll_id", payrollId); put("amount", 6.0)
                put("type", "deduction"); put("status", "completed")
                put("reference", "PAYROLL-DEDUCTION-EXCESS-" + UUID.randomUUID())
                put("deduction_reason", "salary_reduction"); put("date", "2026-11-30")
            }, stationId.toInt(), actorId)
        }.exceptionOrNull()
        assertTrue("sequential deductions must not reduce effective net below zero", excess != null)
        assertEquals(1, scalar("SELECT COUNT(*) FROM payroll_adjustments WHERE payroll_id=?", payrollId))

        assertEquals(1, helper.reverseEmployeePaymentRecord(deductionId, stationId.toInt(), actorId, "عكس خصم حد الاستحقاق"))
        assertEquals(0.0, scalarDouble("SELECT SUM(signed_net_delta) FROM payroll_adjustments WHERE payroll_id=?", payrollId), 0.001)
        assertEquals(2, scalar("SELECT COUNT(*) FROM payroll_adjustments WHERE payroll_id=?", payrollId))
        assertEquals("approved", scalarString("SELECT status FROM payroll WHERE id=?", payrollId))
    }

    private fun createPayrollCashBox(): Long {
        val cashBoxId = database.insertOrThrow("cash_boxes", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("box_code", "PAY-CASH-" + UUID.randomUUID().toString().take(8))
            put("box_name", "Payroll Settlement Cash"); put("station_id", stationId)
            put("opening_balance", 1000.0); put("current_balance", 1000.0); put("status", "active"); put("is_deleted", 0)
        })
        database.insertOrThrow("accounts", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("account_code", "PAY-BOX-" + UUID.randomUUID().toString().take(8))
            put("account_name", "Payroll cash settlement"); put("account_name_ar", "صندوق تسوية الرواتب")
            put("level", 5); put("account_type", "asset"); put("normal_balance", "debit")
            put("cash_box_id", cashBoxId); put("is_cash_account", 1); put("is_active", 1); put("is_deleted", 0)
        })
        return cashBoxId
    }

    private fun scalarDouble(sql: String, vararg values: Long): Double =
        database.rawQuery(sql, values.map(Long::toString).toTypedArray()).use { c -> check(c.moveToFirst()); c.getDouble(0) }

    private fun scalarString(sql: String, vararg values: Long): String =
        database.rawQuery(sql, values.map(Long::toString).toTypedArray()).use { c -> check(c.moveToFirst()); c.getString(0) }

    private fun installPayrollAccounts(includeWithholding: Boolean) {
        val expected = listOf("6110" to "expense", "6120" to "expense", "6140" to "expense", "6150" to "expense", "2210" to "liability", "1241" to "asset") + if (includeWithholding) listOf("2620" to "liability") else emptyList()
        expected.forEach { (code, type) ->
            val exists = database.rawQuery("SELECT 1 FROM accounts WHERE account_code=?", arrayOf(code)).use { it.moveToFirst() }
            if (!exists) database.insertOrThrow("accounts", null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString()); put("account_code", code); put("account_name", "Payroll $code")
                put("account_name_ar", "حساب رواتب $code"); put("level", 5); put("account_type", type)
                put("normal_balance", if (type == "asset" || type == "expense") "debit" else "credit")
                put("is_active", 1); put("is_deleted", 0)
            })
        }
    }

    private fun insertPayrollFixture(): Long {
        val payrollId = database.insertOrThrow("payroll", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("payroll_code", "TEST-${UUID.randomUUID()}")
            put("payroll_year", 2026); put("payroll_month", 11); put("period_start", "2026-11-01"); put("period_end", "2026-11-30")
            put("total_employees", 1); put("total_basic_salary", 100.0); put("total_allowances", 20.0); put("total_deductions", 15.0)
            put("total_net_salary", 115.0); put("status", "calculated"); put("station_id", stationId); put("is_deleted", 0)
        })
        database.insertOrThrow("payroll_items", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("payroll_id", payrollId); put("employee_id", employeeId)
            put("basic_salary", 100.0); put("housing_allowance", 20.0); put("total_earnings", 130.0)
            put("bonus", 10.0); put("absence_deduction", 2.0); put("late_deduction", 1.0)
            put("insurance", 2.0); put("tax", 1.0); put("loan_deduction", 5.0); put("other_deductions", 4.0)
            put("total_deductions", 15.0); put("net_salary", 115.0); put("paid_amount", 0.0); put("payment_status", "pending")
        })
        return payrollId
    }

    private fun scalar(sql: String, value: Long): Int = database.rawQuery(sql, arrayOf(value.toString())).use {
        check(it.moveToFirst())
        it.getInt(0)
    }

    private fun scalar(sql: String, vararg values: Long): Int = database.rawQuery(sql, values.map(Long::toString).toTypedArray()).use {
        check(it.moveToFirst()); it.getInt(0)
    }
}
