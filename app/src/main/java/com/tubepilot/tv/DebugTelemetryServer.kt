package com.tubepilot.tv

import android.content.Context
import android.view.KeyEvent
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * Embedded localhost/LAN HTTP debug, telemetry, screenshot, remote-control, and APK push server (:8778).
 * Enforces private-LAN/loopback access and Bearer token auth for non-loopback peers.
 */
class DebugTelemetryServer(
    private val appContext: Context,
    bindHost: String,
    port: Int,
    private val expectedTokenProvider: () -> String,
    private val backend: Backend
) : NanoHTTPD(bindHost, port) {

    interface Backend {
        fun getStatusJson(): JSONObject
        fun getTabsJson(): JSONObject
        fun getSnapshotJson(tabId: String? = null): JSONObject
        fun getUiAuditJson(): JSONObject
        fun evalJs(js: String, tabId: String? = null): JSONObject
        fun dispatchRemoteKey(keyCode: Int): JSONObject
        fun performAction(req: JSONObject): JSONObject
        fun importCookies(url: String, cookies: List<String>): JSONObject
        fun captureScreenshotPng(): ByteArray?
    }

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri ?: "/"
        val method = session.method.name
        val remoteIp = session.remoteIpAddress ?: ""
        val isLocal = remoteIp == "127.0.0.1" || remoteIp == "::1" || remoteIp == "0:0:0:0:0:0:0:1"

        if (uri == "/api/v1/health" && method == "GET") {
            return jsonOk(
                JSONObject()
                    .put("status", "ready")
                    .put("app", "TubePilot TV")
                    .put("version", BuildConfig.VERSION_NAME)
                    .put("versionCode", BuildConfig.VERSION_CODE)
                    .put("port", listeningPort)
            )
        }

        val token = expectedTokenProvider().trim()
        if (!isLocal && token.isNotEmpty()) {
            val auth = session.headers["authorization"].orEmpty()
            if (auth != "Bearer $token") {
                return jsonError(Response.Status.UNAUTHORIZED, "Invalid or missing Bearer token")
            }
        }

        // Handle raw APK push stream before NanoHTTPD parseBody()
        if (uri == "/api/v1/update/apk" && method == "POST") {
            val length = session.headers["content-length"]?.toLongOrNull()
                ?: return jsonError(Response.Status.BAD_REQUEST, "Content-Length required")
            val query = session.parameters
            return try {
                val res = ApkPushInstaller.receiveRawStream(
                    context = appContext,
                    input = session.inputStream,
                    contentLength = length,
                    fileName = query["file_name"]?.firstOrNull(),
                    expectedSha256 = query["sha256"]?.firstOrNull(),
                    install = query["install"]?.firstOrNull()?.equals("false", ignoreCase = true) != true
                )
                TelemetryLogBuffer.record("UPDATE", "APK push verified: ${res.optString("fileName")} v${res.optString("versionName")}")
                jsonOk(res)
            } catch (t: Throwable) {
                TelemetryLogBuffer.record("UPDATE", "APK push failed: ${t.message}", isError = true)
                jsonError(Response.Status.BAD_REQUEST, t.message ?: t.javaClass.simpleName)
            }
        }

        val body = if (method == "POST" || method == "PUT") {
            runCatching {
                val files = HashMap<String, String>()
                session.parseBody(files)
                files["postData"].orEmpty()
            }.getOrDefault("")
        } else {
            ""
        }

        return try {
            when {
                uri == "/" && method == "GET" -> newFixedLengthResponse(
                    Response.Status.OK,
                    "text/plain; charset=utf-8",
                    "TubePilot TV Telemetry :$listeningPort\nEndpoints: /api/v1/health, /api/v1/status, /api/v1/tabs, /api/v1/logs, /api/v1/screenshot, /api/v1/snapshot?tabId=..., /api/v1/ui_audit, POST /api/v1/eval, POST /api/v1/key, POST /api/v1/action, POST /api/v1/update/apk"
                )
                uri == "/api/v1/status" && method == "GET" -> jsonOk(backend.getStatusJson())
                uri == "/api/v1/tabs" && method == "GET" -> jsonOk(backend.getTabsJson())
                uri == "/api/v1/logs" && method == "GET" -> {
                    val lines = session.parameters["lines"]?.firstOrNull()?.toIntOrNull() ?: 120
                    jsonOk(JSONObject().put("logs", TelemetryLogBuffer.recent(lines)))
                }
                uri == "/api/v1/snapshot" && method == "GET" -> {
                    val tabId = session.parameters["tabId"]?.firstOrNull()
                    jsonOk(backend.getSnapshotJson(tabId))
                }
                uri == "/api/v1/ui_audit" && method == "GET" -> jsonOk(backend.getUiAuditJson())
                uri == "/api/v1/screenshot" && method == "GET" -> {
                    val png = backend.captureScreenshotPng()
                    if (png == null || png.isEmpty()) {
                        jsonError(Response.Status.INTERNAL_ERROR, "Screenshot capture unavailable")
                    } else {
                        newFixedLengthResponse(
                            Response.Status.OK,
                            "image/png",
                            ByteArrayInputStream(png),
                            png.size.toLong()
                        )
                    }
                }
                uri == "/api/v1/eval" && method == "POST" -> {
                    val req = parseJsonOrEmpty(body)
                    val js = req.optString("js", "")
                    val tabId = req.optString("tabId", "").takeIf { it.isNotBlank() }
                    if (js.isBlank()) return jsonError(Response.Status.BAD_REQUEST, "Missing js")
                    jsonOk(backend.evalJs(js, tabId))
                }
                uri == "/api/v1/key" && method == "POST" -> {
                    val req = parseJsonOrEmpty(body)
                    val keyCode = resolveKeyCode(req)
                        ?: return jsonError(Response.Status.BAD_REQUEST, "Unknown key or missing keyCode")
                    jsonOk(backend.dispatchRemoteKey(keyCode))
                }
                uri == "/api/v1/action" && method == "POST" -> {
                    val req = parseJsonOrEmpty(body)
                    jsonOk(backend.performAction(req))
                }
                uri == "/api/v1/cookies" && method == "POST" -> {
                    val req = parseJsonOrEmpty(body)
                    val url = req.optString("url", "https://www.youtube.com")
                    val arr = req.optJSONArray("cookies") ?: JSONArray()
                    val cookies = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                    jsonOk(backend.importCookies(url, cookies))
                }
                else -> jsonError(Response.Status.NOT_FOUND, "Not found")
            }
        } catch (t: Throwable) {
            jsonError(Response.Status.INTERNAL_ERROR, t.message ?: t.javaClass.simpleName)
        }
    }

    private fun resolveKeyCode(req: JSONObject): Int? {
        if (req.has("keyCode")) {
            return req.optInt("keyCode", -1).takeIf { it > 0 }
        }
        return when (req.optString("key", "").uppercase()) {
            "UP", "DPAD_UP" -> KeyEvent.KEYCODE_DPAD_UP
            "DOWN", "DPAD_DOWN" -> KeyEvent.KEYCODE_DPAD_DOWN
            "LEFT", "DPAD_LEFT" -> KeyEvent.KEYCODE_DPAD_LEFT
            "RIGHT", "DPAD_RIGHT" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "OK", "CENTER", "DPAD_CENTER" -> KeyEvent.KEYCODE_DPAD_CENTER
            "ENTER" -> KeyEvent.KEYCODE_ENTER
            "MENU" -> KeyEvent.KEYCODE_MENU
            "BACK" -> KeyEvent.KEYCODE_BACK
            "PLAY_PAUSE", "MEDIA_PLAY_PAUSE" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            else -> null
        }
    }

    private fun parseJsonOrEmpty(raw: String): JSONObject {
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun jsonOk(obj: JSONObject): Response {
        return newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", obj.toString())
    }

    private fun jsonError(status: Response.Status, msg: String): Response {
        val obj = JSONObject().put("ok", false).put("error", msg)
        return newFixedLengthResponse(status, "application/json; charset=utf-8", obj.toString())
    }
}
