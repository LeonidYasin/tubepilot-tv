(function () {
  "use strict";
  if (window.__tubePilotExtractor) return;

  function sleep(ms) {
    return new Promise((r) => setTimeout(r, ms));
  }

  function extractVideoId(urlStr) {
    try {
      const u = new URL(urlStr);
      if (u.hostname.includes("youtu.be")) {
        return u.pathname.replace(/^\//, "").split("/")[0] || "";
      }
      if (u.pathname.startsWith("/shorts/")) {
        return u.pathname.split("/")[2] || "";
      }
      return u.searchParams.get("v") || "";
    } catch (_) {
      return "";
    }
  }

  function formatSec(totalSec) {
    const s = Math.max(0, Math.floor(Number(totalSec) || 0));
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const rem = s % 60;
    const pad = (n) => String(n).padStart(2, "0");
    return h > 0 ? `${h}:${pad(m)}:${pad(rem)}` : `${pad(m)}:${pad(rem)}`;
  }

  function extractJsonAfterMarker(html, marker) {
    const idx = html.indexOf(marker);
    if (idx < 0) return null;
    const start = html.indexOf("{", idx + marker.length);
    if (start < 0) return null;
    let depth = 0;
    let inStr = false;
    let escaped = false;
    for (let i = start; i < html.length; i++) {
      const ch = html[i];
      if (inStr) {
        if (escaped) escaped = false;
        else if (ch === "\\") escaped = true;
        else if (ch === '"') inStr = false;
      } else {
        if (ch === '"') inStr = true;
        else if (ch === "{") depth += 1;
        else if (ch === "}") {
          depth -= 1;
          if (depth === 0) {
            try {
              return JSON.parse(html.slice(start, i + 1));
            } catch (_) {
              return null;
            }
          }
        }
      }
    }
    return null;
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
    const maxChars = Math.max(2000, Number(options.maxChars) || 300000);
    const videoId = extractVideoId(window.location.href);
    const prevSaved = window.__tubePilotLastYtState || null;
    const stalePrevDomText =
      prevSaved && prevSaved.videoId && videoId && prevSaved.videoId !== videoId ? prevSaved.text || "" : "";

    let fullText = "";
    let segmentCount = 0;
    let source = "";
    let language = document.documentElement.lang || "";
    let resolvedTitle = "";
    let cachedPageHtml = "";

    try {
      const mp = document.querySelector("#shorts-player") || document.querySelector("#movie_player");
      let pr =
        (mp && typeof mp.getPlayerResponse === "function" ? mp.getPlayerResponse() : null) ||
        window.ytInitialPlayerResponse ||
        window.ytplayer?.config?.args?.raw_player_response;
      let prVideoId = pr?.videoDetails?.videoId || "";

      if (videoId && (!pr || prVideoId !== videoId || !pr?.captions)) {
        try {
          const htmlResp = await fetch(window.location.href, { credentials: "same-origin" });
          if (htmlResp.ok) {
            cachedPageHtml = await htmlResp.text();
            const parsedPr =
              extractJsonAfterMarker(cachedPageHtml, "ytInitialPlayerResponse = ") ||
              extractJsonAfterMarker(cachedPageHtml, "var ytInitialPlayerResponse = ");
            if (parsedPr && (!parsedPr.videoDetails?.videoId || parsedPr.videoDetails.videoId === videoId)) {
              pr = parsedPr;
              prVideoId = pr?.videoDetails?.videoId || "";
            }
          }
        } catch (_) {}
      }

      if (pr?.videoDetails?.title && (!videoId || !prVideoId || prVideoId === videoId)) {
        resolvedTitle = pr.videoDetails.title;
      }

      const tracks = pr?.captions?.playerCaptionsTracklistRenderer?.captionTracks || null;
      if (Array.isArray(tracks) && tracks.length > 0 && (!videoId || !prVideoId || prVideoId === videoId)) {
        const pageLang = (document.documentElement.lang || "").split("-")[0].toLowerCase();
        const preferred =
          (pageLang && tracks.find((t) => (t.languageCode || "").toLowerCase().startsWith(pageLang) && t.kind !== "asr")) ||
          (pageLang && tracks.find((t) => (t.languageCode || "").toLowerCase().startsWith(pageLang))) ||
          tracks.find((t) => /^ru/i.test(t.languageCode) && t.kind !== "asr") ||
          tracks.find((t) => /^ru/i.test(t.languageCode)) ||
          tracks.find((t) => /^en/i.test(t.languageCode) && t.kind !== "asr") ||
          tracks.find((t) => /^en/i.test(t.languageCode)) ||
          tracks[0];

        if (preferred?.baseUrl) {
          language = preferred.languageCode || language;
          const absUrl = preferred.baseUrl.startsWith("/")
            ? `${window.location.origin}${preferred.baseUrl}`
            : String(preferred.baseUrl);
          const base = absUrl.replace(/&fmt=[^&]+/g, "");

          try {
            const jsonResp = await fetch(`${base}&fmt=json3`, { credentials: "same-origin" });
            const rawJson = jsonResp.ok ? await jsonResp.text() : "";
            if (rawJson.trim()) {
              const parsed = JSON.parse(rawJson);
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
                fullText = parts.join(includeTimestamps ? "\n" : " ");
                segmentCount = parts.length;
                source = "youtube_caption_json3";
              }
            }
          } catch (_) {}

          if (!fullText) {
            try {
              const xmlResp = await fetch(base, { credentials: "same-origin" });
              const xmlText = xmlResp.ok ? await xmlResp.text() : "";
              if (xmlText.trim()) {
                const doc = new DOMParser().parseFromString(xmlText, "text/xml");
                const parts = [];
                for (const n of doc.querySelectorAll("text")) {
                  const line = (n.textContent || "").replace(/\s+/g, " ").trim();
                  if (!line) continue;
                  const startAttr = n.getAttribute("start");
                  parts.push(
                    includeTimestamps && startAttr != null
                      ? `[${formatSec(Number(startAttr))}] ${line}`
                      : line
                  );
                }
                if (parts.length > 0) {
                  fullText = parts.join(includeTimestamps ? "\n" : " ");
                  segmentCount = parts.length;
                  source = "youtube_caption_xml";
                }
              }
            } catch (_) {}
          }
        }
      }
    } catch (_) {}

    if (!fullText && videoId && window.location.hostname.includes("youtube.com")) {
      try {
        const apiKey = window.ytcfg?.get?.("INNERTUBE_API_KEY") || "";
        const ytCtx = window.ytcfg?.get?.("INNERTUBE_CONTEXT") || null;
        if (apiKey && ytCtx) {
          if (!cachedPageHtml) {
            const r = await fetch(window.location.href, { credentials: "same-origin" }).catch(() => null);
            if (r && r.ok) cachedPageHtml = await r.text();
          }
          const paramMatch = cachedPageHtml.match(/"getTranscriptEndpoint"\s*:\s*\{\s*"params"\s*:\s*"([^"]+)"/);
          const trParams = paramMatch ? paramMatch[1] : "";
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

    if (!fullText) {
      const existing = collectDomSegments(includeTimestamps);
      if (existing.text && existing.text !== stalePrevDomText) {
        fullText = existing.text;
        segmentCount = existing.count;
        source = "dom_panel";
      }
    }

    if (!fullText && window.location.hostname.includes("youtube.com")) {
      const expandBtn = document.querySelector("#description-inline-expander #expand, ytd-text-inline-expander #expand, tp-yt-paper-button#expand");
      if (expandBtn) {
        try { expandBtn.click(); await sleep(800); } catch (_) {}
      }
      const trBtn = document.querySelector("ytd-video-description-transcript-section-renderer button, ytm-video-description-transcript-section-renderer button, [aria-label*='расшифров' i], [aria-label*='transcript' i]");
      if (trBtn) {
        try {
          trBtn.click();
          for (let i = 0; i < 14; i++) {
            await sleep(300);
            const got = collectDomSegments(includeTimestamps);
            if (got.text && got.text !== stalePrevDomText) {
              fullText = got.text;
              segmentCount = got.count;
              source = "dom_panel";
              break;
            }
          }
        } catch (_) {}
      }
    }

    if (!fullText) {
      return {
        ok: false,
        url: window.location.href,
        title: document.title || "",
        videoId,
        error: "Субтитры или расшифровка для этого видео не найдены (возможно, у ролика нет субтитров)."
      };
    }

    try { window.__tubePilotLastYtState = { videoId, text: fullText }; } catch (_) {}
    const clipped = fullText.slice(0, maxChars);
    return {
      ok: true,
      url: window.location.href,
      title: resolvedTitle || (document.title || "").replace(/\s*-\s*YouTube$/, "").trim(),
      videoId,
      source,
      language,
      segmentCount,
      totalChars: fullText.length,
      truncated: fullText.length > clipped.length,
      text: clipped
    };
  }

  window.__tubePilotExtractor = {
    runYouTubeTranscript(requestId, includeTimestamps) {
      extractYouTubeTranscript({ includeTimestamps })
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
})();
