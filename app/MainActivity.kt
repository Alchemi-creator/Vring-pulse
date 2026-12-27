package com.vringpulse.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

class MainActivity : AppCompatActivity(), VRingBleManager.Listener {

    private lateinit var webView: WebView
    private lateinit var bleManager: VRingBleManager

    companion object {
        private const val REQ_BLE = 1001
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        bleManager = VRingBleManager(this, this)
        requestBlePermissions()

        webView = WebView(this).apply {
            setBackgroundColor(0xFF060A12.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.databaseEnabled = true
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
            addJavascriptInterface(JsBridge(), "AndroidBle")
            loadUrl("file:///android_asset/www/index.html")
        }
        setContentView(webView)
    }

    private fun hasBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestBlePermissions() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_BLE)
        }
    }

    inner class JsBridge {
        @JavascriptInterface
        fun startScanAndConnect() {
            runOnUiThread {
                if (!hasBlePermissions()) {
                    requestBlePermissions()
                    onStatusMessage("Grant Bluetooth permissions, then tap Pair VRing again.", "amber")
                    return@runOnUiThread
                }
                bleManager.startScanAndConnect()
            }
        }

        @JavascriptInterface
        fun sendCommand(cmd: String) {
            runOnUiThread { bleManager.sendCommand(cmd) }
        }

        @JavascriptInterface
        fun shareReport(filename: String, content: String, mime: String) {
            runOnUiThread {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = mime.ifBlank { "text/plain" }
                    putExtra(Intent.EXTRA_SUBJECT, filename)
                    putExtra(Intent.EXTRA_TEXT, content)
                }
                startActivity(Intent.createChooser(shareIntent, "Export $filename"))
            }
        }
    }

    override fun onConnectionStateChanged(connected: Boolean, deviceName: String?) {
        val safeName = JSONObject.quote(deviceName ?: "VRing")
        webView.evaluateJavascript("window.onNativeBleState && window.onNativeBleState($connected, $safeName);", null)
    }

    override fun onPacket(source: String, hex: String, hr: Int, spo2: Int, hrv: Int, isGesture: Boolean) {
        val safeSrc = JSONObject.quote(source)
        val safeHex = JSONObject.quote(hex)
        webView.evaluateJavascript(
            "window.onNativeBlePacket && window.onNativeBlePacket($safeSrc, $safeHex, $hr, $spo2, $hrv, $isGesture);",
            null
        )
    }

    override fun onStatusMessage(message: String, tone: String) {
        val safeMsg = JSONObject.quote(message)
        val safeTone = JSONObject.quote(tone)
        webView.evaluateJavascript(
            "window.onNativeBleToast && window.onNativeBleToast($safeMsg, $safeTone);",
            null
        )
    }

    override fun onDestroy() {
        bleManager.release()
        super.onDestroy()
    }
}
