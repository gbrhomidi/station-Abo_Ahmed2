package com.aistudio.dieselstationsms.kxmpzq

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenModuleV92MigrationTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DatabaseHelper.closeInstance(context)
        context.deleteDatabase("diesel_station.db")
        helper = DatabaseHelper.getInstance(context)
    }

    @After fun tearDown() {
        DatabaseHelper.closeInstance(context)
        context.deleteDatabase("diesel_station.db")
    }

    @Test fun freshSchemaHasArabicColumnAndSeventeenModules() {
        assertTrue(helper.getScreens().length() > 0)
        assertEquals(17, helper.getModules().length())
        val columns = helper.readableDatabase.rawQuery("PRAGMA table_info(screens)", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) }
        }
        assertTrue(columns.contains("screen_name_ar"))
    }

    @Test fun allCanonicalModulesHaveArabicNames() {
        val rows = helper.getModules()
        val expected = setOf("security","admin","parties","vehicles","products","tanks","inventory",
            "sales","finance","hr","assets","notifications","reports","system","sync","printing","ai")
        val actual = buildSet { for (i in 0 until rows.length()) add(rows.getJSONObject(i).getString("module_key")) }
        assertEquals(expected, actual)
        for (i in 0 until rows.length()) assertTrue(rows.getJSONObject(i).getString("module_name_ar").isNotBlank())
    }

    @Test fun legacyAddAndUpdateSignaturesPersistArabicName() {
        val id = helper.addScreen(JSONObject().put("screen_name","v92_test")
            .put("screen_name_ar","شاشة اختبار").put("module","security").put("description","وصف مستقل"))
        assertTrue(id > 0)
        fun findAddedScreen(): JSONObject {
            val rows = helper.getScreens()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (row.optString("screen_name") == "v92_test") return row
            }
            fail("New screen must be present in getScreens()")
            return JSONObject()
        }
        assertEquals("شاشة اختبار", findAddedScreen().getString("screen_name_ar"))
        assertEquals(1, helper.updateScreen(id, JSONObject().put("screen_name_ar","اسم محدث")))
        val updated = findAddedScreen()
        assertEquals("اسم محدث", updated.getString("screen_name_ar"))
        assertEquals("وصف مستقل", updated.getString("description"))
    }

    @Test fun oldVersionRowsSurviveUpgradeAndArabicNameDefaultsToNull() {
        val oldId = helper.addScreen(JSONObject().put("screen_name","old_screen")
            .put("module","security").put("description","old description"))
        helper.writableDatabase.execSQL("ALTER TABLE screens DROP COLUMN screen_name_ar")
        helper.writableDatabase.version = 91
        DatabaseHelper.closeInstance(context)
        helper = DatabaseHelper.getInstance(context)
        val rows = helper.getScreens()
        var row: JSONObject? = null
        for (i in 0 until rows.length()) {
            val candidate = rows.getJSONObject(i)
            if (candidate.optLong("id") == oldId) row = candidate
        }
        assertNotNull(row)
        assertEquals("old_screen", row!!.getString("screen_name"))
        assertEquals("old description", row.getString("description"))
        val arabicNameIsNullInDatabase = helper.readableDatabase.rawQuery(
            "SELECT screen_name_ar FROM screens WHERE id = ?",
            arrayOf(oldId.toString())
        ).use { cursor -> cursor.moveToFirst() && cursor.isNull(0) }
        assertTrue("V91 rows must receive SQL NULL for the new Arabic label", arabicNameIsNullInDatabase)
        // cursorToJsonArray currently normalizes SQL NULL values to an empty JSON string.
        assertEquals("", row.optString("screen_name_ar"))
        assertEquals(17, helper.getModules().length())
    }

    @Test fun legacyExpensesScreenCanBeUpdatedWithoutChangingItsModule() {
        val rows = helper.getScreens()
        var expenses: JSONObject? = null
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            if (row.optString("screen_name") == "expenses") expenses = row
        }
        assertNotNull("V91 migration must retain the expenses screen", expenses)
        val id = expenses!!.getLong("id")
        assertEquals("expenses", expenses.getString("module"))
        assertEquals(1, helper.updateScreen(id, JSONObject().put("description", "وصف محدث")))
        val updated = helper.getScreens()
        var after: JSONObject? = null
        for (i in 0 until updated.length()) {
            val row = updated.getJSONObject(i)
            if (row.optLong("id") == id) after = row
        }
        assertNotNull(after)
        assertEquals("expenses", after!!.getString("module"))
        assertEquals("وصف محدث", after.getString("description"))
    }

    @Test fun migrationCanBeReappliedAndScreenCountsIncludeZero() {
        val migration = helper.javaClass.getDeclaredMethod("migrateV91ToV92", SQLiteDatabase::class.java)
        migration.isAccessible = true
        repeat(2) { migration.invoke(helper, helper.writableDatabase) }
        val before = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM screens WHERE module='security' AND archived=0", null).use { it.moveToFirst(); it.getInt(0) }
        val aiBefore = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM screens WHERE module='ai' AND archived=0", null).use { it.moveToFirst(); it.getInt(0) }
        helper.addScreen(JSONObject().put("screen_name","count_test").put("module","security"))
        val rows = helper.getModules()
        assertEquals(17, rows.length())
        val byKey = (0 until rows.length()).associateBy { rows.getJSONObject(it).getString("module_key") }
        assertEquals(before + 1, rows.getJSONObject(byKey.getValue("security")).getInt("screen_count"))
        assertEquals(aiBefore, rows.getJSONObject(byKey.getValue("ai")).getInt("screen_count"))
    }

    @Test fun uiDisplayHelpersAndSeparatedSelectorsArePresent() {
        val html = File("src/main/assets/screens/screens.html").readText()
        assertTrue(html.contains("function getScreenDisplayName(screen)"))
        assertTrue(html.contains("function getModuleDisplayName(module)"))
        assertTrue(html.contains("function populateModuleSelects(target = 'both', selectedValue)"))
        assertFalse(html.contains("getScreenArabicDisplayName"))
        assertFalse(html.contains("Prefer that existing Arabic label"))
        assertTrue(html.contains("populateModuleSelects('edit', screen.module || '')"))
        assertTrue(html.contains("populateModuleSelects('both')"))
        assertTrue(html.contains("id=\"modalScreenNameAr\""))
        assertTrue(html.contains("(s.screen_name_ar || '').toLowerCase().includes(q)"))
        assertTrue(html.contains("وحدة قديمة — محفوظة"))
        assertTrue(html.contains("preservingLegacyModule"))
        assertFalse(html.contains("selected disabled>⚠"))
    }
}
