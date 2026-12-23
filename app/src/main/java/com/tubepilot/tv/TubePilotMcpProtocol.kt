package com.tubepilot.tv

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JVM Streamable HTTP MCP (JSON-RPC 2.0) protocol handler for TubePilot TV (:8778/mcp).
 * Enables Antigravity, OpenCode, and MCP-compatible agents to browse Google/Yandex/marketplaces/YouTube,
 * inspect/extract DOM elements, click/type/scroll across tabs, and manage TunXBox direct VPN bypass rules.
 */
object TubePilotMcpProtocol {
    const val MCP_PROTOCOL_VERSION = "2024-11-05"
    const val IMAGE_PAYLOAD_KEY = "_mcp_image_base64"

    data class HttpResponseData(
        val status: Int,
        val contentType: String,
        val body: String
    )

    interface Backend {
        fun statusJson(): JSONObject
        fun tabsJson(): JSONObject
        fun recentLogs(lines: Int): JSONArray
        fun openTabTool(args: JSONObject): JSONObject
        fun switchTabTool(args: JSONObject): JSONObject
        fun closeTabTool(args: JSONObject): JSONObject
        fun navigateTool(args: JSONObject): JSONObject
        fun extractPageTool(args: JSONObject): JSONObject
        fun clickTool(args: JSONObject): JSONObject
        fun typeTool(args: JSONObject): JSONObject
        fun scrollTool(args: JSONObject): JSONObject
        fun backTool(args: JSONObject): JSONObject
        fun reloadTool(args: JSONObject): JSONObject
        fun evalJsTool(args: JSONObject): JSONObject
        fun screenshotTool(): JSONObject
        fun sendKeyTool(args: JSONObject): JSONObject
        fun youtubeInfoTool(args: JSONObject): JSONObject
        fun bypassVpnTool(args: JSONObject): JSONObject
        fun googleSearchTool(args: JSONObject): JSONObject
        fun avitoSearchTool(args: JSONObject): JSONObject
        fun avitoItemTool(args: JSONObject): JSONObject
        fun updateJsTool(args: JSONObject): JSONObject
        fun splitViewTool(args: JSONObject): JSONObject
    }

