package com.aistudio.dieselstationsms.kxmpzq

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DatabaseHelperUserOtpSecurityTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper
    private val testUserId = 8_765_432L

    @Before
    fun setUp() {
        UserOtpKeystoreHmac.testDigestProvider = ::testOtpDigest
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        helper = DatabaseHelper.getInstance(context)
        helper.writableDatabase
    }

    @After
    fun tearDown() {
        UserOtpKeystoreHmac.testDigestProvider = null
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
    }

    private fun testOtpDigest(value: String): String =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec("robolectric-only-test-key".toByteArray(Charsets.UTF_8), "HmacSHA256"))
            doFinal(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
        }

    @Test
    fun callerSuppliedExpiryIsPersistedAndOutOfRangeValuesAreRejected() {
        assertFalse(helper.storeUserOtp(testUserId, "123456", 0))
        assertFalse(helper.storeUserOtp(testUserId, "123456", 901))
        assertTrue(helper.storeUserOtp(testUserId, "123456", 45))
        val lifetime = helper.readableDatabase.rawQuery(
            "SELECT expires_at - timestamp FROM user_otp_verifications WHERE user_id = ?",
            arrayOf(testUserId.toString())
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getLong(0) }
        assertEquals(45_000L, lifetime)
    }

    @Test
    fun otpIsSingleUseAndFailedAttemptsAreCounted() {
        assertTrue(helper.storeUserOtp(testUserId, "123456"))
        assertFalse(helper.validateOtpCode(testUserId, "000000"))
        val attempts = helper.readableDatabase.rawQuery(
            "SELECT attempts FROM user_otp_verifications WHERE user_id = ?",
            arrayOf(testUserId.toString())
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) }
        assertEquals(1, attempts)
        assertTrue(helper.validateOtpCode(testUserId, "123456"))
        assertFalse(helper.validateOtpCode(testUserId, "123456"))
    }

    @Test
    fun thirdFailedAttemptConsumesOtp() {
        assertTrue(helper.storeUserOtp(testUserId, "654321"))
        repeat(3) { assertFalse(helper.validateOtpCode(testUserId, "111111")) }
        val remaining = helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM user_otp_verifications WHERE user_id = ?",
            arrayOf(testUserId.toString())
        ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) }
        assertEquals(0, remaining)
    }

    @Test
    fun legacySha256OtpCanOnlyBeConsumedOnceDuringUpgradeCompatibility() {
        val code = "246810"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(code.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        val now = System.currentTimeMillis()
        helper.writableDatabase.execSQL(
            """INSERT OR REPLACE INTO user_otp_verifications
               (user_id, otp_code, timestamp, attempts, max_attempts, expires_at, created_at)
               VALUES (?, ?, ?, 0, 3, ?, ?)""".trimIndent(),
            arrayOf(testUserId, digest, now, now + 300_000L, "2026-12-05 00:00:00")
        )
        assertTrue(helper.validateOtpCode(testUserId, code))
        assertFalse(helper.validateOtpCode(testUserId, code))
    }

    @Test
    fun concurrentVerificationCanConsumeAnOtpOnlyOnce() {
        assertTrue(helper.storeUserOtp(testUserId, "135790"))
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val successes = AtomicInteger(0)
        val workers = (1..2).map {
            thread {
                ready.countDown()
                check(start.await(5, TimeUnit.SECONDS))
                if (helper.validateOtpCode(testUserId, "135790")) successes.incrementAndGet()
            }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        start.countDown()
        workers.forEach { it.join(5_000) }
        assertEquals("exactly one concurrent verifier may consume the OTP", 1, successes.get())
    }
}
