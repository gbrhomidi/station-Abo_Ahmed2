package com.aistudio.dieselstationsms.kxmpzq

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.aistudio.dieselstationsms.kxmpzq.sms.PumpMeterSmsRepository
import org.json.JSONArray
import org.json.JSONObject
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * Offline-first delivery-fee persistence and accounting.
 *
 * Fuel sale totals remain the fuel-sale amount. Delivery fees are saved separately and
 * recognised through a balanced journal. A driver-borne fee is not posted until an
 * actual driver is assigned to the delivery.
 */
internal fun interface DeliveryLookupQueryRunner {
    fun rawQuery(database: SQLiteDatabase, sql: String, arguments: Array<String>): Cursor
}

internal object DefaultDeliveryLookupQueryRunner : DeliveryLookupQueryRunner {
    override fun rawQuery(database: SQLiteDatabase, sql: String, arguments: Array<String>): Cursor =
        database.rawQuery(sql, arguments)
}

object DeliveryFeeAccounting {
    const val EXEMPT = "exempt"
    const val ADD_TO_SALES = "add_to_sales"
    const val DRIVER = "driver"
    const val DEDUCT_FROM_SALES = "deduct_from_sales"
    private val ensuredSchemaVersions = mutableSetOf<String>()

    private data class Account(
        val id: Long,
        val code: String,
        val name: String,
        val arabicName: String,
        val type: String
    ) {
        val allText: String get() = "$code $name $arabicName".lowercase(Locale.ROOT)
        val typeText: String get() = type.lowercase(Locale.ROOT)
    }

    data class FuelSale(
        val id: Long,
        val parentSaleId: Long,
        val stationId: Int,
        val customerId: Long,
        val paymentMethod: String,
        val fuelTypeId: Long,
        val fuelTypeName: String,
        val quantity: Double,
        val amount: Double,
        val deliveryFee: Double,
        val deliveryFeeMode: String,
        val deliveryLocation: String,
        val cashCustomerName: String,
        val grossAmount: Double = amount,
        val isFuelSale: Boolean = true
    )

    fun normalizeMode(value: String?): String {
        val v = value.orEmpty().trim().lowercase(Locale.ROOT)
        return when (v) {
            "add_to_sales", "added_to_sales", "sales", "add", "تضاف لقيمة المبيعات", "تُضاف لقيمة المبيعات" -> ADD_TO_SALES
            "driver", "on_driver", "driver_account", "على حساب السائق" -> DRIVER
            "deduct_from_sales", "subtract_from_sales", "deduct", "تُنقص من المبيعات", "تنقص من المبيعات" -> DEDUCT_FROM_SALES
            else -> EXEMPT
        }
    }

    fun modeLabel(value: String?): String = when (normalizeMode(value)) {
        ADD_TO_SALES -> "تُضاف لقيمة المبيعات"
        DRIVER -> "على حساب السائق"
        DEDUCT_FROM_SALES -> "تُنقص من المبيعات"
        else -> "معفي منها"
    }

    @Synchronized
    fun ensureSchema(helper: DatabaseHelper) {
        val db = helper.writableDatabase
        val schemaKey = "${db.path}:${db.version}"
        if (schemaKey in ensuredSchemaVersions) {
            // The durable migration marker may be reset independently of this in-memory
            // schema cache. Re-check it before returning so recovery/backfill remains idempotent.
            migrateLegacyDeliveryContext(db)
            return
        }
        addColumn(db, "fuel_sales", "delivery_service_fee", "REAL NOT NULL DEFAULT 0")
        addColumn(db, "fuel_sales", "delivery_fee_mode", "TEXT NOT NULL DEFAULT 'exempt'")
        addColumn(db, "fuel_sales", "delivery_location", "TEXT NOT NULL DEFAULT ''")
        addColumn(db, "fuel_sales", "cash_customer_name", "TEXT NOT NULL DEFAULT ''")
        addColumn(db, "fuel_sales", "delivery_fee_display_total", "REAL NOT NULL DEFAULT 0")
        // Preserve the original fuel quantity/value for auditing and fee reconciliation.
        addColumn(db, "fuel_sales", "gross_amount", "REAL NOT NULL DEFAULT 0")
        addColumn(db, "fuel_sales", "gross_quantity", "REAL NOT NULL DEFAULT 0")
        addColumn(db, "sales_transactions", "delivery_service_fee", "REAL NOT NULL DEFAULT 0")
        addColumn(db, "sales_transactions", "delivery_fee_mode", "TEXT NOT NULL DEFAULT 'exempt'")
        addColumn(db, "sales_transactions", "delivery_location", "TEXT NOT NULL DEFAULT ''")
        addColumn(db, "sales_transactions", "cash_customer_name", "TEXT NOT NULL DEFAULT ''")
        addColumn(db, "sales_transactions", "delivery_fee_display_total", "REAL NOT NULL DEFAULT 0")
        addColumn(db, "sales_transactions", "gross_amount", "REAL NOT NULL DEFAULT 0")
        addColumn(db, "sales_transactions", "gross_quantity", "REAL NOT NULL DEFAULT 0")
        addColumn(db, "deliveries", "sale_kind", "TEXT NOT NULL DEFAULT 'fuel'")
        addColumn(db, "deliveries", "delivery_service_fee", "REAL NOT NULL DEFAULT 0")
        addColumn(db, "deliveries", "delivery_fee_mode", "TEXT NOT NULL DEFAULT 'exempt'")
        addColumn(db, "deliveries", "delivery_location", "TEXT NOT NULL DEFAULT ''")
        addColumn(db, "deliveries", "cash_customer_name", "TEXT NOT NULL DEFAULT ''")
        addColumn(db, "deliveries", "delivery_fee_status", "TEXT NOT NULL DEFAULT 'none'")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS delivery_service_fee_ledger (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uuid TEXT NOT NULL UNIQUE,
                station_id INTEGER NOT NULL,
                fuel_sale_id INTEGER NOT NULL DEFAULT 0,
                parent_sale_id INTEGER NOT NULL DEFAULT 0,
                delivery_id INTEGER NOT NULL DEFAULT 0,
                driver_id INTEGER NOT NULL DEFAULT 0,
                amount REAL NOT NULL CHECK(amount >= 0),
                mode TEXT NOT NULL DEFAULT 'exempt',
                status TEXT NOT NULL DEFAULT 'pending',
                journal_entry_id INTEGER,
                settlement_journal_entry_id INTEGER,
                employee_payment_id INTEGER,
                created_by INTEGER NOT NULL DEFAULT 0,
                settled_by INTEGER,
                created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                settled_at TEXT,
                notes TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS ux_delivery_fee_station_sale " +
                "ON delivery_service_fee_ledger(station_id,fuel_sale_id) WHERE fuel_sale_id > 0"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS ux_delivery_fee_station_delivery " +
                "ON delivery_service_fee_ledger(station_id,delivery_id) WHERE delivery_id > 0"
        )
        ensuredSchemaVersions += schemaKey
        migrateLegacyDeliveryContext(db)
    }

    private fun columns(db: SQLiteDatabase, table: String): Set<String> {
        if (!tableExists(db, table)) return emptySet()
        val result = linkedSetOf<String>()
        db.rawQuery("PRAGMA table_info(`$table`)", null).use { cursor ->
            while (cursor.moveToNext()) result += cursor.getString(cursor.getColumnIndexOrThrow("name"))
        }
        return result
    }

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean =
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1", arrayOf(table))
            .use { it.moveToFirst() }

    private fun addColumn(db: SQLiteDatabase, table: String, name: String, definition: String) {
        if (!tableExists(db, table)) return
        if (name in columns(db, table)) return
        db.execSQL("ALTER TABLE `$table` ADD COLUMN `$name` $definition")
    }

    private fun putIfColumn(db: SQLiteDatabase, table: String, values: ContentValues, name: String, value: Any?) {
        if (name !in columns(db, table)) return
        when (value) {
            null -> values.putNull(name)
            is String -> values.put(name, value)
            is Int -> values.put(name, value)
            is Long -> values.put(name, value)
            is Double -> values.put(name, value)
            is Float -> values.put(name, value)
            is Boolean -> values.put(name, if (value) 1 else 0)
            else -> values.put(name, value.toString())
        }
    }


    private const val LEGACY_DELIVERY_CONTEXT_MIGRATION = "legacy_delivery_context_v1"

    private data class ResolvedDeliveryContext(
        val serviceFee: Double,
        val feeMode: String,
        val location: String,
        val cashCustomerName: String
    )

