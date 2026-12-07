package com.sprawl.colin.terminal

import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

data class InboxItem(
    val id: Int,
    val sender: String,
    val text: String,
    val timestamp: Long
)

/**
 * DETERMINISTIC HTTP CLIENT FOR WRIST_LINK DAEMON (PORT 8765)
 * ==============================================================================
 * Connects outbound over local Wi-Fi. Supports bi-directional messaging,
 * sensor streaming, and status verification. Zero third-party dependencies.
 * ==============================================================================
 */
class RigClient(private var rigHostIp: String = "192.168.1.71", private val port: Int = 8765) {

    fun updateHost(newIp: String) {
        rigHostIp = newIp.trim()
    }

    fun getHostIp(): String = rigHostIp

    fun checkStatus(timeoutMs: Int = 3000, onResult: (Result<String>) -> Unit) {
        thread {
            val urlString = "http://$rigHostIp:$port/status"
            val result = runCatching {
                val conn = URL(urlString).openConnection() as HttpURLConnection
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.requestMethod = "GET"
                try {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
            }
            onResult(result)
        }
    }

    fun pushTelemetry(
        hr: Int,
        rmssd: Int?,
        timeoutMs: Int = 3000,
        onResult: (Result<String>) -> Unit
    ) {
        thread {
            val urlString = "http://$rigHostIp:$port/telemetry"
            // rmssd null = unmeasured. The rig reads null as "no HRV yet",
            // never as a number we invented.
            val jsonPayload = """{"hr":$hr,"rmssd":${rmssd ?: "null"}}"""
            val result = runCatching {
                val conn = URL(urlString).openConnection() as HttpURLConnection
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                
                try {
                    OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                        writer.write(jsonPayload)
                        writer.flush()
                    }
                    conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
            }
            onResult(result)
        }
    }

    fun sendMessage(
        sender: String,
        text: String,
        timeoutMs: Int = 3500,
        onResult: (Result<String>) -> Unit
    ) {
        thread {
            val urlString = "http://$rigHostIp:$port/msg"
            val payload = JSONObject().apply {
                put("sender", sender)
                put("text", text)
                put("timestamp", System.currentTimeMillis())
            }.toString()

            val result = runCatching {
                val conn = URL(urlString).openConnection() as HttpURLConnection
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")

                try {
                    OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                        writer.write(payload)
                        writer.flush()
                    }
                    conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
            }
            onResult(result)
        }
    }

    fun pollInbox(
        sinceId: Int,
        timeoutMs: Int = 2500,
        onResult: (Result<String>) -> Unit
    ) {
        thread {
            val urlString = "http://$rigHostIp:$port/inbox?since=$sinceId"
            val result = runCatching {
                val conn = URL(urlString).openConnection() as HttpURLConnection
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.requestMethod = "GET"
                try {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
            }
            onResult(result)
        }
    }
}
