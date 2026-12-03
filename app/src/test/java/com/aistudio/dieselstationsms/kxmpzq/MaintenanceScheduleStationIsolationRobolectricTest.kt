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
@Config(sdk = [35], application = DatabaseLifecycleTestApplication::class)
class MaintenanceScheduleStationIsolationRobolectricTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance(context)
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        helper.writableDatabase
    }

    @After
    fun tearDown() {
        DatabaseHelper.closeInstance(context)
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
    }

    @Test
    fun `maintenance schedules are fail closed outside their authoritative station`() {
        val db = helper.writableDatabase
        val roleId = db.rawQuery("SELECT id FROM roles ORDER BY id LIMIT 1", null).use { cursor ->
            check(cursor.moveToFirst()) { "لا يوجد دور افتراضي للاختبار" }
            cursor.getLong(0)
        }
        insertStation(db, 31, "TEST-MSCH-A", "محطة جدولة أ")
        insertStation(db, 32, "TEST-MSCH-B", "محطة جدولة ب")
        val stationAUser = insertUser(db, "schedule-scope-a", roleId, 31)
        val stationBUser = insertUser(db, "schedule-scope-b", roleId, 32)

        val scheduleId = helper.saveOperationalRecord(
            "maintenance_schedule",
            schedulePayload("فحص أسبوعي للمضخة", 31),
            stationAUser
        )

        assertEquals(1, helper.getOperationalRows("maintenance_schedule", JSONObject().put("station_id", 31)).length())
        assertEquals(0, helper.getOperationalRows("maintenance_schedule", JSONObject().put("station_id", 32)).length())

        val rowsUpdatedByB = helper.updateOperationalRecord(
            "maintenance_schedule",
            scheduleId,
            schedulePayload("محاولة تعديل من محطة ب", 32),
            stationBUser
        )
        assertEquals(0, rowsUpdatedByB)

        val rowsUpdatedByA = helper.updateOperationalRecord(
            "maintenance_schedule",
            scheduleId,
            schedulePayload("فحص أسبوعي محدّث", 31),
            stationAUser
        )
        assertEquals(1, rowsUpdatedByA)
        val stationARows = helper.getOperationalRows("maintenance_schedule", JSONObject().put("station_id", 31))
        assertEquals("فحص أسبوعي محدّث", stationARows.getJSONObject(0).getString("schedule_name"))
    }

    @Test
    fun `schedule lifecycle columns are additive and new schedules use station business date`() {
        val db = helper.writableDatabase
        val roleId = db.rawQuery("SELECT id FROM roles ORDER BY id LIMIT 1", null).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getLong(0)
        }
        val stationId = db.rawQuery("SELECT COALESCE(MAX(id), 0) + 1200 FROM stations", null).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0)
        }
        insertStation(db, stationId, "TEST-MSCH-LIFE-$stationId", "محطة دورة الصيانة")
        val userId = insertUser(db, "schedule-lifecycle-$stationId", roleId, stationId)
        val id = helper.saveOperationalRecord("maintenance_schedule", schedulePayload("دورة صيانة", stationId), userId)
        db.rawQuery(
            "SELECT start_date, last_performed_at, last_request_id FROM maintenance_schedule WHERE id=? AND station_id=?",
            arrayOf(id.toString(), stationId.toString())
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue("new schedule must have a server-generated start date", cursor.getString(0).matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
            assertEquals(null, cursor.getString(1))
            assertEquals(0L, cursor.getLong(2))
        }
        val columns = db.rawQuery("PRAGMA table_info(maintenance_schedule)", null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
        }
        assertTrue(columns.containsAll(setOf("asset_id", "start_date", "last_performed_at", "last_request_id", "updated_at")))
    }

    @Test
    fun `completing a maintenance request atomically advances the matching station asset schedule once`() {
        val db = helper.writableDatabase
        val roleId = db.rawQuery("SELECT id FROM roles ORDER BY id LIMIT 1", null).use { c -> check(c.moveToFirst()); c.getLong(0) }
        val stationId = db.rawQuery("SELECT COALESCE(MAX(id),0)+1300 FROM stations", null).use { c -> check(c.moveToFirst()); c.getInt(0) }
        insertStation(db, stationId, "TEST-MSCH-COMPLETE-$stationId", "محطة إنجاز الصيانة")
        val userId = insertUser(db, "schedule-complete-$stationId", roleId, stationId)
        val scheduleId = db.insertOrThrow("maintenance_schedule", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("schedule_code", "MS-COMPLETE-$stationId")
            put("schedule_name", "صيانة مضخة دورية"); put("asset_type", "pump"); put("asset_id", 1)
            put("frequency_type", "weekly"); put("frequency_value", 1); put("is_active", 1)
            put("station_id", stationId); put("start_date", "2026-11-01"); put("created_by", userId)
        })
        val requestId = insertMaintenanceRequest(db, "MRQ-COMPLETE-$stationId", "high", "in_progress", userId, userId, null, "2026-12-01", 0.0, stationId)
        val payload = JSONObject()
            .put("status", "completed")
            .put("station_id", stationId)
            .put("actual_duration", 60)
            .put("resolution", "تم تنفيذ الفحص واستبدال الجزء المتضرر")
        assertEquals(1, helper.updateOperationalRecord("maintenance_requests", requestId, payload, userId))
        val first = db.rawQuery("SELECT last_performed_at,last_request_id FROM maintenance_schedule WHERE id=? AND station_id=?", arrayOf(scheduleId.toString(), stationId.toString())).use { c -> check(c.moveToFirst()); c.getString(0) to c.getLong(1) }
        assertTrue(first.first.isNotBlank())
        assertEquals(requestId, first.second)
        assertEquals(1, helper.updateOperationalRecord("maintenance_requests", requestId, payload, userId))
        val second = db.rawQuery("SELECT last_performed_at,last_request_id FROM maintenance_schedule WHERE id=? AND station_id=?", arrayOf(scheduleId.toString(), stationId.toString())).use { c -> check(c.moveToFirst()); c.getString(0) to c.getLong(1) }
        assertEquals(first, second)
    }

    @Test
    fun `v29 migration backfills legacy schedule only from a valid creator station`() {
        val db = helper.writableDatabase
        val roleId = db.rawQuery("SELECT id FROM roles ORDER BY id LIMIT 1", null).use { cursor ->
            check(cursor.moveToFirst()) { "لا يوجد دور افتراضي للاختبار" }
            cursor.getLong(0)
        }
        insertStation(db, 41, "TEST-MSCH-MIG", "محطة ترحيل الجدولة")
        val userId = insertUser(db, "schedule-migration-user", roleId, 41)
        val scheduleId = helper.saveOperationalRecord(
            "maintenance_schedule",
            schedulePayload("جدولة ترحيل", 41),
            userId
        )
        db.update("maintenance_schedule", ContentValues().apply { put("station_id", 0) }, "id = ?", arrayOf(scheduleId.toString()))
        db.execSQL("PRAGMA user_version = 28")

        DatabaseHelper.closeInstance(context)
        helper = DatabaseHelper.getInstance(context)
        assertEquals(1, helper.getOperationalRows("maintenance_schedule", JSONObject().put("station_id", 41)).length())
        assertEquals(0, helper.getOperationalRows("maintenance_schedule", JSONObject().put("station_id", 42)).length())
        assertTrue(helper.writableDatabase.rawQuery("PRAGMA foreign_key_check", null).use { cursor -> !cursor.moveToFirst() })
    }

    @Test
    fun `legacy asset maintenance history cannot read another station records`() {
        val db = helper.writableDatabase
        val roleId = db.rawQuery("SELECT id FROM roles ORDER BY id LIMIT 1", null).use { c -> check(c.moveToFirst()); c.getLong(0) }
        val stationA = db.rawQuery("SELECT COALESCE(MAX(id),0)+1400 FROM stations", null).use { c -> check(c.moveToFirst()); c.getInt(0) }
        val stationB = stationA + 1
        insertStation(db, stationA, "TEST-HISTORY-A-" + stationA, "محطة سجل أ")
        insertStation(db, stationB, "TEST-HISTORY-B-" + stationB, "محطة سجل ب")
        val userA = insertUser(db, "history-scope-a-" + stationA, roleId, stationA)
        val userB = insertUser(db, "history-scope-b-" + stationB, roleId, stationB)
        insertMaintenanceRequest(db, "MRQ-HISTORY-B-" + stationB, "high", "open", userB, userB, null, "2026-12-03", 0.0, stationB)

        assertEquals(0, helper.getAssetMaintenanceHistory("pump", 1, stationA, 20).length())
        assertEquals(1, helper.getAssetMaintenanceHistory("pump", 1, stationB, 20).length())
        assertTrue(userA > 0L)
    }

    @Test
    fun `maintenance request filters are applied by SQLite to rows and report counts`() {
        val db = helper.writableDatabase
        val roleId = db.rawQuery("SELECT id FROM roles ORDER BY id LIMIT 1", null).use { cursor ->
            check(cursor.moveToFirst()) { "لا يوجد دور افتراضي للاختبار" }
            cursor.getLong(0)
        }
        // Use an isolated station ID derived from the live fixture database. Fixed IDs
        // can collide with seeded/legacy station records and make the SQL filter counts
        // nondeterministic even when the production predicates are correct.
        val stationId = db.rawQuery("SELECT COALESCE(MAX(id), 0) + 1000 FROM stations", null).use { cursor ->
            check(cursor.moveToFirst()) { "تعذر تحديد معرف محطة اختبار معزول" }
            cursor.getInt(0)
        }
        insertStation(db, stationId, "TEST-MREQ-FILTER-$stationId", "محطة اختبار فلاتر الصيانة")
        val userId = insertUser(db, "maintenance-filter-user-$stationId", roleId, stationId)
        insertMaintenanceRequest(db, "MRQ-FILTER-1-$stationId", "high", "open", userId, null, null, "2026-11-20", 100.0, stationId)
        insertMaintenanceRequest(db, "MRQ-FILTER-2-$stationId", "critical", "in_progress", userId, userId, null, "2026-12-05", 0.0, stationId)
        insertMaintenanceRequest(db, "MRQ-FILTER-3-$stationId", "medium", "completed", userId, userId, userId, "2026-11-10", 50.0, stationId)
        insertMaintenanceRequest(db, "MRQ-FILTER-4-$stationId", "high", "open", userId, userId, userId, null, 0.0, stationId)
        fun assertFilter(filter: JSONObject, expected: Int) {
            val query = JSONObject(filter.toString()).put("station_id", stationId).put("limit", 100)
            assertEquals(expected, helper.getOperationalRows("maintenance_requests", JSONObject(query.toString())).length())
            val report = helper.getOperationalReport("maintenance_requests", JSONObject(query.toString()))
            assertEquals(expected, report.optInt("total_count"))
            assertEquals(expected, report.getJSONArray("rows").length())
        }
        // Urgent includes both high and critical priorities: rows 1, 2 and 4.
        assertFilter(JSONObject().put("priority", "urgent"), 3)
        assertFilter(JSONObject().put("scheduled_before", "2026-11-30"), 1)
        assertFilter(JSONObject().put("assigned_to", 0), 1)
        assertFilter(JSONObject().put("approved_by", 0), 2)
        assertFilter(JSONObject().put("scheduled_only", true), 3)
        assertFilter(JSONObject().put("has_costs", true), 2)

        val priorityPlan = explainPlan(
            db,
            "SELECT id FROM maintenance_requests INDEXED BY idx_mr_active_station_priority_id WHERE station_id = ? AND is_deleted = 0 " +
                "AND TRIM(LOWER(COALESCE(priority, ''))) IN ('high', 'critical') ORDER BY id DESC",
            stationId
        )
        assertTrue("priority filter must use its station-scoped expression index: $priorityPlan", priorityPlan.contains("idx_mr_active_station_priority_id"))
        val schedulePlan = explainPlan(
            db,
            "SELECT id FROM maintenance_requests INDEXED BY idx_mr_active_station_scheduled_id WHERE station_id = ? AND is_deleted = 0 " +
                "AND scheduled_date < ? ORDER BY id DESC",
            stationId, "2026-11-30"
        )
        assertTrue("scheduled filter must use its station-scoped index: $schedulePlan", schedulePlan.contains("idx_mr_active_station_scheduled_id"))

        val firstPage = helper.getOperationalRows(
            "maintenance_requests",
            JSONObject().put("station_id", stationId).put("limit", 2).put("sort_by", "id").put("sort_dir", "desc")
        )
        assertEquals(2, firstPage.length())
        val afterId = firstPage.getJSONObject(1).getLong("id")
        val nextPage = helper.getOperationalRows(
            "maintenance_requests",
            JSONObject().put("station_id", stationId).put("limit", 2).put("after_id", afterId).put("sort_by", "id").put("sort_dir", "desc")
        )
        assertTrue("keyset page must continue strictly before the cursor", nextPage.length() > 0)
        assertTrue(nextPage.getJSONObject(0).getLong("id") < afterId)
    }

    @Test
    fun maintenanceHistoryPageRowsCountsAndReportsAreIsolatedAcrossStations() {
        val db = helper.writableDatabase
        val roleId = db.rawQuery("SELECT id FROM roles ORDER BY id LIMIT 1", null).use { c -> check(c.moveToFirst()); c.getLong(0) }
        val stationA = db.rawQuery("SELECT COALESCE(MAX(id),0)+1800 FROM stations", null).use { c -> check(c.moveToFirst()); c.getInt(0) }
        val stationB = stationA + 1
        insertStation(db, stationA, "TEST-MH-PAGE-A-" + stationA, "محطة سجل صيانة أ")
        insertStation(db, stationB, "TEST-MH-PAGE-B-" + stationB, "محطة سجل صيانة ب")
        val userA = insertUser(db, "mh-page-a-" + stationA, roleId, stationA)
        val userB = insertUser(db, "mh-page-b-" + stationB, roleId, stationB)
        val assetA = insertFixedAsset(db, stationA, "MH-ASSET-A-" + stationA)
        val assetB = insertFixedAsset(db, stationB, "MH-ASSET-B-" + stationB)
        val requestA = insertMaintenanceRequest(db, "MRQ-MH-A-" + stationA, "high", "completed", userA, userA, userA, "2026-12-01", 10.0, stationA, assetA)
        val requestB = insertMaintenanceRequest(db, "MRQ-MH-B-" + stationB, "high", "completed", userB, userB, userB, "2026-12-02", 20.0, stationB, assetB)
        fun addHistory(requestId: Long, stationId: Int, assetId: Long, userId: Long) {
            db.insertOrThrow("maintenance_history", null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString()); put("maintenance_request_id", requestId)
                put("station_id", stationId); put("asset_id", assetId); put("event_type", "completion")
                put("event_description", "عينة عزل سجل"); put("performed_by", userId)
            })
        }
        addHistory(requestA, stationA, assetA, userA)
        addHistory(requestB, stationB, assetB, userB)

        assertEquals(1, helper.getMaintenanceHistoryPage(stationA).length())
        assertEquals(0, helper.getMaintenanceHistoryPage(stationA, assetB).length())
        assertEquals(1, helper.getMaintenanceHistoryPage(stationB).length())
        val stationARows = helper.getOperationalRows("maintenance_history", JSONObject().put("station_id", stationA).put("limit", 50))
        val stationBRows = helper.getOperationalRows("maintenance_history", JSONObject().put("station_id", stationB).put("limit", 50))
        assertEquals(1, stationARows.length())
        assertEquals(1, stationBRows.length())
        assertEquals(stationA, stationARows.getJSONObject(0).getInt("station_id"))
        assertEquals(stationB, stationBRows.getJSONObject(0).getInt("station_id"))
        val reportA = helper.getOperationalReport("maintenance_history", JSONObject().put("station_id", stationA).put("limit", 50))
        val reportB = helper.getOperationalReport("maintenance_history", JSONObject().put("station_id", stationB).put("limit", 50))
        assertEquals(1, reportA.getInt("total_count"))
        assertEquals(1, reportA.getJSONArray("rows").length())
        assertEquals(1, reportB.getInt("total_count"))
        assertEquals(1, reportB.getJSONArray("rows").length())

        val crossStationWrite = runCatching {
            helper.saveOperationalRecord("maintenance_history", JSONObject().apply {
                put("maintenance_request_id", requestB); put("station_id", stationA)
                put("asset_id", assetB); put("event_type", "note")
                put("event_description", "محاولة عبور محطة"); put("performed_by", userA)
            }, userA)
        }.exceptionOrNull()
        assertTrue("history write must reject a request owned by another station", crossStationWrite != null)
    }

    @Test
    fun meterBasedScheduleReportsMissingMeterSourceInsteadOfTreatingItAsZero() {
        val rows = org.json.JSONArray().put(JSONObject().apply {
            put("frequency_type", "meter_based"); put("frequency_value", 1)
            put("meter_trigger", 100.0); put("asset_type", "pump")
            put("asset_id", Long.MAX_VALUE); put("station_id", 1)
        })
        helper.enrichMaintenanceScheduleRows(helper.writableDatabase, rows)
        val row = rows.getJSONObject(0)
        assertTrue(!row.getBoolean("meter_reading_available"))
        assertTrue(!row.getBoolean("meter_due"))
        assertTrue(!row.getBoolean("is_due"))
        assertEquals(0.0, row.getDouble("meter_current"), 0.001)
    }

    @Test
    fun meterBasedScheduleUsesAbsoluteThresholdAndNeverResetsAfterMaintenance() {
        val db = helper.writableDatabase
        val stationId = db.rawQuery("SELECT COALESCE(MAX(id),0)+2400 FROM stations", null).use { c -> check(c.moveToFirst()); c.getInt(0) }
        insertStation(db, stationId, "TEST-METER-ABS-$stationId", "محطة عداد مطلق")
        val assetId = insertFixedAsset(db, stationId, "METER-ABS-$stationId")
        db.update("fixed_assets", ContentValues().apply { put("current_odometer", 999.0) }, "id=? AND station_id=?", arrayOf(assetId.toString(), stationId.toString()))
        fun evaluate(reading: Double, lastPerformed: String?): JSONObject {
            db.update("fixed_assets", ContentValues().apply { put("current_odometer", reading) }, "id=? AND station_id=?", arrayOf(assetId.toString(), stationId.toString()))
            val row = JSONObject().apply {
                put("frequency_type", "meter_based"); put("frequency_value", 500)
                put("meter_trigger", 1000.0); put("asset_type", "generator")
                put("asset_id", assetId); put("station_id", stationId)
                if (lastPerformed != null) put("last_performed_at", lastPerformed)
            }
            helper.enrichMaintenanceScheduleRows(db, org.json.JSONArray().put(row))
            return row
        }
        val below = evaluate(999.0, null)
        assertTrue(below.getBoolean("meter_reading_available"))
        assertTrue(!below.getBoolean("meter_due"))
        assertEquals(1.0, below.getDouble("meter_remaining"), 0.001)
        assertEquals("not_due", below.getString("meter_status"))

        val atThreshold = evaluate(1000.0, null)
        assertTrue(atThreshold.getBoolean("meter_due"))
        assertEquals(0.0, atThreshold.getDouble("meter_remaining"), 0.001)
        assertEquals("due", atThreshold.getString("meter_status"))

        val aboveAfterMaintenance = evaluate(1001.0, "2026-12-01")
        assertTrue("completion date must not reset an absolute meter threshold", aboveAfterMaintenance.getBoolean("meter_due"))
        assertEquals(1.0, aboveAfterMaintenance.getDouble("meter_overdue_by"), 0.001)
        assertEquals(1000.0, aboveAfterMaintenance.getDouble("meter_trigger"), 0.001)
    }

    @Test
    fun calendarScheduleEngineHandlesWeeklyMonthlyAndLeapYearBoundaries() {
        val rows = org.json.JSONArray()
            .put(JSONObject().apply {
                put("frequency_type", "weekly"); put("frequency_value", 2)
                put("day_of_week", "friday"); put("start_date", "2026-11-02")
            })
            .put(JSONObject().apply {
                put("frequency_type", "monthly"); put("frequency_value", 1)
                put("day_of_month", 31); put("start_date", "2026-01-31")
            })
            .put(JSONObject().apply {
                put("frequency_type", "yearly"); put("frequency_value", 1)
                put("month", 2); put("day_of_month", 29); put("start_date", "2024-02-29")
            })
        helper.enrichMaintenanceScheduleRows(helper.writableDatabase, rows)
        assertEquals("2026-11-20", rows.getJSONObject(0).getString("next_due_date"))
        assertEquals("2026-02-28", rows.getJSONObject(1).getString("next_due_date"))
        assertEquals("2025-02-28", rows.getJSONObject(2).getString("next_due_date"))
        assertTrue(rows.getJSONObject(0).has("days_until_due"))
        assertTrue(rows.getJSONObject(1).has("is_due"))
        assertTrue(rows.getJSONObject(2).has("is_due"))
    }

    private fun explainPlan(db: android.database.sqlite.SQLiteDatabase, sql: String, vararg args: Any): String =
        db.rawQuery("EXPLAIN QUERY PLAN $sql", args.map { it.toString() }.toTypedArray()).use { cursor ->
            buildString {
                while (cursor.moveToNext()) append(cursor.getString(cursor.columnCount - 1)).append(" | ")
            }
        }

    private fun schedulePayload(name: String, stationId: Int): JSONObject = JSONObject()
        .put("schedule_name", name)
        .put("asset_type", "pump")
        .put("frequency_type", "weekly")
        .put("frequency_value", 1)
        .put("station_id", stationId)
        // Legacy/unlinked schedules remain supported only as an explicit,
        // auditable exception; production validation must not infer this.
        .put("exceptional_unlinked", true)
        .put("exception_reason", "جدولة عامة قديمة بانتظار ربطها بأصل محدد")

    private fun insertUser(db: android.database.sqlite.SQLiteDatabase, username: String, roleId: Long, stationId: Int): Long =
        db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", username)
            put("password_hash", "test-only")
            put("full_name", username)
            put("role_id", roleId)
            put("station_id", stationId)
        })

    private fun insertMaintenanceRequest(
        db: android.database.sqlite.SQLiteDatabase, code: String, priority: String, status: String,
        reporterId: Long, assignedId: Long?, approvedId: Long?, scheduledDate: String?,
        laborCost: Double, stationId: Int, assetId: Long = 1L
    ): Long {
        return db.insertOrThrow("maintenance_requests", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("request_code", code); put("asset_type", "pump")
            put("asset_id", assetId); put("request_type", "inspection"); put("priority", priority)
            put("title", code); put("description", "سجل اختبار"); put("reported_by", reporterId)
            if (assignedId == null) putNull("assigned_to") else put("assigned_to", assignedId)
            if (approvedId == null) putNull("approved_by") else put("approved_by", approvedId)
            if (scheduledDate == null) putNull("scheduled_date") else put("scheduled_date", scheduledDate)
            put("labor_cost", laborCost); put("parts_cost", 0.0); put("total_cost", laborCost)
            put("status", status); put("station_id", stationId); put("is_deleted", 0)
        })
    }

    private fun insertFixedAsset(db: android.database.sqlite.SQLiteDatabase, stationId: Int, code: String): Long =
        db.insertOrThrow("fixed_assets", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString()); put("station_id", stationId)
            put("asset_code", code); put("asset_name", "مضخة اختبار " + code); put("asset_type", "pump")
            put("status", "active"); put("current_value", 1000.0); put("salvage_value", 0.0)
        })

    private fun insertStation(db: android.database.sqlite.SQLiteDatabase, id: Int, code: String, name: String) {
        db.insertOrThrow("stations", null, ContentValues().apply {
            put("id", id)
            put("uuid", UUID.randomUUID().toString())
            put("station_code", code)
            put("station_name", name)
            put("status", "active")
            put("is_deleted", 0)
        })
    }
}
