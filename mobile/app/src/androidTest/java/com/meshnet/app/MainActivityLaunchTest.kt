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
        val dashboardRef = java.util.concurrent.atomic.AtomicReference<WebView>()
        try {
            scenario.onActivity { activity ->
                val content = activity.findViewById<ViewGroup>(android.R.id.content)
                val dashboard = (0 until content.childCount)
                    .mapNotNull { content.getChildAt(it) as? WebView }
                    .firstOrNull()
                assertNotNull("Bundled dashboard must be available for Back navigation", dashboard)
                dashboard?.let(dashboardRef::set)
            }
            val dashboard = requireNotNull(dashboardRef.get())
            val deadline = android.os.SystemClock.uptimeMillis() + 60_000L

            var moreOpened = false
            while (!moreOpened && android.os.SystemClock.uptimeMillis() < deadline) {
                moreOpened = evaluateDashboard(
                    dashboard,
                    """(function(){const b=document.querySelector('button[aria-controls="meshnet-more-menu"]');if(!b||!window.MeshNetUI?.onSystemBackPressed)return false;b.click();return true;})()"""
                ) == "true"
                if (!moreOpened) Thread.sleep(150)
            }
            assertTrue("The redesigned navigation must expose the More menu and Back callback", moreOpened)

            scenario.onActivity { it.onBackPressed() }
            var moreDismissedAndFocused = false
            while (!moreDismissedAndFocused && android.os.SystemClock.uptimeMillis() < deadline) {
                moreDismissedAndFocused = evaluateDashboard(
                    dashboard,
                    """(function(){const b=document.querySelector('button[aria-controls="meshnet-more-menu"]');return !!b&&!document.querySelector('#meshnet-more-menu')&&document.activeElement===b;})()"""
                ) == "true"
                if (!moreDismissedAndFocused) Thread.sleep(100)
            }
            assertTrue("Android Back must dismiss More and return focus to its toggle", moreDismissedAndFocused)

            moreOpened = false
            while (!moreOpened && android.os.SystemClock.uptimeMillis() < deadline) {
                moreOpened = evaluateDashboard(
                    dashboard,
                    """(function(){const b=document.querySelector('button[aria-controls="meshnet-more-menu"]');if(!b)return false;b.click();return true;})()"""
                ) == "true"
                if (!moreOpened) Thread.sleep(100)
            }
            assertTrue("The More menu must reopen after Android Back dismisses it", moreOpened)

            var settingsClicked = false
            while (!settingsClicked && android.os.SystemClock.uptimeMillis() < deadline) {
                settingsClicked = evaluateDashboard(
                    dashboard,
                    """(function(){const menu=document.querySelector('#meshnet-more-menu');const b=Array.from(menu?.querySelectorAll('button') ?? []).find(item=>item.textContent?.includes('Settings'));if(!b)return false;b.click();return true;})()"""
                ) == "true"
                if (!settingsClicked) Thread.sleep(150)
            }
            assertTrue("Settings must remain reachable from the More menu", settingsClicked)

            var settingsSelected = false
            while (!settingsSelected && android.os.SystemClock.uptimeMillis() < deadline) {
                settingsSelected = evaluateDashboard(
                    dashboard,
                    """(function(){const b=document.querySelector('button[aria-controls="meshnet-more-menu"]');return !!b&&b.getAttribute('aria-current')==="page"&&(b.getAttribute('aria-label')||'').includes('Settings')&&document.activeElement===b;})()"""
                ) == "true"
                if (!settingsSelected) Thread.sleep(100)
            }
            assertTrue("The More navigation control must announce Settings as the current section", settingsSelected)

            scenario.onActivity { it.onBackPressed() }

            var homeSelected = false
            while (!homeSelected && android.os.SystemClock.uptimeMillis() < deadline) {
                homeSelected = evaluateDashboard(
                    dashboard,
                    """document.querySelector('.mn-nav-item[aria-current="page"]')?.textContent?.trim() === "Home""""
                ) == "true"
                if (!homeSelected) Thread.sleep(100)
            }
            assertTrue("System Back should return the dashboard from Settings to Home", homeSelected)
            scenario.onActivity { activity ->
                assertFalse("Back from Settings must not finish the launcher Activity", activity.isFinishing)
            }
        } finally {
            scenario.close()
        }
    }

    private fun evaluateDashboard(webView: WebView, script: String): String? {
        val result = java.util.concurrent.atomic.AtomicReference<String?>()
        val completed = java.util.concurrent.CountDownLatch(1)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView.evaluateJavascript(script) { value ->
                result.set(value)
                completed.countDown()
            }
        }
        check(completed.await(30, java.util.concurrent.TimeUnit.SECONDS)) {
            "Bundled dashboard JavaScript did not respond within 30 seconds to an instrumentation query"
        }
        return result.get()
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
