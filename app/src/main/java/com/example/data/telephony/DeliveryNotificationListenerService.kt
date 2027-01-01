package com.example.data.telephony

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Strictly opt-in NotificationListenerService for the Delivery Push-Alert Hook.
 * Records ONLY the app label & timestamp (never reads notification body, OTPs, or personal text)
 * when Swiggy, Zomato, Amazon, Flipkart, or Blinkit sends a delivery notification.
 * EchoCallScreeningService reads this timestamp to tag incoming unknown calls within 30 minutes
 * as `delivery_context`.
 */
class DeliveryNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        val appLabel = DELIVERY_PACKAGES[pkg] ?: return
        ScreeningRulesBridge.recordDeliveryAlert(
            context = applicationContext,
            appLabel = appLabel,
            nowMs = System.currentTimeMillis()
        )
    }

    companion object {
        val DELIVERY_PACKAGES: Map<String, String> = mapOf(
            "in.swiggy.android" to "Swiggy",
            "com.application.zomato" to "Zomato",
            "in.amazon.mShop.android.shopping" to "Amazon",
            "com.flipkart.android" to "Flipkart",
            "com.grofers.customerapp" to "Blinkit"
        )
    }
}
