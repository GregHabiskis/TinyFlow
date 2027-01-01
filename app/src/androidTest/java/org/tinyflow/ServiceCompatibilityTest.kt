// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceCompatibilityTest {
    @Test fun persistentServicesAreEnabledOnlyOnAndroid13AndLater() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        // Use component names so the test never loads the API 33 accessibility class on older devices.
        for (name in listOf("BubbleService", "MicService")) {
            val component = ComponentName(app, "org.tinyflow.$name")
            @Suppress("DEPRECATION")
            val service = app.packageManager.getServiceInfo(component, PackageManager.MATCH_DISABLED_COMPONENTS)
            assertEquals(name, Build.VERSION.SDK_INT >= 33, service.enabled)
        }
    }
}
