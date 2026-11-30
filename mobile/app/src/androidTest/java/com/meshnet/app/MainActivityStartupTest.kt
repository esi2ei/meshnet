package com.meshnet.app

import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainActivityStartupTest {
    @Test
    fun launcherShowsBundledDashboardWithoutFinishingImmediately() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertFalse("MainActivity must remain open after launch", activity.isFinishing)
                val content = activity.findViewById<ViewGroup>(android.R.id.content)
                assertNotNull("Android content root must be present", content)
                assertTrue("The launcher must attach a WebView to the screen", content.childCount > 0)
                assertTrue(
                    "The visible launcher surface must be the bundled local dashboard",
                    content.getChildAt(0) is WebView
                )
            }
        }
    }
}
