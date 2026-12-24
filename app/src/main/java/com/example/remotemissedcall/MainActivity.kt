package com.example.remotemissedcall

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {
    private lateinit var token: EditText
    private lateinit var target: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("remote_call", MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 32, 28, 24)
        }

        root.addView(TextView(this).apply {
            text = "Remote Missed Call – Redmi Note 10"
            textSize = 21f
        })
        root.addView(TextView(this).apply {
            text = "Authenticated LAN service. Keep both devices on trusted home Wi-Fi. Never expose port 8765 to the internet."
            textSize = 14f
        })

        token = EditText(this).apply {
            hint = "Private token (20+ characters)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("token", ""))
        }
        root.addView(token)

        target = EditText(this).apply {
            hint = "Receiving mobile number"
            inputType = InputType.TYPE_CLASS_PHONE
            setText(prefs.getString("target", ""))
        }
        root.addView(target)

        root.addView(Button(this).apply {
            text = "Save settings"
            setOnClickListener {
                val secret = token.text.toString().trim()
                val phone = target.text.toString().trim()
                if (secret.length < 20 || phone.count { it.isDigit() } < 8) {
                    Toast.makeText(
                        this@MainActivity,
                        "Enter a 8+ character test token and a valid receiving number.",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    prefs.edit().putString("token", secret).putString("target", phone).apply()
                    status.text = "Settings saved securely on this phone."
                }
            }
        })

        root.addView(Button(this).apply {
            text = "Start remote-call server"
            setOnClickListener {
                val savedToken = prefs.getString("token", "") ?: ""
                val savedTarget = prefs.getString("target", "") ?: ""
                if (savedToken.length < 20 || savedTarget.count { it.isDigit() } < 8) {
                    status.text = "Save valid settings first."
                } else if (
                    checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED ||
                    checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(
                        arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS),
                        REQUEST_PERMISSIONS
                    )
                } else {
                    startServerService()
                }
            }
        })

        root.addView(Button(this).apply {
            text = "Stop server"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CallServerService::class.java))
                status.text = "Server stopped."
            }
        })

        root.addView(Button(this).apply {
            text = "Show phone Wi-Fi IP and port"
            setOnClickListener {
                status.text = "Phone IP: ${wifiIp() ?: "Not connected to Wi-Fi"}\nPort: 8765"
            }
        })

        status = TextView(this).apply {
            text = "Server is stopped."
            textSize = 15f
        }
        root.addView(status)
        setContentView(root)
    }

    private fun startServerService() {
        val intent = Intent(this, CallServerService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        status.text = "Server starting. Check the persistent notification."
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                startServerService()
            } else {
                status.text = "Call permissions were not granted."
            }
        }
    }

    private fun wifiIp(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull {
                it is Inet4Address && !it.isLoopbackAddress &&
                    (it.hostAddress.startsWith("192.168.") ||
                     it.hostAddress.startsWith("10.") ||
                     it.hostAddress.startsWith("172."))
            }?.hostAddress
    } catch (_: Exception) { null }

    companion object {
        private const val REQUEST_PERMISSIONS = 71
    }
}
