package com.tubepilot.tv

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Serves runtime-updatable JS modules (`tv_nav.js`, `yt_transcript.js`, `page_reader.js`,
 * `webai_bridge.js`) from `filesDir/js_overrides/` when overridden, falling back cleanly
 * to the APK's bundled `assets/js/` copies. Enables 1-second hot-reload via MCP or HTTP API
 * without recompiling or reinstalling the APK.
 */
class JsOverrideManager(
    filesDir: File,
    private val assetLoader: (String) -> String
) {
    data class ModuleMeta(
        val fileName: String,
        val assetPath: String,
        val resetGlobalJs: String
    )

    companion object {
        val MODULES: List<ModuleMeta> = listOf(
            ModuleMeta(
                fileName = "tv_nav.js",
                assetPath = "js/tv_nav.js",
                resetGlobalJs = "try{window.__tubePilotNav&&window.__tubePilotNav.clearFocusRing&&window.__tubePilotNav.clearFocusRing();}catch(_){}window.__tubePilotNav=undefined;"
            ),
            ModuleMeta(
                fileName = "yt_transcript.js",
                assetPath = "js/yt_transcript.js",
                resetGlobalJs = "window.__tubePilotExtractor=undefined;"
            ),
            ModuleMeta(
                fileName = "page_reader.js",
                assetPath = "js/page_reader.js",
                resetGlobalJs = "window.__tubePilotPageReader=undefined;"
            ),
            ModuleMeta(
                fileName = "webai_bridge.js",
                assetPath = "js/webai_bridge.js",
                resetGlobalJs = "window.__tubePilotWebAi=undefined;"
            )
        )

        private val byName: Map<String, ModuleMeta> = MODULES.associateBy { it.fileName }

        fun normalizeModuleName(raw: String): String {
            val clean = raw.trim().substringAfterLast('/').substringAfterLast('\\')
            return clean
        }

        fun resolveModule(raw: String): ModuleMeta? = byName[normalizeModuleName(raw)]
    }

    private val overrideDir: File = File(filesDir, "js_overrides")
    private var activeBuildVersionCode: Int = 0

    fun ensureForBuild(versionCode: Int) {
        activeBuildVersionCode = versionCode
        val stamp = File(overrideDir, ".version_code")
        val recorded = runCatching { stamp.readText(Charsets.UTF_8).trim().toIntOrNull() }.getOrNull()
        if (recorded != null && recorded != versionCode) {
            clearOverride(null)
        }
        if (overrideDir.exists() || stamp.exists()) {
            runCatching {
                if (!overrideDir.exists()) overrideDir.mkdirs()
                stamp.writeText(versionCode.toString(), Charsets.UTF_8)
            }
        }
    }

    fun loadModule(nameOrPath: String): String {
        val meta = resolveModule(nameOrPath)
            ?: return assetLoader(nameOrPath)
        val file = File(overrideDir, meta.fileName)
        if (file.isFile) {
            val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }
        return assetLoader(meta.assetPath)
    }

    fun getModuleSource(nameOrPath: String): JSONObject {
        val meta = resolveModule(nameOrPath)
            ?: return JSONObject().put("ok", false).put("error", "Unknown JS module: $nameOrPath")
        val file = File(overrideDir, meta.fileName)
        val overridden = file.isFile && file.length() > 0L
        val code = loadModule(meta.fileName)
        return JSONObject()
            .put("ok", true)
            .put("name", meta.fileName)
            .put("overridden", overridden)
            .put("bytes", code.toByteArray(Charsets.UTF_8).size)
            .put("code", code)
    }

    fun setOverride(nameOrPath: String, code: String): JSONObject {
        val meta = resolveModule(nameOrPath)
            ?: return JSONObject().put("ok", false).put("error", "Unknown JS module: $nameOrPath")
        if (code.isBlank()) {
            return JSONObject().put("ok", false).put("error", "Empty JS code")
        }
        if (!overrideDir.exists()) overrideDir.mkdirs()
        if (activeBuildVersionCode > 0) {
            runCatching { File(overrideDir, ".version_code").writeText(activeBuildVersionCode.toString(), Charsets.UTF_8) }
        }
        val file = File(overrideDir, meta.fileName)
        file.writeText(code, Charsets.UTF_8)
        return JSONObject()
            .put("ok", true)
            .put("name", meta.fileName)
            .put("overridden", true)
            .put("bytes", file.length())
    }

    fun clearOverride(nameOrPath: String? = null): JSONObject {
        if (nameOrPath.isNullOrBlank()) {
            val deleted = mutableListOf<String>()
            MODULES.forEach { m ->
                val f = File(overrideDir, m.fileName)
                if (f.exists() && f.delete()) deleted += m.fileName
            }
            return JSONObject()
                .put("ok", true)
                .put("cleared", JSONArray(deleted))
        }
        val meta = resolveModule(nameOrPath)
            ?: return JSONObject().put("ok", false).put("error", "Unknown JS module: $nameOrPath")
        val f = File(overrideDir, meta.fileName)
        val existed = f.exists()
        val removed = if (existed) f.delete() else false
        return JSONObject()
            .put("ok", true)
            .put("name", meta.fileName)
            .put("removed", removed)
    }

    fun listStatus(): JSONArray {
        val arr = JSONArray()
        MODULES.forEach { m ->
            val f = File(overrideDir, m.fileName)
            val isOver = f.isFile && f.length() > 0L
            arr.put(
                JSONObject()
                    .put("name", m.fileName)
                    .put("assetPath", m.assetPath)
                    .put("overridden", isOver)
                    .put("bytes", if (isOver) f.length() else 0L)
                    .put("updatedAtMs", if (isOver) f.lastModified() else 0L)
            )
        }
        return arr
    }
}
