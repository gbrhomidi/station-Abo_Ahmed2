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
class MainActivityOperationalRestorePermissionTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private lateinit var activity: MainActivity
    private lateinit var bridge: MainActivity.WebAppInterface
    private var companyId = 0L
    private var stationId = 0L
    private var viewerId = 0L
    private lateinit var token: String
    private val prefsName = "operational_restore_permission_test"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val db = helper.writableDatabase
        companyId = db.insertOrThrow("companies", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("company_code", "OR-" + UUID.randomUUID().toString().take(8))
            put("company_name", "Operational Restore Test")
            put("status", "active")
            put("is_deleted", 0)
        })
        stationId = db.insertOrThrow("stations", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("station_code", "OR-" + UUID.randomUUID().toString().take(8))
            put("station_name", "Operational Restore Station")
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        viewerId = createUser(db, 4L, "viewer")
        token = "or-viewer-" + UUID.randomUUID()
        check(helper.createUserSession(viewerId, token, "2099-12-31 23:59:59") > 0L)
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
        activity.sharedPrefs.edit().clear().putString("auth_token", token)
            .putLong("user_id", viewerId).commit()
        bridge = activity.WebAppInterface(context, activity)
    }

    @After
    fun tearDown() {
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun t_b4_4_13_operationalRestoreUsesIamPermissionAndAuditsDenial() {
        assertFalse(helper.hasPermission(viewerId, "hr.approve", stationId))
        val denied = invokeRestore("vehicles", "vehicles", "hr.approve", 987654L)
        val deniedJson = JSONObject(denied)
        assertFalse("Viewer must be denied by the explicit IAM permission overload: $denied", deniedJson.optBoolean("success", false))
        assertTrue("Denial response must identify hr.approve: $denied",
            (deniedJson.optString("error") + deniedJson.optString("message")).contains("hr.approve"))
        assertTrue("DENIED audit must include hr.approve and a positive station scope",
            scalarLong("""SELECT COUNT(*) FROM audit_logs
                WHERE user_id=? AND action_type='PERMISSION_DENIED'
                  AND new_row_json LIKE ? AND new_row_json LIKE '%"permission":"hr.approve"%'""",
                viewerId, "%\"station_id\":${stationId}%") >= 1L)

        val managerId = createUser(helper.writableDatabase, 3L, "manager")
        val managerToken = "or-manager-" + UUID.randomUUID()
        check(helper.createUserSession(managerId, managerToken, "2099-12-31 23:59:59") > 0L)
        activity.sharedPrefs.edit().putString("auth_token", managerToken)
            .putLong("user_id", managerId).commit()
        assertTrue("STATION_MANAGER fixture must have hr.approve",
            helper.hasPermission(managerId, "hr.approve", stationId))

        val managerResponse = JSONObject(invokeRestore("vehicles", "vehicles", "hr.approve", 987654L))
        val managerError = managerResponse.optString("error") + " " + managerResponse.optString("message")
        assertFalse("STATION_MANAGER must pass the hr.approve gate: $managerResponse",
            managerError.contains("hr.approve"))
        assertEquals("Manager must not emit a DENIED audit for hr.approve", 0L,
            scalarLong("""SELECT COUNT(*) FROM audit_logs
                WHERE user_id=? AND action_type='PERMISSION_DENIED'
                  AND new_row_json LIKE '%"permission":"hr.approve"%'""", managerId))
    }

    private fun invokeRestore(module: String, key: String, permission: String, id: Long): String {
        val method = bridge.javaClass.getDeclaredMethod(
            "operationalRestore", String::class.java, String::class.java,
            String::class.java, java.lang.Long.TYPE
        )
        method.isAccessible = true
        return method.invoke(bridge, module, key, permission, id) as String
    }

    private fun createUser(db: android.database.sqlite.SQLiteDatabase, roleId: Long, label: String): Long {
        val userId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "or-$label-" + UUID.randomUUID().toString().take(8))
            put("password_hash", "synthetic-test-password-hash")
            put("password_salt", "synthetic-test-password-salt")
            put("full_name", "Operational Restore $label")
            put("role_id", roleId)
            put("station_id", stationId)
            put("company_id", companyId)
            put("status", "active")
            put("is_deleted", 0)
        })
        return userId
    }

    private fun scalarLong(sql: String, vararg args: Any): Long =
        helper.readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
}
