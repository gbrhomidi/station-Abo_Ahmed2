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
}
