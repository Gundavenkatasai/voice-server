package com.example.data.telephony

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * Helper for checking and requesting Android's ROLE_CALL_SCREENING (Caller ID & Spam Role)
 * and the optional NotificationListenerService permission for delivery push alerts.
 *
 * EchoAssist intentionally does NOT request the default phone/dialer role so it runs
 * cleanly alongside the user's built-in dialer (Infinix / Google / Samsung Dialer).
 */
object CallRoleHelper {
    fun isCallScreeningSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    fun isCallScreeningRoleHeld(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
        return roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
            roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
    }

    fun createRequestRoleIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val roleManager = context.getSystemService(RoleManager::class.java) ?: return null
        if (!roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) return null
        if (roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) return null
        return roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val expected = ComponentName(context, DeliveryNotificationListenerService::class.java)
            .flattenToString()
        return enabled.split(":").any { entry ->
            entry.equals(expected, ignoreCase = true) ||
                entry.contains("${context.packageName}/.data.telephony.DeliveryNotificationListenerService") ||
                entry.contains("${context.packageName}/${DeliveryNotificationListenerService::class.java.name}")
        }
    }

    fun createNotificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun canDrawOverlays(context: Context): Boolean =
        Settings.canDrawOverlays(context)

    fun hasAnswerPhoneCallsPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.ANSWER_PHONE_CALLS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun createOverlayPermissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            android.net.Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
