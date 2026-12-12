package com.aistudio.dieselstationsms.kxmpzq

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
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
class DatabaseHelperUserUpdateContractTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private var roleId = 0L
    private var employeeId = 0L
    private var targetUserId = 0L
    private var otherUserId = 0L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val db = helper.writableDatabase
        roleId = roleIdFor("STATION_MANAGER")
        employeeId = db.insertOrThrow("employees", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("employee_code", "EMP-UPDATE-" + UUID.randomUUID().toString().take(8))
            put("full_name", "Synthetic Update Employee")
            put("job_title", "Technician")
            put("hire_date", "2026-01-01")
            put("status", "active")
        })
        targetUserId = insertUser("update-target", "Original Target")
        otherUserId = insertUser("update-other", "Untouched Other")
    }

    @After
    fun tearDown() {
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
    }

    @Test
    fun createWithoutRoleIdIsRejectedAndAuditedEvenWhenJobTitleMatchesAdmin() {
        setEmployeeJobTitle("مدير النظام")
        assertThrows(IllegalArgumentException::class.java) {
            helper.prepareUserManagementPayload(userPayload().put("job_title", "مدير النظام").put("created_by", targetUserId))
        }
        assertTrue(auditCount("MISSING_ROLE_ID") > 0)
    }

    @Test
    fun createWithExplicitCashierRoleDoesNotInferAccountantFromJobTitle() {
        setEmployeeJobTitle("محاسب")
        val cashierRoleId = roleIdFor("CASHIER")
        val prepared = helper.prepareUserManagementPayload(
            userPayload().put("role_id", cashierRoleId).put("job_title", "محاسب").put("created_by", targetUserId)
        )
        val createdId = helper.addUser(
            JSONObject(prepared.toString()).put("username", "sec001-cashier").put("password", "test-password-123")
        )
        assertTrue(createdId > 0L)
        assertEquals(cashierRoleId, userRoleId(createdId))
        assertEquals("محاسب", userJobTitle(createdId))
        assertFalse(prepared.has("role"))
    }

    @Test
    fun updateWithJobTitleOnlyPreservesExistingRoleId() {
        val originalRoleId = userRoleId(targetUserId)
        setEmployeeJobTitle("مدير النظام")
        val prepared = helper.prepareUserManagementPayload(
            JSONObject().put("id", targetUserId).put("updated_by", targetUserId)
                .put("employee_id", employeeId).put("full_name", "Updated HR Metadata")
        )
        assertFalse(prepared.has("role_id"))
        assertEquals(1, helper.updateUser(targetUserId, prepared))
        assertEquals(originalRoleId, userRoleId(targetUserId))
        assertEquals("مدير النظام", userJobTitle(targetUserId))
    }

    @Test
    fun explicitRoleIdWinsWhenJobTitleMatchesAnotherRole() {
        setEmployeeJobTitle("مدير النظام")
        val cashierRoleId = roleIdFor("CASHIER")
        val prepared = helper.prepareUserManagementPayload(
            userPayload().put("role_id", cashierRoleId).put("job_title", "مدير النظام").put("created_by", targetUserId)
        )
        assertEquals(cashierRoleId, prepared.getLong("role_id"))
        assertEquals("مدير النظام", prepared.getString("job_title"))
    }

    @Test
    fun preparingUserPayloadDoesNotChangeAnyExistingUsersRoleIds() {
        val before = userRoleSnapshot()
        setEmployeeJobTitle("مدير النظام")
        assertThrows(IllegalArgumentException::class.java) {
            helper.prepareUserManagementPayload(userPayload().put("job_title", "مدير النظام").put("created_by", targetUserId))
        }
        assertEquals(before, userRoleSnapshot())
    }

    @Test
    fun deniedAutoAssignmentAndInvalidRoleAreRecordedAsPermissionDenied() {
        setEmployeeJobTitle("مدير النظام")
        assertThrows(IllegalArgumentException::class.java) {
            helper.prepareUserManagementPayload(userPayload().put("job_title", "مدير النظام").put("created_by", targetUserId))
        }
        assertThrows(IllegalArgumentException::class.java) {
            helper.prepareUserManagementPayload(userPayload().put("role_id", 9_999_999L).put("created_by", targetUserId))
        }
        assertTrue(auditCount("MISSING_ROLE_ID") > 0)
        assertTrue(auditCount("INVALID_ROLE_ID") > 0)
        helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM audit_logs WHERE action_type='PERMISSION_DENIED' AND table_name='users' AND user_id=?",
            arrayOf(targetUserId.toString())
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.getInt(0) >= 2)
        }
    }


    @Test
    fun sec001bCreateWithUpdatedByAndMissingRoleIsRejectedAndAudited() {
        val payload = userPayload().put("updated_by", targetUserId)
        assertThrows(IllegalArgumentException::class.java) {
            helper.prepareUserManagementPayload(payload)
        }
        assertTrue(auditCount("MISSING_ROLE_ID") > 0)
    }

    @Test
    fun sec001bCreateWithUpdatedByAndExplicitCashierRoleSucceedsAndStripsUpdatedBy() {
        val cashierRoleId = roleIdFor("CASHIER")
        val payload = userPayload().put("updated_by", targetUserId)
            .put("role_id", cashierRoleId)
            .put("username", "sec001b-updated-by")
            .put("password", "test-password-123")
        val prepared = helper.prepareUserManagementPayload(payload)
        val createdId = helper.addUser(prepared)
        assertTrue(createdId > 0L)
        assertEquals(cashierRoleId, userRoleId(createdId))
        assertFalse("addUser must strip caller-supplied updated_by", prepared.has("updated_by"))
    }

    @Test
    fun sec001bCreateWithCreatedByAndMissingRoleIsRejected() {
        val payload = userPayload().put("created_by", targetUserId)
        assertThrows(IllegalArgumentException::class.java) {
            helper.prepareUserManagementPayload(payload)
        }
        assertTrue(auditCount("MISSING_ROLE_ID") > 0)
    }

    @Test
    fun sec001bUpdateWithUpdatedByAndNoRoleIdPreservesStoredRole() {
        val originalRoleId = userRoleId(targetUserId)
        val prepared = helper.prepareUserManagementPayload(
            JSONObject().put("id", targetUserId).put("updated_by", otherUserId)
                .put("employee_id", employeeId).put("full_name", "SEC001b update")
        )
        assertFalse(prepared.has("role_id"))
        assertEquals(1, helper.updateUser(targetUserId, prepared))
        assertEquals(originalRoleId, userRoleId(targetUserId))
    }

    @Test
    fun sec001bUpdateWithExplicitIdAndRoleIdUsesRequestedRole() {
        val cashierRoleId = roleIdFor("CASHIER")
        val prepared = helper.prepareUserManagementPayload(
            JSONObject().put("id", targetUserId).put("employee_id", employeeId)
                .put("full_name", "SEC001b explicit role").put("role_id", cashierRoleId)
        )
        assertEquals(cashierRoleId, prepared.getLong("role_id"))
        assertEquals(1, helper.updateUser(targetUserId, prepared))
        assertEquals(cashierRoleId, userRoleId(targetUserId))
    }

    @Test
    fun sec001bCreateWithUserIdButNoExplicitRoleIsRejected() {
        val payload = userPayload().put("user_id", 99L)
        assertThrows(IllegalArgumentException::class.java) {
            helper.prepareUserManagementPayload(payload)
        }
        assertTrue(auditCount("MISSING_ROLE_ID") > 0)
    }

    @Test
    fun sec001bAdminJobTitleAndUpdatedByCannotBypassExplicitRoleRequirement() {
        setEmployeeJobTitle("مدير النظام")
        val payload = userPayload().put("job_title", "مدير النظام").put("updated_by", targetUserId)
        assertThrows(IllegalArgumentException::class.java) {
            helper.prepareUserManagementPayload(payload)
        }
        assertTrue(auditCount("MISSING_ROLE_ID") > 0)
    }

    @Test
    fun sec001bEveryRejectedCreateBypassWritesPermissionDeniedAudit() {
        val attempts = listOf(
            userPayload().put("updated_by", targetUserId),
            userPayload().put("created_by", targetUserId),
            userPayload().put("user_id", 99L)
        )
        attempts.forEach { payload ->
            assertThrows(IllegalArgumentException::class.java) {
                helper.prepareUserManagementPayload(payload)
            }
        }
        helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM audit_logs WHERE action_type='PERMISSION_DENIED' AND table_name='users' AND new_row_json LIKE '%MISSING_ROLE_ID%'",
            null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue("each bypass attempt must be audited", cursor.getInt(0) >= attempts.size)
        }
    }

    @Test
    fun updateUserUsesTheExplicitIdAndChangesOnlyTheTargetRow() {
        val payload = JSONObject()
            .put("full_name", "Updated Target")
            .put("full_name_ar", "الهدف المحدث")
            .put("employee_id", employeeId)
            .put("role_id", roleId)
            .put("status", "active")

        val affectedRows = helper.updateUser(targetUserId, payload)

        assertEquals("exactly one SQLite row must be updated", 1, affectedRows)
        val db = helper.readableDatabase
        val target = userRow(db, targetUserId)
        val other = userRow(db, otherUserId)
        assertEquals("Updated Target", target.getString(target.getColumnIndexOrThrow("full_name")))
        assertEquals("الهدف المحدث", target.getString(target.getColumnIndexOrThrow("full_name_ar")))
        assertEquals(employeeId, target.getLong(target.getColumnIndexOrThrow("employee_id")))
        assertEquals("Untouched Other", other.getString(other.getColumnIndexOrThrow("full_name")))
        assertEquals("update-other", other.getString(other.getColumnIndexOrThrow("username")))
        assertNotNull(target.getString(target.getColumnIndexOrThrow("updated_at")))
        target.close()
        other.close()
    }


    @Test
    fun updateUserPreservesExistingEmployeeAssociationWhenPayloadOmitsEmployeeId() {
        val payload = JSONObject()
            .put("full_name", "Updated Without Employee Payload")
            .put("role_id", roleId)
            .put("status", "active")

        val affectedRows = helper.updateUser(targetUserId, payload)

        assertEquals(1, affectedRows)
        assertEquals(employeeId, userEmployeeId(targetUserId))
        assertEquals("Updated Without Employee Payload", userFullName(targetUserId))
        assertEquals("Untouched Other", userFullName(otherUserId))
    }

    @Test
    fun updateUserReturnsZeroForMissingIdWithoutChangingExistingRows() {
        val payload = JSONObject()
            .put("full_name", "Should Not Be Written")
            .put("employee_id", employeeId)
            .put("role_id", roleId)
            .put("status", "active")

        val affectedRows = helper.updateUser(9_999_999L, payload)

        assertEquals("a missing user must produce zero affected rows", 0, affectedRows)
        val db = helper.readableDatabase
        db.rawQuery(
            "SELECT COUNT(*) FROM users WHERE full_name = ?",
            arrayOf("Should Not Be Written")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        assertEquals("Original Target", userFullName(targetUserId))
        assertEquals("Untouched Other", userFullName(otherUserId))
    }

    @Test
    fun updateUserRejectsNonPositiveIdsBeforeWriting() {
        val payload = JSONObject()
            .put("full_name", "Invalid ID")
            .put("employee_id", employeeId)
            .put("role_id", roleId)
        assertThrows(IllegalArgumentException::class.java) {
            helper.updateUser(0L, payload)
        }
        assertEquals("Original Target", userFullName(targetUserId))
        assertEquals("Untouched Other", userFullName(otherUserId))
    }

    private fun userPayload(): JSONObject = JSONObject().put("employee_id", employeeId)
        .put("full_name", "SEC-001 Synthetic User")

    private fun roleIdFor(code: String): Long =
        helper.readableDatabase.rawQuery(
            "SELECT id FROM roles WHERE role_code=? AND is_active=1 AND is_deleted=0 LIMIT 1", arrayOf(code)
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Expected active role $code" }
            cursor.getLong(0)
        }

    private fun setEmployeeJobTitle(title: String) {
        helper.writableDatabase.update("employees", ContentValues().apply { put("job_title", title) },
            "id=?", arrayOf(employeeId.toString()))
    }

    private fun userRoleId(id: Long): Long =
        helper.readableDatabase.rawQuery("SELECT role_id FROM users WHERE id=?", arrayOf(id.toString())).use { cursor ->
            require(cursor.moveToFirst())
            cursor.getLong(0)
        }

    private fun userJobTitle(id: Long): String =
        helper.readableDatabase.rawQuery("SELECT job_title FROM users WHERE id=?", arrayOf(id.toString())).use { cursor ->
            require(cursor.moveToFirst())
            cursor.getString(0)
        }

    private fun userRoleSnapshot(): Map<Long, Long?> =
        helper.readableDatabase.rawQuery("SELECT id, role_id FROM users ORDER BY id", null).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(cursor.getLong(0), if (cursor.isNull(1)) null else cursor.getLong(1))
            }
        }

    private fun auditCount(reason: String): Int =
        helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM audit_logs WHERE action_type='PERMISSION_DENIED' AND table_name='users' AND new_row_json LIKE ?",
            arrayOf("%$reason%")
        ).use { cursor ->
            require(cursor.moveToFirst())
            cursor.getInt(0)
        }

    private fun insertUser(username: String, fullName: String): Long =
        helper.writableDatabase.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", username)
            put("password_hash", "synthetic-test-hash")
            put("password_salt", "synthetic-test-salt")
            put("full_name", fullName)
            put("role_id", roleId)
            put("employee_id", employeeId)
            put("status", "active")
            put("is_deleted", 0)
        })

    private fun userEmployeeId(id: Long): Long =
        helper.readableDatabase.rawQuery(
            "SELECT employee_id FROM users WHERE id = ?",
            arrayOf(id.toString())
        ).use { cursor ->
            require(cursor.moveToFirst()) { "Expected user row $id" }
            cursor.getLong(0)
        }

    private fun userFullName(id: Long): String =
        helper.readableDatabase.rawQuery(
            "SELECT full_name FROM users WHERE id = ?",
            arrayOf(id.toString())
        ).use { cursor ->
            require(cursor.moveToFirst())
            cursor.getString(0)
        }

    private fun userRow(db: android.database.sqlite.SQLiteDatabase, id: Long) =
        db.rawQuery("SELECT * FROM users WHERE id = ?", arrayOf(id.toString())).also {
            require(it.moveToFirst()) { "Expected user row $id" }
        }
}
