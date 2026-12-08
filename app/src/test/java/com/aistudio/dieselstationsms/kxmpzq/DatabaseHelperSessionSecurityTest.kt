package com.aistudio.dieselstationsms.kxmpzq

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DatabaseHelperSessionSecurityTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private var userId = 0L

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        val db = helper.writableDatabase
        val roleId = db.rawQuery("SELECT id FROM roles WHERE is_deleted = 0 ORDER BY id LIMIT 1", null)
            .use { cursor -> check(cursor.moveToFirst()); cursor.getLong(0) }
        userId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "session-security-user")
            put("password_hash", "test-hash")
            put("password_salt", "test-salt")
            put("full_name", "Session Security User")
            put("role_id", roleId)
            put("status", "active")
            put("is_deleted", 0)
        })
    }

    @After fun tearDown() {
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
    }

    private fun expiry(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
        // DatabaseHelper compares persisted session timestamps in Asia/Aden,
        // independently of the CI runner default timezone.
        timeZone = TimeZone.getTimeZone("Asia/Aden")
    }.format(Date(System.currentTimeMillis() + 120_000L))

    @Test
    fun fifthInvalidPasswordAttemptPersistsFifteenMinuteLockoutAcrossDatabaseReopen() {
        val (hash, salt) = DatabaseHelper.hashPassword("ValidPassword123")
        helper.writableDatabase.update(
            "users",
            ContentValues().apply {
                put("password_hash", hash)
                put("password_salt", salt)
                put("failed_login_attempts", 0)
                put("account_locked", 0)
                putNull("locked_until")
            },
            "id = ?",
            arrayOf(userId.toString())
        )

        repeat(4) {
            assertEquals("AUTHENTICATION_REJECTED", helper.authenticateUserSecure("session-security-user", "wrong-password").failureCode)
        }
        val fifth = helper.authenticateUserSecure("session-security-user", "wrong-password")
        assertEquals("ACCOUNT_LOCKED", fifth.failureCode)
        assertTrue(fifth.lockoutRemainingMs in 1L..900_000L)
        assertTrue(helper.getUserLoginLockoutRemainingMs(userId) > 0L)

        DatabaseHelper.closeInstance()
        helper = DatabaseHelper.getInstance(context)
        val afterReopen = helper.authenticateUserSecure("session-security-user", "ValidPassword123")
        assertEquals("ACCOUNT_LOCKED", afterReopen.failureCode)
        assertTrue(afterReopen.lockoutRemainingMs > 0L)
        assertTrue(helper.getUserLoginLockoutRemainingMs(userId) > 0L)
    }

    @Test
    fun expiredPersistedLockoutAllowsPasswordAuthenticationAndClearsCounter() {
        val (hash, salt) = DatabaseHelper.hashPassword("ValidPassword123")
        helper.writableDatabase.update(
            "users",
            ContentValues().apply { put("password_hash", hash); put("password_salt", salt) },
            "id = ?",
            arrayOf(userId.toString())
        )
        repeat(5) { helper.authenticateUserSecure("session-security-user", "wrong-password") }
        helper.writableDatabase.execSQL(
            "UPDATE user_login_lockouts SET locked_until_epoch_ms = 1 WHERE user_id = ?",
            arrayOf(userId)
        )
        val result = helper.authenticateUserSecure("session-security-user", "ValidPassword123")
        assertTrue(result.succeeded)
        assertEquals(0L, helper.getUserLoginLockoutRemainingMs(userId))
        val attempts = helper.readableDatabase.rawQuery(
            "SELECT failed_attempts FROM user_login_lockouts WHERE user_id=?",
            arrayOf(userId.toString())
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getLong(0) }
        assertEquals(0L, attempts)
    }

    @Test fun activeSessionResolvesItsPrincipalAndRejectsUnknownTokens() {
        val token = UUID.randomUUID().toString()
        assertTrue(helper.createUserSession(userId, token, expiry()) > 0L)
        assertEquals(userId, helper.getActiveSessionUserId(token))
        assertTrue(helper.validateSession(token))
        assertNull(helper.getActiveSessionUserId("not-a-session-token"))
        assertFalse(helper.validateSession("not-a-session-token"))
    }

    @Test fun invalidatedSessionNoLongerResolvesPrincipal() {
        val token = UUID.randomUUID().toString()
        assertTrue(helper.createUserSession(userId, token, expiry()) > 0L)
        assertEquals(1, helper.invalidateUserSession(token, "test_logout"))
        assertNull(helper.getActiveSessionUserId(token))
    }

    @Test fun sessionOwnerLookupReturnsOnlyAnActiveSessionOwner() {
        val token = UUID.randomUUID().toString()
        val id = helper.createUserSession(userId, token, expiry())
        assertEquals(userId, helper.getSessionOwnerUserId(id))
        assertEquals(1, helper.terminateSession(id))
        assertNull(helper.getSessionOwnerUserId(id))
    }

    @Test fun stationManagerRoleRetainsSystemPermissionsEvenWhenLegacyRoleGrantIsMissing() {
        val db = helper.writableDatabase
        val managerRoleId = db.rawQuery(
            "SELECT id FROM roles WHERE role_code='STATION_MANAGER' AND is_active=1 AND is_deleted=0 LIMIT 1",
            null
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getLong(0) }
        // Fleet permissions are seeded by ensureFleetPermissions() on every fresh database.
        // Remove only the manager's legacy grant, then verify the manager policy restores access.
        val vehiclesReadId = db.rawQuery(
            "SELECT id FROM permissions WHERE permission_code='vehicles.read' AND is_active=1 AND is_deleted=0 LIMIT 1",
            null
        ).use { cursor -> assertTrue("vehicles.read permission must be seeded by fleet bootstrap", cursor.moveToFirst()); cursor.getLong(0) }
        db.delete("role_permissions", "role_id=? AND permission_id=?", arrayOf(managerRoleId.toString(), vehiclesReadId.toString()))
        val managerId = db.insertOrThrow("users", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("username", "station-manager-policy")
            put("password_hash", "test-hash")
            put("password_salt", "test-salt")
            put("full_name", "Station Manager")
            put("role_id", managerRoleId)
            put("status", "active")
            put("is_deleted", 0)
        })
        assertTrue(helper.hasPermission(managerId, "vehicles.read"))
        assertTrue(helper.hasPermission(managerId, "accounting.read"))
        val visiblePermissions = helper.getUserPermissions(managerId)
        assertTrue(
            "Station manager permission catalogue must include the real SQLite permission row",
            (0 until visiblePermissions.length()).any { index ->
                visiblePermissions.optJSONObject(index)?.optString("permission_code") == "vehicles.read"
            }
        )
    }
}
