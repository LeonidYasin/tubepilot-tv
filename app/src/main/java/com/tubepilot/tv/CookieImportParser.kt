package com.tubepilot.tv

/**
 * Pure Kotlin parser converting semicolon Cookie headers, Cookie-Editor JSON exports,
 * or Netscape cookies.txt dumps into Android CookieManager Set-Cookie header strings.
 */
object CookieImportParser {

    data class CookieEntry(
        val url: String,
        val header: String
    )

    private val jsonObjectRegex = Regex("""\{([^{}]+)\}""")
    private val jsonStringFieldRegex = Regex(""""([A-Za-z0-9_]+)"\s*:\s*"((?:[^"\\]|\\.)*)"""")
    private val jsonBoolFieldRegex = Regex(""""([A-Za-z0-9_]+)"\s*:\s*(true|false)""")

    fun parseToEntries(rawInput: String, fallbackUrl: String = "https://www.youtube.com"): List<CookieEntry> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return emptyList()

        // 1. Cookie-Editor / DevTools JSON array or object list
        if (trimmed.startsWith("[") || (trimmed.startsWith("{") && trimmed.contains("\"name\""))) {
            val fromJson = parseJsonCookies(trimmed, fallbackUrl)
            if (fromJson.isNotEmpty()) return fromJson
        }

        // 2. Netscape HTTP Cookie File (tab-separated 7 columns)
        val netscapeLines = trimmed.lines().map { it.trim() }.filter { line ->
            line.isNotEmpty() && (!line.startsWith("#") || line.startsWith("#HttpOnly_"))
        }
        if (netscapeLines.any { it.count { ch -> ch == '\t' } >= 6 }) {
            val fromNetscape = parseNetscapeCookies(netscapeLines, fallbackUrl)
            if (fromNetscape.isNotEmpty()) return fromNetscape
        }

        // 3. Raw Cookie header string or newline-separated Set-Cookie headers
        return trimmed.split(";", "\n")
            .map { it.trim() }
            .filter { line ->
                val eqIdx = line.indexOf('=')
                eqIdx > 0 && !line.substring(0, eqIdx).contains(' ')
            }
            .map { rawPair ->
                val header = when {
                    rawPair.contains("Domain=", ignoreCase = true) -> rawPair
                    rawPair.startsWith("__Host-") -> "$rawPair; Path=/; Secure"
                    else -> "$rawPair; Domain=.youtube.com; Path=/; Secure"
                }
                CookieEntry(url = targetUrlForHeader(header, fallbackUrl), header = header)
            }
    }

    fun targetUrlForHeader(setCookieHeader: String, fallbackUrl: String = "https://www.youtube.com"): String {
        val lower = setCookieHeader.lowercase()
        return when {
            lower.contains("domain=.google.com") || lower.contains("domain=accounts.google.com") -> "https://accounts.google.com"
            lower.contains("domain=.youtube.com") || lower.contains("domain=www.youtube.com") -> "https://www.youtube.com"
            else -> fallbackUrl
        }
    }

    private fun parseJsonCookies(raw: String, fallbackUrl: String): List<CookieEntry> {
        val entries = mutableListOf<CookieEntry>()
        for (match in jsonObjectRegex.findAll(raw)) {
            val block = match.groupValues[1]
            val strMap = mutableMapOf<String, String>()
            for (f in jsonStringFieldRegex.findAll(block)) {
                strMap[f.groupValues[1]] = unescapeJson(f.groupValues[2])
            }
            val boolMap = mutableMapOf<String, Boolean>()
            for (b in jsonBoolFieldRegex.findAll(block)) {
                boolMap[b.groupValues[1]] = b.groupValues[2].toBoolean()
            }
            val name = strMap["name"].orEmpty().trim()
            val value = strMap["value"] ?: continue
            if (name.isEmpty()) continue

            val domain = strMap["domain"]?.trim()?.ifEmpty { ".youtube.com" } ?: ".youtube.com"
            if (!isAllowedAuthDomain(domain)) continue
            val path = strMap["path"]?.trim()?.ifEmpty { "/" } ?: "/"
            val secure = boolMap["secure"] ?: true
            val httpOnly = boolMap["httpOnly"] ?: false
            val header = buildHeader(name, value, domain, path, secure, httpOnly)
            entries += CookieEntry(targetUrlForHeader(header, fallbackUrl), header)
        }
        return entries
    }

    private fun parseNetscapeCookies(lines: List<String>, fallbackUrl: String): List<CookieEntry> {
        val entries = mutableListOf<CookieEntry>()
        for (rawLine in lines) {
            val httpOnly = rawLine.startsWith("#HttpOnly_")
            val cleanLine = if (httpOnly) rawLine.removePrefix("#HttpOnly_") else rawLine
            val cols = cleanLine.split('\t')
            if (cols.size < 7) continue
            val domain = cols[0].trim()
            val path = cols[2].trim().ifEmpty { "/" }
            val secure = cols[3].trim().equals("TRUE", ignoreCase = true)
            val name = cols[5].trim()
            val value = cols[6].trim()
            if (name.isEmpty() || !isAllowedAuthDomain(domain)) continue
            val header = buildHeader(name, value, domain, path, secure, httpOnly)
            entries += CookieEntry(targetUrlForHeader(header, fallbackUrl), header)
        }
        return entries
    }

    private fun buildHeader(
        name: String,
        value: String,
        domain: String,
        path: String,
        secure: Boolean,
        httpOnly: Boolean
    ): String {
        val sb = StringBuilder()
        sb.append(name).append('=').append(value)
        sb.append("; Domain=").append(domain)
        sb.append("; Path=").append(path)
        if (secure) sb.append("; Secure")
        if (httpOnly) sb.append("; HttpOnly")
        return sb.toString()
    }

    private fun isAllowedAuthDomain(domain: String): Boolean {
        val clean = domain.lowercase().trimStart('.')
        return clean == "youtube.com" || clean.endsWith(".youtube.com") ||
            clean == "google.com" || clean.endsWith(".google.com") ||
            clean == "youtu.be"
    }

    private fun unescapeJson(s: String): String {
        return s.replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\/", "/")
    }
}
