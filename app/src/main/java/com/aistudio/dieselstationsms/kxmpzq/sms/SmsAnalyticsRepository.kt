package com.aistudio.dieselstationsms.kxmpzq.sms

import com.aistudio.dieselstationsms.kxmpzq.DatabaseHelper
import org.json.JSONArray
import org.json.JSONObject

class SmsAnalyticsRepository(private val db: DatabaseHelper) {
    fun driverPerformance(days: Int = 30): JSONArray {
        val out = JSONArray()
        val since = System.currentTimeMillis() - days.coerceIn(1, 365) * 86_400_000L
        val sql = """
            SELECT d.id,
                   COALESCE(NULLIF(d.full_name_ar, ''), NULLIF(d.full_name, ''), d.driver_code, 'سائق') AS driver_name,
                   SUM(CASE WHEN t.status IN ('ACCEPTED','OUT_FOR_DELIVERY','ARRIVED','COMPLETED') THEN 1 ELSE 0 END) AS accepted,
                   COUNT(*) AS offered,
                   SUM(CASE WHEN t.status = 'COMPLETED' THEN 1 ELSE 0 END) AS completed,
                   AVG(CASE WHEN t.assigned_at IS NOT NULL AND t.assigned_at >= t.created_at THEN t.assigned_at - t.created_at END) AS response_ms
            FROM sms_delivery_tasks t
            JOIN drivers d ON d.id = t.driver_id
            WHERE t.created_at >= ?
            GROUP BY d.id
            ORDER BY accepted DESC, response_ms ASC
        """.trimIndent()
        db.readableDatabase.rawQuery(sql, arrayOf(since.toString())).use { cursor ->
            while (cursor.moveToNext()) {
                val accepted = cursor.getInt(2)
                val offered = cursor.getInt(3)
                val completed = cursor.getInt(4)
                out.put(JSONObject()
                    .put("driver_id", cursor.getLong(0))
                    .put("driver_name", cursor.getString(1))
                    .put("accepted", accepted)
                    .put("offered", offered)
                    .put("completed", completed)
                    .put("acceptance_rate", if (offered == 0) 0.0 else accepted.toDouble() / offered)
                    .put("completion_rate", if (accepted == 0) 0.0 else completed.toDouble() / accepted)
                    .put("avg_response_ms", if (cursor.isNull(5)) JSONObject.NULL else cursor.getDouble(5)))
            }
        }
        return out
    }

    fun matchedPaymentsDaily(days: Int = 30): JSONArray {
        val out = JSONArray()
        val since = System.currentTimeMillis() - days.coerceIn(1, 365) * 86_400_000L
        db.readableDatabase.rawQuery(
            "SELECT date(created_at / 1000, 'unixepoch', 'localtime') AS day, COUNT(*) AS matches, COALESCE(SUM(amount),0) AS total_amount FROM fuel_payment_matches WHERE status = 'VERIFIED' AND created_at >= ? GROUP BY day ORDER BY day ASC",
            arrayOf(since.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                out.put(JSONObject()
                    .put("day", cursor.getString(0))
                    .put("matches", cursor.getInt(1))
                    .put("total_amount", cursor.getDouble(2)))
            }
        }
        return out
    }
}
