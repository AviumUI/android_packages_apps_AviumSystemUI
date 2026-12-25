/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.usb.di

import android.app.Activity
import dagger.Binds
import dagger.Module
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap
import org.avium.systemui.usb.UsbFunctionActivity

@Module
abstract class AviumActivityBinder {
    @Binds
    @IntoMap
    @ClassKey(UsbFunctionActivity::class)
    abstract fun bindUsbFunctionActivity(activity: UsbFunctionActivity): Activity
}
