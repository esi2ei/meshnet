package com.meshnet.app

import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityLaunchTest {
    @Test
    fun nativeRuntimeStatusAndOnlineSettingStayInSync() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            scenario.onActivity { activity ->
                val bridge = activity.MeshNetBridge()
                val before = org.json.JSONObject(bridge.getRuntimeStatus())
                val group = before.getJSONObject("groupCapabilityStatus")

                listOf(
                    "optedIn",
                    "activeMemberCount",
                    "v7ReadyCount",
                    "v6OnlyCount",
                    "expiredCount",
                    "unknownCount"
                ).forEach { field ->
                    assertTrue("Disconnected/connected group status must expose $field", group.has(field))
                }

                val originalValue = before.getBoolean("onlineIntegrationsEnabled")
                try {
                    bridge.setOnlineIntegrationsEnabled(!originalValue)
                    val updated = org.json.JSONObject(bridge.getRuntimeStatus())
                    assertEquals(
                        "The native preference write must be reflected in the next runtime snapshot",
                        !originalValue,
                        updated.getBoolean("onlineIntegrationsEnabled")
                    )
                } finally {
                    bridge.setOnlineIntegrationsEnabled(originalValue)
                }
            }
        } finally {
            scenario.close()
        }
    }

    @Test
    fun launchesActivityWithBundledDashboardAndKeepsNativeHostAlive() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            scenario.onActivity { activity ->
                val content = activity.findViewById<ViewGroup>(android.R.id.content)
                assertTrue("MainActivity should install a content view", content.childCount > 0)

                val dashboard = (0 until content.childCount)
                    .mapNotNull { content.getChildAt(it) as? WebView }
                    .firstOrNull()
                assertNotNull("MainActivity should host the bundled dashboard in WebView", dashboard)
                assertEquals(
                    "https://appassets.androidplatform.net/assets/web/index.html",
                    dashboard?.url
                )
                assertTrue("The Activity must remain alive after dashboard setup", !activity.isFinishing)
            }
        } finally {
            scenario.close()
        }
    }
}
