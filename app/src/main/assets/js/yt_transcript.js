(function () {
  "use strict";

  const cache = (window.__tubePilotTimedTextCache = window.__tubePilotTimedTextCache || {});

  function parseQueryParam(urlStr, key) {
    try {
      return new URL(urlStr, window.location.origin).searchParams.get(key) || "";
    } catch (_) {
      return "";
    }
  }

  function storeCapturedTimedText(urlStr, bodyText) {
    if (!bodyText || !bodyText.trim()) return;
    const vid = parseQueryParam(urlStr, "v") || "__latest";
    const lang = parseQueryParam(urlStr, "lang") || parseQueryParam(urlStr, "tlang") || "";
    const rec = { url: urlStr, lang, body: bodyText, ts: Date.now() };
    cache[vid] = rec;
    cache.__latest = rec;
  }

  if (!window.__tubePilotSnifferInstalled) {
    window.__tubePilotSnifferInstalled = true;

    const origFetch = window.fetch;
    if (typeof origFetch === "function") {
      window.fetch = async function (...args) {
        const resp = await origFetch.apply(this, args);
        try {
          const url = typeof args[0] === "string" ? args[0] : (args[0] && args[0].url) || "";
          if (url && url.indexOf("/api/timedtext") >= 0 && resp && resp.ok && typeof resp.clone === "function") {
            resp.clone().text().then((txt) => storeCapturedTimedText(url, txt)).catch(() => {});
          }
        } catch (_) {}
        return resp;
      };
    }

    const origOpen = XMLHttpRequest.prototype.open;
    const origSend = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function (method, url) {
      try { this.__tpUrl = String(url || ""); } catch (_) {}
      return origOpen.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send = function () {
      try {
        if (this.__tpUrl && this.__tpUrl.indexOf("/api/timedtext") >= 0) {
          this.addEventListener("load", () => {
            try {
              if (this.status >= 200 && this.status < 300 && typeof this.responseText === "string") {
                storeCapturedTimedText(this.__tpUrl, this.responseText);
              }
            } catch (_) {}
          });
        }
      } catch (_) {}
      return origSend.apply(this, arguments);
    };
  }

  if (window.__tubePilotExtractor && window.__tubePilotExtractor.version >= 2) return;

  function sleep(ms) {
    return new Promise((r) => setTimeout(r, ms));
  }

  function extractVideoIdFromUrl(urlStr) {
    try {
      const u = new URL(urlStr, window.location.origin);
      if (u.hostname.includes("youtu.be")) {
        return u.pathname.replace(/^\//, "").split("/")[0] || "";
      }
      if (u.pathname.startsWith("/shorts/")) {
        return u.pathname.split("/")[2] || "";
      }
      const directV = u.searchParams.get("v");
      if (directV) return directV;
      if (u.hash && u.hash.includes("v=")) {
        const hashQuery = u.hash.includes("?") ? u.hash.slice(u.hash.indexOf("?") + 1) : u.hash.replace(/^#\/?/, "");
        const hp = new URLSearchParams(hashQuery);
        const hv = hp.get("v");
        if (hv) return hv;
      }
      return "";
    } catch (_) {
      return "";
    }
  }

  function getActivePlayer() {
    const selectors = [
      "#shorts-player",
      "#movie_player",
      "#player-container-id .html5-video-player",
      ".html5-video-player"
    ];
    for (const sel of selectors) {
      const list = Array.from(document.querySelectorAll(sel));
      for (const p of list) {
        const r = p.getBoundingClientRect();
        if (r.width > 120 && r.height > 80) return p;
      }
      if (list[0]) return list[0];
    }
    return null;
  }

  function resolveCurrentVideoId() {
    const fromUrl = extractVideoIdFromUrl(window.location.href);
    if (fromUrl) return fromUrl;

    const mp = getActivePlayer();
    try {
      const vd = mp && typeof mp.getVideoData === "function" ? mp.getVideoData() : null;
      if (vd && vd.video_id) return vd.video_id;
    } catch (_) {}
    try {
      const pr = mp && typeof mp.getPlayerResponse === "function" ? mp.getPlayerResponse() : null;
      if (pr && pr.videoDetails && pr.videoDetails.videoId) return pr.videoDetails.videoId;
    } catch (_) {}

    const videos = Array.from(document.querySelectorAll("video"));
    for (const v of videos) {
      const r = v.getBoundingClientRect();
      if (r.width < 120 || r.height < 80) continue;
      const card = v.closest("ytm-video-with-context-renderer, ytd-rich-item-renderer, ytd-video-renderer, ytm-rich-item-renderer");
      const link = card && card.querySelector("a[href*='/watch?v='], a[href*='/shorts/']");
      if (link) {
        const id = extractVideoIdFromUrl(link.getAttribute("href") || "");
        if (id) return id;
      }
    }
    return "";
  }

  function formatSec(totalSec) {
    const s = Math.max(0, Math.floor(Number(totalSec) || 0));
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const rem = s % 60;
    const pad = (n) => String(n).padStart(2, "0");
    return h > 0 ? `${h}:${pad(m)}:${pad(rem)}` : `${pad(m)}:${pad(rem)}`;
  }

  function parseTimedTextBody(rawText, includeTimestamps) {
    const raw = (rawText || "").trim();
    if (!raw) return null;

    if (raw.startsWith("{")) {
      try {
        const parsed = JSON.parse(raw);
        const parts = [];
        for (const ev of parsed?.events || []) {
          if (!Array.isArray(ev.segs)) continue;
          const line = ev.segs.map((s) => s.utf8 || "").join("").replace(/\s+/g, " ").trim();
          if (!line) continue;
          parts.push(
            includeTimestamps && typeof ev.tStartMs === "number"
              ? `[${formatSec(ev.tStartMs / 1000)}] ${line}`
              : line
          );
        }
        if (parts.length > 0) {
          return { text: parts.join(includeTimestamps ? "\n" : " "), count: parts.length, format: "json3" };
        }
      } catch (_) {}
    }

    if (raw.startsWith("<")) {
      try {
        const doc = new DOMParser().parseFromString(raw, "text/xml");
        const nodes = Array.from(doc.querySelectorAll("text, p"));
        const parts = [];
        for (const n of nodes) {
          const line = (n.textContent || "").replace(/\s+/g, " ").trim();
          if (!line) continue;
          const startAttr = n.getAttribute("start");
          const tAttr = n.getAttribute("t");
          const sec = startAttr != null ? Number(startAttr) : (tAttr != null ? Number(tAttr) / 1000 : null);
          parts.push(includeTimestamps && sec != null && !Number.isNaN(sec) ? `[${formatSec(sec)}] ${line}` : line);
        }
        if (parts.length > 0) {
          return { text: parts.join(includeTimestamps ? "\n" : " "), count: parts.length, format: "xml" };
        }
      } catch (_) {}
    }

    if (raw.includes("WEBVTT") || raw.includes("-->")) {
      const lines = raw.split(/\r?\n/);
      const parts = [];
      let curTs = "";
      for (const l of lines) {
        const s = l.trim();
        if (!s || s === "WEBVTT" || /^\d+$/.test(s)) continue;
        const tsMatch = s.match(/^(\d{1,2}:)?\d{2}:\d{2}\.\d{3}\s+-->/);
        if (tsMatch) {
          curTs = s.split("-->")[0].trim().split(".")[0];
          continue;
        }
        const clean = s.replace(/<[^>]+>/g, "").replace(/\s+/g, " ").trim();
        if (clean) {
          parts.push(includeTimestamps && curTs ? `[${curTs}] ${clean}` : clean);
        }
      }
      if (parts.length > 0) {
        return { text: parts.join(includeTimestamps ? "\n" : " "), count: parts.length, format: "vtt" };
      }
    }
    return null;
  }

  function extractFromVideoTextTracks(includeTimestamps) {
    const videos = Array.from(document.querySelectorAll("video"));
    for (const v of videos) {
      const tracks = v.textTracks;
      if (!tracks || tracks.length === 0) continue;
      for (let i = 0; i < tracks.length; i++) {
        const tr = tracks[i];
        const cues = tr.cues;
        if (!cues || cues.length === 0) continue;
        const parts = [];
        for (let j = 0; j < cues.length; j++) {
          const cue = cues[j];
          const txt = String(cue.text || "").replace(/<[^>]+>/g, "").replace(/\s+/g, " ").trim();
          if (!txt) continue;
          parts.push(includeTimestamps && typeof cue.startTime === "number" ? `[${formatSec(cue.startTime)}] ${txt}` : txt);
        }
        if (parts.length > 0) {
          return { text: parts.join(includeTimestamps ? "\n" : " "), count: parts.length, lang: tr.language || "" };
        }
      }
    }
    return null;
  }

  function findTranscriptParamsInObject(obj, depth = 0) {
    if (!obj || typeof obj !== "object" || depth > 14) return "";
    if (obj.getTranscriptEndpoint && typeof obj.getTranscriptEndpoint.params === "string") {
      return obj.getTranscriptEndpoint.params;
    }
    if (Array.isArray(obj)) {
      for (let i = 0; i < obj.length; i++) {
        const found = findTranscriptParamsInObject(obj[i], depth + 1);
        if (found) return found;
      }
    } else {
      for (const k of Object.keys(obj)) {
        const found = findTranscriptParamsInObject(obj[k], depth + 1);
        if (found) return found;
      }
    }
    return "";
  }

  function collectDomSegments(includeTimestamps) {
    const itemSelectors = [
      "ytd-transcript-segment-renderer",
      "ytm-transcript-segment-renderer",
      "transcript-segment-view-model"
    ];
    for (const sel of itemSelectors) {
      const nodes = Array.from(document.querySelectorAll(sel));
      if (nodes.length === 0) continue;
      const lines = [];
      for (const n of nodes) {
        const tsEl = n.querySelector(".segment-timestamp, [class*='timestamp']");
        const txtEl = n.querySelector(".segment-text, yt-formatted-string.segment-text, [class*='segment-text']");
        const ts = (tsEl?.innerText || tsEl?.textContent || "").replace(/\s+/g, " ").trim();
        const txt = (txtEl?.innerText || txtEl?.textContent || n.innerText || n.textContent || "")
          .replace(/\s+/g, " ")
          .trim();
        if (!txt) continue;
        lines.push(includeTimestamps && ts && !txt.startsWith(ts) ? `[${ts}] ${txt}` : txt);
      }
      if (lines.length > 0) {
        return { text: lines.join("\n"), count: lines.length };
      }
    }
    return { text: "", count: 0 };
  }

  async function extractYouTubeTranscript(options = {}) {
    const includeTimestamps = options.includeTimestamps !== false;
    const silent = options.silent === true;
    const maxChars = Math.max(2000, Number(options.maxChars) || 300000);
    const explicitVid = String(options.videoId || "").trim();
    const currentPageVid = resolveCurrentVideoId();
    const videoId = explicitVid || currentPageVid;
    const isCurrentVideo = !explicitVid || explicitVid === currentPageVid;
    const prevSaved = window.__tubePilotLastYtState || null;
    const stalePrevDomText =
      prevSaved && prevSaved.videoId && videoId && prevSaved.videoId !== videoId ? prevSaved.text || "" : "";

    let fullText = "";
    let segmentCount = 0;
    let source = "";
    let language = document.documentElement.lang || "";
    let resolvedTitle = String(options.title || "").trim();

    const mp = isCurrentVideo ? getActivePlayer() : null;
    if (!resolvedTitle && isCurrentVideo) {
      try {
        const pr = (mp && typeof mp.getPlayerResponse === "function" ? mp.getPlayerResponse() : null) || window.ytInitialPlayerResponse;
        if (pr?.videoDetails?.title && (!videoId || pr?.videoDetails?.videoId === videoId)) {
          resolvedTitle = pr.videoDetails.title;
        }
      } catch (_) {}
    }

    // 1. Check pot-signed timedtext captured by our fetch/XHR sniffer
    const cachedEntry = (isCurrentVideo && ((videoId && cache[videoId]) || (!videoId && cache.__latest))) || null;
    if (cachedEntry && cachedEntry.body) {
      const parsed = parseTimedTextBody(cachedEntry.body, includeTimestamps);
      if (parsed) {
        fullText = parsed.text;
        segmentCount = parsed.count;
        source = `sniffer_${parsed.format}`;
        language = cachedEntry.lang || language;
      }
    }

    // 2. Check live HTML5 <video>.textTracks cues
    if (!fullText && isCurrentVideo) {
      const tt = extractFromVideoTextTracks(includeTimestamps);
      if (tt) {
        fullText = tt.text;
        segmentCount = tt.count;
        source = "video_text_tracks";
        language = tt.lang || language;
      }
    }

    // 3. Fast IOS InnerTube /player captionTracks fetch (works without playback/CC and from feed cards)
    if (!fullText && videoId && window.location.hostname.includes("youtube.com")) {
      try {
        const iosResp = await fetch("/youtubei/v1/player?prettyPrint=false", {
          method: "POST",
          credentials: "include",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            videoId,
            context: {
              client: {
                clientName: "IOS",
                clientVersion: "20.10.4",
                deviceMake: "Apple",
                deviceModel: "iPhone16,2"
              }
            }
          })
        });
        if (iosResp && iosResp.ok) {
          const iosJson = await iosResp.json();
          if (!resolvedTitle && iosJson?.videoDetails?.title) {
            resolvedTitle = String(iosJson.videoDetails.title);
          }
          const tracks = iosJson?.captions?.playerCaptionsTracklistRenderer?.captionTracks;
          if (Array.isArray(tracks) && tracks.length > 0) {
            const docLang = (document.documentElement.lang || "ru").toLowerCase().slice(0, 2);
            const chosen =
              tracks.find((t) => (t.languageCode || "").toLowerCase().startsWith(docLang) && t.kind !== "asr") ||
              tracks.find((t) => (t.languageCode || "").toLowerCase().startsWith(docLang)) ||
              tracks.find((t) => (t.languageCode || "").toLowerCase().startsWith("en") && t.kind !== "asr") ||
              tracks.find((t) => t.kind !== "asr") ||
              tracks[0];
            const base = chosen && chosen.baseUrl ? String(chosen.baseUrl) : "";
            if (base) {
              const tryUrls = base.indexOf("fmt=") >= 0 ? [base] : [base + "&fmt=json3", base];
              for (const u of tryUrls) {
                const tr = await fetch(u).catch(() => null);
                if (tr && tr.ok) {
                  const body = await tr.text();
                  const parsed = parseTimedTextBody(body, includeTimestamps);
                  if (parsed) {
                    fullText = parsed.text;
                    segmentCount = parsed.count;
                    source = `ios_caption_${parsed.format}`;
                    language = chosen.languageCode || language;
                    break;
                  }
                }
              }
            }
          }
        }
      } catch (_) {}
    }

    // 3. Try YouTube InnerTube get_transcript + captionTracks baseUrl using live ytcfg / playerResponse
    let fetchedWatchHtml = "";
    if (!fullText && window.location.hostname.includes("youtube.com")) {
      try {
        const apiKey = window.ytcfg?.get?.("INNERTUBE_API_KEY") || "";
        const ytCtx = window.ytcfg?.get?.("INNERTUBE_CONTEXT") || null;
        if (apiKey && ytCtx) {
          let trParams = findTranscriptParamsInObject(window.ytInitialData);
          if (!trParams && videoId) {
            const htmlResp = await fetch(`${window.location.origin}/watch?v=${encodeURIComponent(videoId)}`, { credentials: "same-origin" }).catch(() => null);
            fetchedWatchHtml = htmlResp && htmlResp.ok ? await htmlResp.text() : "";
            const pm = fetchedWatchHtml.match(/"getTranscriptEndpoint"\s*:\s*\{\s*"params"\s*:\s*"([^"]+)"/);
            if (pm) trParams = pm[1];
          }
          if (trParams) {
            const trResp = await fetch(`/youtubei/v1/get_transcript?key=${encodeURIComponent(apiKey)}`, {
              method: "POST",
              credentials: "same-origin",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({ context: ytCtx, params: trParams })
            });
            if (trResp.ok) {
              const trJson = await trResp.json();
              const segList =
                trJson?.actions?.[0]?.updateEngagementPanelAction?.content?.transcriptRenderer?.content?.transcriptSearchPanelRenderer?.body?.transcriptSegmentListRenderer?.initialSegments ||
                [];
              const parts = [];
              for (const item of segList) {
                const seg = item?.transcriptSegmentRenderer;
                if (!seg) continue;
                const txt = (seg.snippet?.runs || []).map((r) => r.text || "").join("").replace(/\s+/g, " ").trim();
                if (!txt) continue;
                const ts = (seg.startTimeText?.simpleText || "").trim();
                parts.push(includeTimestamps && ts ? `[${ts}] ${txt}` : txt);
              }
              if (parts.length > 0) {
                fullText = parts.join(includeTimestamps ? "\n" : " ");
                segmentCount = parts.length;
                source = "youtubei_get_transcript";
              }
            }
          }
        }
      } catch (_) {}
    }

    // 3.5 Direct captionTracks baseUrl fetch (works even when CC is OFF and video is paused)
    if (!fullText && window.location.hostname.includes("youtube.com")) {
      try {
        let tracks = null;
        try {
          const livePr = (mp && typeof mp.getPlayerResponse === "function" ? mp.getPlayerResponse() : null) || window.ytInitialPlayerResponse;
          if (livePr && (!videoId || livePr?.videoDetails?.videoId === videoId)) {
            tracks = livePr?.captions?.playerCaptionsTracklistRenderer?.captionTracks || null;
          }
        } catch (_) {}
        if ((!tracks || !tracks.length) && videoId) {
          if (!fetchedWatchHtml) {
            const hr = await fetch(`${window.location.origin}/watch?v=${encodeURIComponent(videoId)}`, { credentials: "same-origin" }).catch(() => null);
            fetchedWatchHtml = hr && hr.ok ? await hr.text() : "";
          }
          const tm = fetchedWatchHtml.match(/"captionTracks"\s*:\s*(\[[^\]]+\])/);
          if (tm) {
            try { tracks = JSON.parse(tm[1]); } catch (_) {}
          }
        }
        if (Array.isArray(tracks) && tracks.length) {
          const docLang = (document.documentElement.lang || "ru").toLowerCase().slice(0, 2);
          const chosen =
            tracks.find((t) => (t.languageCode || "").toLowerCase().startsWith(docLang) && t.kind !== "asr") ||
            tracks.find((t) => (t.languageCode || "").toLowerCase().startsWith(docLang)) ||
            tracks.find((t) => t.kind !== "asr") ||
            tracks[0];
          const base = chosen && chosen.baseUrl ? String(chosen.baseUrl) : "";
          if (base) {
            const tryUrls = base.indexOf("fmt=") >= 0 ? [base] : [base + "&fmt=json3", base];
            for (const u of tryUrls) {
              const r = await fetch(u, { credentials: "same-origin" }).catch(() => null);
              if (r && r.ok) {
                const body = await r.text();
                const parsed = parseTimedTextBody(body, includeTimestamps);
                if (parsed) {
                  fullText = parsed.text;
                  segmentCount = parsed.count;
                  source = `caption_track_${parsed.format}`;
                  language = chosen.languageCode || language;
                  break;
                }
              }
            }
          }
        }
      } catch (_) {}
    }

    // 4. Trigger captions in live player so YouTube generates pot & fetches timedtext into our sniffer
    if (!fullText && mp) {
      let toggledButton = null;
      let wasPressed = false;
      try {
        if (typeof mp.loadModule === "function") mp.loadModule("captions");
      } catch (_) {}

      if (!silent) {
        const ccBtn = document.querySelector(
          ".ytp-subtitles-button, button[aria-label*='субтитр' i], button[aria-label*='caption' i], button[aria-label*='subtitle' i]"
        );
        if (ccBtn) {
          wasPressed = ccBtn.getAttribute("aria-pressed") === "true";
          if (!wasPressed) {
            try {
              ccBtn.click();
              toggledButton = ccBtn;
            } catch (_) {}
          }
        }
      }

      for (let i = 0; i < 10; i++) {
        await sleep(260);
        const cap = (videoId && cache[videoId]) || cache.__latest || null;
        if (cap && cap.body) {
          const parsed = parseTimedTextBody(cap.body, includeTimestamps);
          if (parsed) {
            fullText = parsed.text;
            segmentCount = parsed.count;
            source = `triggered_sniffer_${parsed.format}`;
            language = cap.lang || language;
            break;
          }
        }
        const tt = extractFromVideoTextTracks(includeTimestamps);
        if (tt) {
          fullText = tt.text;
          segmentCount = tt.count;
          source = "triggered_text_tracks";
          language = tt.lang || language;
          break;
        }
      }

      if (toggledButton && !wasPressed) {
        try { toggledButton.click(); } catch (_) {}
      }
    }

    // 5. Fallback to DOM transcript panel
    if (!fullText && isCurrentVideo) {
      const existing = collectDomSegments(includeTimestamps);
      if (existing.text && existing.text !== stalePrevDomText) {
        fullText = existing.text;
        segmentCount = existing.count;
        source = "dom_panel";
      }
    }

    if (!silent && !fullText && isCurrentVideo && window.location.hostname.includes("youtube.com")) {
      const expandBtn = document.querySelector("#description-inline-expander #expand, ytd-text-inline-expander #expand, tp-yt-paper-button#expand, ytm-expandable-video-description-body-renderer button");
      if (expandBtn) {
        try { expandBtn.click(); await sleep(700); } catch (_) {}
      }
      const trBtn = document.querySelector("ytd-video-description-transcript-section-renderer button, ytm-video-description-transcript-section-renderer button, [aria-label*='расшифров' i], [aria-label*='transcript' i]");
      if (trBtn) {
        try {
          trBtn.click();
          for (let i = 0; i < 12; i++) {
            await sleep(280);
            const got = collectDomSegments(includeTimestamps);
            if (got.text && got.text !== stalePrevDomText) {
              fullText = got.text;
              segmentCount = got.count;
              source = "dom_panel";
              break;
            }
          }
          // Close the transcript engagement panel after reading so it does not cover video/comments
          const closeTr = document.querySelector(
            "ytd-engagement-panel-section-list-renderer[target-id*='transcript' i] #visibility-button button, ytd-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED'] #visibility-button button, ytm-engagement-panel-title-header-renderer button[aria-label*='Закрыть' i], ytm-engagement-panel-title-header-renderer button[aria-label*='Close' i]"
          );
          if (closeTr) { try { closeTr.click(); } catch (_) {} }
        } catch (_) {}
      }
    }

    if (!fullText) {
      const hint = !videoId
        ? "Откройте конкретное видео (страницу просмотра ролика) с субтитрами — сейчас открыта лента."
        : "Субтитры для этого видео не получены. Включите значок CC (субтитры) на плеере и повторите попытку — возможно, у ролика нет субтитров.";
      return {
        ok: false,
        url: window.location.href,
        title: document.title || "",
        videoId,
        error: hint
      };
    }

    const fallbackUrl = videoId ? `${window.location.origin}/watch?v=${encodeURIComponent(videoId)}` : window.location.href;
    if (isCurrentVideo) {
      try { window.__tubePilotLastYtState = { videoId, text: fullText }; } catch (_) {}
    }
    const clipped = fullText.slice(0, maxChars);
    return {
      ok: true,
      url: isCurrentVideo ? window.location.href : fallbackUrl,
      title: resolvedTitle || (document.title || "").replace(/\s*-\s*YouTube$/, "").trim() || "YouTube видео",
      videoId,
      source,
      language,
      segmentCount,
      totalChars: fullText.length,
      truncated: fullText.length > clipped.length,
      text: clipped
    };
  }

  function collectCommentsFromDom(limit) {
    const selectors = [
      "ytm-comment-thread-renderer",
      "ytd-comment-thread-renderer",
      "ytd-comment-view-model",
      "ytm-comment-renderer"
    ];
    const seen = new Set();
    const out = [];
    for (const sel of selectors) {
      const nodes = document.querySelectorAll(sel);
      for (let i = 0; i < nodes.length && out.length < limit; i++) {
        const n = nodes[i];
        const raw = (n.innerText || n.textContent || "")
          .split("\n")
          .map((s) => s.replace(/\s+/g, " ").trim())
          .filter((s) => s.length > 0 && !/^(ответить|reply|нравится|like|ещё|read more)$/i.test(s));
        if (raw.length === 0) continue;
        const text = raw.join(" — ").slice(0, 420);
        if (seen.has(text)) continue;
        seen.add(text);
        out.push(text);
      }
      if (out.length > 0) break;
    }
    return out;
  }

  async function collectYouTubeCommentsAndMeta(commentLimit = 80) {
    const prevScrollY = window.scrollY || 0;
    const currentVid = resolveCurrentVideoId();
    let channel = "";
    let description = "";
    let resolvedTitle = "";
    let viewCount = "";
    try {
      const mp = getActivePlayer();
      const pr = (mp && typeof mp.getPlayerResponse === "function" ? mp.getPlayerResponse() : null) || window.ytInitialPlayerResponse;
      const vd = pr && pr.videoDetails ? pr.videoDetails : null;
      if (vd && (!currentVid || !vd.videoId || vd.videoId === currentVid)) {
        resolvedTitle = vd.title || "";
        channel = vd.author || "";
        description = vd.shortDescription || "";
        viewCount = vd.viewCount || "";
      }
    } catch (_) {}

    if (!channel) {
      const chEl = document.querySelector("#owner #channel-name a, ytd-channel-name #text, ytm-slim-owner-renderer a");
      if (chEl) channel = (chEl.innerText || chEl.textContent || "").trim();
    }

    if (!description) {
      const expander = document.querySelector("#above-the-fold #description-inline-expander:not([is-expanded])");
      if (expander) {
        try {
          const expBtn = expander.querySelector("#expand");
          if (expBtn && expBtn.getBoundingClientRect().width > 4) expBtn.click();
          else expander.click();
          await sleep(160);
        } catch (_) {}
      }
      const descEl = document.querySelector(
        "#above-the-fold #description-inline-expander #attributed-snippet-text, #description-inline-expander, ytm-video-description-header-renderer, ytm-expandable-video-description-body-renderer, #description"
      );
      if (descEl) {
        description = (descEl.innerText || descEl.textContent || "").trim();
      }
    }

    let comments = collectCommentsFromDom(commentLimit);
    let openedSheet = false;
    if (comments.length < 4) {
      const entry = document.querySelector(
        "ytm-comments-entry-point-header-renderer, ytm-item-section-renderer[section-identifier='comments-entry-point'], #comments-button button"
      );
      if (entry) {
        try {
          entry.click();
          openedSheet = true;
          for (let i = 0; i < 8; i++) {
            await sleep(320);
            comments = collectCommentsFromDom(commentLimit);
            if (comments.length >= 6) break;
          }
        } catch (_) {}
      } else {
        const cmCandidates = Array.from(document.querySelectorAll("ytd-comments#comments, ytd-comments, #comments"));
        const cmSec = cmCandidates.find((el) => {
          const r = el.getBoundingClientRect();
          return r.width > 50 && r.height > 20;
        }) || cmCandidates.find((el) => el.id === "comments") || null;
        if (cmSec) {
          try {
            const mast = document.querySelector("#masthead-container");
            const headerH = mast ? mast.getBoundingClientRect().height : 56;
            const targetY = Math.max(0, cmSec.getBoundingClientRect().top + (window.scrollY || 0) - headerH - 12);
            window.scrollTo(0, targetY);
            for (let i = 0; i < 8; i++) {
              await sleep(340);
              comments = collectCommentsFromDom(commentLimit);
              if (comments.length >= 8) break;
              if (i === 2 && comments.length < 2) {
                window.scrollBy(0, 260);
              }
            }
          } catch (_) {}
        }
      }
    }

    if (openedSheet) {
      const closeBtn = document.querySelector(
        "ytm-engagement-panel-title-header-renderer button[aria-label*='Закрыть' i], ytm-engagement-panel-title-header-renderer button[aria-label*='Close' i], c3-icon-button[aria-label*='Close' i]"
      );
      if (closeBtn) {
        try { closeBtn.click(); } catch (_) {}
      }
    }
    try { window.scrollTo(0, prevScrollY); } catch (_) {}

    return {
      title: resolvedTitle || (document.title || "").replace(/\s*-\s*YouTube$/, "").trim(),
      channel,
      viewCount,
      description: String(description || "").slice(0, 12000),
      commentsCount: comments.length,
      commentsText: comments.map((c, idx) => `${idx + 1}. ${c}`).join("\n")
    };
  }

  async function extractYouTubeDescriptionAndComments() {
    const meta = await collectYouTubeCommentsAndMeta(80);
    const title = meta.title || "YouTube видео";
    const videoId = resolveCurrentVideoId();

    if (!meta.description && meta.commentsCount === 0) {
      return { ok: false, error: "Описание и комментарии на этой странице ролика не найдены." };
    }

    const parts = [];
    parts.push(`Видео: ${title}`);
    if (meta.channel) parts.push(`Канал: ${meta.channel}`);
    if (meta.viewCount) parts.push(`Просмотров: ${meta.viewCount}`);
    parts.push(`URL: ${window.location.href}`);
    if (meta.description) {
      parts.push("\n=== ОПИСАНИЕ ПОД ВИДЕО ===\n" + meta.description);
    } else {
      parts.push("\n=== ОПИСАНИЕ ПОД ВИДЕО ===\n[Описание отсутствует]");
    }
    if (meta.commentsText) {
      parts.push(`\n=== КОММЕНТАРИИ ЗРИТЕЛЕЙ (${meta.commentsCount}) ===\n` + meta.commentsText);
    } else {
      parts.push("\n=== КОММЕНТАРИИ ЗРИТЕЛЕЙ ===\n[Комментарии не загружены или отключены]");
    }

    return {
      ok: true,
      isDescComments: true,
      url: window.location.href,
      title,
      videoId,
      source: "page_desc_comments",
      language: document.documentElement.lang || "",
      commentsCount: meta.commentsCount,
      hasDescription: Boolean(meta.description),
      text: parts.join("\n")
    };
  }

  async function extractYouTubeFullPage(options = {}) {
    const includeTimestamps = options.includeTimestamps !== false;
    const tr = await extractYouTubeTranscript({ includeTimestamps });
    const meta = await collectYouTubeCommentsAndMeta();

    const title = (tr && tr.title) || meta.title || "YouTube видео";
    const videoId = (tr && tr.videoId) || resolveCurrentVideoId();
    const transcriptText = tr && tr.ok ? tr.text || "" : "";

    if (!transcriptText && !meta.description && meta.commentsCount === 0) {
      return tr && tr.error ? tr : { ok: false, error: "Не удалось извлечь данные со страницы ролика." };
    }

    const parts = [];
    parts.push(`Видео: ${title}`);
    if (meta.channel) parts.push(`Канал: ${meta.channel}`);
    if (meta.viewCount) parts.push(`Просмотров: ${meta.viewCount}`);
    parts.push(`URL: ${window.location.href}`);
    if (meta.description) {
      parts.push("\n=== ОПИСАНИЕ ПОД ВИДЕО ===\n" + meta.description);
    }
    if (transcriptText) {
      parts.push("\n=== ТРАНСКРИПТ ВИДЕО ===\n" + transcriptText);
    } else {
      parts.push("\n=== ТРАНСКРИПТ ВИДЕО ===\n[Субтитры у этого ролика не найдены]");
    }
    if (meta.commentsText) {
      parts.push(`\n=== КОММЕНТАРИИ ЗРИТЕЛЕЙ (${meta.commentsCount}) ===\n` + meta.commentsText);
    } else {
      parts.push("\n=== КОММЕНТАРИИ ЗРИТЕЛЕЙ ===\n[Комментарии не загружены или отключены]");
    }

    return {
      ok: true,
      hasFullPage: true,
      url: window.location.href,
      title,
      videoId,
      source: tr && tr.ok ? `${tr.source}+page` : "page_comments",
      language: (tr && tr.language) || document.documentElement.lang || "",
      commentsCount: meta.commentsCount,
      hasDescription: Boolean(meta.description),
      transcriptChars: transcriptText.length,
      text: parts.join("\n")
    };
  }

  window.__tubePilotExtractor = {
    version: 2,
    runYouTubeTranscript(requestId, includeTimestamps, silent) {
      extractYouTubeTranscript({ includeTimestamps, silent: silent === true })
        .then((res) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(requestId, JSON.stringify(res));
          }
        })
        .catch((err) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(
              requestId,
              JSON.stringify({ ok: false, error: String(err && err.message ? err.message : err) })
            );
          }
        });
    },
    runYouTubeTranscriptForVideo(requestId, videoId, title, includeTimestamps, silent) {
      extractYouTubeTranscript({ videoId, title, includeTimestamps, silent: silent !== false })
        .then((res) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(requestId, JSON.stringify(res));
          }
        })
        .catch((err) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(
              requestId,
              JSON.stringify({ ok: false, error: String(err && err.message ? err.message : err) })
            );
          }
        });
    },
    runYouTubeFullPage(requestId, includeTimestamps) {
      extractYouTubeFullPage({ includeTimestamps })
        .then((res) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(requestId, JSON.stringify(res));
          }
        })
        .catch((err) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(
              requestId,
              JSON.stringify({ ok: false, error: String(err && err.message ? err.message : err) })
            );
          }
        });
    },
    runYouTubeDescriptionAndComments(requestId) {
      extractYouTubeDescriptionAndComments()
        .then((res) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(requestId, JSON.stringify(res));
          }
        })
        .catch((err) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(
              requestId,
              JSON.stringify({ ok: false, error: String(err && err.message ? err.message : err) })
            );
          }
        });
    },
    runYouTubeRussianTimedCues(requestId, targetLang, explicitVideoId) {
      extractRussianTimedCues(targetLang, explicitVideoId)
        .then((res) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(requestId, JSON.stringify(res));
          }
        })
        .catch((err) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onTranscriptResult(
              requestId,
              JSON.stringify({ ok: false, error: String(err && err.message ? err.message : err) })
            );
          }
        });
    }
  };

  function parseTimedTextCues(rawText) {
    const raw = (rawText || "").trim();
    if (!raw) return [];
    const cues = [];
    if (raw.startsWith("{")) {
      try {
        const parsed = JSON.parse(raw);
        for (const ev of parsed?.events || []) {
          if (!Array.isArray(ev.segs)) continue;
          const txt = ev.segs.map((s) => s.utf8 || "").join("").replace(/\s+/g, " ").trim();
          if (!txt) continue;
          const startMs = Math.max(0, Number(ev.tStartMs) || 0);
          const durMs = Math.max(600, Number(ev.dDurationMs) || 2600);
          cues.push({ startMs, endMs: startMs + durMs, text: txt });
        }
      } catch (_) {}
    } else if (raw.startsWith("<")) {
      try {
        const doc = new DOMParser().parseFromString(raw, "text/xml");
        const nodes = Array.from(doc.querySelectorAll("text, p"));
        for (const n of nodes) {
          const txt = (n.textContent || "").replace(/\s+/g, " ").trim();
          if (!txt) continue;
          const startAttr = n.getAttribute("start");
          const durAttr = n.getAttribute("dur");
          const tAttr = n.getAttribute("t");
          const dAttr = n.getAttribute("d");
          const startMs = startAttr != null ? Math.round(Number(startAttr) * 1000) : Math.round(Number(tAttr) || 0);
          const durMs = durAttr != null ? Math.round(Number(durAttr) * 1000) : Math.round(Number(dAttr) || 2600);
          if (!Number.isNaN(startMs)) {
            cues.push({ startMs: Math.max(0, startMs), endMs: Math.max(0, startMs) + Math.max(600, durMs || 2600), text: txt });
          }
        }
      } catch (_) {}
    }
    if (cues.length === 0) return [];
    cues.sort((a, b) => a.startMs - b.startMs);
    const deduped = [];
    for (const c of cues) {
      const prev = deduped[deduped.length - 1];
      if (prev && prev.text === c.text && Math.abs(c.startMs - prev.startMs) < 900) continue;
      deduped.push({ startMs: c.startMs, endMs: c.endMs, text: c.text });
    }
    // Trim rolling ASR overlap so cue[i].endMs tracks next cue start rather than 6s scrolling lifetime
    for (let i = 0; i + 1 < deduped.length; i++) {
      if (deduped[i].endMs > deduped[i + 1].startMs + 150) {
        deduped[i].endMs = Math.max(deduped[i].startMs + 600, deduped[i + 1].startMs);
      }
    }
    return deduped;
  }

  function withRuTlangUrl(rawUrl, targetLang, forceTranslate) {
    const lang = (targetLang || "ru").toLowerCase().trim() || "ru";
    try {
      const u = new URL(rawUrl, window.location.origin);
      u.searchParams.set("fmt", "json3");
      if (forceTranslate) u.searchParams.set("tlang", lang);
      return u.toString();
    } catch (_) {
      return rawUrl;
    }
  }

  async function fetchAndroidCaptionTracks(videoId, targetLang) {
    const hl = ((targetLang || "ru").split("-")[0] || "ru").toLowerCase();
    if (!videoId) return [];
    try {
      const resp = await fetch("/youtubei/v1/player?prettyPrint=false", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        credentials: "same-origin",
        body: JSON.stringify({
          context: { client: { clientName: "ANDROID", clientVersion: "20.10.38", hl: hl, gl: "RU" } },
          videoId
        })
      });
      if (!resp || !resp.ok) return [];
      const data = await resp.json();
      const tracks = data?.captions?.playerCaptionsTracklistRenderer?.captionTracks;
      return Array.isArray(tracks) ? tracks : [];
    } catch (_) {
      return [];
    }
  }

  async function extractRussianTimedCues(targetLangInput, explicitVideoId) {
    const targetLang = String(targetLangInput || "ru").toLowerCase().trim() || "ru";
    const baseLang = targetLang.split("-")[0];
    const videoId = String(explicitVideoId || "").trim() || resolveCurrentVideoId();
    const mp = getActivePlayer();
    let pr = null;
    try {
      const candidatePr = (mp && typeof mp.getPlayerResponse === "function" ? mp.getPlayerResponse() : null) || window.ytInitialPlayerResponse || null;
      if (candidatePr && (!explicitVideoId || candidatePr?.videoDetails?.videoId === videoId)) {
        pr = candidatePr;
      }
    } catch (_) {}

    let tracks = pr?.captions?.playerCaptionsTracklistRenderer?.captionTracks || [];
    if ((!Array.isArray(tracks) || tracks.length === 0) && videoId) {
      tracks = await fetchAndroidCaptionTracks(videoId, baseLang);
    }
    let bestTrack = null;
    let isNativeTarget = false;
    if (Array.isArray(tracks) && tracks.length > 0) {
      bestTrack = tracks.find((t) => String(t.languageCode || "").toLowerCase().startsWith(baseLang) && t.kind !== "asr")
        || tracks.find((t) => String(t.languageCode || "").toLowerCase().startsWith(baseLang))
        || null;
      if (bestTrack) {
        isNativeTarget = true;
      } else {
        bestTrack = tracks.find((t) => String(t.languageCode || "").toLowerCase().startsWith("en")) || tracks[0];
      }
    }

    if (bestTrack && bestTrack.baseUrl) {
      try {
        const targetUrl = withRuTlangUrl(bestTrack.baseUrl, baseLang, !isNativeTarget);
        const resp = await fetch(targetUrl, { credentials: "same-origin" });
        if (resp && resp.ok) {
          const body = await resp.text();
          const cues = parseTimedTextCues(body);
          if (cues.length > 0) {
            return {
              ok: true,
              videoId,
              language: isNativeTarget ? (bestTrack.languageCode || baseLang) : `${bestTrack.languageCode || "auto"}->${baseLang}`,
              translatedToRu: !isNativeTarget,
              cues
            };
          }
        }
      } catch (_) {}
    }

    const cached = (videoId && cache[videoId]) || cache.__latest || null;
    if (cached && cached.url && cached.lang) {
      const needTranslate = !String(cached.lang).toLowerCase().startsWith(baseLang);
      try {
        const langUrl = withRuTlangUrl(cached.url, baseLang, needTranslate);
        const resp = await fetch(langUrl, { credentials: "same-origin" });
        if (resp && resp.ok) {
          const body = await resp.text();
          const cues = parseTimedTextCues(body);
          if (cues.length > 0) {
            return { ok: true, videoId, language: needTranslate ? `${cached.lang}->${baseLang}` : cached.lang, translatedToRu: needTranslate, cues };
          }
        }
      } catch (_) {}
    }
    if (cached && cached.body && (!cached.lang || String(cached.lang).toLowerCase().startsWith(baseLang))) {
      const cues = parseTimedTextCues(cached.body);
      if (cues.length > 0) {
        return { ok: true, videoId, language: cached.lang || baseLang, translatedToRu: false, cues };
      }
    }

    return { ok: false, videoId, cues: [], error: "Субтитры для озвучки не найдены" };
  }
})();
