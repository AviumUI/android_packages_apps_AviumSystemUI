/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.statusbar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.os.Handler
import com.android.systemui.CoreStartable
import com.android.systemui.broadcast.BroadcastDispatcher
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.statusbar.phone.ui.StatusBarIconController
import javax.inject.Inject
import org.avium.systemui.res.R

@SysUISingleton
class AviumNfcStatusBarIconController @Inject constructor(
    private val context: Context,
    private val iconController: StatusBarIconController,
    private val broadcastDispatcher: BroadcastDispatcher,
    @Main private val mainHandler: Handler,
) : CoreStartable {

    private val slotNfc: String =
        context.resources.getString(com.android.internal.R.string.status_bar_nfc)

    private var nfcAdapter: NfcAdapter? = null

    private val intentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) {
                updateNfc()
            }
        }
    }

    override fun start() {
        val filter = IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
        broadcastDispatcher.registerReceiverWithHandler(intentReceiver, filter, mainHandler)

        iconController.setIcon(
            slotNfc,
            R.drawable.stat_sys_nfc,
            context.resources.getString(R.string.status_bar_nfc),
        )
        iconController.setIconVisibility(slotNfc, false)
        updateNfc()
    }

    private fun getAdapter(): NfcAdapter? {
        if (nfcAdapter == null) {
            nfcAdapter = NfcAdapter.getDefaultAdapter(context)
        }
        return nfcAdapter
    }

    private fun updateNfc() {
        iconController.setIconVisibility(slotNfc, getAdapter()?.isEnabled == true)
    }
}
