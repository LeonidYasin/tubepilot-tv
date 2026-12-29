package com.tubepilot.tv

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.StatFs
import android.webkit.WebView
import java.io.File
import java.util.Locale

/**
 * Provides live About diagnostics, bundled README, and remote-control Help guide
 * for the mandatory System Menu.
 */
object SystemDocs {

    fun buildAboutText(context: Context, prefs: AppPrefs, webAiPoolSummary: String): String {
        val webViewPkg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WebView.getCurrentWebViewPackage()?.let { "${it.packageName} (${it.versionName})" }
        } else {
            null
        } ?: "Системный Android WebView"

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalMb = memInfo.totalMem / (1024L * 1024L)
        val availMb = memInfo.availMem / (1024L * 1024L)
        val thresholdMb = memInfo.threshold / (1024L * 1024L)
        val pssMb = runCatching {
            (am?.getProcessMemoryInfo(intArrayOf(Process.myPid()))?.firstOrNull()?.totalPss ?: 0) / 1024
        }.getOrDefault(0)
        val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
        val diskFreeMb = (stat?.availableBytes ?: 0L) / (1024L * 1024L)
        val diskTotalMb = (stat?.totalBytes ?: 0L) / (1024L * 1024L)
        val cacheBytes = dirSizeBytes(context.cacheDir) + dirSizeBytes(context.codeCacheDir) +
            dirSizeBytes(File(context.applicationInfo.dataDir, "app_webview/Default/Cache"))
        val cacheMbStr = String.format(Locale.US, "%.1f", cacheBytes / (1024.0 * 1024.0))
        val lanIps = if (prefs.debugAllowLan) LanDiscoveryBeacon.findPhysicalLanIps() else emptyList()
        val lanEndpoint = when {
            !prefs.debugAllowLan -> "127.0.0.1:${prefs.debugServerPort} (только localhost)"
            lanIps.isNotEmpty() -> "${lanIps.joinToString(", ")}:${prefs.debugServerPort} (LAN + UDP ${LanDiscoveryBeacon.DISCOVERY_PORT})"
            else -> "0.0.0.0:${prefs.debugServerPort} (LAN + UDP ${LanDiscoveryBeacon.DISCOVERY_PORT})"
        }

