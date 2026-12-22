# TubePilot TV

Лёгкий Kotlin Android TV-браузер на системном `WebView` для ТВ-приставок (**Xiaomi Mi Box 4**, **Vontar X3** и др.) и смартфонов:

- **Ускорение загрузки и блокировка трекеров (`AdTrackBlocker`, `v0.15.7`):** локальная заглушка `204` для рекламных и трекинговых запросов (`doubleclick.net`, `googlesyndication.com`, `googleadservices.com`, `/pagead/`, `/api/stats/ads`, `/ptracking`) в `shouldInterceptRequest()` — не затрагивает `googlevideo.com`, API и авторизацию, экономит секунды ожидания и CPU на ТВ-приставке.
- **Оптимизация воспроизведения на Android TV (`v0.14.17–v0.15.7`):** принудительное предпочтение аппаратного `H.264 (avc1)`, ограничение >32fps в `MediaCapabilities`, отключение тяжёлого фонового DOM (`#secondary`, `#below`, `#masthead-container`, `#cinematics`, превью) в полноэкранном режиме (`onShowCustomView`) и поддержка ТВ-режима (`youtube.com/tv`, `60 fps` UI) без потерь кадров. (Также встроен экспериментальный `Media3 / ExoPlayer` на `SurfaceView` с чанковой подгрузкой по 4 МБ для `HLS` и ручного запуска через `▶ HD`, по умолчанию выключен из-за ограничений YouTube PO-Token после 1 МБ на VOD.)
- **Нетронутый веб-YouTube** (`https://www.youtube.com/`) с адаптивным User-Agent (**Авто**: мобильная версия в портрете на телефоне, ПК-версия на ТВ и в ландшафте; также ручной выбор ПК / Мобильный / Smart TV) и автоматическим предпочтением аппаратного `H.264` во встроенном WebView-плеере.
- **Неперекрывающий интерфейс:** компактная верхняя панель быстрого доступа (`◀`, `🏠`, `↻`, `🔍 Поиск`, `⭐`, `📄`, `✨ ИИ`, `🗂 Вкл.`, `☰`) располагается над WebView и не закрывает кнопки сайта; при просмотре видео на весь экран или в ТВ-режиме её можно скрыть.
- **Встроенный Streamable HTTP MCP-сервер (`POST :8778/mcp`, `v0.17.0`) и CLI `tubepilot` для Antigravity и OpenCode:** полноценное агентное управление браузером на смартфоне (`127.0.0.1:8778/mcp`) и ТВ-приставке (`192.168.0.101:8778/mcp`): поиск в Google, Яндекс, DuckDuckGo, Bing, YouTube и на маркетплейсах (Ozon, Wildberries, Avito, hh.ru), индексация и чтение страниц (`tubepilot_extract_page`), клики/ввод/прокрутка по вкладкам, скриншоты, пульт и управление обходом VPN (`tubepilot_bypass_vpn`).
- **Произвольные вкладки, прямой доступ к рос. сайтам мимо VPN (`TunXBox`), чтение сайтов и ИИ-действия (`BrowserTabManager`, `page_reader.js`, `AiActionPlan`):** открывайте Google, Яндекс, Avito, Ozon, Wildberries, hh.ru, LinkedIn, Facebook, Reddit в отдельных вкладках; чекбокс/кнопка **`🌐 Мимо VPN`** автоматически включает «Защиту РФ» и добавляет домен в прямое правило `TunXBox` (`:8766`); передавайте отмеченные вкладки в веб-ИИ и выполняйте предложенные действия (`{"actions":[...]}`) через **`⚡ Действия`**.
- **Телеметрия всех фоновых вкладок (`:8778`):** `POST /mcp`, `GET /api/v1/tabs`, `GET /api/v1/snapshot?tabId=...`, `POST /api/v1/eval`.
- **Локальное «⭐ Избранное» и вход в YouTube:** сохранение любимых видео и каналов без аккаунта Google, плюс панель извлечения кода активации (`youtube.com/tv` → `yt.be/activate`) и импорт cookies.
- **Управление с TV-пульта (3 режима):**
  - `D-Pad (по элементам)` — быстрая пространственная подсветка кликабельных элементов (`assets/js/tv_nav.js` v35: прямой доступ пультом с плеера через `#above-the-fold` к описанию `#description-inline-expander` (`OK` раскрыть, `BACK` свернуть с возвратом фокуса) и всем комментариям (`#comments` с ветками ответов и `Читать дальше` на `OK`), плавная постраничная D-Pad-прокрутка транскрипта и описания/комментариев до конца в `readerOverlay`, скоупинг расширенных панелей YouTube, автосброс призрачных рамок, безопасный `BACK` без западней, чипсы категорий, долгое `OK` на карточке → меню `⋮`, левое меню `...` / drawer, классическая навигация вокруг плеера 2026).
  - `Виртуальный курсор` — плавный курсор с ускорением, автоскроллом у краёв экрана и тапами (`CursorOverlayView`).
  - `Плеер` — перемотка ±10 сек, пауза/воспроизведение и fullscreen.
  - Открытие TV-меню по кнопке `MENU` или длинному удержанию `OK` (`> 0.55 с`).
