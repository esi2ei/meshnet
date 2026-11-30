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
