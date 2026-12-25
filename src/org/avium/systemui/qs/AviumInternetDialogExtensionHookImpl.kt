/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.qs

import android.sysprop.TelephonyProperties
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.android.settingslib.Utils
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.hooks.InternetDialogExtensionHook
import com.android.systemui.res.R as SysuiR
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import org.avium.systemui.res.R

@SysUISingleton
class AviumInternetDialogExtensionHookImpl @Inject constructor() : InternetDialogExtensionHook {

    override fun createSession(): InternetDialogExtensionHook.Session = FivegSession()

    private class FivegSession : InternetDialogExtensionHook.Session {
        private val telephonyLock = Any()
        private val isFivegSupported: Boolean = checkFivegSupported()

        private var baseTelephonyManager: TelephonyManager? = null
        private var cachedSubId: Int = SubscriptionManager.INVALID_SUBSCRIPTION_ID
        private var subTelephonyManager: TelephonyManager? = null
        private var uiExecutor: Executor? = null
        private var bgExecutor: Executor? = null

        private var fivegLayout: LinearLayout? = null
        private var fivegIcon: ImageView? = null
        private var fivegTitleText: TextView? = null
        private var fivegToggleDivider: View? = null
        private var fivegToggle: Switch? = null

        private val queryGeneration = AtomicInteger(0)
        @Volatile private var attached = false
        @Volatile private var updatingToggle = false
        private var lastShowFiveg = false
        private var lastIsAirplaneMode = false

        override fun attach(
            dialogView: View,
            telephonyManager: TelephonyManager?,
            subId: Int,
            uiExecutor: Executor,
            bgExecutor: Executor,
        ) {
            this.baseTelephonyManager = telephonyManager
            this.cachedSubId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
            this.subTelephonyManager = null
            updateSubId(subId)
            this.uiExecutor = uiExecutor
            this.bgExecutor = bgExecutor

            fivegLayout = dialogView.findViewById(R.id.fiveg_layout)
            fivegIcon = dialogView.findViewById(R.id.fiveg_icon)
            fivegTitleText = dialogView.findViewById(R.id.fiveg_title)
            fivegToggleDivider = dialogView.findViewById(R.id.fiveg_toggle_divider)
            fivegToggle = dialogView.findViewById(R.id.fiveg_toggle)

            attached = true

            fivegToggle?.setOnClickListener {
                val toggle = fivegToggle ?: return@setOnClickListener
                val enabled = toggle.isChecked
                toggle.isEnabled = false
                updatingToggle = true
                val generation = queryGeneration.incrementAndGet()
                val tm = getTelephonyManagerForCurrentSub()
                val bg = this.bgExecutor
                val ui = this.uiExecutor
                bg?.execute {
                    var persistedEnabled = enabled
                    try {
                        synchronized(telephonyLock) {
                            setFivegEnabled(tm, enabled)
                            // The telephony USER policy is the persisted source of truth. Read it
                            // back even if the modem does not emit a service-state change
                            // immediately.
                            persistedEnabled = isFivegEnabled(tm)
                        }
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "Unable to change 5G network preference", e)
                        synchronized(telephonyLock) {
                            persistedEnabled = isFivegEnabled(tm)
                        }
                    } finally {
                        updatingToggle = false
                        ui?.execute {
                            if (attached && queryGeneration.get() == generation) {
                                fivegToggle?.isChecked = persistedEnabled
                                fivegToggle?.isEnabled = lastShowFiveg && !lastIsAirplaneMode
                            }
                        }
                    }
                }
            }
        }

