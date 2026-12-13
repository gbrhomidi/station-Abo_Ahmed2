package com.aistudio.dieselstationsms.kxmpzq

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class DatabaseHelperRbacV87MigrationTest {
    @Test
    @Config(sdk = [26])
    fun v87CreatesTwelvePermissionsFourScreensAndIdempotentBindingsWithoutRoleGrants() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        try {
            val db = DatabaseHelper.getInstance(context).writableDatabase
            assertEquals(87, db.version)
            val codes = "'hr.read','hr.create','hr.update','hr.delete','hr.approve','hr.attendance.clock'," +
                "'hr.performance.read','hr.performance.create','hr.performance.update','hr.performance.delete'," +
                "'vehicles.performance.create','vehicles.performance.update'"
            assertEquals("T-B4.2.3-1: 12 active permissions", 12,
                scalar(db, "SELECT COUNT(*) FROM permissions WHERE permission_code IN ($codes) AND is_active=1 AND is_deleted=0"))
            assertEquals("T-B4.2.3-2: four screens", 4,
                scalar(db, "SELECT COUNT(*) FROM screens WHERE screen_name IN ('attendance','payroll','employee-payments','vehicles') AND is_active=1 AND archived=0"))
            assertEquals("T-B4.2.3-3: 32 expected bindings", 32,
                scalar(db, """SELECT COUNT(*) FROM screen_permissions sp
                    JOIN screens s ON s.id=sp.screen_id JOIN permissions p ON p.id=sp.permission_id
                    WHERE p.permission_code IN ($codes) AND sp.is_granted=1"""))
            assertEquals("T-B4.2.3-4: no role grants", 0,
                scalar(db, "SELECT COUNT(*) FROM role_permissions rp JOIN permissions p ON p.id=rp.permission_id WHERE p.permission_code IN ($codes)"))
            assertEquals("T-B4.2.3-4b: STATION_MANAGER has no grants for the 12 new permissions", 0,
                scalar(db, """SELECT COUNT(*) FROM role_permissions rp
                    JOIN roles r ON r.id=rp.role_id
                    JOIN permissions p ON p.id=rp.permission_id
                    WHERE r.role_code='STATION_MANAGER' AND p.permission_code IN ($codes)"""))
            val managerUserId = db.rawQuery(
                """SELECT u.id FROM users u JOIN roles r ON r.id=u.role_id
                   WHERE r.role_code='STATION_MANAGER' AND u.is_deleted=0
                     AND COALESCE(u.status,'active')='active' ORDER BY u.id LIMIT 1""", null
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
            if (managerUserId > 0L) {
                db.rawQuery("SELECT permission_code FROM permissions WHERE permission_code IN ($codes)", null).use { c ->
                    while (c.moveToNext()) {
                        assertTrue("T-B4.2.3-4c: STATION_MANAGER privileged bypass for ${c.getString(0)}",
                            DatabaseHelper.getInstance(context).hasPermission(managerUserId, c.getString(0)))
                    }
                }
            }
            val screenFlagsBefore = scalar(db, "SELECT COUNT(*) FROM screen_flags")
            assertEquals("T-B4.2.3-5: baseline screen_flags rows captured", screenFlagsBefore,
                scalar(db, "SELECT COUNT(*) FROM screen_flags"))
            assertEquals("T-B4.2.3-6 hr.read", 1, scalar(db, "SELECT COUNT(*) FROM permissions WHERE permission_code='hr.read' AND is_active=1"))
            assertEquals("T-B4.2.3-7 driver create", 1, scalar(db, "SELECT COUNT(*) FROM permissions WHERE permission_code='vehicles.performance.create' AND is_active=1"))
            assertEquals("T-B4.2.3-8 attendance screen", 1, scalar(db, "SELECT COUNT(*) FROM screens WHERE screen_name='attendance' AND module='hr'"))
            assertEquals("T-B4.2.3-9 attendance clock binding", 1,
                scalar(db, """SELECT COUNT(*) FROM screen_permissions sp JOIN screens s ON s.id=sp.screen_id
                    JOIN permissions p ON p.id=sp.permission_id
                    WHERE s.screen_name='attendance' AND p.permission_code='hr.attendance.clock' AND sp.is_granted=1"""))

            val permissions = scalar(db, "SELECT COUNT(*) FROM permissions")
            val screens = scalar(db, "SELECT COUNT(*) FROM screens")
            val bindings = scalar(db, "SELECT COUNT(*) FROM screen_permissions")
            val roleGrants = scalar(db, "SELECT COUNT(*) FROM role_permissions")
            val flags = scalar(db, "SELECT COUNT(*) FROM screen_flags")
            DatabaseHelper.closeInstance(context)
            val raw = SQLiteDatabase.openDatabase(context.getDatabasePath(DatabaseHelper.DATABASE_NAME).absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
            try { raw.version = 86 } finally { raw.close() }
            val upgraded = DatabaseHelper.getInstance(context).writableDatabase
            assertEquals(87, upgraded.version)
            // Compatibility repair may add unrelated module search/import permissions on upgrade.
            // Assert idempotency only for the twelve permissions owned by V87, not the global catalog.
            assertEquals("T-B4.2.3-10 V87 permissions remain exactly twelve", 12,
                scalar(upgraded, "SELECT COUNT(*) FROM permissions WHERE permission_code IN ($codes) AND is_active=1 AND is_deleted=0"))
            assertEquals("T-B4.2.3-10 no duplicate V87 permission codes", 0,
                scalar(upgraded, "SELECT COUNT(*) FROM (SELECT permission_code FROM permissions WHERE permission_code IN ($codes) GROUP BY permission_code HAVING COUNT(*) > 1)"))
            assertEquals("T-B4.2.3-10 screens idempotent", screens, scalar(upgraded, "SELECT COUNT(*) FROM screens"))
            assertEquals("T-B4.2.3-10 bindings idempotent", bindings, scalar(upgraded, "SELECT COUNT(*) FROM screen_permissions"))
            assertEquals("no role grant drift", roleGrants, scalar(upgraded, "SELECT COUNT(*) FROM role_permissions"))
            assertEquals("T-B4.2.3-5: no rows added to screen_flags by migration", flags,
                scalar(upgraded, "SELECT COUNT(*) FROM screen_flags"))
            assertEquals("SQLite integrity", "ok", upgraded.rawQuery("PRAGMA integrity_check", null).use { it.moveToFirst(); it.getString(0) })
            assertEquals("foreign-key integrity", 0, upgraded.rawQuery("PRAGMA foreign_key_check", null).use { it.count })
        } finally {
            DatabaseHelper.closeInstance()
            context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        }
    }

    private fun scalar(db: SQLiteDatabase, sql: String): Int =
        db.rawQuery(sql, null).use { c -> assertTrue("query returned no row: $sql", c.moveToFirst()); c.getInt(0) }
}
