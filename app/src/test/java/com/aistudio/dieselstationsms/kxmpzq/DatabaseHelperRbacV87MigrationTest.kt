package com.aistudio.dieselstationsms.kxmpzq

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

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
            assertEquals(92, db.version)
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
            val stationManagerRoleId = db.rawQuery(
                "SELECT id FROM roles WHERE role_code='STATION_MANAGER' ORDER BY id LIMIT 1", null
            ).use { c ->
                assertTrue("T-B4.2.3-4c: STATION_MANAGER role must exist", c.moveToFirst())
                c.getLong(0)
            }
            // Always create an isolated active manager fixture; absence of a seeded user is not a skip.
            val managerUserId = db.insertOrThrow("users", null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString())
                put("username", "rbac-v87-manager-${UUID.randomUUID().toString().take(12)}")
                put("password_hash", "test-only")
                put("password_salt", "test-only")
                put("full_name", "RBAC V87 STATION_MANAGER test")
                put("role_id", stationManagerRoleId)
                put("station_id", 1)
                put("status", "active")
                put("is_deleted", 0)
            })
            val managerCodes = mutableListOf<String>()
            db.rawQuery("SELECT permission_code FROM permissions WHERE permission_code IN ($codes) ORDER BY permission_code", null).use { c ->
                while (c.moveToNext()) managerCodes += c.getString(0)
            }
            assertEquals("T-B4.2.3-4c: all twelve permission fixtures exist", 12, managerCodes.size)
            managerCodes.forEach { code ->
                assertTrue("T-B4.2.3-4c: STATION_MANAGER privileged bypass for $code",
                    DatabaseHelper.getInstance(context).hasPermission(managerUserId, code))
            }
            assertEquals("T-B4.2.3-4c: no explicit role_permissions for manager across the twelve permissions", 0,
                scalar(db, """SELECT COUNT(*) FROM role_permissions
                    WHERE role_id=? AND permission_id IN (
                        SELECT id FROM permissions WHERE permission_code IN ($codes)
                    )""".replace("?", stationManagerRoleId.toString())))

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
            DatabaseHelper.closeInstance(context)
            val raw = SQLiteDatabase.openDatabase(context.getDatabasePath(DatabaseHelper.DATABASE_NAME).absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
            val screenFlagsBefore = try {
                raw.version = 86
                scalar(raw, "SELECT COUNT(*) FROM screen_flags")
            } finally { raw.close() }
            val upgraded = DatabaseHelper.getInstance(context).writableDatabase
            assertEquals(92, upgraded.version)
            // Compatibility repair may add unrelated module search/import permissions on upgrade.
            // Assert idempotency only for the twelve permissions owned by V87, not the global catalog.
            assertEquals("T-B4.2.3-10 V87 permissions remain exactly twelve", 12,
                scalar(upgraded, "SELECT COUNT(*) FROM permissions WHERE permission_code IN ($codes) AND is_active=1 AND is_deleted=0"))

            // V88/V89/V90 add Documents, Attendance and Payroll permissions without changing the V87 HR/vehicle baseline.
            val payrollCodes = "'hr.payroll.create','hr.payroll.update','hr.payroll.delete','hr.payroll.approve'"
            assertEquals("B4.4b V90: four active Payroll permissions", 4,
                scalar(upgraded, "SELECT COUNT(*) FROM permissions WHERE permission_code IN ($payrollCodes) AND module='hr' AND module_name_ar='الموارد البشرية' AND is_active=1 AND is_deleted=0"))
            assertEquals("B4.4b V90: four Payroll screen bindings", 4,
                scalar(upgraded, """SELECT COUNT(*) FROM screen_permissions sp
                    JOIN screens s ON s.id=sp.screen_id JOIN permissions p ON p.id=sp.permission_id
                    WHERE s.screen_name='payroll' AND s.module='hr'
                      AND p.permission_code IN ($payrollCodes) AND sp.is_granted=1"""))
            val documentCodes = "'documents.read','documents.create','documents.update','documents.delete'"
            assertEquals("B4.3a V88: four active Documents permissions", 4,
                scalar(upgraded, "SELECT COUNT(*) FROM permissions WHERE permission_code IN ($documentCodes) AND module='documents' AND module_name_ar='المستندات' AND is_active=1 AND is_deleted=0"))
            assertEquals("B4.3a V88: four Documents screen bindings", 4,
                scalar(upgraded, """SELECT COUNT(*) FROM screen_permissions sp
                    JOIN screens s ON s.id=sp.screen_id JOIN permissions p ON p.id=sp.permission_id
                    WHERE s.screen_name='documents' AND s.module='documents'
                      AND p.permission_code IN ($documentCodes) AND sp.is_granted=1"""))
            assertEquals("T-B4.2.3-10 no duplicate V87 permission codes", 0,
                scalar(upgraded, "SELECT COUNT(*) FROM (SELECT permission_code FROM permissions WHERE permission_code IN ($codes) GROUP BY permission_code HAVING COUNT(*) > 1)"))
            assertEquals("T-B4.2.3-10 screens idempotent", screens, scalar(upgraded, "SELECT COUNT(*) FROM screens"))
            assertEquals("T-B4.2.3-10 bindings idempotent", bindings, scalar(upgraded, "SELECT COUNT(*) FROM screen_permissions"))
            assertEquals("no role grant drift", roleGrants, scalar(upgraded, "SELECT COUNT(*) FROM role_permissions"))
            val screenFlagsAfter = scalar(upgraded, "SELECT COUNT(*) FROM screen_flags")
            assertEquals("T-B4.2.3-5: no rows added to screen_flags by migrateToV87",
                screenFlagsBefore, screenFlagsAfter)
            assertEquals("SQLite integrity", "ok", upgraded.rawQuery("PRAGMA integrity_check", null).use { it.moveToFirst(); it.getString(0) })
            assertEquals("foreign-key integrity", 0, upgraded.rawQuery("PRAGMA foreign_key_check", null).use { it.count })
        } finally {
            DatabaseHelper.closeInstance()
            context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        }
    }

    @Test
    @Config(sdk = [26])
    fun hasPermissionResolvesRoleSearchAndImportFlags() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DatabaseHelper.closeInstance()
        context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        try {
            val helper = DatabaseHelper.getInstance(context)
            val db = helper.writableDatabase
            val roleId = db.rawQuery(
                """SELECT id FROM roles
                   WHERE is_active=1 AND is_deleted=0
                     AND upper(trim(role_code)) NOT IN ('SUPER_ADMIN','ADMIN','STATION_MANAGER')
                   ORDER BY id LIMIT 1""",
                null
            ).use { c ->
                assertTrue("A non-privileged role fixture must exist", c.moveToFirst())
                c.getLong(0)
            }
            val modulePermissions = db.rawQuery(
                """SELECT search.id, search.permission_code, imported.id, imported.permission_code
                   FROM permissions search
                   JOIN permissions imported ON imported.module=search.module
                       AND imported.action='import' AND imported.is_active=1 AND imported.is_deleted=0
                   WHERE search.action='search' AND search.is_active=1 AND search.is_deleted=0
                   ORDER BY search.module LIMIT 1""",
                null
            ).use { c ->
                assertTrue("A module with active search and import permissions must exist", c.moveToFirst())
                arrayOf(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3))
            }
            val userId = db.insertOrThrow("users", null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString())
                put("username", "rbac-search-import-" + UUID.randomUUID().toString().take(12))
                put("password_hash", "test-only")
                put("password_salt", "test-only")
                put("full_name", "RBAC Search Import test")
                put("role_id", roleId)
                put("station_id", 1)
                put("status", "active")
                put("is_deleted", 0)
            })
            val searchId = modulePermissions[0] as Long
            val searchCode = modulePermissions[1] as String
            val importId = modulePermissions[2] as Long
            val importCode = modulePermissions[3] as String

            assertTrue("Search is denied before an explicit role flag", !helper.hasPermission(userId, searchCode))
            assertTrue("Import is denied before an explicit role flag", !helper.hasPermission(userId, importCode))
            db.insertOrThrow("role_permissions", null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString())
                put("role_id", roleId)
                put("permission_id", searchId)
                put("can_search", 1)
                put("is_deleted", 0)
            })
            assertTrue("can_search must authorize the search action", helper.hasPermission(userId, searchCode))
            assertTrue("can_search must not authorize the separate import action", !helper.hasPermission(userId, importCode))

            db.insertOrThrow("role_permissions", null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString())
                put("role_id", roleId)
                put("permission_id", importId)
                put("can_import", 1)
                put("is_deleted", 0)
            })
            assertTrue("can_import must authorize the import action", helper.hasPermission(userId, importCode))
        } finally {
            DatabaseHelper.closeInstance()
            context.deleteDatabase(DatabaseHelper.DATABASE_NAME)
        }
    }

    private fun scalar(db: SQLiteDatabase, sql: String): Int =
        db.rawQuery(sql, null).use { c -> assertTrue("query returned no row: $sql", c.moveToFirst()); c.getInt(0) }
}
