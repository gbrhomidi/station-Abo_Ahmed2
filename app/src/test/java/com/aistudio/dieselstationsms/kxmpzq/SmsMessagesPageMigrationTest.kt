package com.aistudio.dieselstationsms.kxmpzq

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class SmsMessagesPageMigrationTest {
    @Test
    @Config(sdk = [26])
    fun upgradesLegacyMessagesTableAndReadsExistingRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        try {
            val beforeUpgrade = DatabaseHelper.getInstance(context).writableDatabase
            beforeUpgrade.execSQL("DROP TABLE sms_messages")
            beforeUpgrade.execSQL("""
                CREATE TABLE sms_messages (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    uuid TEXT UNIQUE NOT NULL,
                    phone_number TEXT NOT NULL,
                    message_body TEXT NOT NULL,
                    message_type TEXT DEFAULT 'incoming',
                    status TEXT DEFAULT 'pending',
                    party_id INTEGER,
                    sent_at TEXT,
                    is_read INTEGER DEFAULT 0,
                    read_at TEXT,
                    created_at TEXT DEFAULT CURRENT_TIMESTAMP,
                    updated_at TEXT DEFAULT CURRENT_TIMESTAMP
                )
            """.trimIndent())
            beforeUpgrade.execSQL(
                "INSERT INTO sms_messages(uuid, phone_number, message_body, message_type, status) VALUES(?, ?, ?, ?, ?)",
                arrayOf("legacy-sms-row", "+967 777 123 456", "رسالة قديمة", "incoming", "pending")
            )
            beforeUpgrade.execSQL("DROP TABLE sms_cognitive_plans")
            beforeUpgrade.execSQL("""
                CREATE TABLE sms_cognitive_plans (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    plan_id TEXT NOT NULL UNIQUE,
                    event_id TEXT NOT NULL,
                    conversation_id TEXT NOT NULL,
                    phone TEXT NOT NULL,
                    intent TEXT NOT NULL,
                    confidence INTEGER NOT NULL,
                    plan_json TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
            """.trimIndent())
            beforeUpgrade.execSQL(
                "INSERT INTO sms_cognitive_plans(plan_id, event_id, conversation_id, phone, intent, confidence, plan_json, created_at) VALUES(?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf(
                    "legacy-plan", "legacy-event", "+967 777 123 456", "+967 777 123 456",
                    "FUEL_ORDER", 90, "{\"suggested_state\":\"COLLECTING\"}", System.currentTimeMillis()
                )
            )
            beforeUpgrade.version = DatabaseHelper.VERSION - 1
            DatabaseHelper.closeInstance()

            val upgraded = DatabaseHelper.getInstance(context)
            val page = upgraded.getSmsMessagesPage(JSONObject().put("limit", 10))
            assertEquals(1, page.getInt("total"))
            val messages = page.getJSONArray("items")
            assertEquals(1, messages.length())
            val message = messages.getJSONObject(0)
            assertEquals("legacy-sms-row", message.getString("uuid"))
            assertEquals("رسالة قديمة", message.getString("message_body"))
            assertEquals("COLLECTING", message.getString("cognitive_state"))
            assertTrue(message.has("error_message"))
            assertTrue(message.has("retry_count"))
            assertTrue(message.has("processed_at"))
            assertNotNull("the migrated page must return the legacy record", message)

            val columns = upgraded.readableDatabase.rawQuery("PRAGMA table_info(sms_messages)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
            }
            assertTrue("legacy databases must receive error_message", "error_message" in columns)
            assertTrue("legacy databases must receive retry_count", "retry_count" in columns)
            assertTrue("legacy databases must receive processed_at", "processed_at" in columns)

            val cognitiveColumns = upgraded.readableDatabase.rawQuery("PRAGMA table_info(sms_cognitive_plans)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
            }
            assertTrue("legacy cognitive plans must receive suggested_state", "suggested_state" in cognitiveColumns)
        } finally {
            DatabaseHelper.closeInstance()
            context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        }
    }
}
