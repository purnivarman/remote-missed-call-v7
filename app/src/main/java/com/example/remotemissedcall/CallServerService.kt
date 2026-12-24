package com.example.remotemissedcall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.telecom.TelecomManager
import java.io.BufferedInputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors

class CallServerService : Service() {
    @Volatile private var running = false
    @Volatile private var server: ServerSocket? = null
    private val workers = Executors.newCachedThreadPool()
    private val callWorker = Executors.newSingleThreadExecutor()
    private val mainHandler by lazy { Handler(mainLooper) }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Remote call server", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        startForeground(NOTIFICATION_ID, makeNotification("Starting local server"))
        running = true
        workers.execute { listen() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    private fun listen() {
        try {
            val ss = ServerSocket(PORT)
            server = ss
            notifyStatus("Listening on port $PORT")
            while (running) {
                val client = ss.accept()
                workers.execute { handle(client) }
            }
        } catch (e: Exception) {
            if (running) notifyStatus("Server error: ${e.javaClass.simpleName}")
        }
    }

    // Read HTTP lines byte-by-byte so buffered readers cannot consume bytes beyond headers.
    private fun readAsciiLine(input: BufferedInputStream, max: Int = 8192): String? {
        val bytes = ArrayList<Byte>()
        while (bytes.size < max) {
            val b = input.read()
            if (b == -1) return if (bytes.isEmpty()) null else bytes.toByteArray().toString(Charsets.US_ASCII)
            if (b == 10) break
            if (b != 13) bytes.add(b.toByte())
        }
        return bytes.toByteArray().toString(Charsets.US_ASCII)
    }

    private fun handle(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 5000
                val input = BufferedInputStream(client.getInputStream())
                val requestLine = readAsciiLine(input) ?: run {
                    respond(client, 400, "empty request"); return
                }
                var contentLength = 0
                var suppliedToken = ""
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("X-Call-Token:", true)) suppliedToken = line.substringAfter(":").trim()
                    if (line.startsWith("Content-Length:", true)) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                }
                // Consume a small request body, if supplied, before replying.
                var remaining = contentLength.coerceIn(0, 4096)
                while (remaining > 0) {
                    val skipped = input.skip(remaining.toLong()).toInt()
                    if (skipped <= 0) { if (input.read() == -1) break else remaining-- }
                    else remaining -= skipped
                }

                val parts = requestLine.split(" ")
                val method = parts.getOrNull(0).orEmpty()
                val path = parts.getOrNull(1)?.substringBefore("?").orEmpty()

                if (method == "GET" && path == "/health") {
                    respond(client, 200, "ok"); return
                }
                if (method != "POST" || path != "/trigger") {
                    respond(client, 404, "not found"); return
                }

                val prefs = getSharedPreferences("remote_call", MODE_PRIVATE)
                val expectedToken = prefs.getString("token", "").orEmpty()
                val tokenMatches = expectedToken.length >= 20 && MessageDigest.isEqual(
                    suppliedToken.toByteArray(Charsets.UTF_8),
                    expectedToken.toByteArray(Charsets.UTF_8)
                )
                if (!tokenMatches) {
                    notifyStatus("Rejected trigger: invalid token")
                    respond(client, 401, "unauthorized")
                    return
                }
                val number = prefs.getString("target", "").orEmpty().trim()
                if (number.count { it.isDigit() } < 8) {
                    notifyStatus("Rejected trigger: target number missing")
                    respond(client, 400, "target number is not configured"); return
                }

                // Acknowledge before attempting any telephony operation.
                respond(client, 202, "accepted")
                notifyStatus("Authenticated trigger received; preparing call")
                callWorker.execute { triggerCall(number) }
            } catch (e: Exception) {
                notifyStatus("Request error: ${e.javaClass.simpleName}")
                try { respond(client, 500, "server error: ${e.javaClass.simpleName}") } catch (_: Exception) {}
            }
        }
    }

    private fun respond(socket: Socket, code: Int, message: String) {
        val body = message.toByteArray(Charsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"
            401 -> "Unauthorized"; 404 -> "Not Found"; else -> "Internal Server Error"
        }
        val header = "HTTP/1.1 $code $reason\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.UTF_8)); write(body); flush()
        }
    }

    private fun triggerCall(number: String) {
        try {
            val telecom = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            mainHandler.post {
                try {
                    telecom.placeCall(Uri.fromParts("tel", number, null), android.os.Bundle())
                    notifyStatus("Call request sent; hang-up attempt in 8 seconds")
                    mainHandler.postDelayed({
                        try {
                            @Suppress("DEPRECATION")
                            val ended = telecom.endCall()
                            notifyStatus(if (ended) "Hang-up command accepted" else "Call attempted; Android did not confirm hang-up")
                        } catch (e: Exception) {
                            notifyStatus("Call attempted; hang-up failed: ${e.javaClass.simpleName}")
                        }
                    }, 8000)
                } catch (e: Exception) {
                    notifyStatus("Call failed: ${e.javaClass.simpleName}; check call permission and SIM")
                }
            }
        } catch (e: Exception) {
            notifyStatus("Call setup failed: ${e.javaClass.simpleName}")
        }
    }

    private fun makeNotification(message: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID).setContentTitle("Remote Missed Call")
                .setContentText(message).setSmallIcon(android.R.drawable.sym_action_call)
                .setContentIntent(pi).setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("Remote Missed Call").setContentText(message)
                .setSmallIcon(android.R.drawable.sym_action_call).setContentIntent(pi).setOngoing(true).build()
        }
    }

    private fun notifyStatus(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, makeNotification(message))
    }

    override fun onDestroy() {
        running = false
        try { server?.close() } catch (_: Exception) {}
        workers.shutdownNow()
        callWorker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val PORT = 8765
        private const val CHANNEL_ID = "remote_call"
        private const val NOTIFICATION_ID = 101
    }
}
