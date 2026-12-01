package com.aistudio.dieselstationsms.kxmpzq.sms

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aistudio.dieselstationsms.kxmpzq.startup.DatabaseInitializationCoordinator
import com.aistudio.dieselstationsms.kxmpzq.MainActivity
import com.aistudio.dieselstationsms.kxmpzq.utils.PhoneUtils
import java.util.concurrent.TimeUnit

/**
 * Periodically queues one SMS reminder before maturity, on the due date, or for an overdue balance.
 *
 * The station is passed from the authenticated user session; the worker never
 * scans or sends across station boundaries. The database's eligible flag and
 * the outbox dedupe key jointly prevent repeat reminders for the same due date.
 */
class DebtDueReminderWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val stationId = inputData.getInt(KEY_STATION_ID, 0)
        val userId = inputData.getLong(KEY_USER_ID, 0L)
        if (stationId <= 0 || userId <= 0L) return Result.success()

        return try {
            val db = DatabaseInitializationCoordinator.awaitDatabase(applicationContext)
            val automaticRemindersEnabled = db.getSetting("debt_due_auto_sms_enabled") == "1"
            if (!automaticRemindersEnabled) {
                cancelDueReminderNotification(stationId)
                return Result.success()
            }
            val smsEnabled = db.getSetting("sms_send_enabled") != "0"
            val smsPermissionGranted = applicationContext.checkSelfPermission(Manifest.permission.SEND_SMS) ==
                PackageManager.PERMISSION_GRANTED
            val smsDispatchAllowed = automaticRemindersEnabled && smsEnabled && smsPermissionGranted

            // Use the same trusted due-date source consumed by debt screens and reports. The same
            // date calculation is used by the customer-debt screen and the UI banner.
            DebtDueDateRepository.ensureSchema(db)
            val preDueDays = DebtDueDateRepository.reminderLeadDays(db)
            val dueRows = DebtDueDateRepository.getDueSoonDebtReminders(db, stationId, preDueDays)
            val overdueRows = DebtDueDateRepository.getOverdueReminderCandidates(db, stationId)
            val customersInDueWindow = (0 until dueRows.length())
                .mapNotNull { dueRows.optJSONObject(it)?.optLong("customer_party_id", 0L) }
                .filter { it > 0L }
                .toSet()
            val candidates = mutableListOf<org.json.JSONObject>()
            for (index in 0 until dueRows.length()) {
                val row = dueRows.optJSONObject(index) ?: continue
                val daysRemaining = row.optInt("days_remaining", Int.MAX_VALUE)
                if (daysRemaining in 0..preDueDays) candidates += row
            }
            for (index in 0 until overdueRows.length()) {
                val row = overdueRows.optJSONObject(index) ?: continue
                val customerId = row.optLong("customer_party_id", 0L)
                // One message per customer/cycle: a nearer due-window reminder takes precedence
                // over an older overdue cohort, avoiding contradictory SMS messages.
                if (customerId > 0L && customerId !in customersInDueWindow) candidates += row
            }
            // Local alerts do not require a phone number or SMS transport permission.
            val localReminderRows = candidates.filter { row ->
                row.optDouble("total_outstanding", 0.0) > 0.0 &&
                    row.optString("nearest_due_date").isNotBlank()
            }
            val localEligibleCount = localReminderRows.size
            val localReminderNames = localReminderRows.map {
                it.optString("customer_name").trim().ifBlank { "عميل" }
            }.distinct()

            var queuedCount = 0
            var overdueQueuedCount = 0
            var preDueQueuedCount = 0
            val remindedNames = mutableListOf<String>()
            for (row in candidates) {
                val daysRemaining = row.optInt("days_remaining", Int.MAX_VALUE)
                if (daysRemaining > preDueDays) continue
                if (!row.optBoolean("eligible", false)) continue

                val customerId = row.optLong("customer_party_id", 0L)
                val transactionId = row.optLong("transaction_id", 0L)
                val balance = row.optDouble("total_outstanding", 0.0)
                val phone = PhoneUtils.normalize(row.optString("phone"))
                val dueDate = row.optString("nearest_due_date").trim()
                if (customerId <= 0L || transactionId <= 0L || balance <= 0.0 ||
                    phone == null || dueDate.isBlank()
                ) continue
                // Keep the durable reminder when SEND_SMS is unavailable. The atomic
                // transaction queues it for later retry; only an explicit SMS opt-out
                // should suppress persistence entirely.
                if (!automaticRemindersEnabled || !smsEnabled) continue

                // A reminder already recorded on the due date is enough; a reminder
                // from yesterday must not suppress the actual due-date notification.
                if (row.optString("last_reminder_at").take(10) == dueDate) continue

                val dueAmount = row.optDouble("due_soon_amount", balance)
                val balanceText = formatAmount(balance)
                val dueAmountText = formatAmount(dueAmount)
                val customerName = row.optString("customer_name").trim().ifBlank { "عميلنا الكريم" }
                val overdueDays = (-daysRemaining).coerceAtLeast(0)
                val reminderStage = row.optString("reminder_stage", "catch_up")
                val message = when {
                    daysRemaining < 0 && reminderStage == "first" ->
                        "السلام عليكم $customerName، نحيطكم علماً بتأخر سداد الفاتورة المستحقة عليكم عشرة أيام. " +
                            "نرجو التكرم بالسداد، وشكراً لتعاونكم."
                    daysRemaining < 0 && reminderStage == "second" ->
                        "السلام عليكم $customerName، هذا تذكير من الدرجة الثانية بتأخر سداد الفاتورة المستحقة عليكم عشرين يوماً. " +
                            "يرجى التسديد ما لم سيتم اللجوء إلى رفع دعوى قضائية ضدكم."
                    daysRemaining < 0 && reminderStage == "third" ->
                        "السلام عليكم $customerName، إنذار أخير: تأخر سداد الفاتورة المستحقة عليكم خمسة وعشرون يوماً. " +
                            "نمنحكم ثلاثة أيام مهلة أخيرة لتسديد ما عليكم، ما لم سنطلبكم للنيابة."
                    daysRemaining < 0 ->
                        "مرحباً $customerName، نذكّركم بأن موعد استحقاق الدين ($dueDate) قد مضى منذ $overdueDays يوم. " +
                            "المبلغ المتأخر $dueAmountText ر. ي، وإجمالي الرصيد القائم $balanceText ر. ي. شاكرين تعاونكم."
                    daysRemaining > 0 ->
                        "مرحباً $customerName، نذكّركم بأنه يتبقى $daysRemaining يوم على موعد استحقاق الدين ($dueDate). " +
                            "المبلغ المستحق بتاريخ $dueDate $dueAmountText ر. ي، وإجمالي الرصيد القائم $balanceText ر. ي. شاكرين تعاونكم."
                    else ->
                        "مرحباً $customerName، نذكّركم بأن موعد استحقاق الدين هو اليوم ($dueDate). " +
                            "المبلغ المستحق اليوم $dueAmountText ر. ي، وإجمالي الرصيد القائم $balanceText ر. ي. شاكرين تعاونكم."
                }

                val eventId = row.optString("event_id").trim().ifBlank {
                    "debt-reminder:$stationId:$customerId:$dueDate"
                }
                val dedupeBase = "$eventId:$phone"
                val alreadyQueued = db.readableDatabase.rawQuery(
                    """SELECT 1 FROM sms_outbox WHERE event_id=? AND recipient=?
                       AND UPPER(COALESCE(status,'')) NOT IN ('CANCELLED','CANCELED','FAILED') LIMIT 1""",
                    arrayOf(eventId, phone)
                ).use { it.moveToFirst() }
                if (alreadyQueued) continue

                var newReminder = false
                var dedupeKey = dedupeBase
                val outcome = SmsOutboxAtomicTransaction.execute(
                    db = db,
                    context = applicationContext,
                    persist = {
                        val duplicate = db.readableDatabase.rawQuery(
                            """SELECT 1 FROM sms_outbox WHERE event_id=? AND recipient=?
                               AND UPPER(COALESCE(status,'')) NOT IN ('CANCELLED','CANCELED','FAILED') LIMIT 1""",
                            arrayOf(eventId, phone)
                        ).use { it.moveToFirst() }
                        if (duplicate) return@execute 0L
                        val priorRows = db.readableDatabase.rawQuery(
                            "SELECT COUNT(*) FROM sms_outbox WHERE dedupe_key=? OR dedupe_key LIKE ?",
                            arrayOf(dedupeBase, "$dedupeBase:retry:%")
                        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
                        dedupeKey = if (priorRows == 0) dedupeBase else "$dedupeBase:retry:$priorRows"
                        newReminder = true
                        db.recordQueuedDebtReminder(
                            customerId, transactionId, phone, message,
                            createdBy = userId, daysBeforeDue = daysRemaining.coerceAtLeast(0)
                        )
                    },
                    notificationFactory = {
                        if (!newReminder) null else SmsOutboxAtomicTransaction.NotificationDraft(
                            recipient = phone,
                            body = SmsMessageNormalizer.normalizeForSms(message),
                            eventId = eventId,
                            businessEntityId = "party:$customerId",
                            dedupeKey = dedupeKey,
                            priority = SmsBudgetManager.Priority.HIGH
                        )
                    }
                )
                if (outcome.queuedMessageId != null) {
                    DebtDueDateRepository.recordReminderInteraction(
                        db.writableDatabase, stationId, eventId, customerId, dueDate, "queued", "auto"
                    )
                    queuedCount++
                    if (daysRemaining < 0) overdueQueuedCount++
                    if (daysRemaining > 0) preDueQueuedCount++
                    if (customerName !in remindedNames) remindedNames += customerName
                }
            }

            if (queuedCount > 0 || SmsOutboxRepository.hasPending(db)) {
                SmsOutboxWorker.schedule(applicationContext)
            }
            // Reminder notifications are presented only by the in-app screens.
            // The automatic SMS worker must remain silent, including after queueing SMS.
            // This also clears legacy Android notifications left by earlier app versions.
            cancelDueReminderNotification(stationId)
            Result.success()
        } catch (exception: Exception) {
            Result.retry()
        }
    }

    private fun postDueReminderNotification(
        stationId: Int,
        count: Int,
        names: List<String>,
        overdueCount: Int,
        preDueCount: Int,
        smsEnabled: Boolean,
        smsPermissionGranted: Boolean
    ) {
        try {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "debt_due_reminders"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(channelId, "تذكيرات الديون المستحقة", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "إشعارات داخلية عند تجهيز رسائل تذكير الديون المستحقة"
                    }
                )
            }
            val openApp = PendingIntent.getActivity(
                applicationContext,
                notificationId(stationId),
                Intent(applicationContext, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra("open_screen", "تذكيرات الديون")
                },
                PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            )
            val detail = names.take(3).joinToString("، ")
            val smsDispatchAllowed = smsEnabled && smsPermissionGranted
            val notification = Notification.Builder(applicationContext, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(if (smsDispatchAllowed) "تذكيرات الديون المستحقة" else "تنبيه ديون مستحقة")
                .setContentText(
                    (if (smsDispatchAllowed) "تم تجهيز $count تذكير دين" else "يوجد $count دين يحتاج متابعة") +
                        if (detail.isBlank()) "" else ": $detail"
                )
                .setStyle(Notification.BigTextStyle().bigText(
                    when {
                        smsDispatchAllowed ->
                            "تمت إضافة $count رسالة إلى طابور SMS: $preDueCount قبل تاريخ الاستحقاق، والباقي لمستحقات اليوم أو ديون متأخرة ($overdueCount). ستُرسل وفق إعدادات الرسائل وأذونات الجهاز."
                        !smsEnabled ->
                            "إرسال SMS معطّل من الإعدادات؛ لم تُرسل أي رسالة. هذا إشعار محلي لمتابعة الديون المستحقة."
                        else ->
                            "لم تُرسل رسائل SMS لأن التطبيق لا يملك صلاحية الإرسال. تم إبقاء التذكير محلياً حتى تُمنح الصلاحية."
                    }
                ))
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .build()
            manager.notify(notificationId(stationId), notification)
        } catch (_: SecurityException) {
            // Notification permission is optional; the durable SMS outbox still works.
        } catch (_: Exception) {
            // Never fail/retry the debt SMS batch solely because the UI notification failed.
        }
    }

    private fun cancelDueReminderNotification(stationId: Int) {
        runCatching {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(notificationId(stationId))
        }
    }

    private fun formatAmount(value: Double): String = if (value % 1.0 == 0.0) {
        value.toLong().toString()
    } else {
        String.format(java.util.Locale.US, "%,.2f", value)
    }

    companion object {
        private const val KEY_STATION_ID = "debt_reminder_station_id"
        private const val KEY_USER_ID = "debt_reminder_user_id"
        private const val WORK_PREFIX = "debt-due-sms-reminders-station-"
        private fun notificationId(stationId: Int): Int = 0xD3B7 + (stationId and 0x0FFF)

        /** WorkManager persists this schedule across process death and device restarts. */
        fun cancel(context: Context, stationId: Int) {
            if (stationId <= 0) return
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(WORK_PREFIX + stationId)
        }

        fun schedule(context: Context, stationId: Int, userId: Long) {
            if (stationId <= 0 || userId <= 0L) return
            val request = PeriodicWorkRequestBuilder<DebtDueReminderWorker>(
                15, TimeUnit.MINUTES
            ).setInputData(
                Data.Builder()
                    .putInt(KEY_STATION_ID, stationId)
                    .putLong(KEY_USER_ID, userId)
                    .build()
            ).build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_PREFIX + stationId,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