- **Транскрипт YouTube и Gemini-подобная панель резюме:** при открытии ролика (`/watch`) в фоне автоматически проверяются субтитры и подсвечивается `✨ ИИ`. По умолчанию открывается классическое лаконичное резюме (**`📝 Суть`** — суть видео в 3–5 предложениях без списков и таймкодов); чипсами доступны **`📖 Подробно`**, **`⏱ Таймкоды`** (`[MM:SS]` для перемотки), **`💭 +Комменты`** (анализ всей страницы ролика: описание + транскрипт + до 60 комментариев зрителей) и **`💬 Спросить`**, а готовые ответы сохраняются в «📚 История саммари».
- **Ленивый пул фоновых вкладок веб-ИИ (`WebAiPoolManager`):** `DeepSeek Web`, `Claude Web`, `ChatGPT Web`, `Qwen Web`, `Gemini Web`, `Grok Web`, произвольный URL и прямой OpenAI-совместимый API. Сохраняет общую авторизацию через `CookieManager` и ограничивает число живых вкладок в памяти (по умолчанию `1` на устройствах с ≤ 2.5 ГБ ОЗУ).
- **Интеграция с TunXBox (`:8766`):** живой статус VPN, просмотр и переключение профилей, перезапуск туннеля с пульта (`TunXboxClient`).
- **Обнаружение ТВ-приставки и Wi-Fi OTA-обновление (`UDP :8779` + `:8778`):** маяк `LanDiscoveryBeacon` (включается по умолчанию на Android TV) отвечает на multicast/broadcast и позволяет найти приставку через `GET /api/v1/health`, снимать телеметрию (`/api/v1/logs`, `/api/v1/screenshot`, `/api/v1/snapshot`, `/api/v1/key`) и накатывать новые APK по Wi-Fi (`POST /api/v1/update/apk` с проверкой SHA-256 и подписи через `scripts/push_to_tv.py`).
- **Обязательное системное меню:** «О программе» (с диагностикой WebView, ABI, LAN IP, ОЗУ и встроенным журналом действий/ошибок), встроенный `README` и «Справка».

## Поиск ТВ-приставки и обновление по Wi-Fi

```bash
# Найти приставку в локальной сети (UDP 8779 + fallback /24 scan :8778):
python3 scripts/push_to_tv.py --discover

# Отправить новый APK и запустить установку (токен из Меню → Настройки → Копировать OTA-токен):
python3 scripts/push_to_tv.py --apk app/build/outputs/apk/debug/tubepilot-tv-v0.17.0-debug.apk --token <TOKEN>
```

## Сборка на устройстве (ARM64 Android / AGY)

```bash
mkdir -p "$PREFIX/tmp"
GRADLE_USER_HOME="$HOME/.gradle" \
JAVA_HOME="$PREFIX/lib/jvm/java-17-openjdk" \
_JAVA_OPTIONS="-Duser.home=$HOME -Djava.io.tmpdir=$PREFIX/tmp -Dorg.sqlite.tmpdir=$PREFIX/tmp" \
bash gradlew --no-daemon testDebugUnitTest assembleDebug \
  "-Dorg.gradle.jvmargs=-Xmx2g -Duser.home=$HOME -Djava.io.tmpdir=$PREFIX/tmp -Dorg.sqlite.tmpdir=$PREFIX/tmp" \
  -Dkotlin.compiler.execution.strategy=in-process \
  -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2"
```

Готовый APK сохраняется в `app/build/outputs/apk/debug/tubepilot-tv-v0.15.9-debug.apk`.
