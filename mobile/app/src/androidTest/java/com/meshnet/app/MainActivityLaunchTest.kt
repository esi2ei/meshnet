package com.meshnet.app

import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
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
    fun devnetTransferIsRejectedWhenOptionalOnlineIntegrationsAreDisabled() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            scenario.onActivity { activity ->
                val bridge = activity.MeshNetBridge()
                val originalValue = org.json.JSONObject(bridge.getRuntimeStatus())
                    .getBoolean("onlineIntegrationsEnabled")
                try {
                    bridge.setOnlineIntegrationsEnabled(false)
                    assertFalse(
                        "A Devnet transfer must not start without explicit online-integration consent",
                        bridge.sendSolanaDevnetTransfer("11111111111111111111111111111111", "0.01")
                    )
                    assertEquals(
                        "A rejected request must not leave the wallet operation marked busy",
                        false,
                        org.json.JSONObject(bridge.getRuntimeStatus()).getBoolean("walletBusy")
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
    fun systemBackReturnsFromSettingsToHomeWithoutFinishingActivity() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val homeSelected = java.util.concurrent.atomic.AtomicReference<String?>()
        val completed = java.util.concurrent.CountDownLatch(1)
        try {
            scenario.onActivity { activity ->
                val content = activity.findViewById<ViewGroup>(android.R.id.content)
                val dashboard = (0 until content.childCount)
                    .mapNotNull { content.getChildAt(it) as? WebView }
                    .firstOrNull()
                assertNotNull("Bundled dashboard must be available for Back navigation", dashboard)
                val view = dashboard ?: return@onActivity
                val deadline = android.os.SystemClock.uptimeMillis() + 5_000L
                lateinit var selectSettings: Runnable
                selectSettings = Runnable {
                    view.evaluateJavascript(
                        "(function(){const b=document.querySelector('button[aria-label^=\\\"Settings.\\"]');if(!b||!window.MeshNetUI?.onSystemBackPressed)return false;b.click();return true;})()"
                    ) { ready ->
                        if (ready == "true") {
                            view.postDelayed({
                                activity.onBackPressed()
                                view.postDelayed({
                                    view.evaluateJavascript(
                                        "document.querySelector('button[aria-label^=\\\"Home.\\"]')?.getAttribute('aria-pressed')"
                                    ) { value ->
                                        homeSelected.set(value)
                                        completed.countDown()
                                    }
                                }, 250)
                            }, 150)
                        } else if (android.os.SystemClock.uptimeMillis() < deadline) {
                            view.postDelayed(selectSettings, 100)
                        } else {
                            homeSelected.set("dashboard_not_ready")
                            completed.countDown()
                        }
                    }
                }
                view.post(selectSettings)
            }
            assertTrue(
                "System Back should return the dashboard from Settings to Home",
                completed.await(7, java.util.concurrent.TimeUnit.SECONDS)
            )
            assertEquals("\\"true\\"", homeSelected.get())
            scenario.onActivity { activity ->
                assertFalse("Back from Settings must not finish the launcher Activity", activity.isFinishing)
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
