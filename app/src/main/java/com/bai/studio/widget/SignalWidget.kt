package com.bai.studio.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.bai.studio.R
import com.bai.studio.ble.BruceProtocol
import com.bai.studio.ble.BaiBleService
import com.bai.studio.security.SecurityUtils
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Signal Quick-Launch Widget
 *
 * Home screen widget for rapid signal triggering:
 * - Quick access to favorite signals
 * - One-tap transmission
 * - Status indicator
 */
class SignalWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (appWidgetId in appWidgetIds) {
            context.deleteSharedPreferences("widget_$appWidgetId")
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        when (intent.action) {
            ACTION_TRIGGER_SIGNAL -> {
                val presentedToken = intent.getStringExtra(EXTRA_WIDGET_TOKEN)
                if (!verifyWidgetToken(context, presentedToken)) return

                val signalId = intent.getStringExtra(EXTRA_SIGNAL_ID)
                val signalType = intent.getStringExtra(EXTRA_SIGNAL_TYPE)
                if (signalId != null && signalType != null) {
                    val trimmedId = signalId.trim()
                    val safeId = if (trimmedId.startsWith("/")) {
                        runCatching { BruceProtocol.validateStoragePath(trimmedId) }.getOrDefault("")
                    } else {
                        SecurityUtils.sanitizeIdentifier(trimmedId, maxLength = 80, fallback = "")
                    }
                    val safeType = SecurityUtils.sanitizeIdentifier(signalType, maxLength = 40, fallback = "")
                    if (safeId.isNotEmpty() && safeType.isNotEmpty()) {
                        triggerSignal(context, safeId, safeType)
                    }
                }
            }
            ACTION_REFRESH -> {
                val appWidgetManager = AppWidgetManager.getInstance(context)
                val componentName = ComponentName(context, SignalWidget::class.java)
                val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)
                onUpdate(context, appWidgetManager, appWidgetIds)
            }
        }
    }

    private fun triggerSignal(context: Context, signalId: String, signalType: String) {
        BaiBleService.startSignalExecution(context, signalId, signalType)

        // Update widget to show triggered state
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val componentName = ComponentName(context, SignalWidget::class.java)
        val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)
        for (id in appWidgetIds) {
            updateWidgetTriggered(context, appWidgetManager, id, signalId)
        }
    }

    private fun updateWidgetTriggered(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        triggeredSignalId: String
    ) {
        val views = RemoteViews(context.packageName, R.layout.widget_signal)
        val label = triggeredSignalId.substringAfterLast('/').take(24)
        views.setTextViewText(R.id.txt_status, "TX: $label")
        appWidgetManager.partiallyUpdateAppWidget(appWidgetId, views)
    }

    companion object {
        const val ACTION_TRIGGER_SIGNAL = "com.bai.studio.ACTION_TRIGGER_SIGNAL"
        const val ACTION_EXECUTE_SIGNAL = "com.bai.studio.ACTION_EXECUTE_SIGNAL"
        const val ACTION_REFRESH = "com.bai.studio.ACTION_REFRESH_WIDGET"
        const val EXTRA_SIGNAL_ID = "signal_id"
        const val EXTRA_SIGNAL_TYPE = "signal_type"
        private const val EXTRA_WIDGET_TOKEN = "widget_token"
        private const val LEGACY_WIDGET_AUTH_PREFS = "bai_widget_auth"
        private const val REFRESH_REQUEST_CODE_OFFSET = 1_000_000

        private fun getOrCreateWidgetSecret(context: Context): String {
            // Wipe any legacy plaintext widget secret file
            context.deleteSharedPreferences(LEGACY_WIDGET_AUTH_PREFS)
            return com.bai.studio.security.SecurePreferencesManager(context.applicationContext)
                .getOrCreateWidgetSecret()
        }

        private fun verifyWidgetToken(context: Context, presented: String?): Boolean {
            if (presented.isNullOrBlank()) return false
            val expected = com.bai.studio.security.SecurePreferencesManager(context.applicationContext)
                .getWidgetSecret() ?: return false
            return MessageDigest.isEqual(
                expected.toByteArray(Charsets.UTF_8),
                presented.toByteArray(Charsets.UTF_8)
            )
        }

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_signal)
            val widgetSecret = getOrCreateWidgetSecret(context)

            val prefs = context.getSharedPreferences("widget_$appWidgetId", Context.MODE_PRIVATE)
            val savedSignals = loadWidgetSignals(prefs)

            savedSignals.forEachIndexed { index, signal ->
                val buttonId = getButtonId(index)
                if (buttonId != 0 && signal != null) {
                    val intent = Intent(context, SignalWidget::class.java).apply {
                        action = ACTION_TRIGGER_SIGNAL
                        setPackage(context.packageName)
                        putExtra(EXTRA_SIGNAL_ID, signal.id)
                        putExtra(EXTRA_SIGNAL_TYPE, signal.type)
                        putExtra(EXTRA_WIDGET_TOKEN, widgetSecret)
                    }
                    val pendingIntent = PendingIntent.getBroadcast(
                        context,
                        appWidgetId * 10 + index,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(buttonId, pendingIntent)
                    views.setTextViewText(buttonId, signal.name)
                }
            }

            val refreshIntent = Intent(context, SignalWidget::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                REFRESH_REQUEST_CODE_OFFSET + appWidgetId,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_refresh, refreshPending)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun getButtonId(index: Int): Int {
            return when (index) {
                0 -> R.id.btn_signal_1
                1 -> R.id.btn_signal_2
                2 -> R.id.btn_signal_3
                3 -> R.id.btn_signal_4
                else -> 0
            }
        }

        private fun loadWidgetSignals(prefs: android.content.SharedPreferences): List<WidgetSignal?> {
            return (0..3).map { index ->
                val id = prefs.getString("signal_${index}_id", null)
                val name = prefs.getString("signal_${index}_name", null)
                val type = prefs.getString("signal_${index}_type", null)
                if (id != null && name != null && type != null) {
                    WidgetSignal(id, name, type)
                } else {
                    null
                }
            }
        }
    }
}

data class WidgetSignal(
    val id: String,
    val name: String,
    val type: String // "subghz", "ir", "nfc", "rfid"
)