    private fun firstNonBlank(row: JSONObject?, keys: List<String>): String? {
        if (row == null) return null
        for (key in keys) {
            if (!row.has(key) || row.isNull(key)) continue
            val value = row.optString(key, "").trim()
            if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) return value
        }
        return null
    }

    private fun firstPositive(row: JSONObject?, keys: List<String>): Double? {
        if (row == null) return null
        for (key in keys) {
            if (!row.has(key) || row.isNull(key)) continue
            val value = row.optDouble(key, Double.NaN)
            if (value.isFinite() && value > 0.0) return value
        }
        return null
    }

    private fun firstNonExemptMode(row: JSONObject?, keys: List<String>): String? {
        if (row == null) return null
        for (key in keys) {
            val raw = firstNonBlank(row, listOf(key)) ?: continue
            val normalized = normalizeMode(raw)
            if (normalized != EXEMPT) return normalized
        }
        return null
    }

    private fun readParentSale(
        db: SQLiteDatabase,
        parentSaleId: Long,
        stationId: Int
    ): JSONObject? {
        if (parentSaleId <= 0L || !tableExists(db, "sales_transactions")) return null
        val parentColumns = columns(db, "sales_transactions")
        if (!setOf("id", "station_id").all { it in parentColumns }) return null
        return db.rawQuery(
            "SELECT * FROM sales_transactions WHERE id=? AND station_id=? LIMIT 1",
            arrayOf(parentSaleId.toString(), stationId.toString())
        ).use { cursor -> if (cursor.moveToFirst()) cursorObject(cursor) else null }
    }

    private fun readLinkedDeliveries(
        db: SQLiteDatabase,
        parentSaleId: Long,
        stationId: Int,
        parentSaleVerified: Boolean
    ): List<JSONObject> {
        if (parentSaleId <= 0L || !tableExists(db, "deliveries")) return emptyList()
        val deliveryColumns = columns(db, "deliveries")
        if (!setOf("id", "sale_id").all { it in deliveryColumns }) return emptyList()
        val parentColumns = columns(db, "sales_transactions")
        val parentCanBeVerified = parentSaleId > 0L &&
            setOf("id", "station_id").all { it in parentColumns }
        if (parentCanBeVerified && !parentSaleVerified) return emptyList()
        if ("station_id" !in deliveryColumns && !parentSaleVerified) return emptyList()

        val predicates = mutableListOf("sale_id=?")
        val arguments = mutableListOf(parentSaleId.toString())
        if ("station_id" in deliveryColumns) {
            if (parentSaleVerified) {
                predicates += "(station_id IS NULL OR station_id=0 OR station_id=?)"
            } else {
                predicates += "station_id=?"
            }
            arguments += stationId.toString()
        }
        if ("is_deleted" in deliveryColumns) predicates += "COALESCE(is_deleted,0)=0"
        if ("deleted_at" in deliveryColumns) predicates += "(deleted_at IS NULL OR TRIM(CAST(deleted_at AS TEXT))='')"
        for (flag in listOf("is_cancelled", "is_canceled", "is_void", "is_voided", "is_invalid", "is_reversed")) {
            if (flag in deliveryColumns) predicates += "COALESCE(" + flag + ",0)=0"
        }
        val orderParts = listOf("delivery_date", "created_at", "id").filter { it in deliveryColumns }
        val order = if (orderParts.isEmpty()) "id DESC" else orderParts.joinToString(", ") { it + " DESC" }
        val sql = "SELECT * FROM deliveries WHERE " + predicates.joinToString(" AND ") + " ORDER BY " + order
        return db.rawQuery(sql, arguments.toTypedArray()).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursorObject(cursor))
            }
        }
    }

    private fun readDeliveryFeeLedger(
        db: SQLiteDatabase,
        fuelSaleId: Long,
        parentSaleId: Long,
        stationId: Int
    ): JSONObject? {
        if (!tableExists(db, "delivery_service_fee_ledger")) return null
        val ledgerColumns = columns(db, "delivery_service_fee_ledger")
        if (!setOf("station_id", "amount", "mode").all { it in ledgerColumns }) return null
        val salePredicates = mutableListOf<String>()
        val arguments = mutableListOf(stationId.toString())
        if ("fuel_sale_id" in ledgerColumns && fuelSaleId > 0L) {
            salePredicates += "(fuel_sale_id=? AND fuel_sale_id>0)"
            arguments += fuelSaleId.toString()
        }
        if ("parent_sale_id" in ledgerColumns && parentSaleId > 0L) {
            salePredicates += "(parent_sale_id=? AND parent_sale_id>0)"
            arguments += parentSaleId.toString()
        }
        if (salePredicates.isEmpty()) return null
        val active = if ("status" in ledgerColumns) " AND LOWER(COALESCE(status,'')) NOT IN ('reversed','cancelled','void')" else ""
        val order = if ("id" in ledgerColumns) "id DESC" else "rowid DESC"
        val sql = "SELECT * FROM delivery_service_fee_ledger WHERE station_id=? AND (" +
            salePredicates.joinToString(" OR ") + ")" + active + " ORDER BY " + order + " LIMIT 1"
        return db.rawQuery(sql, arguments.toTypedArray()).use { cursor ->
            if (cursor.moveToFirst()) cursorObject(cursor) else null
        }
    }

    /**
     * The single source-resolution contract used by migration and every fuel-sale
     * lookup. Fallbacks are constrained to the same fuel row, invoice and station.
     */
    private fun resolveDeliveryContext(
        db: SQLiteDatabase,
        fuelSale: JSONObject,
        stationId: Int
    ): ResolvedDeliveryContext {
        val fuelSaleId = fuelSale.optLong("id", 0L)
        val parentSaleId = fuelSale.optLong("sale_id", 0L)
        val parent = readParentSale(db, parentSaleId, stationId)
        val deliveries = readLinkedDeliveries(db, parentSaleId, stationId, parent != null)
        val ledger = readDeliveryFeeLedger(db, fuelSaleId, parentSaleId, stationId)

        val fee = firstPositive(fuelSale, listOf("delivery_service_fee"))
            ?: firstPositive(parent, listOf("delivery_service_fee"))
            ?: ledger?.let { it.optDouble("amount", 0.0).takeIf { value -> value.isFinite() && value >= 0.0 } }
            ?: firstPositive(fuelSale, listOf("service_fee", "delivery_fee_amount"))
            ?: firstPositive(parent, listOf("service_fee", "delivery_fee_amount"))
            ?: deliveries.firstNotNullOfOrNull {
                firstPositive(it, listOf("delivery_service_fee", "service_fee", "delivery_fee_amount"))
            }
            ?: 0.0

        val childMode = firstNonExemptMode(fuelSale, listOf("delivery_fee_mode"))
        val parentMode = firstNonExemptMode(parent, listOf("delivery_fee_mode"))
        val ledgerMode = ledger?.let { firstNonBlank(it, listOf("mode"))?.let(::normalizeMode) }
        val legacyMode = if (ledger == null) {
            firstNonExemptMode(fuelSale, listOf("fee_mode", "delivery_fee_calculation"))
                ?: firstNonExemptMode(parent, listOf("fee_mode", "delivery_fee_calculation"))
                ?: deliveries.firstNotNullOfOrNull {
                    firstNonExemptMode(it, listOf("fee_mode", "delivery_fee_calculation"))
                }
        } else {
            null
        }
        val mode = childMode ?: parentMode ?: ledgerMode ?: legacyMode ?: EXEMPT

        val locationKeys = listOf("delivery_location", "location", "delivery_address")
        val location = firstNonBlank(fuelSale, locationKeys)
            ?: firstNonBlank(parent, locationKeys)
            ?: deliveries.firstNotNullOfOrNull { firstNonBlank(it, locationKeys) }
            ?: ""

        val cashNameKeys = listOf("cash_customer_name", "cash_customer_display_name", "customer_cash_name")
        val cashName = firstNonBlank(fuelSale, cashNameKeys)
            ?: firstNonBlank(parent, cashNameKeys)
            ?: deliveries.firstNotNullOfOrNull { firstNonBlank(it, cashNameKeys) }
            ?: ""

        return ResolvedDeliveryContext(fee, mode, location, cashName)
    }

    private fun updateContextDefaults(
        db: SQLiteDatabase,
        table: String,
        row: JSONObject,
        values: ContentValues,
        context: ResolvedDeliveryContext
    ) {
        val tableColumns = columns(db, table)
        if ("delivery_service_fee" in tableColumns &&
            row.optDouble("delivery_service_fee", 0.0) <= 0.0 && context.serviceFee > 0.0
        ) {
            values.put("delivery_service_fee", context.serviceFee)
        }
        if ("delivery_fee_mode" in tableColumns &&
            normalizeMode(row.optString("delivery_fee_mode", EXEMPT)) == EXEMPT &&
            context.feeMode != EXEMPT && context.serviceFee > 0.0
        ) {
            values.put("delivery_fee_mode", context.feeMode)
        }
        if ("delivery_location" in tableColumns &&
            row.optString("delivery_location", "").isBlank() && context.location.isNotBlank()
        ) {
            values.put("delivery_location", context.location)
        }
        if ("cash_customer_name" in tableColumns &&
            row.optString("cash_customer_name", "").isBlank() && context.cashCustomerName.isNotBlank()
        ) {
            values.put("cash_customer_name", context.cashCustomerName)
        }
    }

    /**
     * One-time, restart-safe historical backfill. It only fills canonical defaults;
     * it never changes non-zero fees, non-exempt modes or non-empty text.
     * It creates no journal, payment, balance, stock or ledger records.
     */
    private fun migrateLegacyDeliveryContext(db: SQLiteDatabase) {
        if (!tableExists(db, "fuel_sales")) return
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS delivery_context_migrations (
                migration_key TEXT PRIMARY KEY NOT NULL,
                completed_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                migrated_rows INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        val alreadyDone = db.rawQuery(
            "SELECT 1 FROM delivery_context_migrations WHERE migration_key=? LIMIT 1",
            arrayOf(LEGACY_DELIVERY_CONTEXT_MIGRATION)
        ).use { it.moveToFirst() }
        if (alreadyDone) return

        val ownsTransaction = !db.inTransaction()
        if (ownsTransaction) db.beginTransaction()
        try {
            val fuelRows = db.rawQuery("SELECT * FROM fuel_sales ORDER BY id", null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursorObject(cursor))
                }
            }
            val parentColumns = columns(db, "sales_transactions")
            val deliveryColumns = columns(db, "deliveries")
            var migratedRows = 0

            for (fuelRow in fuelRows) {
                val fuelSaleId = fuelRow.optLong("id", 0L)
                val parentSaleId = fuelRow.optLong("sale_id", 0L)
                val stationId = fuelRow.optInt("station_id", 0)
                if (fuelSaleId <= 0L || stationId <= 0) continue

                val context = resolveDeliveryContext(db, fuelRow, stationId)
                val fuelValues = ContentValues()
                updateContextDefaults(db, "fuel_sales", fuelRow, fuelValues, context)
                if (fuelValues.size() > 0) {
                    db.update(
                        "fuel_sales", fuelValues, "id=? AND station_id=?",
                        arrayOf(fuelSaleId.toString(), stationId.toString())
                    )
                    migratedRows++
                }

                val parent = readParentSale(db, parentSaleId, stationId)
                if (parent != null && parentColumns.isNotEmpty()) {
                    val parentValues = ContentValues()
                    updateContextDefaults(db, "sales_transactions", parent, parentValues, context)
                    if (parentValues.size() > 0) {
                        db.update(
                            "sales_transactions", parentValues, "id=? AND station_id=?",
                            arrayOf(parentSaleId.toString(), stationId.toString())
                        )
                        migratedRows++
                    }
                }

                val linkedDeliveries = readLinkedDeliveries(db, parentSaleId, stationId, parent != null)
                for (delivery in linkedDeliveries) {
                    val deliveryId = delivery.optLong("id", 0L)
                    if (deliveryId <= 0L || deliveryColumns.isEmpty()) continue
                    val deliveryValues = ContentValues()
                    val ownLegacyLocation = firstNonBlank(delivery, listOf("location", "delivery_address"))
                    val ownLegacyCashName = firstNonBlank(delivery, listOf("cash_customer_display_name", "customer_cash_name"))
                    if ("delivery_location" in deliveryColumns &&
                        delivery.optString("delivery_location", "").isBlank()
                    ) {
                        (ownLegacyLocation ?: context.location.takeIf { linkedDeliveries.size == 1 })
                            ?.takeIf { it.isNotBlank() }
                            ?.let { deliveryValues.put("delivery_location", it) }
                    }
                    if ("cash_customer_name" in deliveryColumns &&
                        delivery.optString("cash_customer_name", "").isBlank()
                    ) {
                        (ownLegacyCashName ?: context.cashCustomerName)
                            .takeIf { it.isNotBlank() }
                            ?.let { deliveryValues.put("cash_customer_name", it) }
                    }

                    val deliveryLedger = db.rawQuery(
                        "SELECT amount,mode FROM delivery_service_fee_ledger WHERE station_id=? AND delivery_id=? ORDER BY id DESC LIMIT 1",
                        arrayOf(stationId.toString(), deliveryId.toString())
                    ).use { cursor ->
                        if (cursor.moveToFirst()) JSONObject().apply {
                            put("amount", cursor.getDouble(0))
                            put("mode", cursor.getString(1).orEmpty())
                        } else null
                    }
                    if ("delivery_service_fee" in deliveryColumns &&
                        delivery.optDouble("delivery_service_fee", 0.0) <= 0.0
                    ) {
                        val ledgerFee = firstPositive(deliveryLedger, listOf("amount"))
                        val ownLegacyFee = if (deliveryLedger == null) {
                            firstPositive(delivery, listOf("service_fee", "delivery_fee_amount"))
                        } else null
                        val resolvedFee = ledgerFee ?: ownLegacyFee
                            ?: context.serviceFee.takeIf { deliveryLedger == null && linkedDeliveries.size == 1 }
                        resolvedFee?.let { deliveryValues.put("delivery_service_fee", it) }
                    }
                    if ("delivery_fee_mode" in deliveryColumns &&
                        normalizeMode(delivery.optString("delivery_fee_mode", EXEMPT)) == EXEMPT
                    ) {
                        val ledgerModeValue = deliveryLedger?.let { firstNonBlank(it, listOf("mode")) }
                        val ownLegacyMode = if (deliveryLedger == null) {
                            firstNonExemptMode(delivery, listOf("fee_mode", "delivery_fee_calculation"))
                        } else null
                        val resolvedMode = ledgerModeValue ?: ownLegacyMode
                            ?: context.feeMode.takeIf {
                                deliveryLedger == null && context.serviceFee > 0.0 && linkedDeliveries.size == 1
                            }
                        resolvedMode?.let { deliveryValues.put("delivery_fee_mode", it) }
                    }

                    if (deliveryValues.size() > 0) {
                        val where = if ("station_id" in deliveryColumns) {
                            if (parent != null) "id=? AND (station_id=? OR station_id IS NULL OR station_id=0)" else "id=? AND station_id=?"
                        } else {
                            "id=?"
                        }
                        val arguments = if ("station_id" in deliveryColumns) {
                            arrayOf(deliveryId.toString(), stationId.toString())
                        } else {
                            arrayOf(deliveryId.toString())
                        }
                        db.update("deliveries", deliveryValues, where, arguments)
                        migratedRows++
                    }
                }
            }

            db.insertOrThrow(
                "delivery_context_migrations",
                null,
                ContentValues().apply {
                    put("migration_key", LEGACY_DELIVERY_CONTEXT_MIGRATION)
                    put("migrated_rows", migratedRows)
                }
            )
            if (ownsTransaction) db.setTransactionSuccessful()
        } finally {
            if (ownsTransaction) db.endTransaction()
        }
    }

    private fun findSale(
        db: SQLiteDatabase,
        stationId: Int,
        referenceId: Long,
        saleKind: String? = null
    ): FuelSale? {
        if (referenceId <= 0L) return null
        val requestedKind = saleKind.orEmpty().trim().lowercase(Locale.ROOT)
        if (requestedKind in setOf("product", "products", "منتجات", "منتج")) {
            return findProductSale(db, stationId, referenceId)
        }
        if (requestedKind in setOf("fuel", "fuel_sale", "وقود")) {
            return findFuelSale(db, stationId, referenceId)
        }
        return findFuelSale(db, stationId, referenceId) ?: findProductSale(db, stationId, referenceId)
    }

    private fun findFuelSale(db: SQLiteDatabase, stationId: Int, referenceId: Long): FuelSale? {
        if (!tableExists(db, "fuel_sales")) return null
        val saleColumns = columns(db, "fuel_sales")
        if (!setOf("id", "station_id").all { it in saleColumns }) return null

        fun firstPositiveLong(row: JSONObject, keys: List<String>): Long =
            keys.firstNotNullOfOrNull { key -> row.optLong(key, 0L).takeIf { it > 0L } } ?: 0L

        fun one(where: String, arguments: Array<String>): FuelSale? {
            val row = db.rawQuery(
                "SELECT * FROM fuel_sales WHERE $where LIMIT 1",
                arguments
            ).use { cursor -> if (cursor.moveToFirst()) cursorObject(cursor) else null } ?: return null

            val context = resolveDeliveryContext(db, row, stationId)
            val fuelTypeId = firstPositiveLong(row, listOf("fuel_type_id", "fuel_id"))
            val parentSaleId = row.optLong("sale_id", 0L)
            val customerId = firstPositiveLong(row, listOf("customer_party_id", "customer_id", "party_id"))
            val quantity = listOf("quantity", "liters").firstNotNullOfOrNull { key ->
                row.optDouble(key, 0.0).takeIf { it > 0.0 }
            } ?: 0.0
            val amount = listOf("total_amount", "net_amount", "amount").firstNotNullOfOrNull { key ->
                if (row.has(key)) row.optDouble(key, 0.0).takeIf { it >= 0.0 } else null
            } ?: 0.0

            return FuelSale(
                id = row.optLong("id", 0L),
                parentSaleId = parentSaleId,
                stationId = row.optInt("station_id", stationId),
                customerId = customerId,
                paymentMethod = firstNonBlank(row, listOf("payment_method", "payment_type")) ?: "cash",
                fuelTypeId = fuelTypeId,
                fuelTypeName = fuelTypeName(db, fuelTypeId),
                quantity = quantity,
                amount = amount,
                deliveryFee = context.serviceFee,
                deliveryFeeMode = context.feeMode,
                deliveryLocation = context.location,
                cashCustomerName = context.cashCustomerName,
                grossAmount = row.optDouble("gross_amount", amount).takeIf { it > 0.0 } ?: amount,
                isFuelSale = true
            )
        }

        one("id=? AND station_id=?", arrayOf(referenceId.toString(), stationId.toString()))?.let { return it }
        return if ("sale_id" in saleColumns) {
            one("sale_id=? AND station_id=?", arrayOf(referenceId.toString(), stationId.toString()))
        } else {
            null
        }
    }

    private fun findProductSale(db: SQLiteDatabase, stationId: Int, referenceId: Long): FuelSale? {
        if (!tableExists(db, "sales_transactions")) return null
        val c = columns(db, "sales_transactions")
        if (!setOf("id", "station_id").all { it in c }) return null
        val productTypeColumn = when {
            "order_type" in c -> "order_type"
            "sale_type" in c -> "sale_type"
            "transaction_type" in c -> "transaction_type"
            else -> return null
        }
        val customerColumn = when {
            "customer_party_id" in c -> "COALESCE(customer_party_id,0)"
            "customer_id" in c -> "COALESCE(customer_id,0)"
            else -> "0"
        }
        val paymentColumn = if ("payment_method" in c) "COALESCE(payment_method,'cash')" else "'cash'"
        val quantityColumn = when {
            "quantity" in c -> "COALESCE(quantity,0)"
            "liters" in c -> "COALESCE(liters,0)"
            else -> "0"
        }
        val amountColumn = when {
            "net_amount" in c -> "COALESCE(net_amount,0)"
            "total_amount" in c -> "COALESCE(total_amount,0)"
            else -> "0"
        }
        val feeColumn = if ("delivery_service_fee" in c) "COALESCE(delivery_service_fee,0)" else "0"
        val modeColumn = if ("delivery_fee_mode" in c) "COALESCE(delivery_fee_mode,'exempt')" else "'exempt'"
        val locationColumn = if ("delivery_location" in c) "COALESCE(delivery_location,'')" else "''"
        val cashNameColumn = if ("cash_customer_name" in c) "COALESCE(cash_customer_name,'')" else "''"
        val grossColumn = if ("gross_amount" in c) "COALESCE(NULLIF(gross_amount,0),$amountColumn)" else amountColumn
        val activeClause = if ("is_deleted" in c) "AND COALESCE(is_deleted,0)=0" else ""
        return db.rawQuery(
            "SELECT station_id,$customerColumn,$paymentColumn,$quantityColumn,$amountColumn,$feeColumn," +
                "$modeColumn,$locationColumn,$cashNameColumn,$grossColumn FROM sales_transactions " +
                "WHERE id=? AND station_id=? AND LOWER(COALESCE($productTypeColumn,'')) IN ('product','products') $activeClause LIMIT 1",
            arrayOf(referenceId.toString(), stationId.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            FuelSale(
                id = 0L,
                parentSaleId = referenceId,
                stationId = cursor.getInt(0),
                customerId = cursor.getLong(1),
                paymentMethod = cursor.getString(2).orEmpty(),
                fuelTypeId = 0L,
                fuelTypeName = "",
                quantity = cursor.getDouble(3),
                amount = cursor.getDouble(4),
                deliveryFee = cursor.getDouble(5),
                deliveryFeeMode = normalizeMode(cursor.getString(6)),
                deliveryLocation = cursor.getString(7).orEmpty(),
                cashCustomerName = cursor.getString(8).orEmpty(),
                grossAmount = cursor.getDouble(9),
                isFuelSale = false
            )
        }
    }

    private fun fuelTypeName(db: SQLiteDatabase, fuelTypeId: Long): String {
        if (fuelTypeId <= 0L || !tableExists(db, "fuel_types")) return ""
        val cols = columns(db, "fuel_types")
        val nameExpr = when {
            "fuel_name_ar" in cols -> "COALESCE(fuel_name_ar,'')"
            "fuel_name" in cols -> "COALESCE(fuel_name,'')"
            "name" in cols -> "COALESCE(name,'')"
            else -> "''"
        }
        return db.rawQuery("SELECT $nameExpr FROM fuel_types WHERE id=? LIMIT 1", arrayOf(fuelTypeId.toString()))
            .use { if (it.moveToFirst()) it.getString(0).orEmpty() else "" }
    }

    fun persistFuelSaleFee(
        helper: DatabaseHelper,
        fuelSaleId: Long,
        stationId: Int,
        userId: Long,
        amount: Double,
        rawMode: String?,
        location: String?,
        cashCustomerName: String?,
        paymentMethod: String?,
        originalQuantity: Double? = null,
        originalAmount: Double? = null,
        schemaAlreadyEnsured: Boolean = false
    ): JSONObject {
        if (!schemaAlreadyEnsured) ensureSchema(helper)
        val db = helper.writableDatabase
        require(fuelSaleId > 0L && stationId > 0) { "معرف البيع أو المحطة غير صالح" }
        require(amount.isFinite() && amount >= 0.0) { "رسوم خدمة التوصيل غير صالحة" }

        // The bridge receives the parent invoice ID for compatibility, while the physical
        // fuel_sales row has its own primary key. Resolve both before writing any child fields.
        val sale = findSale(db, stationId, fuelSaleId)
            ?: throw IllegalStateException("لم يتم العثور على عملية بيع الوقود في SQLite")

        if (originalAmount != null || originalQuantity != null) {
            val cols = columns(db, "fuel_sales")
            val grossValues = ContentValues()
            if (originalAmount != null && originalAmount.isFinite() && "gross_amount" in cols) grossValues.put("gross_amount", originalAmount)
            if (originalQuantity != null && originalQuantity.isFinite() && "gross_quantity" in cols) grossValues.put("gross_quantity", originalQuantity)
            if (grossValues.size() > 0) {
                check(db.update("fuel_sales", grossValues, "id=? AND station_id=?", arrayOf(sale.id.toString(), stationId.toString())) == 1) {
                    "تعذر تحديث لقطة إجمالي وكمية الوقود في سجل الوقود الفعلي"
                }
            }
        }
        val mode = normalizeMode(rawMode)
        val feeAmount = if (mode == EXEMPT) 0.0 else amount
        val grossAmount = (originalAmount ?: sale.grossAmount).takeIf { it.isFinite() && it > 0.0 } ?: sale.amount
        val grossQuantity = (originalQuantity ?: sale.quantity).takeIf { it.isFinite() && it > 0.0 } ?: sale.quantity
        val cleanLocation = location.orEmpty().trim()
        val cleanCashName = cashCustomerName.orEmpty().trim()
        val salePayment = paymentMethod.orEmpty().ifBlank { sale.paymentMethod }.trim()

        if (feeAmount > 0.0 && cleanLocation.isBlank()) throw IllegalArgumentException("أدخل موقع التوصيل عند احتساب رسوم خدمة التوصيل")
        if (feeAmount > 0.0 && mode == DEDUCT_FROM_SALES && feeAmount >= grossAmount - 0.000001) {
            throw IllegalArgumentException("رسوم خدمة التوصيل يجب أن تكون أقل من قيمة الوقود كي تبقى كمية موجبة للبيع")
        }

        val invoiceTotal = when (mode) {
            ADD_TO_SALES, DRIVER -> grossAmount + feeAmount
            DEDUCT_FROM_SALES, EXEMPT -> grossAmount
            else -> grossAmount
        }
        val fuelColumns = columns(db, "fuel_sales")
        val fuelValues = ContentValues().apply {
            put("delivery_service_fee", feeAmount)
            put("delivery_fee_mode", mode)
            put("delivery_location", cleanLocation)
            put("cash_customer_name", cleanCashName)
            put("delivery_fee_display_total", invoiceTotal)
            if ("gross_amount" in fuelColumns) put("gross_amount", grossAmount)
            if ("gross_quantity" in fuelColumns) put("gross_quantity", grossQuantity)
        }
        check(db.update("fuel_sales", fuelValues, "id=? AND station_id=?", arrayOf(sale.id.toString(), stationId.toString())) == 1) {
            "تعذر حفظ رسوم التوصيل على سجل الوقود الفعلي"
        }

        // Parent transaction is the customer invoice; fuel_sales retains the fuel-only value.
        if (sale.parentSaleId > 0L && tableExists(db, "sales_transactions")) {
            val transactionColumns = columns(db, "sales_transactions")
            val transactionValues = ContentValues()
            if ("delivery_service_fee" in transactionColumns) transactionValues.put("delivery_service_fee", feeAmount)
            if ("delivery_fee_mode" in transactionColumns) transactionValues.put("delivery_fee_mode", mode)
            if ("delivery_location" in transactionColumns) transactionValues.put("delivery_location", cleanLocation)
            if ("cash_customer_name" in transactionColumns) transactionValues.put("cash_customer_name", cleanCashName)
            if ("delivery_fee_display_total" in transactionColumns) transactionValues.put("delivery_fee_display_total", invoiceTotal)
            if ("total_amount" in transactionColumns) transactionValues.put("total_amount", invoiceTotal)
            if ("net_amount" in transactionColumns) transactionValues.put("net_amount", invoiceTotal)
            if ("gross_amount" in transactionColumns) transactionValues.put("gross_amount", grossAmount)
            if ("gross_quantity" in transactionColumns) transactionValues.put("gross_quantity", grossQuantity)
            if (transactionValues.size() > 0) db.update("sales_transactions", transactionValues, "id=? AND station_id=?", arrayOf(sale.parentSaleId.toString(), stationId.toString()))
        }

        val ledgerId = upsertLedger(db, stationId, sale.id, sale.parentSaleId, 0L, 0L, feeAmount, mode, userId,
            "fuel_sale=$fuelSaleId; payment_method=$salePayment")
        val existing = ledgerRow(db, stationId, ledgerId)
        if (feeAmount <= 0.0 || mode == EXEMPT) {
            updateLedger(db, ledgerId, stationId, ContentValues().apply { put("status", "exempt") })
            return JSONObject().put("success", true).put("ledger_id", ledgerId).put("mode", mode)
                .put("journal_entry_id", JSONObject.NULL).put("invoice_total", invoiceTotal)
                .put("fuel_amount", sale.amount).put("fuel_quantity", sale.quantity).put("service_fee", 0.0)
        }

        val existingJournal = existing?.optLong("journal_entry_id", 0L) ?: 0L
        if (existingJournal > 0L) {
            val existingAmount = existing?.optDouble("amount", feeAmount) ?: feeAmount
            val existingMode = normalizeMode(existing?.optString("mode", mode))
            require(abs(existingAmount - feeAmount) < 0.000001 && existingMode == mode) {
                "رسوم التوصيل مسجلة محاسبياً مسبقاً بقيمة أو طريقة مختلفة؛ استخدم قيد تسوية بدلاً من تغيير العملية"
            }
            return JSONObject().put("success", true).put("ledger_id", ledgerId).put("mode", mode)
                .put("journal_entry_id", existingJournal).put("invoice_total", invoiceTotal)
                .put("fuel_amount", sale.amount).put("fuel_quantity", sale.quantity).put("service_fee", feeAmount)
        }

        if (mode == DRIVER) {
            updateLedger(db, ledgerId, stationId, ContentValues().apply { put("status", "pending_driver") })
            return JSONObject().put("success", true).put("ledger_id", ledgerId).put("mode", mode)
                .put("pending_driver", true).put("invoice_total", invoiceTotal)
                .put("fuel_amount", sale.amount).put("fuel_quantity", sale.quantity).put("service_fee", feeAmount)
        }

        val journalId = when (mode) {
            ADD_TO_SALES -> postFeeJournal(
                helper, db, stationId, userId, ledgerId,
                "رسوم خدمة التوصيل للبيع رقم $fuelSaleId",
                debitAccount = settlementAccount(db, stationId, salePayment),
                creditAccount = serviceRevenueAccount(helper, db, stationId, userId),
                amount = feeAmount, referenceType = "fuel_sale", referenceId = sale.id
            )
            DEDUCT_FROM_SALES -> postFeeJournal(
                helper, db, stationId, userId, ledgerId,
                "إعادة تصنيف قيمة الوقود المحولة إلى إيرادات خدمة التوصيل للبيع رقم $fuelSaleId",
                // The fuel component was reduced before stock posting; debit the settlement
                // account for the service component without deducting the settlement twice.
                debitAccount = settlementAccount(db, stationId, salePayment),
                creditAccount = serviceRevenueAccount(helper, db, stationId, userId),
                amount = feeAmount, referenceType = "fuel_sale", referenceId = sale.id
            )
            else -> 0L
        }
        updateLedger(db, ledgerId, stationId, ContentValues().apply {
            put("journal_entry_id", journalId)
            put("status", "posted")
        })
        return JSONObject().put("success", true).put("ledger_id", ledgerId).put("mode", mode)
            .put("journal_entry_id", journalId).put("invoice_total", invoiceTotal)
            .put("fuel_amount", sale.amount).put("fuel_quantity", sale.quantity).put("service_fee", feeAmount)
    }

    fun persistDeliveryFee(
        helper: DatabaseHelper,
        deliveryId: Long,
        saleReferenceId: Long,
        stationId: Int,
        userId: Long,
        driverId: Long,
        requestedAmount: Double,
        requestedMode: String?,
        location: String?,
        cashCustomerName: String?,
        saleKind: String? = null
    ): JSONObject {
        ensureSchema(helper)
        val db = helper.writableDatabase
        require(deliveryId > 0L && stationId > 0) { "معرف التوصيل أو المحطة غير صالح" }
        require(requestedAmount.isFinite() && requestedAmount >= 0.0) { "رسوم خدمة التوصيل غير صالحة" }

        val sale = findSale(db, stationId, saleReferenceId, saleKind)
        // The centrally resolved SQLite context wins, including confirmed zero/exempt values.
        // Parent-invoice, linked-delivery and fee-ledger fallbacks are resolved before this point.
        val amount = if (sale != null) sale.deliveryFee else requestedAmount
        val mode = if (sale != null) sale.deliveryFeeMode else normalizeMode(requestedMode)
        val cleanLocation = if (sale != null) sale.deliveryLocation.trim() else location.orEmpty().trim()
        val cleanCashName = if (sale != null) sale.cashCustomerName.trim() else cashCustomerName.orEmpty().trim()
        if (amount > 0.0 && mode != EXEMPT) {
            require(sale != null) { "تعذر ربط رسوم التوصيل بعملية بيع أصلية صالحة في SQLite؛ لم يتم تسجيل رسوم أو قيد غير مرتبط" }
        }

        if (amount > 0.0 && mode != EXEMPT && cleanLocation.isBlank()) {
            throw IllegalArgumentException("أدخل موقع التوصيل قبل حفظ مهمة التوصيل")
        }
        if (amount > 0.0 && mode == DRIVER && driverId <= 0L) {
            throw IllegalArgumentException("حدد السائق قبل تسجيل رسوم خدمة التوصيل على حسابه")
        }

        val effectiveSaleKind = if (sale != null) (if (sale.isFuelSale) "fuel" else "product") else
            (saleKind.orEmpty().trim().lowercase(Locale.ROOT).let { if (it in setOf("product","products")) "product" else "fuel" })
        val deliveryValues = ContentValues().apply {
            put("sale_kind", effectiveSaleKind)
            put("delivery_service_fee", amount)
            put("delivery_fee_mode", mode)
            put("delivery_location", cleanLocation)
            put("cash_customer_name", cleanCashName)
            put("delivery_fee_status", if (mode == EXEMPT || amount <= 0.0) "none" else if (mode == DRIVER) "pending" else "posted")
        }
        val deliveryColumns = columns(db, "deliveries")
        if ("location" in deliveryColumns) deliveryValues.put("location", cleanLocation)
        if ("fuel_type" in deliveryColumns && sale != null && sale.fuelTypeName.isNotBlank()) deliveryValues.put("fuel_type", sale.fuelTypeName)

        // The canonical deliveries table is station-scoped through its original
        // sales_transactions invoice; it does not necessarily contain station_id.
        // Use the direct column only when the current schema actually has it.
        val deliveryUpdateWhere: String
        val deliveryUpdateArguments: Array<String>
        if ("station_id" in deliveryColumns) {
            deliveryUpdateWhere = "id=? AND station_id=?"
            deliveryUpdateArguments = arrayOf(deliveryId.toString(), stationId.toString())
        } else {
            val invoiceColumns = columns(db, "sales_transactions")
            require(
                "sale_id" in deliveryColumns &&
                    setOf("id", "station_id").all { it in invoiceColumns }
            ) {
                "تعذر التحقق من محطة سجل التوصيل؛ لم يتم حفظ بيانات الرسوم أو اعتمادها"
            }
            deliveryUpdateWhere =
                "id=? AND EXISTS (SELECT 1 FROM sales_transactions AS delivery_sale " +
                    "WHERE delivery_sale.id=deliveries.sale_id AND delivery_sale.station_id=?)"
            deliveryUpdateArguments = arrayOf(deliveryId.toString(), stationId.toString())
        }

        val updatedDeliveryRows = db.update(
            "deliveries",
            deliveryValues,
            deliveryUpdateWhere,
            deliveryUpdateArguments
        )
        require(updatedDeliveryRows == 1) {
            "تعذر حفظ رسوم التوصيل وطريقة احتسابها وموقعها واسم العميل النقدي في سجل deliveries بالمحطة الحالية"
        }

        val fuelSaleId = sale?.id ?: 0L
        val parentSaleId = sale?.parentSaleId ?: saleReferenceId
        val ledgerId = upsertLedger(
            db, stationId, fuelSaleId, parentSaleId, deliveryId, driverId, amount, mode, userId,
            "delivery_id=$deliveryId; sale_reference=$saleReferenceId"
        )
        val existing = ledgerRow(db, stationId, ledgerId)
        if (amount <= 0.0 || mode == EXEMPT) {
            updateLedger(db, ledgerId, stationId, ContentValues().apply {
                put("status", "exempt")
                put("delivery_id", deliveryId)
                put("driver_id", driverId)
            })
            return JSONObject().put("success", true).put("ledger_id", ledgerId).put("mode", mode).put("status", "exempt")
        }

        val existingJournal = existing?.optLong("journal_entry_id", 0L) ?: 0L
        if (existingJournal > 0L) {
            val existingMode = normalizeMode(existing?.optString("mode", mode))
            val existingAmount = existing?.optDouble("amount", amount) ?: amount
            require(existingMode == mode && abs(existingAmount - amount) < 0.000001) {
                "رسوم التوصيل مرتبطة بقيد سابق مختلف؛ لا يمكن تغييرها بعد الترحيل"
            }
            updateLedger(db, ledgerId, stationId, ContentValues().apply {
                put("delivery_id", deliveryId)
                put("driver_id", driverId)
            })
            return JSONObject().put("success", true).put("ledger_id", ledgerId).put("mode", mode).put("journal_entry_id", existingJournal).put("status", existing?.optString("status", "posted"))
        }

        val journalId = when (mode) {
            ADD_TO_SALES -> {
                val account = settlementAccount(db, stationId, sale?.paymentMethod.orEmpty())
                val income = serviceRevenueAccount(helper, db, stationId, userId)
                val referenceType = if (sale?.isFuelSale == false) "sales_transaction" else "fuel_sale"
                val referenceId = if (sale?.isFuelSale == true) sale.id else (sale?.parentSaleId ?: deliveryId)
                postFeeJournal(helper, db, stationId, userId, ledgerId, "رسوم خدمة التوصيل للتوصيل رقم $deliveryId", account, income, amount, referenceType, referenceId)
            }
            DEDUCT_FROM_SALES -> {
                val saleForAdjustment = sale ?: throw IllegalArgumentException("لا يمكن خصم رسوم التوصيل دون بيع أصلي مرتبط")
                require(amount > 0.0 && amount.isFinite()) { "رسوم خدمة التوصيل غير صالحة" }
                val gross = saleForAdjustment.grossAmount.takeIf { it.isFinite() && it > 0.0 } ?: saleForAdjustment.amount
                require(amount < gross) { "رسوم خدمة التوصيل يجب أن تكون أقل من قيمة المبيعات" }
                val referenceType = if (saleForAdjustment.isFuelSale) "fuel_sale" else "sales_transaction"
                val referenceId = if (saleForAdjustment.isFuelSale) saleForAdjustment.id else saleForAdjustment.parentSaleId
                val id = if (saleForAdjustment.isFuelSale) {
                    postFeeJournal(helper, db, stationId, userId, ledgerId,
                        "إعادة تصنيف قيمة الوقود المحولة إلى إيرادات خدمة التوصيل للتوصيل رقم $deliveryId",
                        salesRevenueAccount(db), serviceRevenueAccount(helper, db, stationId, userId),
                        amount, referenceType, referenceId)
                } else {
                    // Product-sale logic remains unchanged; the litre conversion is fuel-only.
                    postFeeJournal(helper, db, stationId, userId, ledgerId,
                        "خصم رسوم التوصيل للتوصيل رقم $deliveryId",
                        salesRevenueAccount(db), settlementAccount(db, stationId, saleForAdjustment.paymentMethod),
                        amount, referenceType, referenceId)
                }
                updateSaleAmountsForDeduction(db, saleForAdjustment, amount)
                id
            }
            DRIVER -> {
                val referenceType = if (sale?.isFuelSale == false) "sales_transaction" else "fuel_sale"
                val referenceId = if (sale?.isFuelSale == true) sale.id else (sale?.parentSaleId ?: deliveryId)
                val id = postFeeJournal(helper, db, stationId, userId, ledgerId, "رسوم خدمة التوصيل على السائق رقم $driverId للتوصيل $deliveryId", driverReceivableAccount(db), serviceRevenueAccount(helper, db, stationId, userId), amount, referenceType, referenceId)
                val paymentId = createPayrollDeduction(db, stationId, driverId, amount, deliveryId)
                require(paymentId > 0L) {
                    "تعذر ربط السائق بموظف أو تسجيل الخصم في employee_payments؛ أُلغيت العملية لمنع تسجيل عهدة دون خصم راتبي"
                }
                updateLedger(db, ledgerId, stationId, ContentValues().apply { put("employee_payment_id", paymentId) })
                id
            }
            else -> 0L
        }
        updateLedger(db, ledgerId, stationId, ContentValues().apply {
            put("journal_entry_id", journalId)
            put("status", if (mode == DRIVER) "driver_due" else "posted")
            put("driver_id", driverId)
            put("delivery_id", deliveryId)
        })
        return JSONObject().put("success", true).put("ledger_id", ledgerId).put("mode", mode).put("journal_entry_id", journalId).put("status", if (mode == DRIVER) "driver_due" else "posted")
    }

    fun settleDriverFee(helper: DatabaseHelper, deliveryId: Long, stationId: Int, userId: Long): JSONObject {
        ensureSchema(helper)
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            // Re-read under the write transaction: concurrent settlement requests must
            // observe the first posted settlement instead of creating a second journal.
            val record = db.rawQuery(
                "SELECT id,amount,mode,status,journal_entry_id,employee_payment_id FROM delivery_service_fee_ledger WHERE delivery_id=? AND station_id=? LIMIT 1",
                arrayOf(deliveryId.toString(), stationId.toString())
            ).use { c ->
                if (!c.moveToFirst()) null else JSONObject().apply {
                    put("id", c.getLong(0)); put("amount", c.getDouble(1)); put("mode", c.getString(2))
                    put("status", c.getString(3)); put("journal_entry_id", if (c.isNull(4)) 0L else c.getLong(4))
                    put("employee_payment_id", if (c.isNull(5)) 0L else c.getLong(5))
                }
            } ?: throw IllegalArgumentException("لا توجد رسوم توصيل مسجلة لهذا الطلب")
            if (normalizeMode(record.optString("mode")) != DRIVER) {
                throw IllegalArgumentException("هذا الطلب ليس على حساب السائق")
            }
            if (record.optString("status") == "settled") {
                db.setTransactionSuccessful()
                return JSONObject().put("success", true).put("already_settled", true).put("message", "تم تسديد رسوم التوصيل مسبقاً")
            }
            require(record.optLong("journal_entry_id", 0L) > 0L) { "لم يتم ترحيل قيد استحقاق السائق بعد" }

            val ledgerId = record.getLong("id")
            val amount = record.getDouble("amount")
            require(amount.isFinite() && amount > 0.0) { "مبلغ استحقاق السائق غير صالح" }
            val cash = settlementAccount(db, stationId, "cash")
            val driver = driverReceivableAccount(db)
            val journalId = postFeeJournal(
                helper, db, stationId, userId, ledgerId,
                "تسديد السائق رسوم خدمة التوصيل للطلب رقم $deliveryId",
                debitAccount = cash,
                creditAccount = driver,
                amount = amount,
                referenceType = "delivery_fee_settlement",
                referenceId = deliveryId
            )
            val values = ContentValues().apply {
                put("status", "settled")
                put("settlement_journal_entry_id", journalId)
                put("settled_by", userId)
                put("settled_at", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            }
            updateLedger(db, ledgerId, stationId, values)

            val deliveryCols = columns(db, "deliveries")
            if ("delivery_fee_status" in deliveryCols) {
                val where: String
                val args: Array<String>
                if ("station_id" in deliveryCols) {
                    where = "id=? AND station_id=?"
                    args = arrayOf(deliveryId.toString(), stationId.toString())
                } else {
                    val invoiceCols = columns(db, "sales_transactions")
                    require("sale_id" in deliveryCols && setOf("id", "station_id").all { it in invoiceCols }) {
                        "تعذر التحقق من نطاق محطة سجل التوصيل أثناء التسوية"
                    }
                    where = "id=? AND EXISTS (SELECT 1 FROM sales_transactions AS delivery_sale WHERE delivery_sale.id=deliveries.sale_id AND delivery_sale.station_id=?)"
                    args = arrayOf(deliveryId.toString(), stationId.toString())
                }
                check(db.update("deliveries", ContentValues().apply { put("delivery_fee_status", "settled") }, where, args) == 1) {
                    "تعذر تحديث حالة تسوية رسوم التوصيل في سجل الطلب"
                }
            }
            cancelPayrollDeduction(db, record.optLong("employee_payment_id", 0L))
            db.setTransactionSuccessful()
            return JSONObject().put("success", true).put("journal_entry_id", journalId).put("message", "تم إثبات تسديد رسوم التوصيل وإنقاص مديونية السائق بقيد محاسبي")
        } finally {
            db.endTransaction()
        }
    }

    fun latestFuelSaleForCustomer(helper: DatabaseHelper, partyId: Long, stationId: Int): JSONObject {
        require(partyId > 0L) { "معرف العميل غير صالح" }
        require(stationId > 0) { "معرف المحطة غير صالح" }
        ensureSchema(helper)

        val db = helper.readableDatabase
        if (!tableExists(db, "fuel_sales")) {
            return JSONObject().put("found", false).put("message", "جدول مبيعات الوقود غير متاح")
        }

        val saleColumns = columns(db, "fuel_sales")
        if ("id" !in saleColumns) {
            return JSONObject().put("found", false).put("message", "بنية جدول مبيعات الوقود غير مكتملة")
        }

        val parentColumns = if (tableExists(db, "sales_transactions")) {
            columns(db, "sales_transactions")
        } else {
            emptySet()
        }
        // In the normalized schema, fuel_sales.sale_id points to the sales_transactions
        // header. Scope and validate that header as well as the fuel detail row.
        val joinParentSale = "sale_id" in saleColumns &&
            setOf("id", "station_id").all { it in parentColumns }

        fun partyExpression(alias: String, tableColumns: Set<String>): String? {
            val expressions = buildList {
                if ("customer_party_id" in tableColumns) add("NULLIF($alias.customer_party_id,0)")
                if ("customer_id" in tableColumns) add("NULLIF($alias.customer_id,0)")
            }
            return expressions.takeIf { it.isNotEmpty() }
                ?.let { "COALESCE(${it.joinToString(",")},0)" }
        }

        val childPartyExpression = partyExpression("fs", saleColumns)
        val parentPartyExpression = if (joinParentSale) partyExpression("st", parentColumns) else null
        val customerExpression = when {
            parentPartyExpression != null && childPartyExpression != null ->
                "COALESCE(NULLIF($parentPartyExpression,0),NULLIF($childPartyExpression,0),0)"
            parentPartyExpression != null -> parentPartyExpression
            childPartyExpression != null -> childPartyExpression
            else -> return JSONObject().put("found", false).put("message", "لا يوجد حقل يربط مبيعات الوقود بالعميل")
        }

        val predicates = mutableListOf("CAST($customerExpression AS INTEGER)=CAST(? AS INTEGER)")
        val arguments = mutableListOf(partyId.toString())
        val fromClause = if (joinParentSale) {
            // Keep the indexed invoice station column bare so SQLite can use its station indexes.
            predicates += "st.station_id=?"
            arguments += stationId.toString()
            if ("station_id" in saleColumns) {
                // The invoice is authoritative; a populated child station must agree with it.
                // NULL/0 are tolerated only as legacy "not recorded" values.
                predicates += "(fs.station_id IS NULL OR fs.station_id=0 OR fs.station_id=st.station_id)"
            }
            "fuel_sales fs INNER JOIN sales_transactions st ON st.id=fs.sale_id"
        } else {
            if ("station_id" !in saleColumns) {
                return JSONObject().put("found", false).put("message", "لا يتوفر نطاق محطة موثوق لعملية بيع الوقود")
            }
            predicates += "fs.station_id=?"
            arguments += stationId.toString()
            "fuel_sales fs"
        }

        appendSaleValidityPredicates(predicates, "fs", saleColumns)
        if (joinParentSale) appendSaleValidityPredicates(predicates, "st", parentColumns)

        fun timestampParts(alias: String, tableColumns: Set<String>): List<String> {
            val parts = mutableListOf<String>()
            if ("transaction_time" in tableColumns) {
                parts += "NULLIF(TRIM(CAST($alias.transaction_time AS TEXT)),'')"
            }
            if ("sale_date" in tableColumns && "sale_time" in tableColumns) {
                val date = "NULLIF(TRIM(CAST($alias.sale_date AS TEXT)),'')"
                val time = "NULLIF(TRIM(CAST($alias.sale_time AS TEXT)),'')"
                parts += "CASE WHEN $date IS NULL THEN NULL WHEN $time IS NULL THEN $date ELSE $date || ' ' || $time END"
            } else if ("sale_date" in tableColumns) {
                parts += "NULLIF(TRIM(CAST($alias.sale_date AS TEXT)),'')"
            }
            if ("transaction_date" in tableColumns) {
                parts += "NULLIF(TRIM(CAST($alias.transaction_date AS TEXT)),'')"
            }
            if ("created_at" in tableColumns) {
                parts += "NULLIF(TRIM(CAST($alias.created_at AS TEXT)),'')"
            }
            return parts
        }

        val orderingParts = timestampParts("fs", saleColumns).toMutableList()
        if (joinParentSale) orderingParts += timestampParts("st", parentColumns)
        val ordering = if (orderingParts.isEmpty()) {
            "fs.id DESC"
        } else {
            "COALESCE(${orderingParts.joinToString(",") { "julianday($it)" }},0.0) DESC, fs.id DESC"
        }

        val sale = db.rawQuery(
            "SELECT fs.* FROM $fromClause WHERE ${predicates.joinToString(" AND ")} ORDER BY $ordering LIMIT 1",
            arguments.toTypedArray()
        ).use { cursor -> if (!cursor.moveToFirst()) null else cursorObject(cursor) }
            ?: return JSONObject().put("found", false).put("message", "لا توجد عملية بيع وقود سابقة مرتبطة بهذا العميل في المحطة الحالية")

        val fuelSaleId = sale.optLong("id", 0L)
        if (fuelSaleId <= 0L) {
            return JSONObject().put("found", false).put("message", "تعذر تحديد المعرف الفعلي لعملية بيع الوقود")
        }
        val parentSaleId = sale.optLong("sale_id", 0L)
        if (parentSaleId > 0L) sale.put("parent_sale_id", parentSaleId)
        // Existing delivery bridge contract uses the fuel_sales row id as sale_id.
        sale.put("sale_id", fuelSaleId)
        sale.put("fuel_sale_id", fuelSaleId)
        sale.put("customer_party_id", partyId)
        sale.put("party_id", partyId)
        sale.put("sale_kind", "fuel")
        sale.put("sale_type", "fuel")
        return JSONObject().put("found", true).put("sale", sale)
    }

    private data class ReadOnlyLookupQuery(
        val sql: String,
        val arguments: Array<String>
    )

    private const val DELIVERY_LOOKUP_TAG = "DeliveryFeeLookup"

    /**
     * One validity contract for both location suggestions and recent-customer ranking.
     * Only columns present in the current SQLite schema are referenced.
     */
    private fun appendSaleValidityPredicates(
        predicates: MutableList<String>,
        alias: String,
        tableColumns: Set<String>
    ) {
        if ("is_deleted" in tableColumns) {
            predicates += "COALESCE(CAST($alias.is_deleted AS INTEGER),0)=0"
        }
        if ("deleted_at" in tableColumns) {
            predicates += "($alias.deleted_at IS NULL OR TRIM(CAST($alias.deleted_at AS TEXT))='')"
        }
        for (flag in listOf("is_cancelled", "is_canceled", "is_void", "is_voided", "is_invalid", "is_reversed")) {
            if (flag in tableColumns) {
                predicates += "COALESCE(CAST($alias.$flag AS INTEGER),0)=0"
            }
        }
        if ("is_valid" in tableColumns) {
            predicates += "COALESCE(CAST($alias.is_valid AS INTEGER),0)=1"
        }
        for (statusColumn in listOf("status", "sale_status", "transaction_status")) {
            if (statusColumn in tableColumns) {
                predicates += "LOWER(TRIM(COALESCE(CAST($alias.$statusColumn AS TEXT),''))) " +
                    "NOT IN ('deleted','draft','cancelled','canceled','void','voided','invalid','refunded','reversed','rejected')"
            }
        }
        for (timestampColumn in listOf("cancelled_at", "canceled_at", "voided_at", "invalidated_at", "reversed_at")) {
            if (timestampColumn in tableColumns) {
                predicates += "($alias.$timestampColumn IS NULL OR TRIM(CAST($alias.$timestampColumn AS TEXT))='')"
            }
        }
    }

    private fun customerIdExpression(alias: String, tableColumns: Set<String>): String? {
        val parts = buildList {
            if ("customer_party_id" in tableColumns) add("NULLIF($alias.customer_party_id,0)")
            if ("customer_id" in tableColumns) add("NULLIF($alias.customer_id,0)")
        }
        return parts.takeIf { it.isNotEmpty() }?.let { "COALESCE(${it.joinToString(",")},0)" }
    }

    private fun saleTimestampExpressions(alias: String, tableColumns: Set<String>): List<String> {
        val parts = mutableListOf<String>()
        if ("transaction_time" in tableColumns) {
            parts += "NULLIF(TRIM(CAST($alias.transaction_time AS TEXT)),'')"
        }
        if ("sale_date" in tableColumns && "sale_time" in tableColumns) {
            val date = "NULLIF(TRIM(CAST($alias.sale_date AS TEXT)),'')"
            val time = "NULLIF(TRIM(CAST($alias.sale_time AS TEXT)),'')"
            parts += "CASE WHEN $date IS NULL THEN NULL WHEN $time IS NULL THEN $date ELSE $date || ' ' || $time END"
        } else if ("sale_date" in tableColumns) {
            parts += "NULLIF(TRIM(CAST($alias.sale_date AS TEXT)),'')"
        }
        if ("transaction_date" in tableColumns) {
            parts += "NULLIF(TRIM(CAST($alias.transaction_date AS TEXT)),'')"
        }
        if ("created_at" in tableColumns) {
            parts += "NULLIF(TRIM(CAST($alias.created_at AS TEXT)),'')"
        }
        return parts
    }

    private fun buildSavedDeliveryLocationsQuery(
        db: SQLiteDatabase,
        stationId: Int
    ): ReadOnlyLookupQuery? {
        val selects = mutableListOf<String>()
        val arguments = mutableListOf<String>()

        for (table in listOf("fuel_sales", "sales_transactions", "deliveries")) {
            if (!tableExists(db, table)) {
                Log.w(DELIVERY_LOOKUP_TAG, "savedDeliveryLocations: skipping missing table '$table'")
                continue
            }

            val tableColumns = columns(db, table)
            val joinDeliveryInvoice = table == "deliveries"
            val joinFuelInvoice = table == "fuel_sales" && "sale_id" in tableColumns
            var parentColumns = emptySet<String>()

            // deliveries has no station_id in the canonical schema. Never read it unscoped:
            // its owning sales_transactions invoice is the sole station authority.
            if (joinDeliveryInvoice) {
                if ("sale_id" !in tableColumns) {
                    Log.w(DELIVERY_LOOKUP_TAG, "savedDeliveryLocations: skipping deliveries; sale_id is missing")
                    continue
                }
                if (!tableExists(db, "sales_transactions")) {
                    Log.w(DELIVERY_LOOKUP_TAG, "savedDeliveryLocations: skipping deliveries; original invoice table sales_transactions is missing")
                    continue
                }
                parentColumns = columns(db, "sales_transactions")
                if (!setOf("id", "station_id").all { it in parentColumns }) {
                    Log.w(DELIVERY_LOOKUP_TAG, "savedDeliveryLocations: skipping deliveries; original invoice lacks id/station_id required for station isolation")
                    continue
                }
            } else if ("station_id" !in tableColumns) {
                Log.w(DELIVERY_LOOKUP_TAG, "savedDeliveryLocations: skipping '$table'; required column station_id is missing")
                continue
            }

            val locationColumns = listOf("delivery_location", "location").filter { it in tableColumns }
            if (locationColumns.isEmpty()) {
                Log.w(DELIVERY_LOOKUP_TAG, "savedDeliveryLocations: skipping '$table'; neither delivery_location nor location exists")
                continue
            }

            if (joinFuelInvoice) {
                if (!tableExists(db, "sales_transactions")) {
                    Log.w(DELIVERY_LOOKUP_TAG, "savedDeliveryLocations: skipping fuel_sales; original invoice table sales_transactions is missing")
                    continue
                }
                parentColumns = columns(db, "sales_transactions")
                if (!setOf("id", "station_id").all { it in parentColumns }) {
                    Log.w(DELIVERY_LOOKUP_TAG, "savedDeliveryLocations: skipping fuel_sales; sales_transactions lacks id/station_id required to validate the original invoice")
                    continue
                }
            }

            for (locationColumn in locationColumns) {
                val predicates = mutableListOf<String>()
                val from: String
                val alias: String

                when {
                    joinDeliveryInvoice -> {
                        // Scope by the original invoice, not delivery.party_id or an
                        // invented deliveries.station_id. Reject contradictory legacy scope.
                        predicates += "d.sale_id IS NOT NULL"
                        predicates += "st.station_id=?"
                        if ("station_id" in tableColumns) {
                            predicates += "(d.station_id IS NULL OR d.station_id=0 OR d.station_id=st.station_id)"
                        }
                        appendSaleValidityPredicates(predicates, "d", tableColumns)
                        appendSaleValidityPredicates(predicates, "st", parentColumns)
                        from = "deliveries d INNER JOIN sales_transactions st ON st.id=d.sale_id"
                        alias = "d"
                    }
                    joinFuelInvoice -> {
                        predicates += "st.station_id=?"
                        // A child row may not claim a different station from its owning invoice.
                        predicates += "(fs.station_id IS NULL OR fs.station_id=0 OR fs.station_id=st.station_id)"
                        appendSaleValidityPredicates(predicates, "fs", tableColumns)
                        appendSaleValidityPredicates(predicates, "st", parentColumns)
                        from = "fuel_sales fs INNER JOIN sales_transactions st ON st.id=fs.sale_id"
                        alias = "fs"
                    }
                    else -> {
                        // Bind the station value; do not wrap the indexed column in CAST().
                        predicates += "src.station_id=?"
                        appendSaleValidityPredicates(predicates, "src", tableColumns)
                        from = "`$table` src"
                        alias = "src"
                    }
                }

                predicates += "$alias.`$locationColumn` IS NOT NULL"
                predicates += "TRIM(CAST($alias.`$locationColumn` AS TEXT))<>''"
                selects += "SELECT TRIM(CAST($alias.`$locationColumn` AS TEXT)) AS location FROM $from WHERE ${predicates.joinToString(" AND ")}"
                arguments += stationId.toString()
            }
        }

        if (selects.isEmpty()) {
            Log.w(DELIVERY_LOOKUP_TAG, "savedDeliveryLocations: no compatible station-scoped location source is available")
            return null
        }
        return ReadOnlyLookupQuery(
            sql = selects.joinToString(" UNION ALL ") + " ORDER BY location COLLATE NOCASE",
            arguments = arguments.toTypedArray()
        )
    }

    private fun buildRecentCustomerSaleIdsQuery(
        db: SQLiteDatabase,
        stationId: Int
    ): ReadOnlyLookupQuery? {
        val selects = mutableListOf<String>()
        val arguments = mutableListOf<String>()

        for (table in listOf("fuel_sales", "sales_transactions")) {
            if (!tableExists(db, table)) {
                Log.w(DELIVERY_LOOKUP_TAG, "recentCustomerSaleIds: skipping missing table '$table'")
                continue
            }
            val saleColumns = columns(db, table)
            if (!setOf("id", "station_id").all { it in saleColumns }) {
                Log.w(DELIVERY_LOOKUP_TAG, "recentCustomerSaleIds: skipping '$table'; required id/station_id column is missing")
                continue
            }

            val hasFuelParentReference = table == "fuel_sales" && "sale_id" in saleColumns
            val parentColumns = if (
                hasFuelParentReference && tableExists(db, "sales_transactions")
            ) {
                columns(db, "sales_transactions")
            } else {
                emptySet()
            }
            // Keep fuel ranking independent from the parent invoice schema. If the
            // invoice table or its id column is unavailable, use the station-scoped
            // fuel row directly. If only the parent's station_id is missing, retain
            // the id join for parent validity checks but scope by fuel_sales.station_id.
            val joinFuelInvoice = hasFuelParentReference && "id" in parentColumns
            if (hasFuelParentReference && !joinFuelInvoice) {
                val reason = if (parentColumns.isEmpty()) {
                    "sales_transactions is missing"
                } else {
                    "sales_transactions lacks the id column required for the parent join"
                }
                Log.w(
                    DELIVERY_LOOKUP_TAG,
                    "recentCustomerSaleIds: using station-scoped fuel_sales fallback; $reason"
                )
            } else if (joinFuelInvoice && "station_id" !in parentColumns) {
                Log.w(
                    DELIVERY_LOOKUP_TAG,
                    "recentCustomerSaleIds: parent station_id is missing; using fuel_sales.station_id for station scope"
                )
            }

            val childCustomer = customerIdExpression(if (joinFuelInvoice) "fs" else "src", saleColumns)
            val parentCustomer = if (joinFuelInvoice) customerIdExpression("st", parentColumns) else null
            val customerExpression = when {
                parentCustomer != null && childCustomer != null -> "COALESCE(NULLIF($parentCustomer,0),NULLIF($childCustomer,0),0)"
                parentCustomer != null -> parentCustomer
                childCustomer != null -> childCustomer
                else -> {
                    Log.w(DELIVERY_LOOKUP_TAG, "recentCustomerSaleIds: skipping '$table'; no customer_party_id/customer_id column exists")
                    continue
                }
            }

            val alias = if (joinFuelInvoice) "fs" else "src"
            val predicates = mutableListOf(
                "CAST($customerExpression AS INTEGER)>0"
            )
            val from = if (joinFuelInvoice) {
                if ("station_id" in parentColumns) {
                    predicates += "st.station_id=?"
                    predicates += "(fs.station_id IS NULL OR fs.station_id=0 OR fs.station_id=st.station_id)"
                } else {
                    // The fuel row is the only reliable station authority in this
                    // legacy schema; keep the parent join for its validity and date.
                    predicates += "fs.station_id=?"
                }
                appendSaleValidityPredicates(predicates, "fs", saleColumns)
                appendSaleValidityPredicates(predicates, "st", parentColumns)
                "fuel_sales fs INNER JOIN sales_transactions st ON st.id=fs.sale_id"
            } else {
                predicates += "src.station_id=?"
                appendSaleValidityPredicates(predicates, "src", saleColumns)
                "`$table` src"
            }

            // sales_transactions is used here for product invoices only. Fuel rows are
            // represented by fuel_sales and are validated against their parent invoice.
            if (table == "sales_transactions") {
                val typeColumns = listOf("order_type", "sale_type", "transaction_type")
                    .filter { it in saleColumns }
                val typePredicates = typeColumns.map {
                    "LOWER(TRIM(COALESCE(CAST(src.`$it` AS TEXT),''))) IN " +
                        "('product','products','product_sale','merchandise')"
                }
                // The current schema uses order_type='product'. Legacy databases may
                // lack a type column or may have left its default value ('sale') while
                // still carrying product_id. Use the structural product identity as a
                // safe fallback, and never classify a row with a fuel_type_id as a
                // product when both columns exist.
                val structuralProductPredicate = if ("product_id" in saleColumns) {
                    "COALESCE(CAST(src.product_id AS INTEGER),0)>0" +
                        if ("fuel_type_id" in saleColumns) " AND COALESCE(CAST(src.fuel_type_id AS INTEGER),0)=0" else ""
                } else null
                val productPredicates = typePredicates + listOfNotNull(structuralProductPredicate)
                if (productPredicates.isEmpty()) {
                    Log.w(DELIVERY_LOOKUP_TAG, "recentCustomerSaleIds: skipping sales_transactions; no product discriminator exists")
                    continue
                }
                predicates += "(${productPredicates.joinToString(" OR ")})"
            }

            val timeParts = saleTimestampExpressions(alias, saleColumns).toMutableList()
            if (joinFuelInvoice) timeParts += saleTimestampExpressions("st", parentColumns)
            // Parse each candidate independently: an unparseable preferred field must
            // not hide a valid fallback timestamp in a legacy date column.
            val timestampExpression = timeParts.takeIf { it.isNotEmpty() }
                ?.map { "julianday($it)" }
                ?.let { "COALESCE(${it.joinToString(",")},0.0)" }
                ?: "0.0"
            selects += "SELECT $customerExpression AS party_id, $timestampExpression AS sale_epoch, " +
                "$alias.id AS source_sale_id FROM $from WHERE ${predicates.joinToString(" AND ")}"
            arguments += stationId.toString()
        }

        if (selects.isEmpty()) {
            Log.w(DELIVERY_LOOKUP_TAG, "recentCustomerSaleIds: no compatible station-scoped customer-sale source is available")
            return null
        }
        val sql = "SELECT party_id FROM (${selects.joinToString(" UNION ALL ")}) " +
            "GROUP BY party_id ORDER BY MAX(COALESCE(sale_epoch,0)) DESC, " +
            "MAX(source_sale_id) DESC, party_id DESC"
        return ReadOnlyLookupQuery(sql, arguments.toTypedArray())
    }

    fun savedDeliveryLocations(helper: DatabaseHelper, stationId: Int): JSONArray =
        savedDeliveryLocations(helper, stationId, DefaultDeliveryLookupQueryRunner)

    /**
     * Query-runner overload keeps the production SQL path intact while allowing tests
     * to inject a SQLite read failure at the exact query execution boundary.
     */
    internal fun savedDeliveryLocations(
        helper: DatabaseHelper,
        stationId: Int,
        queryRunner: DeliveryLookupQueryRunner
    ): JSONArray {
        require(stationId > 0) { "معرف المحطة غير صالح" }
        // This autocomplete read is deliberately read-only: no ensureSchema(), DDL or data repair.
        val db = helper.readableDatabase
        val query = buildSavedDeliveryLocationsQuery(db, stationId) ?: return JSONArray()
        val locations = linkedMapOf<String, String>()
        queryRunner.rawQuery(db, query.sql, query.arguments).use { cursor ->
            while (cursor.moveToNext()) {
                val value = cursor.getString(0)?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
                if (value.isEmpty()) continue
                val key = value.lowercase(Locale.ROOT)
                locations.putIfAbsent(key, value)
            }
        }
        return JSONArray().also { result ->
            locations.values.sortedWith(String.CASE_INSENSITIVE_ORDER).forEach { result.put(it) }
        }
    }

    fun recentCustomerSaleIds(helper: DatabaseHelper, stationId: Int): JSONArray =
        recentCustomerSaleIds(helper, stationId, DefaultDeliveryLookupQueryRunner)

    internal fun recentCustomerSaleIds(
        helper: DatabaseHelper,
        stationId: Int,
        queryRunner: DeliveryLookupQueryRunner
    ): JSONArray {
        require(stationId > 0) { "معرف المحطة غير صالح" }
        val db = helper.readableDatabase
        val query = buildRecentCustomerSaleIdsQuery(db, stationId) ?: return JSONArray()
        return JSONArray().also { ids ->
            queryRunner.rawQuery(db, query.sql, query.arguments).use { cursor ->
                while (cursor.moveToNext()) {
                    val partyId = cursor.getLong(0)
                    if (partyId > 0L) ids.put(partyId)
                }
            }
        }
    }

    /**
     * Read-only query-plan hook used by Robolectric regression/performance tests.
     * It executes EXPLAIN QUERY PLAN for the exact production SQL without mutating schema.
     */
    internal fun explainDeliveryLookupQueryPlan(
        helper: DatabaseHelper,
        stationId: Int,
        recentCustomers: Boolean
    ): List<String> {
        require(stationId > 0) { "معرف المحطة غير صالح" }
        val db = helper.readableDatabase
        val query = if (recentCustomers) {
            buildRecentCustomerSaleIdsQuery(db, stationId)
        } else {
            buildSavedDeliveryLocationsQuery(db, stationId)
        } ?: return emptyList()
        return db.rawQuery("EXPLAIN QUERY PLAN ${query.sql}", query.arguments).use { cursor ->
            val detailIndex = cursor.getColumnIndex("detail").takeIf { it >= 0 } ?: cursor.columnCount - 1
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(detailIndex).orEmpty())
            }
        }
    }

    fun enrichSaleContext(helper: DatabaseHelper, stationId: Int, context: JSONObject): JSONObject {
        ensureSchema(helper)
        val saleJson = context.optJSONObject("sale") ?: context
        val reference = saleJson.optLong("sale_id", saleJson.optLong("id", 0L))
        val kind = listOf(
            saleJson.optString("sale_kind"),
            saleJson.optString("order_type"),
            saleJson.optString("sale_type")
        ).firstOrNull { it.isNotBlank() }.orEmpty()
        val sale = findSale(helper.readableDatabase, stationId, reference, kind) ?: return context
        saleJson.put("fuel_sale_id", if (sale.isFuelSale) sale.id else JSONObject.NULL)
        saleJson.put("sale_kind", if (sale.isFuelSale) "fuel" else "product")
        saleJson.put("fuel_type_id", if (sale.isFuelSale) sale.fuelTypeId else JSONObject.NULL)
        if (sale.isFuelSale && sale.fuelTypeName.isNotBlank()) {
            saleJson.put("fuel_type_name", sale.fuelTypeName)
            saleJson.put("fuel_type", sale.fuelTypeName)
        }
        saleJson.put("delivery_service_fee", sale.deliveryFee)
        saleJson.put("service_fee", sale.deliveryFee)
        saleJson.put("delivery_fee_mode", sale.deliveryFeeMode)
        saleJson.put("delivery_fee_mode_label", modeLabel(sale.deliveryFeeMode))
        saleJson.put("delivery_location", sale.deliveryLocation)
        saleJson.put("location", sale.deliveryLocation.ifBlank { saleJson.optString("location") })
        saleJson.put("cash_customer_name", sale.cashCustomerName)
        val cash = sale.paymentMethod.trim().lowercase(Locale.ROOT) in setOf("cash", "نقدي", "نقداً")
        saleJson.put("cash_sale", cash)
        saleJson.put("payment_method", sale.paymentMethod)
        if (sale.cashCustomerName.isNotBlank() && cash) {
            saleJson.put("customer_name", sale.cashCustomerName)
            saleJson.put("customer_display", sale.cashCustomerName)
        }
        return context
    }

    fun enrichDeliverySmsPayload(helper: DatabaseHelper, deliveryId: Long, stationId: Int, original: JSONObject): JSONObject {
        ensureSchema(helper)
        val db = helper.readableDatabase
        val dCols = columns(db, "deliveries")
        if (deliveryId <= 0L || !tableExists(db, "deliveries")) return original
        val saleRef = original.optLong("sale_id", 0L).takeIf { it > 0L } ?: run {
            val saleCol = if ("sale_id" in dCols) "COALESCE(sale_id,0)" else "0"
            db.rawQuery("SELECT $saleCol FROM deliveries WHERE id=? AND station_id=? LIMIT 1", arrayOf(deliveryId.toString(), stationId.toString()))
                .use { if (it.moveToFirst()) it.getLong(0) else 0L }
        }
        val deliveryRow = db.rawQuery(
            "SELECT * FROM deliveries WHERE id=? AND station_id=? LIMIT 1",
            arrayOf(deliveryId.toString(), stationId.toString())
        ).use { c ->
            if (!c.moveToFirst()) null else cursorObject(c)
        }
        val delivery = deliveryRow ?: return original
        val originalKind = listOf(original.optString("sale_kind"), original.optString("sale_type"))
            .firstOrNull { it.isNotBlank() }.orEmpty()
        val storedKind = listOf(delivery.optString("sale_kind"), delivery.optString("sale_type"))
            .firstOrNull { it.isNotBlank() }.orEmpty()
        val kind = when {
            originalKind.equals("product", true) || originalKind.equals("products", true) ||
                originalKind.equals("منتجات", true) -> "product"
            storedKind.equals("product", true) || storedKind.equals("products", true) ||
                storedKind.equals("منتجات", true) -> "product"
            else -> "fuel"
        }
        val sale = findSale(db, stationId, saleRef, kind)
        val fuelSaleId = sale?.id?.takeIf { sale.isFuelSale } ?: 0L

        val rowLocation = delivery.optString("location").trim().ifBlank { delivery.optString("delivery_location").trim() }
        if (sale == null) {
            rowLocation.takeIf { it.isNotBlank() }?.let { original.put("location", it); original.put("delivery_location", it) }
        }
        if (sale != null) {
            if (sale.fuelTypeName.isNotBlank()) {
                original.put("fuel_type_name", sale.fuelTypeName)
                original.put("fuel_type", sale.fuelTypeName)
            }
            original.put("sale_kind", if (sale.isFuelSale) "fuel" else "product")
            original.put("payment_method", sale.paymentMethod)
            original.put("cash_sale", sale.paymentMethod.trim().lowercase(Locale.ROOT) in setOf("cash", "نقدي", "نقداً"))
            original.put("delivery_service_fee", sale.deliveryFee)
            original.put("delivery_fee_mode", sale.deliveryFeeMode)
            original.put("cash_customer_name", sale.cashCustomerName)
            original.put("location", sale.deliveryLocation)
            original.put("delivery_location", sale.deliveryLocation)
            if (sale.cashCustomerName.isNotBlank()) {
                original.put("customer_display", sale.cashCustomerName)
                original.put("customer_name", sale.cashCustomerName)
            }
        } else {
            original.put("sale_kind", delivery.optString("sale_type", original.optString("sale_kind", "fuel")))
            original.put("delivery_service_fee", delivery.optDouble("delivery_service_fee", 0.0))
            original.put("delivery_fee_mode", delivery.optString("delivery_fee_mode", EXEMPT))
            original.put("cash_customer_name", delivery.optString("cash_customer_name"))
        }
        if (delivery.has("quantity") && !delivery.isNull("quantity")) original.put("quantity", delivery.opt("quantity"))
        if (sale == null && delivery.optString("cash_customer_name").isNotBlank()) original.put("cash_customer_name", delivery.optString("cash_customer_name"))
        if (sale == null && delivery.optString("delivery_fee_mode").isNotBlank()) original.put("delivery_fee_mode", delivery.optString("delivery_fee_mode"))
        // Keep the bridge's authoritative delivery/customer labels when they already exist.
        original.put("delivery_id", deliveryId)
        original.put("fuel_sale_id", fuelSaleId)
        return original
    }

    private fun cursorObject(cursor: Cursor): JSONObject = JSONObject().apply {
        for (i in 0 until cursor.columnCount) {
            val value: Any? = when (cursor.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> null
                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                Cursor.FIELD_TYPE_STRING -> cursor.getString(i)
                Cursor.FIELD_TYPE_BLOB -> null
                else -> null
            }
            if (value != null) put(cursor.getColumnName(i), value)
        }
    }

    private fun upsertLedger(
        db: SQLiteDatabase,
        stationId: Int,
        fuelSaleId: Long,
        parentSaleId: Long,
        deliveryId: Long,
        driverId: Long,
        amount: Double,
        mode: String,
        userId: Long,
        notes: String
    ): Long {
        val old = when {
            fuelSaleId > 0L -> db.rawQuery(
                "SELECT id,amount,mode,status,journal_entry_id FROM delivery_service_fee_ledger WHERE station_id=? AND fuel_sale_id=? LIMIT 1",
                arrayOf(stationId.toString(), fuelSaleId.toString())
            ).use { if (it.moveToFirst()) cursorObject(it) else null }
            deliveryId > 0L -> db.rawQuery(
                "SELECT id,amount,mode,status,journal_entry_id FROM delivery_service_fee_ledger WHERE station_id=? AND delivery_id=? LIMIT 1",
                arrayOf(stationId.toString(), deliveryId.toString())
            ).use { if (it.moveToFirst()) cursorObject(it) else null }
            else -> null
        }
        if (old != null) {
            val oldId = old.optLong("id")
            val oldJournal = old.optLong("journal_entry_id", 0L)
            val changed = abs(old.optDouble("amount") - amount) > 0.000001 || normalizeMode(old.optString("mode")) != mode
            if (changed && oldJournal > 0L) {
                throw IllegalArgumentException("لا يمكن تغيير رسوم توصيل سبق ترحيلها محاسبياً؛ استخدم قيد تسوية")
            }
            val values = ContentValues().apply {
                put("parent_sale_id", parentSaleId)
                put("delivery_id", deliveryId)
                put("driver_id", driverId)
                put("amount", amount)
                put("mode", mode)
                put("notes", notes)
            }
            db.update("delivery_service_fee_ledger", values, "id=? AND station_id=?", arrayOf(oldId.toString(), stationId.toString()))
            return oldId
        }
        return db.insertOrThrow("delivery_service_fee_ledger", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("station_id", stationId)
            put("fuel_sale_id", fuelSaleId)
            put("parent_sale_id", parentSaleId)
            put("delivery_id", deliveryId)
            put("driver_id", driverId)
            put("amount", amount)
            put("mode", mode)
            put("status", if (amount <= 0.0 || mode == EXEMPT) "exempt" else if (mode == DRIVER) "pending_driver" else "pending")
            put("created_by", userId)
            put("notes", notes)
        })
    }

    private fun ledgerRow(db: SQLiteDatabase, stationId: Int, id: Long): JSONObject? =
        db.rawQuery(
            "SELECT * FROM delivery_service_fee_ledger WHERE id=? AND station_id=? LIMIT 1",
            arrayOf(id.toString(), stationId.toString())
        ).use { if (it.moveToFirst()) cursorObject(it) else null }

    private fun updateLedger(db: SQLiteDatabase, id: Long, stationId: Int, values: ContentValues) {
        val changed = db.update("delivery_service_fee_ledger", values, "id=? AND station_id=?", arrayOf(id.toString(), stationId.toString()))
        check(changed == 1) { "تعذر تحديث سجل رسوم خدمة التوصيل" }
    }

    private fun updateSaleAmountsForDeduction(db: SQLiteDatabase, sale: FuelSale, amount: Double) {
        require(amount.isFinite() && amount > 0.0) { "مبلغ خصم رسوم التوصيل غير صالح" }
        if (!sale.isFuelSale) {
            val net = (sale.amount - amount).coerceAtLeast(0.0)
            if (tableExists(db, "sales_transactions") && sale.parentSaleId > 0L) {
                val cols = columns(db, "sales_transactions")
                val values = ContentValues()
                if ("total_amount" in cols) values.put("total_amount", net)
                if ("net_amount" in cols) values.put("net_amount", net)
                if ("delivery_service_fee" in cols) values.put("delivery_service_fee", amount)
                db.update("sales_transactions", values, "id=? AND station_id=?", arrayOf(sale.parentSaleId.toString(), sale.stationId.toString()))
            }
            return
        }

        val gross = sale.grossAmount.takeIf { it.isFinite() && it > 0.0 } ?: sale.amount
        val originalQuantity = sale.quantity
        require(originalQuantity.isFinite() && originalQuantity > 0.0 && gross > amount) {
            "تعذر خصم رسوم التوصيل لأن قيمة الوقود أو كميته الأصلية غير صالحة"
        }
        val unitPrice = gross / originalQuantity
        require(unitPrice.isFinite() && unitPrice > 0.0) { "تعذر تحديد سعر اللتر لتحويل رسوم التوصيل إلى كمية وقود" }
        val net = (gross - amount).coerceAtLeast(0.0)
        val reducedQuantity = net / unitPrice
        require(reducedQuantity.isFinite() && reducedQuantity > 0.0 && reducedQuantity < originalQuantity) {
            "رسوم التوصيل ستستهلك كامل كمية الوقود؛ راجع المبلغ"
        }

        val fuelCols = columns(db, "fuel_sales")
        val fuelValues = ContentValues()
        if ("gross_amount" in fuelCols) fuelValues.put("gross_amount", gross)
        if ("gross_quantity" in fuelCols) fuelValues.put("gross_quantity", originalQuantity)
        if ("quantity" in fuelCols) fuelValues.put("quantity", reducedQuantity)
        if ("total_amount" in fuelCols) fuelValues.put("total_amount", net)
        if ("net_amount" in fuelCols) fuelValues.put("net_amount", net)
        if ("delivery_fee_display_total" in fuelCols) fuelValues.put("delivery_fee_display_total", gross)
        db.update("fuel_sales", fuelValues, "id=? AND station_id=?", arrayOf(sale.id.toString(), sale.stationId.toString()))

        if (tableExists(db, "sales_transactions") && sale.parentSaleId > 0L) {
            val cols = columns(db, "sales_transactions")
            val values = ContentValues()
            if ("gross_amount" in cols) values.put("gross_amount", gross)
            if ("gross_quantity" in cols) values.put("gross_quantity", originalQuantity)
            if ("quantity" in cols) values.put("quantity", reducedQuantity)
            if ("liters" in cols) values.put("liters", reducedQuantity)
            if ("total_amount" in cols) values.put("total_amount", gross)
            if ("net_amount" in cols) values.put("net_amount", gross)
            if ("delivery_fee_display_total" in cols) values.put("delivery_fee_display_total", gross)
            if ("delivery_service_fee" in cols) values.put("delivery_service_fee", amount)
            db.update("sales_transactions", values, "id=? AND station_id=?", arrayOf(sale.parentSaleId.toString(), sale.stationId.toString()))
        }
    }

    private fun postFeeJournal(
        helper: DatabaseHelper,
        db: SQLiteDatabase,
        stationId: Int,
        userId: Long,
        ledgerId: Long,
        description: String,
        debitAccount: Account,
        creditAccount: Account,
        amount: Double,
        referenceType: String,
        referenceId: Long
    ): Long {
        require(amount > 0.0 && amount.isFinite()) { "مبلغ قيد رسوم التوصيل غير صالح" }
        require(debitAccount.id != creditAccount.id) { "حساب المدين والدائن لا يمكن أن يكونا الحساب نفسه" }
        val items = JSONArray()
            .put(JSONObject().put("account_id", debitAccount.id).put("debit", amount).put("credit", 0.0))
            .put(JSONObject().put("account_id", creditAccount.id).put("debit", 0.0).put("credit", amount))
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val payload = JSONObject()
            .put("entry_date", date)
            .put("entry_type", "general")
            .put("description", description)
            .put("reference_type", referenceType)
            .put("reference_id", referenceId)
            .put("items", items)
        val journalId = helper.saveJournalEntry(payload, userId, stationId)
        check(journalId > 0L) { "تعذر إنشاء قيد رسوم خدمة التوصيل" }
        val references = ContentValues().apply {
            put("reference_type", referenceType)
            put("reference_id", referenceId)
            if ("description" in columns(db, "journal_entries")) put("description", description)
        }
        db.update("journal_entries", references, "id=? AND station_id=?", arrayOf(journalId.toString(), stationId.toString()))
        check(helper.postJournalEntry(journalId, userId, stationId) == 1) {
            "تعذر ترحيل قيد رسوم خدمة التوصيل رقم $journalId"
        }
        return journalId
    }

    private fun accounts(db: SQLiteDatabase): List<Account> {
        require(tableExists(db, "accounts")) { "جدول الحسابات غير متاح" }
        val cols = columns(db, "accounts")
        require("id" in cols && "account_code" in cols && "account_name" in cols && "account_type" in cols) {
            "بنية جدول الحسابات لا تسمح بالتحقق الآمن من الحسابات"
        }
        val nameAr = if ("account_name_ar" in cols) "COALESCE(account_name_ar,'')" else "''"
        val active = if ("is_active" in cols) "COALESCE(is_active,1)=1" else "1=1"
        val notDeleted = if ("is_deleted" in cols) "COALESCE(is_deleted,0)=0" else "1=1"
        val sql = "SELECT id,COALESCE(account_code,''),COALESCE(account_name,''),$nameAr,COALESCE(account_type,'') FROM accounts WHERE $active AND $notDeleted"
        return db.rawQuery(sql, null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    Account(cursor.getLong(0), cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty(), cursor.getString(3).orEmpty(), cursor.getString(4).orEmpty())
                )
            }
        }
    }

    private fun chooseAccount(db: SQLiteDatabase, label: String, predicate: (Account) -> Boolean, score: (Account) -> Int): Account {
        val candidates = accounts(db).filter(predicate)
        require(candidates.isNotEmpty()) { "لا يوجد حساب محاسبي نشط مخصص لـ$label في شجرة الحسابات" }
        val ranked = candidates.map { it to score(it) }.sortedByDescending { it.second }
        val bestScore = ranked.first().second
        val best = ranked.filter { it.second == bestScore }
        require(best.size == 1) {
            "توجد عدة حسابات محتملة لـ$label؛ اربط حساباً واحداً صحيحاً في شجرة الحسابات"
        }
        return best.first().first
    }

    private fun serviceRevenueAccount(
        helper: DatabaseHelper,
        db: SQLiteDatabase,
        stationId: Int,
        userId: Long
    ): Account {
        fun isIncome(account: Account): Boolean =
            account.typeText in setOf("income", "revenue", "revenues", "إيراد", "إيرادات") ||
                account.allText.contains("إيراد") || account.allText.contains("revenue")
        fun isService(account: Account): Boolean =
            account.allText.contains("خدم") || account.allText.contains("service")
        fun isDeliveryService(account: Account): Boolean =
            isIncome(account) && isService(account) &&
                (account.allText.contains("توصيل") || account.allText.contains("delivery"))

        val availableAccounts = accounts(db)
        if (availableAccounts.any { isDeliveryService(it) }) {
            return chooseAccount(db, "إيرادات خدمة التوصيل",
                predicate = { isDeliveryService(it) },
                score = { account ->
                    (if (account.allText.contains("خدمة التوصيل") || account.allText.contains("delivery service")) 8 else 0) +
                        (if (account.allText.contains("توصيل") || account.allText.contains("delivery")) 4 else 0)
                })
        }

        val genericServiceAccounts = availableAccounts.filter { isIncome(it) && isService(it) }
        val cols = columns(db, "accounts")
        val treeSupported = cols.containsAll(setOf("id", "account_code", "account_name", "account_type", "parent_account_id", "level"))
        if (treeSupported) {
            val typeClause = "LOWER(COALESCE(account_type,'')) IN ('income','revenue','revenues','إيراد','إيرادات')"
            val activeClause = if ("is_active" in cols) "AND COALESCE(is_active,1)=1" else ""
            val deletedClause = if ("is_deleted" in cols) "AND COALESCE(is_deleted,0)=0" else ""
            val stationClause = if ("station_id" in cols) "AND (COALESCE(station_id,0)=0 OR station_id=?)" else ""
            val levelExpr = "COALESCE(level,1)"
            val arabicNameExpr = if ("account_name_ar" in cols) "COALESCE(account_name_ar,'')" else "''"
            val sql = "SELECT id,COALESCE(account_code,''),$levelExpr,$arabicNameExpr,COALESCE(account_name,'') " +
                "FROM accounts WHERE $typeClause $activeClause $deletedClause AND COALESCE(parent_account_id,0)=0 " +
                "AND $levelExpr<5 $stationClause ORDER BY account_code"
            val roots = ArrayList<JSONObject>()
            db.rawQuery(sql, if ("station_id" in cols) arrayOf(stationId.toString()) else null).use { cursor ->
                while (cursor.moveToNext()) {
                    roots.add(JSONObject().put("id", cursor.getLong(0)).put("code", cursor.getString(1).orEmpty())
                        .put("level", cursor.getInt(2))
                        .put("name", (cursor.getString(3).orEmpty() + " " + cursor.getString(4).orEmpty()).trim()))
                }
            }
            if (roots.isNotEmpty()) {
                fun rootScore(root: JSONObject): Int {
                    val name = root.optString("name").trim().lowercase(Locale.ROOT)
                    val code = root.optString("code").trim()
                    val hasChildren = db.rawQuery("SELECT 1 FROM accounts WHERE parent_account_id=? LIMIT 1",
                        arrayOf(root.optLong("id").toString())).use { it.moveToFirst() }
                    return (if (name in setOf("الإيرادات", "الايرادات", "revenues", "revenue", "income")) 10 else 0) +
                        (if (name.contains("إيراد") || name.contains("revenue") || name.contains("income")) 4 else 0) +
                        (if (code == "4") 3 else 0) + (if (hasChildren) 4 else 0)
                }
                val bestScore = roots.maxOf { rootScore(it) }
                val bestRoots = roots.filter { rootScore(it) == bestScore }
                if (bestRoots.size == 1) {
                    val parent = bestRoots.first()
                    val parentId = parent.optLong("id")
                    val parentCode = parent.optString("code").trim()
                    val level = parent.optInt("level", 1) + 1
                    require(parentId > 0L && parentCode.isNotBlank() && level in 2..5) {
                        "تعذر إنشاء حساب إيرادات خدمة التوصيل بسبب عدم صلاحية الحساب الرئيسي"
                    }
                    val usedCodes = HashSet<String>()
                    db.rawQuery("SELECT COALESCE(account_code,'') FROM accounts", null).use { cursor ->
                        while (cursor.moveToNext()) usedCodes.add(cursor.getString(0).orEmpty())
                    }
                    var sequence = 1
                    var code: String
                    do {
                        code = parentCode.trimEnd('.') + "." + sequence.toString().padStart(2, '0')
                        sequence++
                    } while (usedCodes.contains(code))
                    val payload = JSONObject()
                        .put("id", 0)
                        .put("account_code", code)
                        .put("account_name_ar", "إيرادات خدمة التوصيل")
                        .put("account_name", "Delivery Service Revenue")
                        .put("account_type", "revenue")
                        .put("parent_account_id", parentId)
                        .put("level", level)
                        .put("normal_balance", "credit")
                        .put("opening_balance", 0.0)
                        .put("current_balance", 0.0)
                        .put("is_bank_account", 0)
                        .put("is_cash_account", 0)
                        .put("is_control_account", 0)
                        .put("is_active", 1)
                        .put("remarks", "حساب أنشئ تلقائياً عند ترحيل رسوم خدمة التوصيل؛ لا يغيّر أرصدة الحسابات الأخرى")
                    val createdId = helper.saveChartAccount(payload, userId)
                    check(createdId > 0L) { "تعذر إنشاء حساب إيرادات خدمة التوصيل في شجرة الحسابات" }
                    return accounts(db).firstOrNull { it.id == createdId }
                        ?: throw IllegalStateException("تعذر إعادة قراءة حساب إيرادات خدمة التوصيل من SQLite")
                }
            }
        }
        if (genericServiceAccounts.isNotEmpty()) {
            return chooseAccount(db, "إيرادات الخدمات",
                predicate = { isIncome(it) && isService(it) },
                score = { account ->
                    if (account.allText.contains("إيرادات الخدمات") || account.allText.contains("service revenue")) 5 else 0
                })
        }
        throw IllegalStateException("لا يوجد حساب إيرادات خدمة التوصيل، وتعذر إنشاء حساب فرعي لأن شجرة الحسابات لا تحتوي على حساب إيرادات رئيسياً واضحاً")
    }

    private fun salesRevenueAccount(db: SQLiteDatabase): Account = chooseAccount(
        db, "إيرادات المبيعات",
        predicate = { a ->
            val txt = a.allText
            val income = a.typeText in setOf("income", "revenue", "revenues", "إيراد", "إيرادات") || txt.contains("إيراد") || txt.contains("revenue")
            val sales = txt.contains("مبيعات") || txt.contains("sales")
            income && sales && !txt.contains("مرتجع") && !txt.contains("مردود") && !txt.contains("return") && !txt.contains("خصم")
        },
        score = { a -> (if (a.allText.contains("وقود") || a.allText.contains("fuel")) 4 else 0) + (if (a.allText.contains("مبيعات الوقود") || a.allText.contains("fuel sales")) 4 else 0) }
    )

    private fun driverReceivableAccount(db: SQLiteDatabase): Account {
        val all = accounts(db)
        val direct = all.filter { a ->
            val t = a.allText
            val asset = a.typeText in setOf("asset", "assets", "أصل", "أصول") || t.contains("ذمم") || t.contains("عهد")
            val driver = t.contains("سائق") || t.contains("driver")
            val receivable = t.contains("ذمم") || t.contains("عهد") || t.contains("سلف") || t.contains("advance") || t.contains("receivable")
            asset && driver && receivable
        }
        val fallback = if (direct.isNotEmpty()) direct else all.filter { a ->
            val t = a.allText
            (a.typeText in setOf("asset", "assets", "أصل", "أصول") || t.contains("ذمم") || t.contains("عهد")) &&
                (t.contains("عهد الموظفين") || t.contains("سلف الموظفين") || t.contains("employee advance") || t.contains("employee receivable"))
        }
        require(fallback.isNotEmpty()) { "لا يوجد حساب عهد/ذمم مدينة نشط للسائقين أو الموظفين" }
        val ranked = fallback.sortedByDescending { a -> (if (a.allText.contains("سائق") || a.allText.contains("driver")) 8 else 0) + (if (a.allText.contains("عهد") || a.allText.contains("advance")) 3 else 0) }
        val topScore = (if (ranked.first().allText.contains("سائق") || ranked.first().allText.contains("driver")) 8 else 0) + (if (ranked.first().allText.contains("عهد") || ranked.first().allText.contains("advance")) 3 else 0)
        require(ranked.count { a -> (if (a.allText.contains("سائق") || a.allText.contains("driver")) 8 else 0) + (if (a.allText.contains("عهد") || a.allText.contains("advance")) 3 else 0) == topScore } == 1) {
            "توجد عدة حسابات محتملة لعهد السائقين؛ اربط حساباً واحداً صحيحاً"
        }
        return ranked.first()
    }

    private fun settlementAccount(db: SQLiteDatabase, stationId: Int, paymentMethod: String): Account {
        val method = paymentMethod.trim().lowercase(Locale.ROOT)
        if (method in setOf("credit", "آجل", "credit_sale", "credit_account")) {
            return chooseAccount(
                db, "الذمم المدينة للعملاء",
                predicate = { a ->
                    val t = a.allText
                    val asset = a.typeText in setOf("asset", "assets", "أصل", "أصول") || t.contains("ذمم")
                    asset && (t.contains("ذمم مدينة") || t.contains("حسابات العملاء") || t.contains("العملاء") ||
                        t.contains("المدينون") || t.contains("accounts receivable") || t.contains("customer receivable")) &&
                        !t.contains("مورد") && !t.contains("supplier")
                },
                score = { a -> (if (a.allText.contains("ذمم مدينة") || a.allText.contains("accounts receivable")) 5 else 0) + (if (a.allText.contains("عملاء") || a.allText.contains("customer")) 2 else 0) }
            )
        }
        if (method in setOf("credit_card", "card", "بطاقة", "بطاقات", "pos")) {
            return chooseAccount(
                db, "حساب تسوية البطاقات البنكية",
                predicate = { a ->
                    val t = a.allText
                    val asset = a.typeText in setOf("asset", "assets", "أصل", "أصول") || t.contains("بنك") || t.contains("bank")
                    val cardOrBank = t.contains("بطاقة") || t.contains("بطاقات") ||
                        t.contains("نقاط البيع") || t.contains("pos") || t.contains("bank") ||
                        t.contains("بنك") || t.contains("تسوية البطاقات") || t.contains("card clearing")
                    asset && cardOrBank && !t.contains("ذمم") && !t.contains("عملاء") &&
                        !t.contains("صندوق") && !t.contains("نقدية") && !t.contains("cash on hand")
                },
                score = { a ->
                    (if (a.allText.contains("تسوية البطاقات") || a.allText.contains("card clearing") || a.allText.contains("نقاط البيع")) 6 else 0) +
                    (if (a.allText.contains("بطاقة") || a.allText.contains("بطاقات") || a.allText.contains("card")) 3 else 0) +
                    (if (a.allText.contains("بنك") || a.allText.contains("bank")) 2 else 0)
                }
            )
        }
        val all = accounts(db)
        val mappedCashbox = findMappedCashboxAccount(db, stationId)
        if (mappedCashbox > 0L) all.firstOrNull { it.id == mappedCashbox }?.let { return it }
        val candidates = all.filter { a ->
            val t = a.allText
            val asset = a.typeText in setOf("asset", "assets", "أصل", "أصول") || t.contains("صندوق") || t.contains("نقد")
            asset && (t.contains("صندوق") || t.contains("نقدية") || t.contains("نقد") || t.contains("cash on hand") || t.contains("cash")) &&
                !t.contains("ذمم") && !t.contains("عملاء") && !t.contains("receivable")
        }
        require(candidates.isNotEmpty()) { "لا يوجد حساب نقد/صندوق نشط مرتبط بالمحطة" }
        val ranked = candidates.sortedByDescending { a -> (if (a.allText.contains("رئيسي") || a.allText.contains("main")) 5 else 0) + (if (a.allText.contains("صندوق") || a.allText.contains("cash on hand")) 2 else 0) }
        val score = (if (ranked.first().allText.contains("رئيسي") || ranked.first().allText.contains("main")) 5 else 0) + (if (ranked.first().allText.contains("صندوق") || ranked.first().allText.contains("cash on hand")) 2 else 0)
        require(ranked.count { a -> (if (a.allText.contains("رئيسي") || a.allText.contains("main")) 5 else 0) + (if (a.allText.contains("صندوق") || a.allText.contains("cash on hand")) 2 else 0) == score } == 1) {
            "توجد عدة حسابات نقدية محتملة؛ حدد الصندوق المحاسبي الافتراضي للمحطة"
        }
        return ranked.first()
    }

    private fun findMappedCashboxAccount(db: SQLiteDatabase, stationId: Int): Long {
        if (!tableExists(db, "cashboxes")) return 0L
        val c = columns(db, "cashboxes")
        val accountCol = listOf("account_id", "chart_account_id", "accounting_account_id").firstOrNull { it in c } ?: return 0L
        val stationCol = if ("station_id" in c) "station_id" else return 0L
        val active = if ("is_active" in c) "AND COALESCE(is_active,1)=1" else ""
        val notDeleted = if ("is_deleted" in c) "AND COALESCE(is_deleted,0)=0" else ""
        val defaultOrder = listOf("is_default", "is_primary", "is_main").firstOrNull { it in c }
            ?.let { " ORDER BY COALESCE($it,0) DESC,id ASC" } ?: " ORDER BY id ASC"
        return db.rawQuery(
            "SELECT $accountCol FROM cashboxes WHERE $stationCol=? $active $notDeleted AND COALESCE($accountCol,0)>0 $defaultOrder LIMIT 2",
            arrayOf(stationId.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) 0L else {
                val first = cursor.getLong(0)
                if (cursor.moveToNext() && (c.none { it in setOf("is_default", "is_primary", "is_main") } || cursor.getLong(0) == first)) 0L else first
            }
        }
    }

    private fun createPayrollDeduction(db: SQLiteDatabase, stationId: Int, driverId: Long, amount: Double, deliveryId: Long): Long {
        if (stationId <= 0 || driverId <= 0L || !amount.isFinite() || amount <= 0.0) return 0L
        if (!tableExists(db, "drivers") || !tableExists(db, "employees") || !tableExists(db, "employee_payments")) return 0L

        val driverCols = columns(db, "drivers")
        if ("station_id" !in driverCols || "id" !in driverCols) return 0L
        val employeeCols = columns(db, "employees")
        if (!setOf("id", "station_id").all { it in employeeCols }) return 0L

        // The canonical drivers schema is linked to HR through party_id; it does not
        // define employee_id. Keep support for installations that added an explicit
        // employee_id, but resolve the standard relationship through the shared party.
        val driverSelect = buildList {
            add("id")
            if ("employee_id" in driverCols) add("COALESCE(employee_id,0) AS linked_employee_id")
            if ("party_id" in driverCols) add("COALESCE(party_id,0) AS linked_party_id")
        }
        val driver = db.rawQuery(
            "SELECT ${driverSelect.joinToString(",")} FROM drivers WHERE id=? AND station_id=? " +
                (if ("is_deleted" in driverCols) "AND COALESCE(is_deleted,0)=0 " else "") +
                (if ("deleted_at" in driverCols) "AND deleted_at IS NULL " else "") +
                "LIMIT 1",
            arrayOf(driverId.toString(), stationId.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else {
                var index = 1
                val linkedEmployeeId = if ("employee_id" in driverCols) cursor.getLong(index++) else 0L
                val linkedPartyId = if ("party_id" in driverCols) cursor.getLong(index) else 0L
                linkedEmployeeId to linkedPartyId
            }
        } ?: return 0L

        var employeeId = driver.first
        if (employeeId <= 0L && driver.second > 0L && "party_id" in employeeCols) {
            val employeePredicates = mutableListOf("party_id=?", "station_id=?")
            if ("is_deleted" in employeeCols) employeePredicates += "COALESCE(is_deleted,0)=0"
            if ("deleted_at" in employeeCols) employeePredicates += "deleted_at IS NULL"
            val matches = db.rawQuery(
                "SELECT id FROM employees WHERE ${employeePredicates.joinToString(" AND ")} ORDER BY id LIMIT 2",
                arrayOf(driver.second.toString(), stationId.toString())
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
            }
            // Ambiguous party-to-employee mappings must never create a deduction
            // against an arbitrary employee.
            if (matches.size != 1) return 0L
            employeeId = matches.single()
        }
        if (employeeId <= 0L) return 0L

        val employeePredicates = mutableListOf("id=?", "station_id=?")
        if ("is_deleted" in employeeCols) employeePredicates += "COALESCE(is_deleted,0)=0"
        if ("deleted_at" in employeeCols) employeePredicates += "deleted_at IS NULL"
        val employeeExists = db.rawQuery(
            "SELECT 1 FROM employees WHERE ${employeePredicates.joinToString(" AND ")} LIMIT 1",
            arrayOf(employeeId.toString(), stationId.toString())
        ).use { it.moveToFirst() }
        if (!employeeExists) return 0L

        val payCols = columns(db, "employee_payments")
        if (!setOf("employee_id", "station_id", "amount", "type").all { it in payCols }) return 0L
        val values = ContentValues()
        putIfColumn(db, "employee_payments", values, "uuid", UUID.randomUUID().toString())
        putIfColumn(db, "employee_payments", values, "employee_id", employeeId)
        putIfColumn(db, "employee_payments", values, "station_id", stationId)
        putIfColumn(db, "employee_payments", values, "amount", amount)
        putIfColumn(db, "employee_payments", values, "type", "deduction")
        putIfColumn(db, "employee_payments", values, "status", "pending")
        putIfColumn(db, "employee_payments", values, "is_deleted", 0)
        val memo = "رسوم خدمة التوصيل رقم $deliveryId"
        if ("description" in payCols) putIfColumn(db, "employee_payments", values, "description", memo)
        if ("notes" in payCols) putIfColumn(db, "employee_payments", values, "notes", memo)
        if ("reference" in payCols) putIfColumn(db, "employee_payments", values, "reference", "delivery_fee:$deliveryId")
        return runCatching { db.insertOrThrow("employee_payments", null, values) }.getOrDefault(0L)
    }

    private fun cancelPayrollDeduction(db: SQLiteDatabase, paymentId: Long) {
        if (paymentId <= 0L || !tableExists(db, "employee_payments")) return
        val cols = columns(db, "employee_payments")
        val values = ContentValues()
        if ("is_deleted" in cols) values.put("is_deleted", 1)
        if ("status" in cols) values.put("status", "cancelled")
        if (values.size() > 0) db.update("employee_payments", values, "id=?", arrayOf(paymentId.toString()))
    }
}
