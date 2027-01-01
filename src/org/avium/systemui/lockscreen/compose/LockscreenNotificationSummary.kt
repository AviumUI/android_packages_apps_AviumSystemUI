/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.lockscreen.compose

import android.app.Notification
import android.graphics.drawable.Icon
import androidx.compose.runtime.Immutable
import com.android.systemui.notifications.data.model.ActiveNotificationModel
import com.android.systemui.statusbar.NotificationLockscreenUserManager
import com.android.systemui.statusbar.notification.collection.notifcollection.CommonNotifCollection

/**
 * Lightweight, leak-free snapshot of a single lockscreen notification for the compact bottom deck.
 * Holds no Context, View, or NotificationEntry references.
 */
@Immutable
data class LockscreenNotificationPreviewItem(
    val key: String,
    val appName: String,
    val title: String,
    val text: String,
    val isRedacted: Boolean,
    val icon: Icon?,
    val whenTime: Long,
)

/**
 * Aggregated lockscreen notification summary powering Plan B's stacked compact bottom deck.
 */
@Immutable
data class LockscreenNotificationSummary(
    val totalCount: Int = 0,
    val visibleItems: List<LockscreenNotificationPreviewItem> = emptyList(),
    val hasRedactedContent: Boolean = false,
) {
    companion object {
        val EMPTY = LockscreenNotificationSummary()
    }
}

private const val MAX_STACKED_PREVIEW_ITEMS = 3
private const val MAX_PREVIEW_CHARS = 96

/**
 * Builds a privacy-safe [LockscreenNotificationSummary] from live active notifications.
 *
 * Strictly enforces AOSP's lockscreen visibility and redaction policies (including public-mode
 * sensitive redaction and OTP redaction) using fail-closed defaults.
 */
internal fun buildLockscreenNotificationSummary(
    models: List<ActiveNotificationModel>,
    notifCollection: CommonNotifCollection,
    lockscreenUserManager: NotificationLockscreenUserManager,
    redactedTextFallback: String,
    hiddenByLockscreenSetting: Boolean,
): LockscreenNotificationSummary {
    if (hiddenByLockscreenSetting || !lockscreenUserManager.shouldShowLockscreenNotifications()) {
        return LockscreenNotificationSummary.EMPTY
    }

    val eligible =
        models.filter { model ->
            !model.isRowDismissed && !model.isAmbient && !model.isGroupSummary
        }
    if (eligible.isEmpty()) {
        return LockscreenNotificationSummary.EMPTY
    }

    val previewItems = ArrayList<LockscreenNotificationPreviewItem>(MAX_STACKED_PREVIEW_ITEMS)
    var anyRedacted = false

    for (model in eligible) {
        if (previewItems.size >= MAX_STACKED_PREVIEW_ITEMS) break
        val entry = notifCollection.getEntry(model.key)
        val redactionType =
            if (entry != null) {
                lockscreenUserManager.getRedactionType(entry)
            } else if (lockscreenUserManager.isAnyProfilePublicMode()) {
                NotificationLockscreenUserManager.REDACTION_TYPE_PUBLIC
            } else {
                NotificationLockscreenUserManager.REDACTION_TYPE_NONE
            }
        val isRedacted = redactionType != NotificationLockscreenUserManager.REDACTION_TYPE_NONE
        if (isRedacted) {
            anyRedacted = true
        }

        val appLabel = model.appName.trim().take(MAX_PREVIEW_CHARS)
        val title: String
        val body: String
        if (isRedacted) {
            title = appLabel
            body = redactedTextFallback
        } else {
            val extras = entry?.sbn?.notification?.extras
            val rawTitle =
                extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
                    ?: extras?.getCharSequence(Notification.EXTRA_TITLE)
                    ?: model.briefContent?.title
            val rawText =
                extras?.getCharSequence(Notification.EXTRA_TEXT)
                    ?: extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
                    ?: extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)
                    ?: model.briefContent?.text
            val cleanTitle = rawTitle?.toString()?.trim().orEmpty().take(MAX_PREVIEW_CHARS)
            val cleanText = rawText?.toString()?.trim().orEmpty().take(MAX_PREVIEW_CHARS)
            title = if (cleanTitle.isNotEmpty()) cleanTitle else appLabel
            body = cleanText
        }

        previewItems.add(
            LockscreenNotificationPreviewItem(
                key = model.key,
                appName = appLabel,
                title = title,
                text = body,
                isRedacted = isRedacted,
                icon = model.statusBarIcon ?: model.shelfIcon ?: model.aodIcon,
                whenTime = model.whenTime,
            )
        )
    }

    return LockscreenNotificationSummary(
        totalCount = eligible.size,
        visibleItems = previewItems,
        hasRedactedContent = anyRedacted,
    )
}