        override fun bindMobileState(
            hasMobileData: Boolean,
            isMobileDataEnabled: Boolean,
            isConnected: Boolean,
            subId: Int,
            isAirplaneMode: Boolean,
        ) {
            if (!attached) return
            updateSubId(subId)

            val showFiveg = isFivegSupported && hasMobileData
            lastShowFiveg = showFiveg
            lastIsAirplaneMode = isAirplaneMode

            fivegLayout?.visibility = if (showFiveg) View.VISIBLE else View.GONE
            if (!showFiveg) {
                queryGeneration.incrementAndGet()
                fivegToggle?.isChecked = false
                fivegToggle?.isEnabled = false
                return
            }

            if (updatingToggle) {
                fivegToggle?.isEnabled = false
                return
            }

            val generation = queryGeneration.incrementAndGet()
            val tm = getTelephonyManagerForCurrentSub()
            val bg = bgExecutor
            val ui = uiExecutor
            bg?.execute {
                val enabled = synchronized(telephonyLock) { isFivegEnabled(tm) }
                ui?.execute {
                    if (attached && !updatingToggle && queryGeneration.get() == generation) {
                        fivegToggle?.isChecked = enabled
                        fivegToggle?.isEnabled = lastShowFiveg && !lastIsAirplaneMode
                    }
                }
            }
        }

        override fun updateMobileConnectedVisual(isConnected: Boolean) {
            if (!attached) return
            val icon = fivegIcon
            val title = fivegTitleText
            val ctx = icon?.context ?: title?.context ?: return
            icon?.drawable?.setTint(
                if (isConnected) {
                    ctx.getColor(SysuiR.color.connected_network_primary_color)
                } else {
                    Utils.getColorAttrDefaultColor(ctx, android.R.attr.textColorTertiary)
                }
            )
            title?.setTextAppearance(
                if (isConnected) {
                    SysuiR.style.TextAppearance_InternetDialog_Active
                } else {
                    SysuiR.style.TextAppearance_InternetDialog
                }
            )
        }

        override fun detach() {
            queryGeneration.incrementAndGet()
            attached = false
            updatingToggle = false
            fivegToggle?.setOnClickListener(null)
            fivegToggle?.setOnCheckedChangeListener(null)
            fivegLayout = null
            fivegIcon = null
            fivegTitleText = null
            fivegToggleDivider = null
            fivegToggle = null
            synchronized(telephonyLock) {
                baseTelephonyManager = null
                subTelephonyManager = null
                cachedSubId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
            }
            uiExecutor = null
            bgExecutor = null
        }

        private fun updateSubId(subId: Int) {
            synchronized(telephonyLock) {
                if (subId != cachedSubId) {
                    queryGeneration.incrementAndGet()
                    cachedSubId = subId
                    subTelephonyManager =
                        if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                            baseTelephonyManager?.createForSubscriptionId(subId)
                        } else {
                            baseTelephonyManager
                        }
                }
            }
        }

        private fun getTelephonyManagerForCurrentSub(): TelephonyManager? =
            synchronized(telephonyLock) { subTelephonyManager ?: baseTelephonyManager }
    }

    companion object {
        private const val TAG = "AviumInternetDialogExt"

        private fun checkFivegSupported(): Boolean =
            TelephonyProperties.default_network().any { it > 22 }

        private fun isFivegEnabled(tm: TelephonyManager?): Boolean {
            if (tm == null) return false
            val allowed =
                tm.getAllowedNetworkTypesForReason(
                    TelephonyManager.ALLOWED_NETWORK_TYPES_REASON_USER
                )
            return (allowed and TelephonyManager.NETWORK_TYPE_BITMASK_NR) != 0L
        }

        private fun setFivegEnabled(tm: TelephonyManager?, enabled: Boolean) {
            if (tm == null) return
            var newType =
                tm.getAllowedNetworkTypesForReason(
                    TelephonyManager.ALLOWED_NETWORK_TYPES_REASON_USER
                )
            newType =
                if (enabled) {
                    newType or TelephonyManager.NETWORK_TYPE_BITMASK_NR
                } else {
                    newType and TelephonyManager.NETWORK_TYPE_BITMASK_NR.inv()
                }
            tm.setAllowedNetworkTypesForReason(
                TelephonyManager.ALLOWED_NETWORK_TYPES_REASON_USER,
                newType,
            )
        }
    }
}