    fun handleMcp(rawBody: String, backend: Backend): HttpResponseData {
        val req = runCatching { JSONObject(rawBody) }.getOrNull()
            ?: return jsonOk(mcpError(JSONObject.NULL, -32700, "Parse error"))
        val id = if (req.has("id")) req.get("id") else null
        val method = req.optString("method", "")
        if (method.isBlank()) {
            return jsonOk(mcpError(id ?: JSONObject.NULL, -32600, "Invalid Request"))
        }
        val params = req.optJSONObject("params") ?: JSONObject()
        if (id == null && method.startsWith("notifications/")) {
            return HttpResponseData(202, "application/json; charset=utf-8", "")
        }
        val responseId = id ?: JSONObject.NULL
        val result: JSONObject = when (method) {
            "initialize" -> JSONObject()
                .put("protocolVersion", MCP_PROTOCOL_VERSION)
                .put("serverInfo", JSONObject().put("name", "tubepilot-tv").put("version", "1.0.0"))
                .put(
                    "capabilities",
                    JSONObject()
                        .put("tools", JSONObject().put("listChanged", false))
                        .put("resources", JSONObject().put("subscribe", false).put("listChanged", false))
                )
            "ping" -> JSONObject()
            "tools/list" -> JSONObject().put("tools", toolDefinitions())
            "resources/list" -> JSONObject().put("resources", resourceDefinitions())
            "resources/read" -> {
                val rUri = params.optString("uri", "")
                val content = when (rUri) {
                    "tubepilot://status" -> backend.statusJson().toString(2)
                    "tubepilot://tabs" -> backend.tabsJson().toString(2)
                    "tubepilot://logs" -> JSONObject().put("logs", backend.recentLogs(120)).toString(2)
                    else -> return jsonOk(mcpError(responseId, -32602, "Unknown resource: $rUri"))
                }
                JSONObject().put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("uri", rUri)
                            .put("mimeType", "application/json")
                            .put("text", content)
                    )
                )
            }
            "tools/call" -> return jsonOk(handleToolCall(responseId, params, backend))
            else -> return jsonOk(mcpError(responseId, -32601, "Method not found: $method"))
        }
        return jsonOk(JSONObject().put("jsonrpc", "2.0").put("id", responseId).put("result", result))
    }

    private fun handleToolCall(id: Any, params: JSONObject, backend: Backend): JSONObject {
        val name = params.optString("name", "")
        val args = params.optJSONObject("arguments") ?: JSONObject()
        val payload = try {
            when (name) {
                "tubepilot_status" -> backend.statusJson()
                "tubepilot_list_tabs" -> backend.tabsJson()
                "tubepilot_open_tab" -> backend.openTabTool(args)
                "tubepilot_switch_tab" -> backend.switchTabTool(args)
                "tubepilot_close_tab" -> backend.closeTabTool(args)
                "tubepilot_navigate" -> backend.navigateTool(args)
                "tubepilot_extract_page" -> backend.extractPageTool(args)
                "tubepilot_click" -> backend.clickTool(args)
                "tubepilot_type" -> backend.typeTool(args)
                "tubepilot_scroll" -> backend.scrollTool(args)
                "tubepilot_back" -> backend.backTool(args)
                "tubepilot_reload" -> backend.reloadTool(args)
                "tubepilot_eval_js" -> backend.evalJsTool(args)
                "tubepilot_screenshot" -> backend.screenshotTool()
                "tubepilot_send_key" -> backend.sendKeyTool(args)
                "tubepilot_youtube_info" -> backend.youtubeInfoTool(args)
                "tubepilot_bypass_vpn" -> backend.bypassVpnTool(args)
                "tubepilot_google_search" -> backend.googleSearchTool(args)
                "tubepilot_avito_search" -> backend.avitoSearchTool(args)
                "tubepilot_avito_item" -> backend.avitoItemTool(args)
                "tubepilot_update_js" -> backend.updateJsTool(args)
                "tubepilot_split_view" -> backend.splitViewTool(args)
                else -> return mcpError(id, -32602, "Unknown tool: $name")
            }
        } catch (t: Throwable) {
            return mcpToolResult(
                id,
                JSONObject().put("ok", false).put("error", t.message ?: t.javaClass.simpleName),
                isError = true
            )
        }
        val errored = payload.has("error") && !payload.optBoolean("ok", true)
        return mcpToolResult(id, payload, isError = errored)
    }

    private fun mcpToolResult(id: Any, payload: JSONObject, isError: Boolean): JSONObject {
        val content = JSONArray()
        val copy = JSONObject(payload.toString())
        val imageBase64 = copy.optString(IMAGE_PAYLOAD_KEY, "")
        if (imageBase64.isNotBlank()) {
            copy.remove(IMAGE_PAYLOAD_KEY)
            content.put(
                JSONObject()
                    .put("type", "image")
                    .put("data", imageBase64)
                    .put("mimeType", copy.optString("mimeType", "image/png"))
            )
        }
        content.put(JSONObject().put("type", "text").put("text", copy.toString(2)))
        return JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", JSONObject().put("content", content).put("isError", isError))
    }

    private fun mcpError(id: Any, code: Int, msg: String): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("error", JSONObject().put("code", code).put("message", msg))

    private fun tool(name: String, description: String, inputSchema: JSONObject): JSONObject =
        JSONObject()
            .put("name", name)
            .put("description", description)
            .put("inputSchema", inputSchema)

    private fun schema(props: JSONObject = JSONObject(), required: List<String> = emptyList()): JSONObject =
        JSONObject()
            .put("type", "object")
            .put("properties", props)
            .apply {
                if (required.isNotEmpty()) put("required", JSONArray(required))
            }

    private fun tabIdProp() = JSONObject()
        .put("type", "string")
        .put("description", "Target tab id ('youtube', 'tab_1', or provider id). Omit for active visible tab.")

    private fun engineEnum() = JSONArray(
        listOf("direct_url", "google", "yandex", "duckduckgo", "bing", "youtube", "ozon", "wildberries", "avito", "hh")
    )

    fun toolDefinitions(): JSONArray = JSONArray().apply {
        put(tool("tubepilot_status", "Get live app status, active tab URL/title, TunXBox bypass config, and memory metrics.", schema()))
        put(tool("tubepilot_list_tabs", "List all open tabs ('youtube', custom browser 'tab_N' with directBypass flag, and loaded webai tabs).", schema()))
        put(
            tool(
                "tubepilot_open_tab",
                "Open a URL or search query on Google, Yandex, DuckDuckGo, Bing, YouTube, Ozon, Wildberries, Avito, or hh.ru in a browser tab (optionally bypassing VPN directly for Russian/custom sites).",
                schema(
                    JSONObject()
                        .put("url_or_query", JSONObject().put("type", "string").put("description", "Target URL or search query text"))
                        .put("engine", JSONObject().put("type", "string").put("enum", engineEnum()))
                        .put("direct_bypass", JSONObject().put("type", "boolean").put("description", "Route host directly bypassing VPN via TunXBox (.ru sites default auto if RU detection enabled)"))
                        .put("wait_sec", JSONObject().put("type", "number").put("description", "Seconds to wait for page finish (default 5)")),
                    listOf("url_or_query")
                )
            )
        )
        put(
            tool(
                "tubepilot_switch_tab",
                "Switch foreground view to an existing tab ('youtube', 'tab_1', or webai provider id).",
                schema(
                    JSONObject().put("tab_id", tabIdProp()),
                    listOf("tab_id")
                )
            )
        )
        put(
            tool(
                "tubepilot_close_tab",
                "Close an open custom browser tab ('tab_N').",
                schema(
                    JSONObject().put("tab_id", tabIdProp()),
                    listOf("tab_id")
                )
            )
        )
        put(
            tool(
                "tubepilot_navigate",
                "Navigate the active tab or a specified tab_id to a URL or search query.",
                schema(
                    JSONObject()
                        .put("url_or_query", JSONObject().put("type", "string"))
                        .put("engine", JSONObject().put("type", "string").put("enum", engineEnum()))
                        .put("tab_id", tabIdProp())
                        .put("direct_bypass", JSONObject().put("type", "boolean"))
                        .put("wait_sec", JSONObject().put("type", "number")),
                    listOf("url_or_query")
                )
            )
        )
        put(
            tool(
                "tubepilot_extract_page",
                "Extract readable page text and indexed interactive elements [1..N] (buttons, inputs, links, tabs) from active or specified tab_id.",
                schema(
                    JSONObject()
                        .put("tab_id", tabIdProp())
                        .put("max_chars", JSONObject().put("type", "integer").put("description", "Max body text characters (default 14000)"))
                        .put("max_elements", JSONObject().put("type", "integer").put("description", "Max interactive elements to index (default 60)"))
                )
            )
        )
        put(
            tool(
                "tubepilot_click",
                "Click an interactive element on active or specified tab_id by element index (el), data-marker (marker), CSS selector, or visible text/label (with optional nth match index and wait_sec).",
                schema(
                    JSONObject()
                        .put("tab_id", tabIdProp())
                        .put("el", JSONObject().put("type", "integer").put("description", "1-based index [N] from tubepilot_extract_page or tubepilot_avito_search"))
                        .put("marker", JSONObject().put("type", "string").put("description", "Exact or partial data-marker attribute (e.g. 'entry-button/button-geo', 'entry-button/button-filters')"))
                        .put("selector", JSONObject().put("type", "string").put("description", "CSS selector fallback"))
                        .put("text", JSONObject().put("type", "string").put("description", "Visible text, label, or aria-label substring"))
                        .put("nth", JSONObject().put("type", "integer").put("description", "0-based match index when multiple elements match (default 0)"))
                        .put("native_tap", JSONObject().put("type", "boolean").put("description", "Dispatch real Android touchscreen MotionEvent tap at element coordinates (default true, required by React drawers on Avito)"))
                        .put("wait_sec", JSONObject().put("type", "number").put("description", "Seconds to wait after clicking so drawers/navigation settle (default 0.3)"))
                )
            )
        )
        put(
            tool(
                "tubepilot_type",
                "Type text into an input/textarea on active or specified tab_id (triggers React/Vue input events) by el, data-marker, CSS selector, or placeholder/aria-label, and optionally press Enter/submit.",
                schema(
                    JSONObject()
                        .put("text", JSONObject().put("type", "string"))
                        .put("tab_id", tabIdProp())
                        .put("el", JSONObject().put("type", "integer"))
                        .put("marker", JSONObject().put("type", "string").put("description", "Target data-marker (e.g. 'search/input')"))
                        .put("selector", JSONObject().put("type", "string"))
                        .put("placeholder", JSONObject().put("type", "string").put("description", "Match input by placeholder or aria-label substring"))
                        .put("clear", JSONObject().put("type", "boolean").put("description", "Clear existing input value first (default true)"))
                        .put("submit", JSONObject().put("type", "boolean").put("description", "Press Enter / submit form after typing (default false)"))
                        .put("wait_sec", JSONObject().put("type", "number").put("description", "Seconds to wait after typing (default 0.2)")),
                    listOf("text")
                )
            )
        )
        put(
            tool(
                "tubepilot_scroll",
                "Scroll a page or scrollable container on active or specified tab_id.",
                schema(
                    JSONObject()
                        .put("tab_id", tabIdProp())
                        .put("dir", JSONObject().put("type", "string").put("enum", JSONArray(listOf("down", "up", "top", "bottom"))))
                        .put("pixels", JSONObject().put("type", "integer"))
                        .put("selector", JSONObject().put("type", "string"))
                )
            )
        )
        put(tool("tubepilot_back", "Navigate back in history on active or specified tab_id.", schema(JSONObject().put("tab_id", tabIdProp()))))
        put(tool("tubepilot_reload", "Reload active or specified tab_id.", schema(JSONObject().put("tab_id", tabIdProp()))))
        put(
            tool(
                "tubepilot_eval_js",
                "Execute JavaScript expression or IIFE inside active or specified tab_id and return its result.",
                schema(
                    JSONObject()
                        .put("js", JSONObject().put("type", "string"))
                        .put("tab_id", tabIdProp()),
                    listOf("js")
                )
            )
        )
        put(tool("tubepilot_screenshot", "Capture current UI screenshot as PNG image.", schema()))
        put(
            tool(
                "tubepilot_send_key",
                "Send Android TV remote key event (UP, DOWN, LEFT, RIGHT, CENTER/OK, BACK, MENU, ENTER).",
                schema(
                    JSONObject().put("key", JSONObject().put("type", "string")),
                    listOf("key")
                )
            )
        )
        put(
            tool(
                "tubepilot_youtube_info",
                "Extract transcript or video description + viewer comments from the currently open YouTube video.",
                schema(
                    JSONObject()
                        .put("kind", JSONObject().put("type", "string").put("enum", JSONArray(listOf("transcript", "description_comments"))))
                        .put("include_timestamps", JSONObject().put("type", "boolean")),
                    listOf("kind")
                )
            )
        )
        put(
            tool(
                "tubepilot_bypass_vpn",
                "List, add, remove, or clear domains routed directly bypassing VPN via TunXBox (:8766), or enable TunXBox RU Protection (.ru/.rf).",
                schema(
                    JSONObject()
                        .put("action", JSONObject().put("type", "string").put("enum", JSONArray(listOf("status", "list", "add", "remove", "set", "clear", "enable_ru"))))
                        .put("domains", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")))
                        .put("reload", JSONObject().put("type", "boolean")),
                    listOf("action")
                )
            )
        )
        put(
            tool(
                "tubepilot_google_search",
                "Search Google in a browser tab and return structured ranked search results [{rank, el, title, url, snippet}], Answer Box, and compact page text.",
                schema(
                    JSONObject()
                        .put("query", JSONObject().put("type", "string").put("description", "Google search query"))
                        .put("tab_id", tabIdProp())
                        .put("direct_bypass", JSONObject().put("type", "boolean").put("description", "Bypass VPN for Google (default false)"))
                        .put("max_results", JSONObject().put("type", "integer").put("description", "Max organic results to return (default 10, max 20)"))
                        .put("max_chars", JSONObject().put("type", "integer").put("description", "Max fallback pageText characters (default 8000)"))
                        .put("open_first", JSONObject().put("type", "boolean").put("description", "If true, navigate straight into result #1 after extracting SERP"))
                        .put("wait_sec", JSONObject().put("type", "number").put("description", "Seconds to wait for SERP load (default 6)")),
                    listOf("query")
                )
            )
        )
        put(
            tool(
                "tubepilot_avito_search",
                "Search Avito with full structured parameters: query, region/city, category, price_min/max, sort, seller_type, delivery_only, district, metro, arbitrary filter labels, and page. Routes directly bypassing VPN via TunXBox and returns structured listings [{rank, el, itemId, title, priceRub, priceText, seller, location, dateText, deliveryText, url}] + available filter chips.",
                schema(
                    JSONObject()
                        .put("query", JSONObject().put("type", "string").put("description", "Search query (e.g. 'посудомоечная машина')"))
                        .put("region", JSONObject().put("type", "string").put("description", "City/region name or slug (e.g. 'Москва', 'moskva', 'Санкт-Петербург', 'СПб', 'Казань', 'Россия')"))
                        .put("category", JSONObject().put("type", "string").put("description", "Category name or slug (e.g. 'Бытовая техника', 'bytovaya_tehnika', 'telefony', 'kvartiry', 'avtomobili')"))
                        .put("price_min", JSONObject().put("type", "integer").put("description", "Minimum price in RUB (pmin)"))
                        .put("price_max", JSONObject().put("type", "integer").put("description", "Maximum price in RUB (pmax)"))
                        .put("sort", JSONObject().put("type", "string").put("enum", JSONArray(listOf("default", "cheapest", "expensive", "newest"))))
                        .put("condition", JSONObject().put("type", "string").put("enum", JSONArray(listOf("all", "used", "new"))))
                        .put("seller_type", JSONObject().put("type", "string").put("enum", JSONArray(listOf("all", "private", "company"))))
                        .put("delivery_only", JSONObject().put("type", "boolean").put("description", "Only listings with Avito Delivery"))
                        .put("district", JSONObject().put("type", "string").put("description", "Optional district/area inside the city (applied via Avito geo drawer, e.g. 'Тверской', 'ЦАО')"))
                        .put("metro", JSONObject().put("type", "string").put("description", "Optional metro station name (applied via Avito geo drawer, e.g. 'Белорусская')"))
                        .put("filters", JSONObject().put("type", "object").put("description", "Optional map of Avito filter chip/option labels to click (e.g. {\"Состояние\": \"Б/у\", \"Тип установки\": \"Настольная\"})"))
                        .put("page", JSONObject().put("type", "integer").put("description", "Results page number (default 1)"))
                        .put("max_results", JSONObject().put("type", "integer").put("description", "Max listings to return (default 20, max 50)"))
                        .put("tab_id", tabIdProp())
                        .put("wait_sec", JSONObject().put("type", "number").put("description", "Seconds to wait for page load (default 6)"))
                )
            )
        )
        put(
            tool(
                "tubepilot_avito_item",
                "Open an Avito listing URL (or read the currently open Avito listing tab) and return structured details: title, priceRub, reserved, deliveryAvailable, location, characteristics map, description, and action buttons.",
                schema(
                    JSONObject()
                        .put("url", JSONObject().put("type", "string").put("description", "Optional Avito listing URL to open in tab_id"))
                        .put("tab_id", tabIdProp())
                        .put("wait_sec", JSONObject().put("type", "number").put("description", "Seconds to wait if url is provided (default 5)"))
                )
            )
        )
        put(
            tool(
                "tubepilot_update_js",
                "Hot-reload TubePilot runtime JS modules (tv_nav.js, yt_transcript.js, page_reader.js, webai_bridge.js) without rebuilding or reinstalling the APK.",
                schema(
                    JSONObject()
                        .put("action", JSONObject().put("type", "string").put("enum", JSONArray(listOf("list", "get", "set", "clear"))))
                        .put("name", JSONObject().put("type", "string").put("enum", JSONArray(listOf("tv_nav.js", "yt_transcript.js", "page_reader.js", "webai_bridge.js"))))
                        .put("code", JSONObject().put("type", "string").put("description", "Full JS source for action=set")),
                    listOf("action")
                )
            )
        )
        put(
            tool(
                "tubepilot_split_view",
                "Show 1, 2, 3, or 4 tabs simultaneously side-by-side / 2x2 grid on screen, switch active split pane, or query current split layout.",
                schema(
                    JSONObject()
                        .put("count", JSONObject().put("type", "integer").put("description", "Number of visible simultaneous panes: 1 (fullscreen single), 2, 3, or 4"))
                        .put("tab_ids", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "Optional ordered list of tab IDs ('youtube', 'tab_1', 'deepseek', etc.)"))
                        .put("active_tab_id", JSONObject().put("type", "string").put("description", "Which pane receives input focus and highlight border"))
                )
            )
        )
    }

    private fun resourceDefinitions(): JSONArray = JSONArray()
        .put(JSONObject().put("uri", "tubepilot://status").put("name", "TubePilot TV Status").put("mimeType", "application/json"))
        .put(JSONObject().put("uri", "tubepilot://tabs").put("name", "Open Browser Tabs").put("mimeType", "application/json"))
        .put(JSONObject().put("uri", "tubepilot://logs").put("name", "Recent Telemetry Logs").put("mimeType", "application/json"))

    private fun jsonOk(obj: JSONObject) = HttpResponseData(200, "application/json; charset=utf-8", obj.toString())
}
