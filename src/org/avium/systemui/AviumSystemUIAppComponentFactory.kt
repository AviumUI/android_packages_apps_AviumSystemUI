/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui

import android.content.Context
import com.android.systemui.SystemUIAppComponentFactoryBase
import com.android.systemui.SystemUIInitializer

class AviumSystemUIAppComponentFactory : SystemUIAppComponentFactoryBase() {
    override fun createSystemUIInitializer(context: Context): SystemUIInitializer {
        return AviumSystemUIInitializer(context)
    }
}
