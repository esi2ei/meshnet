package com.meshnet.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.media.MediaRecorder
import android.media.MediaPlayer
import android.net.Uri
import android.net.VpnService
import java.io.File
import java.io.ByteArrayOutputStream
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.solana.mobilewalletadapter.clientlib.scenario.LocalAssociationIntentCreator
import com.solana.mobilewalletadapter.clientlib.scenario.LocalAssociationScenario
import com.solana.mobilewalletadapter.clientlib.scenario.Scenario
import com.solana.mobilewalletadapter.common.ProtocolContract
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var keyInput: EditText
    private lateinit var messageInput: EditText
    private lateinit var wifiAddress: EditText
    @Volatile private var meshService: MeshForegroundService? = null
    private var webView: WebView? = null
    private var dashboardRecoveryAttempts = 0
    private val recentEvents = ArrayList<String>()
    private val appPreferences by lazy {
        getSharedPreferences("meshnet_app_settings", MODE_PRIVATE)
    }
    private var bound = false
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var isRecording = false
    private var voiceButton: Button? = null
    private var liveVoiceButton: Button? = null
    private var joinVoiceButton: Button? = null
    private var joinVoiceAfterPermission = false
    private var voicePlayer: MediaPlayer? = null
    private lateinit var walletStatus: TextView
    private lateinit var transferStatus: TextView
    private lateinit var receivedFileAccess: MeshFileTransfer
    private var pendingExportFileName: String? = null
    private var pendingExportUri: Uri? = null
    @Volatile private var pendingIdentityExport: ByteArray? = null
    @Volatile private var pendingMembershipBackupExport: ByteArray? = null
    @Volatile private var pendingMembershipBackupImportPassphrase: CharArray? = null
    @Volatile private var pendingPrivatePublishRecipientNodeId: String? = null
    private lateinit var walletAuthStore: MeshWalletAuthorizationStore
    private lateinit var offlineWalletStore: MeshOfflineWalletStore
    @Volatile private var walletScenario: LocalAssociationScenario? = null
    @Volatile private var walletBusy = false
    @Volatile private var walletAuthToken: String? = null
    @Volatile private var walletAddress: String? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            meshService = (binder as? MeshForegroundService.LocalBinder)?.service()
            meshService?.setListener(::append)
            status.text = if (meshService?.isRunning() == true) "Local mesh session running" else "Service connected · mesh stopped"
            append("Connected to MeshNet foreground service")
            publishRuntimeStatus()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            meshService?.setListener(null)
            meshService = null
            append("MeshNet service disconnected")
            publishRuntimeStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        walletAuthStore = MeshWalletAuthorizationStore(applicationContext)
        offlineWalletStore = MeshOfflineWalletStore(applicationContext)
        receivedFileAccess = MeshFileTransfer(
            context = applicationContext,
            sendMessage = { false },
            onEvent = ::append
        )
        try {
            render()
        } catch (error: Exception) {
            android.util.Log.e("MainActivity", "Unable to create the local dashboard", error)
            showDashboardRecoveryFallback("The dashboard could not start. Check Android System WebView and try again.")
        }
        runCatching { walletAuthStore.load() }
            .onSuccess { saved ->
                if (saved != null) {
                    walletAuthToken = saved.authToken
                    walletAddress = saved.address
                    walletStatus.text = "Authorized · Devnet · ${saved.address}"
                }
            }
            .onFailure {
                walletStatus.text = "Stored wallet authorization unavailable · reconnect required"
                append("Stored wallet authorization could not be decrypted: ${it.message}")
            }
    }

    override fun onStart() {
        super.onStart()
        bound = runCatching {
            bindService(Intent(this, MeshForegroundService::class.java), connection, 0)
        }.onFailure { error ->
            android.util.Log.e("MainActivity", "Unable to bind MeshNet service", error)
            append("Native service unavailable: ${error.message ?: "binding failed"}")
        }.getOrDefault(false)
        if (!bound) append("Native device controls are unavailable until the service reconnects")
    }

    private fun render() {
        // Keep the existing native actions behind a narrow, local-only JavaScript bridge.
        // The dashboard itself is compiled into APK assets and never loaded from a remote host.
        status = TextView(this)
        log = TextView(this)
        walletStatus = TextView(this)
        transferStatus = TextView(this)
        keyInput = EditText(this).apply { inputType = 0x00000081 }
        messageInput = EditText(this)
        wifiAddress = EditText(this)

        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain("appassets.androidplatform.net")
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        val localWebView = WebView(this).apply {
            setBackgroundColor(android.graphics.Color.rgb(10, 11, 13))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            isVerticalScrollBarEnabled = true
            overScrollMode = android.view.View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addJavascriptInterface(MeshNetBridge(), "MeshNetNative")
            webViewClient = object : WebViewClient() {
                private fun isBundledAsset(url: Uri): Boolean =
                    url.scheme == "https" &&
                        url.host == "appassets.androidplatform.net" &&
                        url.path?.startsWith("/assets/web/") == true

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest
                ): android.webkit.WebResourceResponse? =
                    assetLoader.shouldInterceptRequest(request.url)

                @Suppress("DEPRECATION")
                override fun shouldInterceptRequest(
                    view: WebView?,
                    url: String?
                ): android.webkit.WebResourceResponse? {
                    val requestUrl = url ?: return null
                    return assetLoader.shouldInterceptRequest(Uri.parse(requestUrl))
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest
                ): Boolean = !isBundledAsset(request.url)

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
                    url == null || !isBundledAsset(Uri.parse(url))

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    // Reset the consecutive-failure budget only after the current bundled
                    // dashboard really loads; successful recovery must restore future retries.
                    if (view === webView && url == DASHBOARD_URL) dashboardRecoveryAttempts = 0
                    publishRuntimeStatus()
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: android.webkit.WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        recoverDashboard(view, "The local dashboard could not load (${error?.description ?: "unknown WebView error"}). Tap Retry to reopen it.")
                    }
                }

                override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    val reason = if (detail.didCrash()) {
                        "The dashboard renderer stopped unexpectedly. MeshNet is restoring the screen."
                    } else {
                        "Android reclaimed the dashboard renderer. MeshNet is restoring the screen."
                    }
                    android.util.Log.e("MainActivity", reason)
                    recoverDashboard(view, reason)
                    return true
                }
            }
        }
        webView = localWebView
        localWebView.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val safeInsets = insets.getInsets(
                    WindowInsets.Type.systemBars() or
                        WindowInsets.Type.displayCutout() or
                        WindowInsets.Type.ime()
                )
                view.setPadding(safeInsets.left, safeInsets.top, safeInsets.right, safeInsets.bottom)
            } else {
                view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(localWebView)
        localWebView.loadUrl(DASHBOARD_URL)
    }

    /** Rebuilds the bundled dashboard without terminating the native Android activity. */
    private fun recoverDashboard(failedView: WebView?, reason: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread { recoverDashboard(failedView, reason) }
            return
        }
        if (failedView != null) {
            runCatching { failedView.stopLoading() }
            runCatching { failedView.removeJavascriptInterface("MeshNetNative") }
            (failedView.parent as? ViewGroup)?.removeView(failedView)
            runCatching { failedView.destroy() }
            if (webView === failedView) webView = null
        }
        if (isFinishing || isDestroyed) return
        if (dashboardRecoveryAttempts < MAX_DASHBOARD_RECOVERIES) {
            dashboardRecoveryAttempts += 1
            try {
                render()
                append(reason)
            } catch (error: Exception) {
                android.util.Log.e("MainActivity", "Dashboard recovery failed", error)
                showDashboardRecoveryFallback("The dashboard could not be restored. Check Android System WebView and try again.")
            }
        } else {
            showDashboardRecoveryFallback(reason)
        }
    }

    private fun showDashboardRecoveryFallback(message: String) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            setBackgroundColor(android.graphics.Color.rgb(10, 21, 32))
        }
        val heading = TextView(this).apply {
            text = "MeshNet dashboard is unavailable"
            textSize = 20f
            setTextColor(android.graphics.Color.WHITE)
        }
        val detail = TextView(this).apply {
            text = "$message\nYour locally stored data has not been intentionally cleared."
            textSize = 14f
            setTextColor(android.graphics.Color.LTGRAY)
            setPadding(0, 16, 0, 24)
        }
        val retry = Button(this).apply {
            text = "Retry dashboard"
            setOnClickListener {
                dashboardRecoveryAttempts = 0
                try {
                    render()
                    append("Dashboard restart requested")
                } catch (error: Exception) {
                    android.util.Log.e("MainActivity", "Manual dashboard retry failed", error)
                    showDashboardRecoveryFallback("The dashboard is still unavailable. Check Android System WebView.")
                }
            }
        }
        val settings = Button(this).apply {
            text = "Open Android app settings"
            setOnClickListener {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    })
                }.onFailure { toast(it.message ?: "Could not open Android app settings") }
            }
        }
        container.addView(heading)
        container.addView(detail)
        container.addView(retry)
        container.addView(settings)
        setContentView(container)
    }

    private fun startOfflineVpnService() {
        if (VpnService.prepare(this) != null) {
            toast("Android VPN permission is required before starting the offline IP network")
            return
        }
        val intent = Intent(this, MeshVpnService::class.java).apply {
            action = MeshVpnService.ACTION_START
            putExtra(MeshVpnService.EXTRA_USER_CONSENTED, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun runtimeStatusJson(): String {
        val events = JSONArray()
        synchronized(recentEvents) {
            recentEvents.takeLast(12).forEach { events.put(it) }
        }
        val peers = meshService?.connectedPeersJson() ?: JSONArray()
        val routes = meshService?.observedRoutesJson() ?: JSONArray()
        val localNodeId = meshService?.localNodeIdValue()
        val offlineNodeIp = meshService?.offlineNodeIpValue()
        val offlinePortalUrl = meshService?.offlinePortalUrlValue()
        val outgoingTransfers = JSONArray()
        runCatching {
            offlineWalletStore.outgoingHistory().takeLast(8).forEach { transfer ->
                outgoingTransfers.put(
                    JSONObject()
                        .put("id", transfer.id)
                        .put("recipient", transfer.recipient)
                        .put("amountMinor", transfer.amountMinor)
                        .put("createdAt", transfer.createdAt)
                        .put("status", transfer.status)
                )
            }
        }
        val receivedReceipts = JSONArray()
        runCatching {
            offlineWalletStore.history().takeLast(8).forEach { receipt ->
                receivedReceipts.put(
                    JSONObject()
                        .put("id", receipt.id)
                        .put("sender", receipt.sender)
                        .put("amountMinor", receipt.amountMinor)
                        .put("createdAt", receipt.createdAt)
                        .put("asset", receipt.asset)
                )
            }
        }
        return JSONObject()
            .put("native", true)
            .put("platform", "android")
            .put("running", meshService?.isRunning() == true)
            .put("onlineIntegrationsEnabled", appPreferences.getBoolean(KEY_ONLINE_INTEGRATIONS, false))
            .put("walletBusy", walletBusy)
            .put("walletAddress", walletAddress ?: JSONObject.NULL)
            .put("offlineWalletAddress", runCatching { offlineWalletStore.address() }.getOrNull() ?: JSONObject.NULL)
            .put("offlineWalletTransfers", outgoingTransfers)
            .put("offlineWalletReceipts", receivedReceipts)
            .put("offlineWalletBudget", runCatching {
                val budget = offlineWalletStore.budgetStatus()
                JSONObject()
                    .put("enabled", budget.enabled)
                    .put("dailyCap", budget.dailyCap)
                    .put("spentToday", budget.spentToday)
                    .put("remaining", budget.remaining)
                    .put("alertPercent", budget.alertPercent)
                    .put("alertDue", budget.alertDue)
                    .put("day", budget.day)
                    .put("clockRollbackDetected", budget.clockRollbackDetected)
            }.getOrElse {
                JSONObject().put("enabled", false).put("dailyCap", 0).put("spentToday", 0)
                    .put("remaining", 0).put("alertPercent", 80).put("alertDue", false)
                    .put("day", "").put("clockRollbackDetected", true)
                    .put("error", it.message ?: "budget unavailable")
            })
            .put("offlineLibrary", meshService?.offlineLibraryJson() ?: JSONArray())
            .put("privateFileRecipients", meshService?.privateFileRecipientsJson() ?: JSONArray())
            .put("offlineNetworkRunning", offlineNodeIp != null)
            .put("offlineNodeIp", offlineNodeIp ?: JSONObject.NULL)
            .put("offlinePortalUrl", offlinePortalUrl ?: JSONObject.NULL)
            .put("recentEvents", events)
            .put("connectedPeers", peers)
            .put("observedRoutes", routes)
            .put("groupCapabilityStatus", meshService?.groupCapabilityStatusJson() ?: JSONObject()
                .put("active", false).put("optedIn", false).put("dataTransfersEnabled", false)
                .put("activeMemberCount", 0).put("v7ReadyCount", 0).put("v6OnlyCount", 0)
                .put("expiredCount", 0).put("unknownCount", 0).put("members", JSONArray()))
            .put("groupDeliveryProgressStatus", meshService?.groupDeliveryProgressStatusJson() ?: JSONObject()
                .put("available", false).put("reason", "service_unavailable").put("rows", JSONArray()))
            .put("groupPolicyJournalStatus", meshService?.groupPolicyJournalStatusJson() ?: JSONObject()
                .put("available", false).put("reason", "service_unavailable").put("rows", JSONArray()))
            .put("groupPolicyTally", meshService?.groupPolicyTallyJson() ?: JSONObject()
                .put("available", false).put("reason", "service_unavailable").put("proposals", JSONArray()))
            .put("groupPolicyFeatures", meshService?.groupPolicyFeaturesJson() ?: JSONObject()
                .put("available", false).put("reason", "service_unavailable"))
            .put("authoritativeGovernance", meshService?.controlPlaneGovernanceStatusJson() ?: JSONObject()
                .put("available", false).put("reason", "service_unavailable").put("proposals", JSONArray()))
            .put("internetGatewayStatus", meshService?.internetGatewayStatusJson() ?: JSONObject()
                .put("available", false).put("reason", "service_unavailable").put("credentialsExpired", true))
            .put("settlementLookup", meshService?.settlementLookupStatusJson() ?: JSONObject()
                .put("available", false).put("reason", "service_unavailable").put("busy", false))
            .put("overlayTrafficStatus", meshService?.overlayTrafficStatusJson() ?: JSONObject()
                .put("available", false).put("reason", "service_unavailable").put("billable", false).put("rows", JSONArray()))
            .put("e2eeStatus", meshService?.e2eeStatusJson() ?: JSONObject()
                .put("configured", false).put("enabled", false).put("state", "DISABLED")
                .put("detail", "Mesh service is not connected"))
            .put("e2eeInbox", meshService?.e2eeInboxJson() ?: JSONArray())
            .put("e2eeOwnedMessages", meshService?.ownedE2eeGroupMessagesJson() ?: JSONArray())
            .put("globalBridgeStatus", meshService?.globalBridgeStatusJson() ?: JSONObject()
                .put("optedIn", false).put("enabled", false).put("ready", false)
                .put("pendingCount", 0).put("detail", "Mesh service is not connected"))
            .put("localNodeId", localNodeId ?: JSONObject.NULL)
            .toString()
    }

    /** Returns a complete safe snapshot if an optional status provider fails. */
    private fun runtimeStatusUnavailableJson(): String = JSONObject()
        .put("native", true).put("platform", "android").put("running", false)
        .put("onlineIntegrationsEnabled", runCatching { appPreferences.getBoolean(KEY_ONLINE_INTEGRATIONS, false) }.getOrDefault(false))
        .put("walletBusy", false).put("walletAddress", walletAddress ?: JSONObject.NULL)
        .put("offlineWalletAddress", JSONObject.NULL).put("offlineWalletTransfers", JSONArray()).put("offlineWalletReceipts", JSONArray())
        .put("offlineWalletBudget", JSONObject().put("enabled", false).put("dailyCap", 0).put("spentToday", 0).put("remaining", 0)
            .put("alertPercent", 80).put("alertDue", false).put("day", "").put("clockRollbackDetected", false))
        .put("offlineLibrary", JSONArray()).put("privateFileRecipients", JSONArray())
        .put("offlineNetworkRunning", false).put("offlineNodeIp", JSONObject.NULL).put("offlinePortalUrl", JSONObject.NULL)
        .put("groupCapabilityStatus", JSONObject().put("active", false).put("optedIn", false).put("dataTransfersEnabled", false)
            .put("activeMemberCount", 0).put("v7ReadyCount", 0).put("v6OnlyCount", 0).put("expiredCount", 0).put("unknownCount", 0)
            .put("members", JSONArray()))
        .put("groupDeliveryProgressStatus", JSONObject().put("available", false).put("reason", "status_unavailable").put("rows", JSONArray()))
        .put("groupPolicyJournalStatus", JSONObject().put("available", false).put("reason", "status_unavailable").put("rows", JSONArray()))
        .put("groupPolicyTally", JSONObject().put("available", false).put("reason", "status_unavailable").put("proposals", JSONArray()))
        .put("groupPolicyFeatures", JSONObject().put("available", false).put("reason", "status_unavailable"))
        .put("authoritativeGovernance", JSONObject().put("available", false).put("reason", "status_unavailable").put("proposals", JSONArray()))
        .put("internetGatewayStatus", JSONObject().put("available", false).put("reason", "status_unavailable").put("credentialsExpired", true))
        .put("settlementLookup", JSONObject().put("available", false).put("reason", "status_unavailable").put("busy", false))
        .put("overlayTrafficStatus", JSONObject().put("available", false).put("reason", "status_unavailable").put("billable", false).put("rows", JSONArray()))
        .put("e2eeStatus", JSONObject().put("configured", false).put("enabled", false).put("state", "DISABLED").put("detail", "Runtime status is temporarily unavailable"))
        .put("e2eeInbox", JSONArray()).put("e2eeOwnedMessages", JSONArray())
        .put("globalBridgeStatus", JSONObject().put("optedIn", false).put("enabled", false).put("ready", false).put("pendingCount", 0).put("detail", "Runtime status is temporarily unavailable"))
        .put("localNodeId", JSONObject.NULL).put("connectedPeers", JSONArray()).put("observedRoutes", JSONArray())
        .put("recentEvents", JSONArray().put("Runtime status is temporarily unavailable; check Activity after reconnecting"))
        .toString()

    private fun publishRuntimeStatus(message: String? = null) {
        val view = webView ?: return
        // Native callbacks can arrive while a database, Keystore or radio provider is
        // recovering. A status-provider exception must never escape a WebView callback
        // and terminate the host Activity; publish a complete unavailable snapshot instead.
        val status = runCatching { JSONObject(runtimeStatusJson()) }
            .onFailure { android.util.Log.e("MainActivity", "Runtime status event snapshot failed", it) }
            .getOrElse { JSONObject(runtimeStatusUnavailableJson()) }
        val event = JSONObject()
            .put("message", message ?: JSONObject.NULL)
            .put("status", status)
        val script = "window.MeshNetUI&&window.MeshNetUI.onNativeEvent($event)"
        view.post { runCatching { view.evaluateJavascript(script, null) } }
    }

    private fun <T> runOnMainBlocking(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return runCatching(block).getOrNull()
        val result = AtomicReference<Any?>(null)
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        val dispatchState = java.util.concurrent.atomic.AtomicInteger(0)
        val latch = CountDownLatch(1)
        runOnUiThread {
            // State 0 is queued, 1 is executing, 2 is complete and 3 is cancelled.
            // A timed-out caller can cancel only a callback that has not started yet.
            if (!dispatchState.compareAndSet(0, 1)) {
                latch.countDown()
                return@runOnUiThread
            }
            try {
                result.set(block())
            } catch (_: Exception) {
                failed.set(true)
            } finally {
                dispatchState.set(2)
                latch.countDown()
            }
        }
        if (!latch.await(5, TimeUnit.SECONDS)) {
            if (dispatchState.compareAndSet(0, 3)) return null
            // The UI operation has already begun. Wait for its actual result instead of
            // reporting a false rejection while the privileged action is still running.
            latch.await()
        }
        if (failed.get()) return null
        @Suppress("UNCHECKED_CAST")
        return result.get() as? T
    }

    inner class MeshNetBridge {
        @JavascriptInterface
        fun getRuntimeStatus(): String = try {
            runtimeStatusJson()
        } catch (error: Exception) {
            android.util.Log.e("MeshNetBridge", "Runtime status snapshot failed", error)
            runtimeStatusUnavailableJson()
        }

        /** A WebView call can request, but cannot silently authorize, a privileged native operation. */
        private fun requireNativeConfirmation(
            title: String,
            message: String,
            action: () -> Unit
        ): String {
            runOnUiThread {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(title)
                    .setMessage(message)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Confirm") { _, _ ->
                        Thread({
                            runCatching { action() }.onFailure { error ->
                                runOnUiThread { toast(error.message ?: "The requested operation failed") }
                            }
                        }, "meshnet-native-confirmed-operation").apply {
                            isDaemon = true
                            start()
                        }
                    }
                    .show()
            }
            return JSONObject().put("pendingConfirmation", true)
                .put("confirmed", false).toString()
        }

        @JavascriptInterface
        fun startMesh(passphrase: String?) {
            runOnUiThread {
                keyInput.setText(passphrase.orEmpty())
                requestAndStart()
            }
        }

        @JavascriptInterface
        fun stopMesh() {
            runOnUiThread {
                startService(Intent(this@MainActivity, MeshForegroundService::class.java).apply {
                    action = MeshForegroundService.ACTION_STOP
                })
                append("Mesh stop requested")
            }
        }

        @JavascriptInterface
        fun sendDirectMessage(destinationNodeId: String, message: String): Boolean {
            val service = meshService ?: return false
            return try {
                val status = service.e2eeStatusJson()
                val accepted = if (status.optBoolean("enabled")) {
                    service.sendE2eeDirectMessage(destinationNodeId.trim(), message)
                } else {
                    runOnMainBlocking { service.sendDirectMessage(destinationNodeId.trim(), message) } == true
                }
                append(if (accepted) "Directed message accepted into protected encrypted outbox" else "Directed message was not accepted")
                accepted
            } catch (error: Exception) {
                append(error.message ?: "Unable to queue directed message")
                false
            }
        }

        @JavascriptInterface
        fun configureE2eeControlPlane(baseUrl: String): Boolean = runCatching {
            meshService?.configureE2eeControlPlane(baseUrl) == true
        }.onFailure { append(it.message ?: "Could not configure E2EE control plane") }.getOrDefault(false)

        @JavascriptInterface
        fun listGroupManagerRecords(): String = runCatching {
            meshService?.groupManagerRecordsJson()?.toString() ?: JSONObject().put("available", false).put("managers", JSONArray()).toString()
        }.onFailure { append(it.message ?: "Unable to load manager registry") }
            .getOrElse { JSONObject().put("available", false).put("reason", it.message ?: "manager_registry_unavailable").put("managers", JSONArray()).toString() }

        @JavascriptInterface
        fun transitionGroupManager(targetManagerId: String, expectedGeneration: Long, action: String, replacementManagerId: String?): String = runCatching {
            meshService?.transitionGroupManager(targetManagerId, expectedGeneration, action, replacementManagerId)?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.onFailure { append(it.message ?: "Manager authority transition failed") }
            .getOrElse { JSONObject().put("ok", false).put("reason", it.message ?: "manager_transition_failed").toString() }

        @JavascriptInterface
        fun listAuthoritativeGroupMembers(): String = runCatching {
            meshService?.authoritativeGroupMembersJson()?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.onFailure { append(it.message ?: "Unable to load signed group member registry") }
            .getOrElse { JSONObject().put("available", false).put("isOwner", false)
                .put("reason", it.message ?: "member_registry_unavailable").put("members", JSONArray()).toString() }

        @JavascriptInterface
        fun addAuthoritativeGroupMember(deviceId: String, role: String): String = runCatching {
            meshService?.addAuthoritativeGroupMember(deviceId, role)?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.onFailure { append(it.message ?: "Owner membership approval failed") }
            .getOrElse { JSONObject().put("ok", false).put("reason", it.message ?: "member_add_failed").toString() }

        @JavascriptInterface
        fun revokeAuthoritativeGroupMember(deviceId: String): String = runCatching {
            meshService?.revokeAuthoritativeGroupMember(deviceId)?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.onFailure { append(it.message ?: "Owner membership revocation failed") }
            .getOrElse { JSONObject().put("ok", false).put("reason", it.message ?: "member_revoke_failed").toString() }

        @JavascriptInterface
        fun sybilReadiness(): String = runCatching {
            meshService?.sybilReadinessJson()?.toString() ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("available", false).put("eligible", false).put("reason", it.message ?: "sybil_check_failed").toString() }

        @JavascriptInterface
        fun createDeviceRecoveryCode(): String = requireNativeConfirmation(
            "Create one-time recovery code",
            "Create a single-use device recovery code that expires in 24 hours? It will be displayed once. Save it somewhere private."
        ) {
            val recovery = meshService?.createDeviceRecoveryCode()
                ?: throw IllegalStateException("Mesh service is not connected")
            val code = recovery.optString("code")
            runOnUiThread {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Your one-time recovery code")
                    .setMessage(code + "\n\nSave this code now. MeshNet cannot show it again.")
                    .setNeutralButton("Copy code") { _, _ ->
                        getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("MeshNet recovery code", code))
                        toast("Recovery code copied")
                    }
                    .setPositiveButton("I saved it", null)
                    .setCancelable(false)
                    .show()
            }
        }

        @JavascriptInterface
        fun redeemDeviceRecoveryCode(controlPlaneBaseUrl: String, recoveryId: String, code: String): String =
            requireNativeConfirmation(
                "Redeem device recovery code",
                "Register this phone under the recovery owner? Existing group memberships will not be restored automatically."
            ) {
                val result = meshService?.redeemDeviceRecoveryCode(controlPlaneBaseUrl, recoveryId, code)
                    ?: throw IllegalStateException("Mesh service is not connected")
                runOnUiThread { append("Device recovery completed; group membership must be approved again") }
            }

        @JavascriptInterface
        fun listOwnedDevices(): String = runCatching {
            meshService?.listOwnedDevicesJson()?.toString() ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("devices", JSONArray()).put("reason", it.message ?: "owned_device_list_failed").toString() }

        @JavascriptInterface
        fun approveOwnedDevice(deviceId: String, fingerprint: String): String = requireNativeConfirmation(
            "Link another device",
            "Approve device " + deviceId + " under this owner identity? Verify the SHA-256 fingerprint before confirming: " + fingerprint
        ) {
            val result = meshService?.approveOwnedDevice(deviceId, fingerprint)
                ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread { append("Owner-linked device approved: " + deviceId + " · generation " + result.optLong("generation")) }
        }

        @JavascriptInterface
        fun revokeOwnedDevice(deviceId: String): String = requireNativeConfirmation(
            "Revoke linked device",
            "Globally revoke device " + deviceId + "? Its group memberships will be removed and signed revocation notices queued for peers. This cannot be undone."
        ) {
            val result = meshService?.revokeOwnedDevice(deviceId)
                ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread { append("Global device revocation committed: " + result.optString("eventId")) }
        }

        @JavascriptInterface
        fun pendingDeviceRevocations(): String = runCatching {
            meshService?.pendingDeviceRevocationsJson()?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("available", false).put("events", JSONArray()).put("reason", it.message ?: "revocation_sync_failed").toString() }

        @JavascriptInterface
        fun acknowledgeDeviceRevocation(eventId: String): String = runCatching {
            meshService?.acknowledgeDeviceRevocation(eventId)?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("ok", false).put("reason", it.message ?: "revocation_ack_failed").toString() }

        @JavascriptInterface
        fun ownedDeviceRevocations(): String = runCatching {
            meshService?.ownedDeviceRevocationsJson()?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("available", false).put("events", JSONArray()).put("reason", it.message ?: "owned_revocation_status_failed").toString() }

        @JavascriptInterface
        fun createSignedRelayOffer(maxBytes: Long, legalPolicyVersion: String): String = requireNativeConfirmation(
            "Publish relay service offer",
            "Authorize this device to offer up to " + maxBytes + " bytes under policy " + legalPolicyVersion + " for one hour?"
        ) {
            val result = meshService?.createSignedRelayOffer(maxBytes, legalPolicyVersion)
                ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread { append("Signed relay offer created: " + result.optString("offerId")) }
        }

        @JavascriptInterface
        fun listRelayOffers(): String = runCatching {
            meshService?.relayOffersJson()?.toString() ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("offers", JSONArray()).put("reason", it.message ?: "relay_offer_list_failed").toString() }

        @JavascriptInterface
        fun withdrawSignedRelayOffer(offerId: String): String = requireNativeConfirmation(
            "Withdraw relay consent",
            "Withdraw the signed consent for relay offer " + offerId + "? New allocations will be blocked."
        ) {
            val result = meshService?.withdrawSignedRelayOffer(offerId)
                ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread { append("Relay consent withdrawn: " + offerId + " · " + result.optString("state")) }
        }

        @JavascriptInterface
        fun publishSignedGatewayCapacity(quotaBytes: Long): String = requireNativeConfirmation(
            "Publish gateway capacity",
            "Publish a ten-minute capacity lease for " + quotaBytes + " bytes? This reserves capacity but does not start a gateway data-plane worker."
        ) {
            val result = meshService?.publishSignedGatewayCapacity(quotaBytes)
                ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread { append("Signed gateway capacity published: " + result.optLong("quotaBytes") + " bytes") }
        }

        @JavascriptInterface
        fun listGatewayCapacities(): String = runCatching {
            meshService?.gatewayCapacitiesJson()?.toString() ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("capacities", JSONArray()).put("reason", it.message ?: "gateway_capacity_list_failed").toString() }

        @JavascriptInterface
        fun allocateSignedGatewayCapacity(transferId: String, totalBytes: Long): String = requireNativeConfirmation(
            "Reserve gateway capacity",
            "Reserve " + totalBytes + " bytes across the active signed gateway pool for transfer " + transferId + "?"
        ) {
            val result = meshService?.allocateSignedGatewayCapacity(transferId, totalBytes)
                ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread {
                append("Gateway bytes reserved: " + result.optLong("totalBytes") +
                    " · data-plane configured: " + result.optBoolean("dataPlaneConfigured"))
            }
        }

        @JavascriptInterface
        fun recordBilateralSettlementConsent(
            orderId: String, buyerDeviceId: String, providerDeviceId: String, amountBaseUnits: Long, evidenceHash: String
        ): String = requireNativeConfirmation(
            "Sign settlement consent",
            "Sign consent for order " + orderId + " and amount " + amountBaseUnits +
                "? This is not proof of payment; chain finality is still required."
        ) {
            val result = meshService?.recordBilateralSettlementConsent(
                orderId, buyerDeviceId, providerDeviceId, amountBaseUnits, evidenceHash
            ) ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread { append("Settlement consent recorded: " + result.optString("state")) }
        }

        @JavascriptInterface
        fun recordSignedReceiverUsage(
            sessionId: String, transferId: String, bytesAccepted: Long, bytesDelivered: Long
        ): String = requireNativeConfirmation(
            "Sign receiver delivery receipt",
            "Attest that " + bytesDelivered + " of " + bytesAccepted + " accepted bytes were delivered for transfer " + transferId + "?"
        ) {
            val result = meshService?.recordSignedReceiverUsage(sessionId, transferId, bytesAccepted, bytesDelivered)
                ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread { append("Signed receiver usage receipt recorded: " + result.optString("transferId")) }
        }

        @JavascriptInterface
        fun settlementReconciliation(orderId: String): String = runCatching {
            meshService?.settlementReconciliationJson(orderId)?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("available", false).put("reason", it.message ?: "settlement_reconciliation_failed").toString() }

        @JavascriptInterface
        fun settlementLedger(orderId: String): String = runCatching {
            meshService?.settlementLedgerJson(orderId)?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("available", false).put("reason", it.message ?: "settlement_ledger_failed").toString() }

        @JavascriptInterface
        fun uploadEncryptedDisputeEvidence(
            caseId: String, evidenceId: String, digest: String, ciphertextB64: String, visibleToCsv: String
        ): String = requireNativeConfirmation(
            "Upload encrypted dispute evidence",
            "Upload encrypted evidence " + evidenceId + " to dispute case " + caseId +
                "? Only the selected case parties and frozen arbitrators may retrieve it."
        ) {
            val visibleTo = visibleToCsv.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            val result = meshService?.uploadEncryptedDisputeEvidence(caseId, evidenceId, digest, ciphertextB64, visibleTo)
                ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread { append("Encrypted dispute evidence stored: " + result.optString("evidenceId")) }
        }

        @JavascriptInterface
        fun accessEncryptedDisputeEvidence(caseId: String, evidenceId: String, expiresAt: Long): String = runCatching {
            meshService?.accessEncryptedDisputeEvidence(caseId, evidenceId, expiresAt)?.toString()
                ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("ok", false).put("reason", it.message ?: "dispute_evidence_access_failed").toString() }

        @JavascriptInterface
        fun submitSignedDisputeAppeal(caseId: String, appealId: String, evidenceId: String, digest: String): String =
            requireNativeConfirmation(
                "Submit signed dispute appeal",
                "Submit an appeal as a named party for evidence " + evidenceId + " in case " + caseId + "?"
            ) {
                val result = meshService?.submitSignedDisputeAppeal(caseId, appealId, evidenceId, digest)
                    ?: throw IllegalStateException("Mesh service is not connected")
                runOnUiThread { append("Signed appeal submitted: " + result.optString("appealId")) }
            }

        @JavascriptInterface
        fun replaceTimedOutArbitrationRound(
            caseId: String, expectedGeneration: Long, proposalId: String, panelCsv: String, endsAtSeconds: Long
        ): String = requireNativeConfirmation(
            "Replace timed-out arbitration panel",
            "Replace the arbitrators for case " + caseId + "? The service accepts this only after timeout without quorum."
        ) {
            val panel = panelCsv.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
            val result = meshService?.replaceTimedOutArbitrationRound(caseId, expectedGeneration, proposalId, panel, endsAtSeconds)
                ?: throw IllegalStateException("Mesh service is not connected")
            runOnUiThread { append("Arbitration panel replaced: round " + result.optLong("round")) }
        }

        @JavascriptInterface
        fun arbitrationRounds(caseId: String): String = runCatching {
            meshService?.arbitrationRoundsJson(caseId)?.toString() ?: throw IllegalStateException("Mesh service is not connected")
        }.getOrElse { JSONObject().put("rounds", JSONArray()).put("reason", it.message ?: "arbitration_rounds_failed").toString() }

        @JavascriptInterface
        fun refreshAuthoritativeProposals(): Boolean = runCatching {
            meshService?.refreshAuthoritativeProposals() == true
        }.onFailure { append(it.message ?: "Could not refresh signed group proposals") }.getOrDefault(false)

        @JavascriptInterface
        fun createAuthoritativeProposal(title: String, durationHours: Int): Boolean = runCatching {
            meshService?.createAuthoritativeProposal(title, durationHours) == true
        }.onFailure { append(it.message ?: "Could not create signed group proposal") }.getOrDefault(false)

        @JavascriptInterface
        fun createAuthoritativeArbitrationProposal(title: String, durationHours: Int, casePartyIds: String): Boolean = runCatching {
            meshService?.createAuthoritativeArbitrationProposal(title, durationHours, casePartyIds) == true
        }.onFailure { append(it.message ?: "Could not create signed arbitration proposal") }.getOrDefault(false)

        @JavascriptInterface
        fun castAuthoritativeVote(proposalId: String, choice: String): Boolean = runCatching {
            meshService?.castAuthoritativeVote(proposalId, choice) == true
        }.onFailure { append(it.message ?: "Could not submit signed group vote") }.getOrDefault(false)

        @JavascriptInterface
        fun configureInternetGateway(enabled: Boolean, dailyQuotaBytes: Long): Boolean = runCatching {
            meshService?.configureInternetGateway(enabled, dailyQuotaBytes) == true
        }.onFailure { append(it.message ?: "Could not configure restricted Internet gateway") }.getOrDefault(false)

        @JavascriptInterface
        fun requestInternetGatewayCredentials(): Boolean = runCatching {
            meshService?.requestInternetGatewayCredentials() == true
        }.onFailure { append(it.message ?: "Could not request short-lived gateway credentials") }.getOrDefault(false)

        @JavascriptInterface
        fun lookupFinalizedSettlement(orderPda: String): Boolean = runCatching {
            meshService?.lookupFinalizedSettlement(orderPda) == true
        }.onFailure { append(it.message ?: "Could not look up finalized escrow event") }.getOrDefault(false)

        @JavascriptInterface
        fun setGroupE2eeEnabled(enabled: Boolean): Boolean = runCatching {
            meshService?.setGroupE2eeEnabled(enabled) == true
        }.onFailure { append(it.message ?: "Could not change group E2EE state") }.getOrDefault(false)

        @JavascriptInterface
        fun setGlobalBridgeEnabled(enabled: Boolean): Boolean = runCatching {
            meshService?.setGlobalBridgeEnabled(enabled) == true
        }.onFailure { append(it.message ?: "Could not change global mesh bridge state") }.getOrDefault(false)

        @JavascriptInterface
        fun acknowledgeE2eeInboxEvent(sequence: Long): Boolean = runCatching {
            meshService?.acknowledgeE2eeInboxEvent(sequence) == true
        }.onFailure { append(it.message ?: "Could not acknowledge encrypted inbox event") }.getOrDefault(false)

        @JavascriptInterface
        fun publishGroupPolicyCommand(kind: String, targetId: String, payload: String): Boolean = runOnMainBlocking {
            runCatching { meshService?.publishGroupPolicyCommand(kind, targetId, payload) == true }
                .onFailure { append(it.message ?: "Unable to publish group policy command") }
                .getOrDefault(false).also { publishRuntimeStatus() }
        } ?: false

        @JavascriptInterface
        fun retryGroupPolicyCommand(commandId: String): Boolean = runOnMainBlocking {
            runCatching { meshService?.retryGroupPolicyCommand(commandId.trim()) == true }
                .onFailure { append(it.message ?: "Unable to retry group policy command") }
                .getOrDefault(false).also { publishRuntimeStatus() }
        } ?: false

        @JavascriptInterface
        fun setExperimentalGroupDeliveryEnabled(enabled: Boolean): Boolean = runOnMainBlocking {
            val updated = runCatching { meshService?.setExperimentalGroupDeliveryEnabled(enabled) == true }
                .onFailure { append(it.message ?: "Unable to change experimental group delivery") }
                .getOrDefault(false)
            if (updated) publishRuntimeStatus(if (enabled) "Experimental v7 group delivery opted in" else "Experimental v7 group delivery disabled")
            updated
        } ?: false

        @JavascriptInterface
        fun cancelGroupDeliveryMessage(messageId: String): Boolean =
            runOnMainBlocking {
                val cancelled = meshService?.cancelGroupDeliveryMessage(messageId.trim()) == true
                if (cancelled) {
                    append("Group message cancellation recorded; it is not reported as delivered")
                    publishRuntimeStatus()
                }
                cancelled
            } ?: false

        @JavascriptInterface
        fun sendE2eeGroupMessage(message: String, expiresInSeconds: Long): String = runCatching {
            meshService?.sendE2eeGroupMessageWithId(message.trim(), expiresInSeconds).orEmpty()
        }.onFailure { append(it.message ?: "Unable to send editable E2EE message") }.getOrDefault("")

        @JavascriptInterface
        fun mutateE2eeGroupMessage(messageId: String, kind: String, replacementText: String?): Boolean = runCatching {
            meshService?.mutateE2eeGroupMessage(messageId, kind, replacementText) == true
        }.onFailure { append(it.message ?: "Unable to mutate encrypted message") }.getOrDefault(false)

        @JavascriptInterface
        fun sendMessage(message: String): Boolean {
            val service = meshService ?: return false
            return try {
                val accepted = if (service.e2eeStatusJson().optBoolean("enabled")) {
                    // This bridge callback runs off the Android main thread; network I/O stays off UI.
                    service.sendE2eeGroupMessage(message)
                } else {
                    runOnMainBlocking { service.sendMessage(message) } == true
                }
                append(if (accepted) "Message accepted by the selected encrypted transport" else "Message was not accepted")
                accepted
            } catch (error: Exception) {
                append(error.message ?: "Unable to queue message")
                false
            }
        }

        @JavascriptInterface
        fun startOfflineNetwork() {
            runOnUiThread {
                if (meshService?.localNodeIdValue() == null) {
                    toast("Start the MeshNet radio mesh first")
                    return@runOnUiThread
                }
                val permission = VpnService.prepare(this@MainActivity)
                if (permission != null) startActivityForResult(permission, REQUEST_OFFLINE_VPN)
                else startOfflineVpnService()
            }
        }

        @JavascriptInterface
        fun stopOfflineNetwork() {
            runOnUiThread {
                startService(Intent(this@MainActivity, MeshVpnService::class.java).apply {
                    action = MeshVpnService.ACTION_STOP
                })
            }
        }

        @JavascriptInterface
        fun openOfflinePortal() {
            runOnUiThread {
                val url = meshService?.offlinePortalUrlValue()
                if (url == null) toast("Start the offline IP network first")
                else runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { toast("No browser is available to open the offline portal") }
            }
        }

        @JavascriptInterface
        fun selectOfflineContent() {
            runOnUiThread {
                val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(picker, REQUEST_PUBLISH_CONTENT)
            }
        }

        @JavascriptInterface
        fun selectPrivateOfflineContent(recipientNodeId: String) {
            runOnUiThread {
                val recipient = recipientNodeId.trim()
                if (!recipient.matches(Regex("[A-Za-z0-9_-]{20,32}"))) {
                    toast("Select an active, verified group member first")
                    return@runOnUiThread
                }
                pendingPrivatePublishRecipientNodeId = recipient
                val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(picker, REQUEST_PUBLISH_PRIVATE_CONTENT)
            }
        }

        @JavascriptInterface
        fun grantPrivateOfflineContent(id: String, recipientNodeId: String): Boolean = runOnMainBlocking {
            val granted = runCatching { meshService?.grantPrivateOfflineContent(id.trim(), recipientNodeId.trim()) == true }
                .onFailure { toast(it.message ?: "Unable to grant private-file access") }
                .getOrDefault(false)
            if (granted) { toast("Private-file grant queued"); publishRuntimeStatus() }
            granted
        } ?: false

        @JavascriptInterface
        fun revokePrivateOfflineContent(id: String, recipientNodeId: String): Boolean = runOnMainBlocking {
            val revoked = runCatching { meshService?.revokePrivateOfflineContent(id.trim(), recipientNodeId.trim()) == true }
                .onFailure { toast(it.message ?: "Unable to revoke private-file access") }
                .getOrDefault(false)
            if (revoked) { toast("Signed revocation queued"); publishRuntimeStatus() }
            revoked
        } ?: false

        @JavascriptInterface
        fun searchOfflineLibrary(query: String): String = runOnMainBlocking {
            runCatching { meshService?.searchOfflineContent(query)?.toString() ?: "[]" }
                .onFailure { toast(it.message ?: "Offline-library search was denied") }
                .getOrDefault("[]")
        } ?: "[]"

        @JavascriptInterface
        fun requestOfflineContent(id: String): Boolean = runOnMainBlocking {
            runCatching { meshService?.requestOfflineContent(id) == true }
                .onFailure { toast(it.message ?: "Unable to request offline content") }
                .getOrDefault(false)
        } ?: false

        @JavascriptInterface
        fun removeOfflineContent(id: String): Boolean = runOnMainBlocking {
            meshService?.removeOfflineContent(id) == true
        } ?: false

        @JavascriptInterface
        fun exportPublicDeviceIdentity() {
            runOnUiThread { promptPublicDeviceIdentityExport() }
        }

        @JavascriptInterface
        fun exportGroupMembershipBackup() {
            runOnUiThread { promptGroupMembershipBackupExport() }
        }

        @JavascriptInterface
        fun importGroupMembershipBackup() {
            runOnUiThread { promptGroupMembershipBackupImport() }
        }

        @JavascriptInterface
        fun selectFile() {
            runOnUiThread {
                val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(picker, REQUEST_FILE)
            }
        }

        @JavascriptInterface
        fun cancelFileTransfer(): Boolean =
            runOnMainBlocking { meshService?.cancelFileTransfers() == true } ?: false

        @JavascriptInterface
        fun forgetGroupCredentials() {
            runOnUiThread {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Forget group credentials?")
                    .setMessage("This deletes the saved group passphrase and local queued mesh data on this phone.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        startService(Intent(this@MainActivity, MeshForegroundService::class.java).apply {
                            action = MeshForegroundService.ACTION_FORGET_CREDENTIALS
                        })
                        append("Forget credentials requested")
                    }
                    .show()
            }
        }

        @JavascriptInterface
        fun saveReceivedFile() {
            runOnUiThread { chooseReceivedFileForExport() }
        }

        @JavascriptInterface
        fun toggleVoiceNote() {
            runOnUiThread {
                if (isRecording) stopVoiceRecording() else requestVoiceRecording()
            }
        }

        @JavascriptInterface
        fun playVoiceNote() {
            runOnUiThread { playLatestVoiceNote() }
        }

        @JavascriptInterface
        fun startLiveVoice(join: Boolean) {
            runOnUiThread {
                joinVoiceAfterPermission = join
                requestLiveVoice()
            }
        }

        @JavascriptInterface
        fun endLiveVoice() {
            runOnUiThread {
                runCatching { meshService?.endLiveVoiceCall() }
                    .onFailure { toast(it.message ?: "Unable to end live voice") }
                append("Live voice end requested")
            }
        }

        @JavascriptInterface
        fun createWifiDirectGroup() {
            runOnUiThread { runWifiAction { meshService?.createWifiDirectGroup() } }
        }

        @JavascriptInterface
        fun discoverWifiDirect() {
            runOnUiThread { runWifiAction { meshService?.discoverWifiDirect() } }
        }

        @JavascriptInterface
        fun connectWifiDirect(address: String) {
            runOnUiThread { runWifiAction { meshService?.connectWifiDirect(address.trim()) } }
        }

        @JavascriptInterface
        fun resumeWifiAware() {
            runOnUiThread { runWifiAction { meshService?.resumeWifiAware() } }
        }

        @JavascriptInterface
        fun startLocalOnlyHotspot() {
            runOnUiThread {
                runWifiAction {
                    meshService?.startLocalOnlyHotspot { ssid, passphrase ->
                        runOnUiThread { showLocalHotspotCredentials(ssid, passphrase) }
                    } ?: throw IllegalStateException("Connect to the running MeshNet service first")
                }
            }
        }

        @JavascriptInterface
        fun stopLocalOnlyHotspot() {
            runOnUiThread {
                runWifiAction {
                    meshService?.stopLocalOnlyHotspot()
                        ?: throw IllegalStateException("Connect to the running MeshNet service first")
                }
            }
        }

        @JavascriptInterface
        fun openAndroidAppSettings() {
            runOnUiThread {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    })
                }.onFailure { toast(it.message ?: "Could not open Android app settings") }
            }
        }

        @JavascriptInterface
        fun setOnlineIntegrationsEnabled(enabled: Boolean) {
            runOnUiThread {
                appPreferences.edit().putBoolean(KEY_ONLINE_INTEGRATIONS, enabled).apply()
                val message = if (enabled) "Optional online integrations enabled by user" else "Optional online integrations disabled"
                // append() publishes the resulting NativeRuntimeStatus to the controlled checkbox.
                append(message)
            }
        }

        @JavascriptInterface
        fun copyOfflineWalletAddress(): Boolean =
            runOnMainBlocking {
                try {
                    val address = offlineWalletStore.address()
                    getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("MeshNet wallet address", address))
                    toast("Offline wallet address copied")
                    true
                } catch (error: Exception) {
                    toast(error.message ?: "Unable to copy offline wallet address")
                    false
                }
            } ?: false

        @JavascriptInterface
        fun getOfflineWalletAddress(): String = runCatching { offlineWalletStore.address() }.getOrElse { "" }

        @JavascriptInterface
        fun sendOfflinePayment(recipientAddress: String, amountMinor: Double): Boolean =
            runOnMainBlocking {
                try {
                    require(amountMinor.isFinite() && amountMinor % 1.0 == 0.0 && amountMinor in 1.0..9_000_000_000_000.0) { "Amount must be a positive whole number of local minor units" }
                    val accepted = meshService?.sendOfflinePayment(recipientAddress.trim(), amountMinor.toLong())
                        ?: throw IllegalStateException("Start the local mesh before sending an offline wallet transfer")
                    append(if (accepted) "Offline wallet transfer queued" else "Offline wallet transfer was not fully queued")
                    accepted
                } catch (error: Exception) {
                    append(error.message ?: "Unable to create offline wallet transfer")
                    false
                }
            } ?: false

        @JavascriptInterface
        fun setOfflineWalletBudget(enabled: Boolean, dailyCap: Double, alertPercent: Int): Boolean =
            runOnMainBlocking {
                try {
                    require(dailyCap.isFinite() && dailyCap % 1.0 == 0.0 && dailyCap in 0.0..9_000_000_000_000.0) {
                        "Daily cap must be a whole number of supported local units"
                    }
                    offlineWalletStore.configureDailyBudget(enabled, dailyCap.toLong(), alertPercent)
                    append(if (enabled) "Offline wallet daily spending cap enabled" else "Offline wallet daily spending cap disabled")
                    publishRuntimeStatus()
                    true
                } catch (error: Exception) {
                    append(error.message ?: "Unable to save wallet budget")
                    false
                }
            } ?: false

        @JavascriptInterface
        fun retryPendingOfflinePayments(): Int =
            runOnMainBlocking {
                try {
                    val queued = meshService?.retryPendingOfflinePayments()
                        ?: throw IllegalStateException("Start the local mesh before retrying wallet transfers")
                    append("Requeued $queued unconfirmed offline wallet transfers")
                    queued
                } catch (error: Exception) {
                    append(error.message ?: "Unable to retry offline wallet transfers")
                    0
                }
            } ?: 0

        @JavascriptInterface
        fun connectWallet() {
            runOnUiThread {
                if (!appPreferences.getBoolean(KEY_ONLINE_INTEGRATIONS, false)) {
                    toast("Enable optional online integrations first")
                } else {
                    connectSolanaWalletDevnet()
                }
            }
        }

        @JavascriptInterface
        fun sendSolanaDevnetTransfer(recipientAddress: String, amountSol: String): Boolean =
            runOnMainBlocking { submitSolanaDevnetTransfer(recipientAddress, amountSol) } ?: false

        @JavascriptInterface
        fun disconnectWallet() {
            runOnUiThread { disconnectSolanaWallet() }
        }
    }

    @Deprecated("Uses the platform document picker for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_OFFLINE_VPN) {
            if (resultCode == RESULT_OK) startOfflineVpnService()
            else toast("VPN permission was not granted; the offline IP network remains stopped")
            return
        }
        if (requestCode == REQUEST_PUBLISH_PRIVATE_CONTENT && resultCode != RESULT_OK) {
            pendingPrivatePublishRecipientNodeId = null
            return
        }
        if ((requestCode == REQUEST_PUBLISH_CONTENT || requestCode == REQUEST_PUBLISH_PRIVATE_CONTENT) && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val grant = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
            if (grant != 0 && (data.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0) {
                runCatching { contentResolver.takePersistableUriPermission(uri, grant) }
            }
            val activeService = meshService
            if (activeService == null) { toast("Start the local mesh before publishing content"); return }
            val privateRecipient = if (requestCode == REQUEST_PUBLISH_PRIVATE_CONTENT) {
                pendingPrivatePublishRecipientNodeId.also { pendingPrivatePublishRecipientNodeId = null }
            } else null
            if (requestCode == REQUEST_PUBLISH_PRIVATE_CONTENT && privateRecipient == null) {
                toast("Private-file recipient selection expired; choose the recipient again")
                return
            }
            Thread({
                try {
                    val id = if (privateRecipient != null) activeService.publishPrivateOfflineContent(uri, privateRecipient)
                        else activeService.publishOfflineContent(uri)
                    runOnUiThread {
                        toast(if (privateRecipient != null) "Private file and grant queued · ${id.take(12)}…" else "Published offline content · ${id.take(12)}…")
                        publishRuntimeStatus()
                    }
                } catch (error: Exception) {
                    runOnUiThread { toast(error.message ?: "Unable to publish offline content"); publishRuntimeStatus() }
                }
            }, "meshnet-library-publish").apply { isDaemon = true; start() }
            return
        }
        if (requestCode == REQUEST_FILE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val readGrant = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
            if (readGrant != 0 && (data.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0) {
                runCatching { contentResolver.takePersistableUriPermission(uri, readGrant) }
                    .onFailure { append("Selected file provider did not allow a persistent read grant: ${it.message}") }
            }
            try {
                queueFile(uri)
            } catch (error: Exception) {
                toast(error.message ?: "Unable to send file")
            }
        }
        if (requestCode == REQUEST_EXPORT_FILE) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && pendingExportFileName != null) {
                pendingExportUri = uri
                exportPendingFileIfReady()
            } else {
                pendingExportFileName = null
                pendingExportUri = null
            }
            return
        }
        if (requestCode == REQUEST_EXPORT_DEVICE_IDENTITY) {
            val payload = pendingIdentityExport
            pendingIdentityExport = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && payload != null) {
                Thread({
                    try {
                        contentResolver.openOutputStream(uri, "wt")?.use { it.write(payload) }
                            ?: throw IllegalStateException("The selected document provider did not open an output stream")
                        runOnUiThread { toast("Encrypted public device identity proof saved") }
                    } catch (error: Exception) {
                        runOnUiThread { toast(error.message ?: "Unable to save device identity export") }
                    } finally {
                        payload.fill(0)
                    }
                }, "meshnet-identity-export-save").apply { isDaemon = true; start() }
            } else {
                payload?.fill(0)
                toast("Public device identity export cancelled")
            }
            return
        }
        if (requestCode == REQUEST_EXPORT_MEMBERSHIP_BACKUP) {
            val payload = pendingMembershipBackupExport
            pendingMembershipBackupExport = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && payload != null) {
                Thread({
                    try {
                        contentResolver.openOutputStream(uri, "wt")?.use { it.write(payload) }
                            ?: throw IllegalStateException("The selected document provider did not open an output stream")
                        runOnUiThread { toast("Encrypted group membership history backup saved") }
                    } catch (error: Exception) {
                        runOnUiThread { toast(error.message ?: "Unable to save membership backup") }
                    } finally {
                        payload.fill(0)
                    }
                }, "meshnet-membership-backup-save").apply { isDaemon = true; start() }
            } else {
                payload?.fill(0)
                toast("Group membership backup export cancelled")
            }
            return
        }
        if (requestCode == REQUEST_IMPORT_MEMBERSHIP_BACKUP) {
            val passphrase = pendingMembershipBackupImportPassphrase
            pendingMembershipBackupImportPassphrase = null
            val uri = data?.data
            if (resultCode != RESULT_OK || uri == null || passphrase == null) {
                passphrase?.fill('\u0000')
                toast("Group membership backup import cancelled")
                return
            }
            Thread({
                var payload: ByteArray? = null
                try {
                    payload = readBoundedDocument(uri, MAX_MEMBERSHIP_BACKUP_FILE_BYTES)
                    val inserted = meshService?.restoreGroupMembershipBackup(payload, passphrase)
                        ?: throw IllegalStateException("Connect to the MeshNet service and join the target group before restoring")
                    runOnUiThread {
                        toast(
                            if (inserted > 0) "Restored $inserted signed membership-history event(s)"
                            else "Membership history is already up to date"
                        )
                        publishRuntimeStatus()
                    }
                } catch (error: Exception) {
                    runOnUiThread { toast(error.message ?: "Unable to restore membership history") }
                } finally {
                    payload?.fill(0)
                    passphrase.fill('\u0000')
                }
            }, "meshnet-membership-backup-import").apply { isDaemon = true; start() }
            return
        }
        if (requestCode == REQUEST_WALLET && resultCode == RESULT_CANCELED) {
            append("Wallet activity returned; checking the local association result")
        }
    }


    /**
     * Connects to a user-selected MWA-compatible wallet on Solana Devnet.
     * The authorization token is persisted only as ciphertext with an Android Keystore key.
     * Native SOL Devnet transfers are a separate, explicit wallet-approved action; no mainnet,
     * SPL-token, or escrow transaction is constructed or submitted by this flow.
     */
    private fun connectSolanaWalletDevnet() {
        if (walletAuthToken != null) {
            toast("A wallet is already authorized; disconnect it before connecting another account")
            return
        }
        if (walletBusy) {
            toast("A wallet operation is already in progress")
            return
        }
        walletBusy = true
        val scenario = try {
            LocalAssociationScenario(Scenario.DEFAULT_CLIENT_TIMEOUT_MS)
        } catch (error: Exception) {
            walletBusy = false
            toast(error.message ?: "Unable to create wallet association")
            return
        }
        walletScenario = scenario
        try {
            val associationIntent = LocalAssociationIntentCreator.createAssociationIntent(
                null, scenario.port, scenario.session
            )
            val connectionFuture = scenario.start()
            @Suppress("DEPRECATION")
            startActivityForResult(associationIntent, REQUEST_WALLET)
            walletStatus.text = "Connecting to a wallet · Solana Devnet"
            Thread({
                try {
                    val client = connectionFuture.get(WALLET_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    val authorization = client.authorize(
                        null, null, "MeshNet prototype", ProtocolContract.CHAIN_SOLANA_DEVNET,
                        null, null, null, null
                    ).get(WALLET_RPC_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    val address = try {
                        val account = authorization.accounts.firstOrNull()
                            ?: throw IllegalStateException("Wallet returned no authorized account")
                        val publicAddress = encodeBase58(account.publicKey)
                        walletAuthStore.save(authorization.authToken, publicAddress)
                        publicAddress
                    } catch (error: Exception) {
                        // Do not leave a wallet session authorized when local secure persistence failed.
                        runCatching {
                            client.deauthorize(authorization.authToken)
                                .get(WALLET_RPC_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        }
                        throw error
                    }
                    walletAuthToken = authorization.authToken
                    walletAddress = address
                    runOnUiThread {
                        walletStatus.text = "Connected · Devnet · $address"
                        append("Wallet authorized for read-only prototype use on Solana Devnet")
                    }
                } catch (error: Exception) {
                    runOnUiThread {
                        walletStatus.text = "Solana wallet: not connected · Devnet only"
                        toast(error.cause?.message ?: error.message ?: "Wallet authorization failed")
                    }
                } finally {
                    runCatching { scenario.close().get(WALLET_CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
                    runOnUiThread {
                        if (walletScenario === scenario) walletScenario = null
                        walletBusy = false
                    }
                }
            }, "meshnet-wallet-authorize").apply { isDaemon = true; start() }
        } catch (error: Exception) {
            runCatching { scenario.close() }
            walletScenario = null
            walletBusy = false
            walletStatus.text = "Solana wallet: not connected · Devnet only"
            toast(error.message ?: "No compatible wallet activity was found")
        }
    }

    /**
     * Sends a native SOL transfer on Devnet through the connected wallet.
     * The wallet displays the transaction and controls signing/submission; the app never sees keys.
     */
    private fun submitSolanaDevnetTransfer(recipientAddress: String, amountSol: String): Boolean {
        try {
            SolanaDevnetTransfer.requireSupportedCluster()
        } catch (error: Exception) {
            toast(error.message ?: "Unsupported Solana cluster")
            return false
        }
        if (!appPreferences.getBoolean(KEY_ONLINE_INTEGRATIONS, false)) {
            toast("Enable optional online integrations before sending a Devnet transaction")
            return false
        }
        if (walletBusy) {
            toast("A wallet operation is already in progress")
            return false
        }
        val saved = runCatching { walletAuthStore.load() }.getOrNull()
        val authToken = walletAuthToken ?: saved?.authToken
        val savedAddress = walletAddress ?: saved?.address
        if (authToken.isNullOrBlank() || savedAddress.isNullOrBlank()) {
            toast("Connect a Solana Devnet wallet first")
            return false
        }
        val lamports = try {
            SolanaDevnetTransfer.parseLamports(amountSol)
        } catch (error: Exception) {
            toast(error.message ?: "Invalid SOL amount")
            return false
        }
        val recipient = try {
            SolanaDevnetTransfer.decodeBase58(recipientAddress.trim()).also {
                require(it.size == 32) { "Recipient must be a 32-byte Solana address" }
                require(SolanaDevnetTransfer.encodeBase58(it) != savedAddress) {
                    "Sender and recipient addresses must be different"
                }
            }
        } catch (error: Exception) {
            toast(error.message ?: "Invalid Solana recipient address")
            return false
        }
        walletBusy = true
        walletStatus.text = "Preparing Solana Devnet transfer…"
        publishRuntimeStatus("Preparing Devnet SOL transfer")
        val scenario = try {
            LocalAssociationScenario(Scenario.DEFAULT_CLIENT_TIMEOUT_MS)
        } catch (error: Exception) {
            walletBusy = false
            toast(error.message ?: "Unable to create wallet association")
            publishRuntimeStatus()
            return false
        }
        walletScenario = scenario
        try {
            val associationIntent = LocalAssociationIntentCreator.createAssociationIntent(
                null, scenario.port, scenario.session
            )
            val connectionFuture = scenario.start()
            @Suppress("DEPRECATION")
            startActivityForResult(associationIntent, REQUEST_WALLET)
            Thread({
                try {
                    val client = connectionFuture.get(WALLET_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    val authorization = client.authorize(
                        null, null, "MeshNet prototype", ProtocolContract.CHAIN_SOLANA_DEVNET,
                        authToken, null, null, null
                    ).get(WALLET_RPC_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    val account = authorization.accounts.firstOrNull()
                        ?: throw IllegalStateException("Wallet returned no authorized account")
                    val payerAddress = encodeBase58(account.publicKey)
                    require(payerAddress == savedAddress) {
                        "Connected wallet account changed; reconnect and verify the selected address"
                    }
                    walletAuthStore.save(authorization.authToken, payerAddress)
                    walletAuthToken = authorization.authToken
                    walletAddress = payerAddress

                    val blockhash = fetchDevnetRecentBlockhash()
                    val transaction = SolanaDevnetTransfer.buildUnsignedTransfer(
                        account.publicKey, recipient, blockhash, lamports
                    )
                    val submitted = client.signAndSendTransactions(
                        arrayOf(transaction), null, "confirmed", false, 3, true
                    ).get(WALLET_RPC_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    val signatureBytes = submitted.signatures.firstOrNull()
                        ?: throw IllegalStateException("Wallet returned no transaction signature")
                    val signature = SolanaDevnetTransfer.encodeBase58(signatureBytes)
                    val confirmation = try {
                        checkDevnetSignature(signature)
                    } catch (error: Exception) {
                        if (error.message?.startsWith("Devnet rejected transaction") == true) throw error
                        "wallet submitted; RPC confirmation read-back unavailable"
                    }
                    runOnUiThread {
                        walletStatus.text = "Devnet transaction · $confirmation"
                        append("Solana Devnet SOL transfer · $signature · $confirmation")
                    }
                } catch (error: Exception) {
                    runOnUiThread {
                        walletStatus.text = "Solana Devnet transfer not confirmed"
                        toast(error.cause?.message ?: error.message ?: "Devnet transfer failed")
                        append("Solana Devnet transfer failed or remains unconfirmed: " +
                            (error.cause?.message ?: error.message ?: "unknown error"))
                    }
                } finally {
                    runCatching { scenario.close().get(WALLET_CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
                    runOnUiThread {
                        if (walletScenario === scenario) walletScenario = null
                        walletBusy = false
                        publishRuntimeStatus()
                    }
                }
            }, "meshnet-solana-devnet-transfer").apply { isDaemon = true; start() }
            return true
        } catch (error: Exception) {
            runCatching { scenario.close() }
            walletScenario = null
            walletBusy = false
            toast(error.message ?: "Unable to open the Devnet wallet")
            publishRuntimeStatus()
            return false
        }
    }

    private fun fetchDevnetRecentBlockhash(): ByteArray {
        val result = solanaDevnetRpc(
            "getLatestBlockhash",
            JSONArray().put(JSONObject().put("commitment", "confirmed"))
        )
        val encoded = result.getJSONObject("value").getString("blockhash")
        return SolanaDevnetTransfer.decodeBase58(encoded).also {
            require(it.size == 32) { "Devnet RPC returned an invalid recent blockhash" }
        }
    }

    private fun checkDevnetSignature(signature: String): String {
        val result = solanaDevnetRpc(
            "getSignatureStatuses",
            JSONArray()
                .put(JSONArray().put(signature))
                .put(JSONObject().put("searchTransactionHistory", true))
        )
        val status = result.getJSONArray("value").optJSONObject(0)
            ?: return "submitted; confirmation pending"
        val error = status.opt("err")
        require(error == null || error == JSONObject.NULL) { "Devnet rejected transaction: $error" }
        val commitment = status.optString("confirmationStatus")
        return if (commitment == "confirmed" || commitment == "finalized") {
            "confirmed ($commitment)"
        } else {
            "submitted; confirmation pending"
        }
    }

    private fun solanaDevnetRpc(method: String, params: JSONArray): JSONObject {
        val connection = (URL(SOLANA_DEVNET_RPC).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = (WALLET_RPC_TIMEOUT_SECONDS * 1000).toInt()
            readTimeout = (WALLET_RPC_TIMEOUT_SECONDS * 1000).toInt()
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val request = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", method)
                .put("params", params)
            connection.outputStream.use { it.write(request.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            require(status in 200..299) { "Devnet RPC HTTP $status: $response" }
            val error = response.optJSONObject("error")
            require(error == null) { "Devnet RPC error: $error" }
            return response.getJSONObject("result")
        } finally {
            connection.disconnect()
        }
    }

    private fun disconnectSolanaWallet() {
        val authToken = walletAuthToken ?: runCatching { walletAuthStore.load()?.authToken }.getOrNull()
        if (authToken == null) {
            val cleared = runCatching { walletAuthStore.clear() }
            walletAddress = null
            walletStatus.text = if (cleared.isSuccess) {
                "Solana wallet: not connected · Devnet only"
            } else {
                "Local wallet authorization cleanup failed"
            }
            if (cleared.isSuccess) toast("Local wallet authorization data cleared")
            else toast(cleared.exceptionOrNull()?.message ?: "Unable to clear local wallet authorization")
            return
        }
        if (walletBusy) {
            toast("A wallet operation is already in progress")
            return
        }
        walletBusy = true
        val scenario = try {
            LocalAssociationScenario(Scenario.DEFAULT_CLIENT_TIMEOUT_MS)
        } catch (error: Exception) {
            walletBusy = false
            toast(error.message ?: "Unable to create wallet association")
            return
        }
        walletScenario = scenario
        try {
            val associationIntent = LocalAssociationIntentCreator.createAssociationIntent(
                null, scenario.port, scenario.session
            )
            val connectionFuture = scenario.start()
            @Suppress("DEPRECATION")
            startActivityForResult(associationIntent, REQUEST_WALLET)
            Thread({
                var deauthorized = false
                try {
                    val client = connectionFuture.get(WALLET_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    client.deauthorize(authToken).get(WALLET_RPC_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    deauthorized = true
                } catch (error: Exception) {
                    runOnUiThread {
                        toast(error.cause?.message ?: error.message ?: "Wallet deauthorization failed")
                    }
                } finally {
                    runCatching { scenario.close().get(WALLET_CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
                    runOnUiThread {
                        if (deauthorized) {
                            walletAuthStore.clear()
                            walletAuthToken = null
                            walletAddress = null
                            walletStatus.text = "Solana wallet: disconnected · Devnet"
                            append("Wallet authorization revoked")
                        }
                        if (walletScenario === scenario) walletScenario = null
                        walletBusy = false
                    }
                }
            }, "meshnet-wallet-deauthorize").apply { isDaemon = true; start() }
        } catch (error: Exception) {
            runCatching { scenario.close() }
            walletScenario = null
            walletBusy = false
            toast(error.message ?: "Unable to open wallet for deauthorization")
        }
    }

    private fun encodeBase58(bytes: ByteArray): String {
        val alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
        var value = BigInteger(1, bytes)
        val radix = BigInteger.valueOf(58)
        val encoded = StringBuilder()
        while (value.signum() > 0) {
            val parts = value.divideAndRemainder(radix)
            encoded.append(alphabet[parts[1].toInt()])
            value = parts[0]
        }
        var leadingZeroes = 0
        while (leadingZeroes < bytes.size && bytes[leadingZeroes] == 0.toByte()) leadingZeroes++
        repeat(leadingZeroes) { encoded.append('1') }
        return encoded.reverse().toString()
    }

    private fun playLatestVoiceNote() {
        val file = receivedFileAccess.latestVoiceNote()
        if (file == null || !file.exists()) {
            toast("No received voice note is available")
            return
        }
        try {
            voicePlayer?.release()
            voicePlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { player ->
                    player.release()
                    if (voicePlayer === player) voicePlayer = null
                }
                prepare()
                start()
            }
            toast("Playing ${file.name}")
        } catch (error: Exception) {
            voicePlayer?.release()
            voicePlayer = null
            toast(error.message ?: "Unable to play voice note")
        }
    }

    private fun queueFile(uri: Uri) {
        val activeService = meshService
        if (activeService == null) {
            toast("Mesh service is not connected")
            return
        }
        transferStatus.text = "Preparing encrypted file transfer…"
        Thread({
            try {
                val accepted = activeService.sendFile(uri)
                runOnUiThread {
                    if (accepted) toast("File transfer completed")
                    else toast("File transfer paused or could not be fully queued; reselect the same file to resume")
                }
            } catch (error: Exception) {
                runOnUiThread {
                    transferStatus.text = "File transfer error: ${error.message}"
                    toast(error.message ?: "Unable to queue file transfer")
                }
            }
        }, "meshnet-file-send").start()
    }

    private fun chooseReceivedFileForExport() {
        val files = receivedFileAccess.receivedFiles()
        if (files.isEmpty()) {
            toast("No completed received files are available")
            return
        }
        val names = files.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Save received file")
            .setItems(names) { _, index ->
                val selected = files.getOrNull(index) ?: return@setItems
                pendingExportFileName = selected.name
                val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_TITLE, selected.name)
                }
                startActivityForResult(picker, REQUEST_EXPORT_FILE)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptGroupMembershipBackupExport() {
        val passphraseInput = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "At least 12 characters"
            setSingleLine(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Encrypt group membership history")
            .setMessage("Exports signed JOIN/LEAVE history for the active group only. It does not include private keys, the group passphrase, messages, sync cursors or membership authority.")
            .setView(passphraseInput)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Encrypt and save", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val passphrase = passphraseInput.text?.toString()?.toCharArray() ?: charArrayOf()
                if (passphrase.size !in 12..256) {
                    passphrase.fill('\u0000')
                    passphraseInput.error = "Enter 12 to 256 characters"
                    return@setOnClickListener
                }
                passphraseInput.text?.clear()
                dialog.dismiss()
                Thread({
                    try {
                        val payload = meshService?.exportGroupMembershipBackup(passphrase)
                            ?: throw IllegalStateException("Connect to MeshNet and join the target group before exporting")
                        pendingMembershipBackupExport?.fill(0)
                        pendingMembershipBackupExport = payload
                        runOnUiThread {
                            val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "application/octet-stream"
                                putExtra(Intent.EXTRA_TITLE, "meshnet-group-membership-history.mnmb")
                            }
                            startActivityForResult(picker, REQUEST_EXPORT_MEMBERSHIP_BACKUP)
                        }
                    } catch (error: Exception) {
                        passphrase.fill('\u0000')
                        runOnUiThread { toast(error.message ?: "Unable to export group membership history") }
                    }
                }, "meshnet-membership-backup-export").apply { isDaemon = true; start() }
            }
        }
        dialog.show()
    }

    private fun promptGroupMembershipBackupImport() {
        val passphraseInput = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "The backup passphrase"
            setSingleLine(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Restore group membership history")
            .setMessage("Select an encrypted backup for the currently active group. Every event signature and group binding is verified; conflicting history is rejected atomically. This does not enroll this device or restore its identity.")
            .setView(passphraseInput)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Choose backup", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val passphrase = passphraseInput.text?.toString()?.toCharArray() ?: charArrayOf()
                if (passphrase.size !in 12..256) {
                    passphrase.fill('\u0000')
                    passphraseInput.error = "Enter 12 to 256 characters"
                    return@setOnClickListener
                }
                passphraseInput.text?.clear()
                dialog.dismiss()
                pendingMembershipBackupImportPassphrase?.fill('\u0000')
                pendingMembershipBackupImportPassphrase = passphrase
                runCatching {
                    val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                    }
                    startActivityForResult(picker, REQUEST_IMPORT_MEMBERSHIP_BACKUP)
                }.onFailure { error ->
                    pendingMembershipBackupImportPassphrase?.fill('\u0000')
                    pendingMembershipBackupImportPassphrase = null
                    toast(error.message ?: "Unable to open the backup picker")
                }
            }
        }
        dialog.show()
    }

    private fun readBoundedDocument(uri: Uri, maximumBytes: Int): ByteArray {
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("The selected backup could not be opened")
        return input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                require(output.size() + read <= maximumBytes) {
                    "Selected membership backup exceeds the maximum file size"
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }

    private fun promptPublicDeviceIdentityExport() {
        val passphraseInput = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "At least 12 characters"
            setSingleLine(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Encrypt public device identity")
            .setMessage("Exports the signed public key and fingerprint only. The Android Keystore private key is never exported. Keep the passphrase separately; the proof expires after 24 hours.")
            .setView(passphraseInput)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Encrypt and save", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val passphrase = passphraseInput.text?.toString()?.toCharArray() ?: charArrayOf()
                if (passphrase.size !in 12..256) {
                    passphrase.fill('\u0000')
                    passphraseInput.error = "Enter 12 to 256 characters"
                    return@setOnClickListener
                }
                passphraseInput.text?.clear()
                dialog.dismiss()
                Thread({
                    try {
                        val payload = meshService?.exportPublicDeviceIdentity(passphrase)
                            ?: throw IllegalStateException("Connect to the MeshNet service before exporting identity")
                        pendingIdentityExport?.fill(0)
                        pendingIdentityExport = payload
                        val node = meshService?.localNodeIdValue()?.take(12) ?: "device"
                        runOnUiThread {
                            val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "application/octet-stream"
                                putExtra(Intent.EXTRA_TITLE, "meshnet-public-identity-$node.meshid")
                            }
                            startActivityForResult(picker, REQUEST_EXPORT_DEVICE_IDENTITY)
                        }
                    } catch (error: Exception) {
                        passphrase.fill('\u0000')
                        runOnUiThread { toast(error.message ?: "Unable to export device identity") }
                    }
                }, "meshnet-identity-export").apply { isDaemon = true; start() }
            }
        }
        dialog.show()
    }

    private fun exportPendingFileIfReady() {
        val name = pendingExportFileName ?: return
        val destination = pendingExportUri ?: return
        pendingExportFileName = null
        pendingExportUri = null
        Thread({
            try {
                receivedFileAccess.exportReceivedFile(name, destination)
                runOnUiThread { toast("Saved $name") }
            } catch (error: Exception) {
                runOnUiThread { toast(error.message ?: "Unable to save received file") }
            }
        }, "meshnet-file-export").start()
    }

    private fun requestVoiceRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_AUDIO)
            return
        }
        beginVoiceRecording()
    }

    private fun requestLiveVoice() {
        if (meshService?.isRunning() != true) {
            toast("Start the mesh before starting or joining a live voice call")
            joinVoiceAfterPermission = false
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_LIVE_VOICE)
            return
        }
        startOrJoinLiveVoice()
    }

    private fun startOrJoinLiveVoice() {
        try {
            if (joinVoiceAfterPermission) meshService?.joinIncomingLiveVoiceCall()
            else meshService?.startLiveVoiceCall()
            liveVoiceButton?.text = "End live group voice"
        } catch (error: Exception) {
            toast(error.message ?: "Unable to start live voice")
        } finally {
            joinVoiceAfterPermission = false
        }
    }

    private fun beginVoiceRecording() {
        val file = File(cacheDir, "mesh-voice-${System.currentTimeMillis()}.m4a")
        val media = createMediaRecorder()
        try {
            media.setAudioSource(MediaRecorder.AudioSource.MIC)
            media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            media.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            media.setAudioSamplingRate(16_000)
            media.setAudioEncodingBitRate(12_000)
            media.setMaxDuration(7_000)
            media.setOutputFile(file.absolutePath)
            media.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED && isRecording) stopVoiceRecording()
            }
            media.prepare()
            media.start()
            recorder = media
            recordingFile = file
            isRecording = true
            voiceButton?.text = "Stop and send voice note"
            toast("Recording voice note · maximum 7 seconds")
        } catch (error: Exception) {
            runCatching { media.release() }
            file.delete()
            toast(error.message ?: "Unable to start voice recording")
        }
    }

    @Suppress("DEPRECATION")
    private fun createMediaRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()

    private fun stopVoiceRecording() {
        val media = recorder ?: return
        val file = recordingFile
        isRecording = false
        recorder = null
        recordingFile = null
        voiceButton?.text = "Record voice note (up to 7 seconds)"
        try {
            media.stop()
            file?.let {
                queueFile(Uri.fromFile(it))
            }
        } catch (error: Exception) {
            file?.delete()
            toast(error.message ?: "Voice recording was too short or could not be sent")
        } finally {
            runCatching { media.reset() }
            media.release()
        }
    }

    private fun requestAndStart() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            mutableListOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE)
        } else mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.S..32) permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) {
            permissions.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
            return
        }
        startMeshService()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_AUDIO) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) beginVoiceRecording()
            else toast("Microphone permission is required to record a voice note")
            return
        }
        if (requestCode == REQUEST_LIVE_VOICE) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startOrJoinLiveVoice()
            else {
                joinVoiceAfterPermission = false
                toast("Microphone permission is required for a live voice call")
            }
            return
        }
        if (requestCode == REQUEST_PERMISSIONS) {
            val bluetoothRequired = mutableSetOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) bluetoothRequired.add(Manifest.permission.ACCESS_FINE_LOCATION)
            val bluetoothGranted = permissions.indices
                .filter { permissions[it] in bluetoothRequired }
                .all { grantResults.getOrNull(it) == PackageManager.PERMISSION_GRANTED }
            if (!bluetoothGranted) {
                toast("Bluetooth permission denied; BLE is unavailable. MeshNet will still start so you can use another supported local radio.")
            }
            if (permissions.indices.any {
                (permissions[it] == Manifest.permission.NEARBY_WIFI_DEVICES ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && permissions[it] == Manifest.permission.ACCESS_FINE_LOCATION)) &&
                    grantResults.getOrNull(it) != PackageManager.PERMISSION_GRANTED
            }) toast("Wi-Fi proximity permission denied; Wi-Fi Direct/Aware discovery may be unavailable.")
            if (permissions.indices.any {
                permissions[it] == Manifest.permission.POST_NOTIFICATIONS &&
                    grantResults.getOrNull(it) != PackageManager.PERMISSION_GRANTED
            }) toast("Notification permission denied; Android may show the foreground notification only in system task controls")
            startMeshService()
        }
    }

    private fun startMeshService() {
        val intent = Intent(this, MeshForegroundService::class.java).apply {
            action = MeshForegroundService.ACTION_START
            putExtra(MeshForegroundService.EXTRA_PASSPHRASE, keyInput.text.toString())
            putExtra(MeshForegroundService.EXTRA_USER_INITIATED, true)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
            if (!bound) bound = bindService(Intent(this, MeshForegroundService::class.java), connection, BIND_AUTO_CREATE)
            status.text = "Starting local mesh service…"
            keyInput.text.clear()
        } catch (error: Exception) {
            toast(error.message ?: "Unable to start foreground service")
        }
    }

    private fun runWifiAction(action: () -> Unit) {
        try { action() } catch (error: Exception) {
            toast(error.message ?: "Local network action failed")
        }
    }

    private fun showLocalHotspotCredentials(ssid: String, passphrase: String) {
        if (isFinishing || isDestroyed || ssid.isBlank()) return
        val credentials = TextView(this).apply {
            text = buildString {
                append("Network name (SSID)\n")
                append(ssid)
                append("\n\n")
                append("Password\n")
                append(if (passphrase.isBlank()) "No password was supplied by Android" else passphrase)
                append("\n\n")
                append("This local-only hotspot does not provide Internet access. Connect trusted nearby devices to this Wi-Fi network; MeshNet discovery will run automatically.")
            }
            textSize = 15f
            setTextIsSelectable(true)
            setPadding(24, 20, 24, 12)
        }
        AlertDialog.Builder(this)
            .setTitle("MeshNet local hotspot is ready")
            .setView(credentials)
            .setPositiveButton("Done", null)
            .setNeutralButton("Wi-Fi settings") { _, _ ->
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)) }
                    .onFailure { toast(it.message ?: "Could not open Wi-Fi settings") }
            }
            .show()
    }

    private fun append(line: String) {
        runOnUiThread {
            log.append("\n$line")
            status.text = line.take(90)
            if (line.startsWith("File transfer progress:") ||
                line.startsWith("Incoming file progress:") ||
                line.startsWith("File transfer completed:") ||
                line.contains("File transfer") && (line.contains("cancelled") || line.contains("paused"))
            ) transferStatus.text = line
            synchronized(recentEvents) {
                recentEvents.add(line)
                while (recentEvents.size > 30) recentEvents.removeAt(0)
            }
            publishRuntimeStatus(line)
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        walletScenario?.let { scenario -> runCatching { scenario.close() } }
        walletScenario = null
        pendingMembershipBackupExport?.fill(0)
        pendingMembershipBackupExport = null
        pendingMembershipBackupImportPassphrase?.fill('\u0000')
        pendingMembershipBackupImportPassphrase = null
        runCatching { receivedFileAccess.close() }
        webView?.apply {
            stopLoading()
            removeJavascriptInterface("MeshNetNative")
            loadUrl("about:blank")
            clearHistory()
            removeAllViews()
            destroy()
        }
        webView = null
        if (bound) {
            runCatching { unbindService(connection) }
            bound = false
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val current = webView
        if (current == null) {
            super.onBackPressed()
            return
        }
        // Let the local dashboard return from a secondary section to Home first.
        // If Home is already selected (or React has not initialized), preserve Android's
        // normal Back behavior and finish the Activity without stopping the mesh service.
        val handler = android.os.Handler(Looper.getMainLooper())
        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        val timeout = Runnable {
            if (completed.compareAndSet(false, true) && !isFinishing && !isDestroyed) {
                // A frozen WebView must never trap the Android Back key indefinitely.
                super.onBackPressed()
            }
        }
        handler.postDelayed(timeout, SYSTEM_BACK_FALLBACK_DELAY_MS)
        current.evaluateJavascript(
            "(window.MeshNetUI && typeof window.MeshNetUI.onSystemBackPressed === 'function' && window.MeshNetUI.onSystemBackPressed() === true)"
        ) { handled ->
            if (completed.compareAndSet(false, true)) {
                handler.removeCallbacks(timeout)
                if (handled != "true" && !isFinishing && !isDestroyed) super.onBackPressed()
            }
        }
    }

    override fun onStop() {
        voicePlayer?.release()
        voicePlayer = null
        if (isRecording) {
            isRecording = false
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            recorder = null
            recordingFile?.delete()
            recordingFile = null
        }
        meshService?.setListener(null)
        if (bound) {
            runCatching { unbindService(connection) }
                .onFailure { android.util.Log.w("MainActivity", "Service unbind failed", it) }
            bound = false
        }
        meshService = null
        super.onStop()
    }

    companion object {
        private const val MAX_DASHBOARD_RECOVERIES = 2
        private const val DASHBOARD_URL = "https://appassets.androidplatform.net/assets/web/index.html"
        private const val SYSTEM_BACK_FALLBACK_DELAY_MS = 750L
        private const val KEY_ONLINE_INTEGRATIONS = "online_integrations_enabled"
        private const val REQUEST_PERMISSIONS = 4102
        private const val REQUEST_FILE = 4103
        private const val REQUEST_PUBLISH_CONTENT = 4108
        private const val REQUEST_OFFLINE_VPN = 4109
        private const val REQUEST_PUBLISH_PRIVATE_CONTENT = 4110
        private const val REQUEST_EXPORT_DEVICE_IDENTITY = 4111
        private const val REQUEST_EXPORT_MEMBERSHIP_BACKUP = 4112
        private const val REQUEST_IMPORT_MEMBERSHIP_BACKUP = 4113
        private const val MAX_MEMBERSHIP_BACKUP_FILE_BYTES = 2 * 1024 * 1024 + 256
        private const val REQUEST_AUDIO = 4104
        private const val REQUEST_WALLET = 4106
        private const val REQUEST_EXPORT_FILE = 4107
        private const val WALLET_CONNECT_TIMEOUT_SECONDS = 60L
        private const val WALLET_RPC_TIMEOUT_SECONDS = 60L
        private const val SOLANA_DEVNET_RPC = "https://api.devnet.solana.com"
        private const val WALLET_CLOSE_TIMEOUT_SECONDS = 3L
        private const val REQUEST_LIVE_VOICE = 4105
    }
}