        return buildString {
            appendLine("TubePilot TV")
            appendLine("Версия: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
            appendLine("Package ID: ${BuildConfig.APPLICATION_ID}")
            appendLine("Сборка: ${BuildConfig.BUILD_TYPE}")
            appendLine()
            appendLine("Назначение и правовой статус (GPLv3):")
            appendLine("Независимый открытый браузер и клиент доступности для Android TV / TV-приставок (Xiaomi Mi Box 4, Vontar X3 и др.) на базе системного Android WebView и опционального Media3. Приложение не связано с Google LLC / YouTube и не использует их товарные знаки; опциональные сетевые фильтры (AdTrackBlocker) и экспериментальный Media3-плеер по умолчанию выключены и управляются пользователем в Настройках.")
            appendLine()
            appendLine("Реальные источники данных и интеграции:")
            appendLine("• Полный ТВ-режим Leanback (`TvMainActivity`, `TvBrowseFragment`): нативный `BrowseSupportFragment` (верхний Поиск-орб, левое боковое меню, ряды Главная / Подписки / История / Плейлисты / Избранное / Настройки, экран просмотра + переключатель в «📱 Режим смартфона»)")
            appendLine("• Режим смартфона / Полный браузер (`MainActivity`): Веб-YouTube (`ПК` / `Мобильный` / `Smart TV`), сетка `⚡ Нат.`, пользовательские вкладки (Avito, Ozon, Google и др.), Split 2–4 экрана и ленивый пул веб-ИИ")
            appendLine("• Пользовательские веб-вкладки (Google, Avito, Ozon, LinkedIn, Facebook, Reddit и др.) — чтение DOM и безопасные действия с подтверждением пользователя (assets/js/page_reader.js)")
            appendLine("• Фоновые WebAI-вкладки (DeepSeek, Claude, ChatGPT, Qwen, Gemini, Grok или произвольный URL)")
            appendLine("• Прямой OpenAI-совместимый API (${prefs.apiBaseUrl})")
            appendLine("• TunXBox LAN/Localhost API (${prefs.tunXboxBaseUrl})")
            appendLine("• Отладка / MCP (:8778/mcp) / JS Hot-Reload / Мульти-вкладки / Wi-Fi OTA: $lanEndpoint")
            appendLine()
            appendLine("Разрешения Android:")
            appendLine("• INTERNET — загрузка YouTube, веб-ИИ и локального API TunXBox")
            appendLine("• ACCESS_NETWORK_STATE / ACCESS_WIFI_STATE / CHANGE_WIFI_MULTICAST_STATE — обнаружение приставки в Wi-Fi (UDP ${LanDiscoveryBeacon.DISCOVERY_PORT})")
            appendLine("• REQUEST_INSTALL_PACKAGES — установка проверенных APK-обновлений по Wi-Fi (push_to_tv.py)")
            appendLine("• FOREGROUND_SERVICE — удержание локального/LAN сервера телеметрии (:8778) и маяка (UDP :${LanDiscoveryBeacon.DISCOVERY_PORT})")
            appendLine()
            appendLine("Локальная диагностика устройства:")
            appendLine("• Android SDK: ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})")
            appendLine("• ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("• ОЗУ: доступно $availMb МБ из $totalMb МБ (lowMem=${if (memInfo.lowMemory) "ДА" else "нет"}, порог ${thresholdMb} МБ)")
            appendLine("• Память TubePilot+WebView (PSS): $pssMb МБ")
            appendLine("• Внутренняя память (диск): свободно $diskFreeMb МБ из $diskTotalMb МБ (кэш приложения/WebView: $cacheMbStr МБ)")
            appendLine("• Движок рендера: $webViewPkg | Фильтр трекеров (AdTrackBlocker): ${if (prefs.adBlockerEnabled) "вкл (${AdTrackBlocker.blockedCount})" else "выкл"} | Плеер: ${if (prefs.nativePlayerEnabled) "Эксперим. Media3 SurfaceView (1080p)" else "WebView H.264 + Fullscreen"} | Режим YouTube: ${prefs.uaProfile.label} | Тема: ${prefs.themeMode.label}")
            appendLine("• $webAiPoolSummary")
            val (hasEmail, hasPassword) = CredentialVault(context).statusFlags()
            appendLine("• Хранилище входа (Android Keystore): логин=${if (hasEmail) "есть" else "нет"}, пароль=${if (hasPassword) "есть" else "ПУСТО"}")
            appendLine()
            appendLine("Журнал действий и ошибок (последние 35 событий, также доступен по :${prefs.debugServerPort}/api/v1/logs):")
            val lastErr = TelemetryLogBuffer.lastError
            appendLine("• Последняя ошибка: ${if (lastErr.isNotBlank()) lastErr else "нет"}")
            val recent = TelemetryLogBuffer.recent(35)
            if (recent.length() == 0) {
                appendLine("• Журнал пуст")
            } else {
                for (i in recent.length() - 1 downTo 0) {
                    val item = recent.optJSONObject(i) ?: continue
                    val mark = if (item.optBoolean("err")) "ERR" else "OK "
                    appendLine("• [${item.optString("time")}] [$mark] [${item.optString("cat")}] ${item.optString("msg")}")
                }
            }
        }
    }

    private fun dirSizeBytes(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.listFiles()?.forEach { child -> total += dirSizeBytes(child) }
        return total
    }

    val readmeText: String = """
TubePilot TV (v${BuildConfig.VERSION_NAME})

Лёгкое Android TV-приложение на Kotlin + системный WebView для приставок (Xiaomi Mi Box 4, Vontar X3 и др.) и смартфонов.

Ключевые возможности:
1. Нативный Android TV Leanback (`📺 LB`) и Kotlin-режим (`⚡ Нат.`) на чистом Kotlin + D-Pad (`LeanbackYouTubeController`, `androidx.leanback.widget.VerticalGridView`): левое ТВ-меню (Быстрый доступ, Главная, Подписки, глубокая История просмотра с поиском, `📒 Журнал показанных роликов` до 500 карточек с локальным поиском, Плейлисты `Смотреть позже` / `Понравившиеся` + пользовательские с поиском, Поиск 🎙, Избранное), настраиваемое отключение автообновления рекомендаций (`🔄 Обновить ленту` вручную), полоса `✨ Суть` над карточкой и правая док-панель с 50/50 Split-экраном плеера.
2. Веб-YouTube с адаптивным User-Agent (Авто: мобильная версия в портрете на смартфоне, ПК-версия на ТВ и в ландшафте) и нативным аппаратным видеоплеером `Media3 / ExoPlayer` на выделенном `SurfaceView`.
2. Неперекрывающая компактная верхняя панель (◀, 🏠, ↻, 🔍, ⭐, 📄, ✨ ИИ, 🗂, быстрые вкладки с крестиками × и ×Все, ⊞ Split 2/3/4, ☰) и тонкая строка полного URL с живым индикатором страны IP и маршрута (VPN / напрямую мимо VPN, предупреждение `🇷🇺 RU · ⚠️` при рассинхроне IP с виджетами проверки и переключение `geetest.com`/`hcaptcha.com` напрямую только для TubePilot). Долгое нажатие на любую кнопку показывает всплывающую подсказку.
3. Три режима пульта (ПК, мобильный m.youtube.com и ТВ-режим):
   - D-Pad (по элементам): умная подсветка кликабельных элементов и прокрутка (включая карточки, чипсы, строку Канал/Подписка/Лайк/Комментарии на m.youtube.com и выход Вверх к верхней панели).
   - Виртуальный курсор + перетаскивание (`🖱` / `🖐 Захват`): плавное движение с ускорением, автоскролл у краёв, эмуляция тапа (`OK`) и режим захвата/перетаскивания (`ACTION_DOWN` + `MOVE` + `ACTION_UP` по удержанию `OK` или кнопке «🖐 Захват») для ползунков, проверок и входа в DeepSeek.
   - Плеер: стрелки Влево/Вправо мотают видео на ±10 сек, OK — пауза/пуск.
4. Произвольные браузерные вкладки, одновременный мульти-экран (2, 3 или 4 вкладки рядом в режиме ⊞ Split), Google Поиск и хаб веб-ИИ (`🗂` / верхняя полоса вкладок): открывайте любые сайты и поиск Google в отдельных вкладках рядом с YouTube и переключайтесь между ними в 1 нажатие.
5. Локальное «⭐ Избранное» (закладки видео/каналов без аккаунта Google) + помощник входа через ТВ-код (`youtube.com/tv` → `yt.be/activate`) и импорт cookies.
6. Чтение транскриптов YouTube (json3 / xml / youtubei / DOM-панель) и синхронная автоозвучка субтитров на русском языке во время воспроизведения («🗣» сверху или в Меню, с автопереводом `tlang=ru` и приглушением исходной дорожки).
7. Ленивый пул фоновых вкладок веб-ИИ (DeepSeek, Claude, ChatGPT, Qwen, Gemini, Grok, Custom URL) с общим CookieManager и ограничением числа живых вкладок (1–4) для экономии 2 ГБ ОЗУ на Mi Box 4.
8. Кнопка **`✨ Суть`** отображается сверху справа прямо на картинке **каждой карточки ролика в ленте YouTube во всех трёх режимах (ПК, Мобильный, Smart TV)** и поверх каждого открытого видео/Fullscreen: пультом в ПК/Мобильном режиме можно перейти стрелкой Вправо прямо на кнопку `✨ Суть` на карточке (в Smart TV — долгое `OK` на плитке или `Вверх` до верхней `✨ Суть`). Сразу показывается **короткая суть (2–3 предложения без прокрутки)**, а ниже в два удобных ряда без обрезания расположены кнопки **`📖 Суть подробнее`**, **`📚 Суть полностью`**, **`▶ Смотреть`** и **`◀ К роликам`** (плюс `⏱ Таймкоды`, `💭 +Комменты`, `💬 Спросить`).
9. Ускорение рендера во всех режимах: локальная заглушка `204` для рекламы и телеметрии (`AdTrackBlocker`), `content-visibility: auto` для невидимых карточек/комментариев, отключение hover-превью и ripple-эффектов, а также оптимизированный C++ `checkVisibility` в навигации с пульта (`tv_nav.js v47`).
10. Встроенный MCP-сервер (:8778/mcp), горячее обновление JS-скриптов без пересборки APK (`/api/v1/js_override`), интеграция с TunXBox (:8766), встроенная телеметрия (:8778), поиск приставки в Wi-Fi (UDP :8779) и обновление APK по локальной сети с уведомлением подтверждения и честным статусом установки (`/api/v1/update/status`, `scripts/push_to_tv.py --status`).
    """.trimIndent()

    val helpText: String = """
Справка по управлению пультом

1. Открытие TV-меню и выход в верхнюю панель (без закрытия видео):
   • Удерживайте кнопку BACK («Назад» > 0.5 с) на любом пульте (работает даже на пультах Mi Box, где кнопка меню занята системой) или нажмите «☰».
   • Во время видео в ТВ-режиме (`youtube.com/tv`) нажмите «Вверх» 2–3 раза: фокус перепрыгнет в верхнюю панель без остановки ролика.

2. Режимы пульта:
   • D-Pad (по элементам) — стрелки перепрыгивают по карточкам видео, контролам плеера и кнопкам с жёлтой рамкой. Когда упрётесь в верхний край страницы, ещё одно нажатие Вверх переведёт фокус на верхнюю панель (◀ 🏠 ↻ 🔍 ⭐ 📄 ✨ ИИ 🗂 ☰), а Вниз вернёт его на страницу.
   • Виртуальный курсор и перетаскивание (`🖱` / `🖐`) — стрелки двигают жёлтый указатель по экрану, короткий OK кликает в точку (и открывает клавиатуру на полях ввода). Чтобы перетащить ползунок или объект (например, при входе в DeepSeek): наведите курсор, удерживайте OK (~0.5 с) до оранжевого режима «🖐 ЗАХВАТ», ведите объект стрелками, нажмите OK чтобы отпустить (или BACK для отмены).
   • Плеер — Влево/Вправо перематывают видео на ±10 сек, OK ставит паузу/воспроизведение.

3. Кнопка BACK («Назад»):
   • Закрывает док-панель ИИ, хаб вкладок или TV-меню;
   • Выходит из полноэкранного режима и возвращает фокус с верхней панели обратно на видео;
   • Сворачивает открытые внутри YouTube меню «⋮», боковую панель, комментарии или строку поиска;
   • Возвращается назад по истории или на YouTube с других вкладок (выход из приложения — только повторным нажатием BACK в корне YouTube).

4. Как открывать сайты, передавать вкладки в ИИ и разрешать действия:
   • Нажмите «🗂» сверху (или в TV-меню → «🗂 Вкладки, Google Поиск и все веб-ИИ») — откроется список: YouTube, Google Поиск, «+ Новая вкладка» и все 7 веб-ИИ (`DeepSeek`, `Claude`, `ChatGPT`, `Qwen`, `Gemini`, `Grok`, `Perplexity`).
   • На любой открытой странице (Avito, Ozon, LinkedIn, статья) кнопки «📄» и «✨ ИИ» считывают текст и элементы страницы для ИИ; в «🗂» можно отметить галочками сразу несколько вкладок и нажать «✨ Передать в ИИ».
   • Если ИИ предлагает клик, ввод текста или переход — появляется кнопка «⚡ Действия» с окном подтверждения. Ни одно действие не выполняется без вашего явного разрешения.

5. Подключение TunXBox:
   • В приложении TunXBox включите локальный сервер (:8766) и разрешение Remote Control.
   • В TubePilot TV откройте TV-меню → «Настройки» и введите Bearer-токен из TunXBox.

6. Резюме с таймкодами и обновление ТВ-приставки по Wi-Fi:
   • Нажмите «✨ ИИ» во время видео: резюме откроется в док-панели, не закрывая плеер. Нажмите на любой [MM:SS] для перемотки видео, ⛶/◫ — развернуть на весь экран, ↻ — перегенерировать.
   • В «Настройках» доступен переключатель «🔄 Автообновление рекомендаций» (по умолчанию выключен, чтобы ленты не исчезали внезапно до нажатия «🔄 Обновить ленту»), переключатель «📺 Рекомендации на этом устройстве», выбор языка/региона `hl`/`gl`, настройка предзагрузки буфера видео (`⏳ 0/10/20/30/60с`), а в «📒 Журнал показов» автоматически записываются до 500 показанных ранее карточек с быстрым поиском. На полосе прогресса видео отображается светло-серый индикатор буферизации, скорость загрузки (`↓ Мбит/с`), запас секунд и статистика декодера кадров. В «⚙ Система и режим» (и в «Настройках») есть кнопка «⏻ Закрыть / Перезапустить».
   • На Android TV LAN-обнаружение (UDP :8779) и сервер (:8778) включены по умолчанию; токен OTA можно скопировать в Меню → «Настройки» → «Копировать OTA-токен».
    """.trimIndent()
}
