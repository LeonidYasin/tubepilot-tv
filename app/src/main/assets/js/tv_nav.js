(function () {
  "use strict";
  if (window.__tubePilotNav && window.__tubePilotNav.version === 2) return;

  const RING_ID = "__tubepilot_focus_ring";
  let currentEl = null;

  function ensureRing() {
    let ring = document.getElementById(RING_ID);
    if (!ring) {
      ring = document.createElement("div");
      ring.id = RING_ID;
      ring.style.cssText = [
        "position:fixed",
        "z-index:2147483646",
        "pointer-events:none",
        "border:3px solid #FACC15",
        "box-shadow:0 0 0 2px rgba(15,23,42,0.88), 0 0 18px rgba(250,204,21,0.65)",
        "border-radius:8px",
        "transition:all 75ms ease-out",
        "display:none"
      ].join(";");
      (document.body || document.documentElement).appendChild(ring);
    }
    return ring;
  }

  function clearFocusRing() {
    const ring = document.getElementById(RING_ID);
    if (ring) ring.style.display = "none";
  }

  function drawRingFor(el) {
    if (!el || !el.isConnected) {
      clearFocusRing();
      return;
    }
    const r = el.getBoundingClientRect();
    if (r.width <= 0 || r.height <= 0) {
      clearFocusRing();
      return;
    }
    const ring = ensureRing();
    ring.style.display = "block";
    ring.style.left = Math.max(0, r.left - 2) + "px";
    ring.style.top = Math.max(0, r.top - 2) + "px";
    ring.style.width = Math.min(window.innerWidth, r.width + 4) + "px";
    ring.style.height = Math.min(window.innerHeight, r.height + 4) + "px";
  }

  function wakeUpYouTubePlayerControls() {
    const player = document.querySelector(".html5-video-player");
    if (!player) return;
    try {
      if (typeof player.wakeUpControls === "function") player.wakeUpControls();
      player.dispatchEvent(new MouseEvent("mousemove", { bubbles: true, clientX: 60, clientY: 60 }));
    } catch (_) {}
  }

  function isHiddenByAncestor(el) {
    let cur = el;
    let depth = 0;
    while (cur && cur !== document.body && depth < 10) {
      if (cur.getAttribute && cur.getAttribute("aria-hidden") === "true") return true;
      const st = window.getComputedStyle(cur);
      if (st && (st.display === "none" || st.visibility === "hidden")) return true;
      cur = cur.parentElement;
      depth++;
    }
    return false;
  }

  function isInteractive(el) {
    if (!el || el.id === RING_ID) return false;
    const style = window.getComputedStyle(el);
    if (style.display === "none" || style.visibility === "hidden" || parseFloat(style.opacity || "1") < 0.05) {
      return false;
    }
    if (el.disabled || el.getAttribute("aria-disabled") === "true") return false;
    if (isHiddenByAncestor(el)) return false;

    const r = el.getBoundingClientRect();
    if (r.width < 12 || r.height < 12) return false;
    if (r.width > window.innerWidth * 0.96 && r.height > window.innerHeight * 0.92 && el.tagName !== "VIDEO") {
      return false;
    }
    return true;
  }

  function collectCandidates() {
    // Wake player controls on watch page so Play / CC / Fullscreen are reachable by D-Pad
    if (location.pathname.indexOf("/watch") === 0) {
      wakeUpYouTubePlayerControls();
    }

    const selector = [
      "ytd-rich-item-renderer a#video-title-link",
      "ytd-compact-video-renderer a#video-title",
      "ytd-video-renderer a#video-title",
      "ytd-rich-item-renderer a#thumbnail",
      "ytm-video-with-context-renderer a.media-item-thumbnail-container",
      "ytm-rich-item-renderer a.media-item-thumbnail-container",
      "ytm-compact-video-renderer a",
      "yt-chip-cloud-chip-renderer",
      "a[href]",
      "button",
      "input:not([type='hidden'])",
      "textarea",
      "select",
      "[role='button']",
      "[role='link']",
      "[role='tab']",
      "[role='menuitem']",
      "[contenteditable='true']",
      "video"
    ].join(",");

    const all = Array.from(document.querySelectorAll(selector));
    const unique = [];
    const seen = new Set();
    const usedCards = new Set();

    for (const el of all) {
      if (seen.has(el) || !isInteractive(el)) continue;

      // Collapse duplicate links inside the same YouTube video card into a single focus stop
      const card = el.closest && el.closest(
        "ytd-rich-item-renderer, ytd-grid-video-renderer, ytd-compact-video-renderer, ytd-video-renderer, ytm-video-with-context-renderer, ytm-rich-item-renderer, ytm-compact-video-renderer"
      );
      if (card) {
        const isMenuBtn = el.tagName === "BUTTON" || (el.getAttribute("aria-label") || "").match(/меню|actions|ещё|more|добавить|watch later/i);
        if (!isMenuBtn) {
          if (usedCards.has(card)) continue;
          usedCards.add(card);
        }
      }

      seen.add(el);
      unique.push(el);
    }
    return unique;
  }

  function pickInitial(candidates) {
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    let best = null;
    let bestScore = Infinity;
    for (const el of candidates) {
      const r = el.getBoundingClientRect();
      if (r.bottom < 0 || r.top > vh || r.right < 0 || r.left > vw) continue;
      const dist = Math.hypot(r.left + r.width / 2 - vw * 0.35, r.top + r.height / 2 - vh * 0.35);
      if (dist < bestScore) {
        bestScore = dist;
        best = el;
      }
    }
    return best || candidates[0] || null;
  }

  function isInDirection(curRect, candRect, dir) {
    const cx = curRect.left + curRect.width / 2;
    const cy = curRect.top + curRect.height / 2;
    const tx = candRect.left + candRect.width / 2;
    const ty = candRect.top + candRect.height / 2;
    const dx = tx - cx;
    const dy = ty - cy;
    switch (dir) {
      case "left": return dx < -8;
      case "right": return dx > 8;
      case "up": return dy < -8;
      case "down": return dy > 8;
      default: return false;
    }
  }

  function directionScore(curRect, candRect, dir) {
    const cx = curRect.left + curRect.width / 2;
    const cy = curRect.top + curRect.height / 2;
    const tx = candRect.left + candRect.width / 2;
    const ty = candRect.top + candRect.height / 2;
    const dx = tx - cx;
    const dy = ty - cy;

    let primary = 0;
    let cross = 0;
    let overlapBonus = 0;
    if (dir === "left" || dir === "right") {
      primary = Math.abs(dx);
      cross = Math.abs(dy);
      const ovY = Math.min(curRect.bottom, candRect.bottom) - Math.max(curRect.top, candRect.top);
      if (ovY > 0) overlapBonus = -Math.min(200, ovY * 1.5);
    } else {
      primary = Math.abs(dy);
      cross = Math.abs(dx);
      const ovX = Math.min(curRect.right, candRect.right) - Math.max(curRect.left, candRect.left);
      if (ovX > 0) overlapBonus = -Math.min(200, ovX * 1.5);
    }
    return primary + cross * 2.2 + overlapBonus;
  }

  function canScrollUp() {
    return (window.scrollY || window.pageYOffset || 0) > 6;
  }

  function canScrollDown() {
    const doc = document.documentElement || document.body;
    const maxY = (doc ? doc.scrollHeight : 0) - window.innerHeight;
    return (window.scrollY || window.pageYOffset || 0) < maxY - 6;
  }

  function move(dir) {
    const candidates = collectCandidates();
    if (!candidates.length) {
      if (dir === "up" && !canScrollUp()) {
        clearFocusRing();
        return JSON.stringify({ ok: false, hitTopEdge: true, reason: "no_candidates" });
      }
      window.scrollBy(0, dir === "down" ? 280 : dir === "up" ? -280 : 0);
      return JSON.stringify({ ok: false, scrolled: true, reason: "no_candidates" });
    }

    let hitTopEdge = false;
    if (!currentEl || !currentEl.isConnected || !isInteractive(currentEl)) {
      currentEl = pickInitial(candidates);
    } else {
      const curRect = currentEl.getBoundingClientRect();
      let best = null;
      let bestScore = Infinity;
      for (const cand of candidates) {
        if (cand === currentEl) continue;
        const candRect = cand.getBoundingClientRect();
        if (!isInDirection(curRect, candRect, dir)) continue;
        const s = directionScore(curRect, candRect, dir);
        if (s < bestScore) {
          bestScore = s;
          best = cand;
        }
      }
      if (best) {
        const bRect = best.getBoundingClientRect();
        // If best target downward is far below viewport, scroll first so user doesn't jump blindly
        if (dir === "down" && bRect.top > window.innerHeight * 1.15 && canScrollDown()) {
          window.scrollBy(0, 300);
        } else if (dir === "up" && bRect.bottom < -window.innerHeight * 0.35 && canScrollUp()) {
          window.scrollBy(0, -300);
        } else {
          currentEl = best;
        }
      } else {
        if (dir === "down" && canScrollDown()) {
          window.scrollBy(0, 300);
        } else if (dir === "up") {
          if (canScrollUp()) {
            window.scrollBy(0, -300);
          } else {
            hitTopEdge = true;
          }
        }
      }
    }

    if (hitTopEdge) {
      clearFocusRing();
      return JSON.stringify({ ok: true, hitTopEdge: true });
    }

    if (currentEl) {
      try {
        currentEl.scrollIntoView({ block: "center", inline: "nearest", behavior: "instant" });
      } catch (_) {
        try { currentEl.scrollIntoView(false); } catch (_) {}
      }
      try { currentEl.focus({ preventScroll: true }); } catch (_) {}
      drawRingFor(currentEl);
      const tag = (currentEl.tagName || "").toLowerCase();
      const isInput = tag === "input" || tag === "textarea" || currentEl.isContentEditable;
      const label = (currentEl.innerText || currentEl.getAttribute("aria-label") || currentEl.getAttribute("title") || "")
        .replace(/\s+/g, " ")
        .trim()
        .slice(0, 80);
      return JSON.stringify({ ok: true, hitTopEdge: false, tag, isInput, label });
    }
    return JSON.stringify({ ok: false, hitTopEdge: false });
  }

  function focusCurrentOrPickDown() {
    const candidates = collectCandidates();
    if (!currentEl || !currentEl.isConnected || !isInteractive(currentEl)) {
      currentEl = pickInitial(candidates);
    }
    if (currentEl) {
      drawRingFor(currentEl);
      return JSON.stringify({ ok: true });
    }
    return JSON.stringify({ ok: false });
  }

  function isActiveInputFocused() {
    const ae = document.activeElement;
    if (!ae) return false;
    const tag = (ae.tagName || "").toLowerCase();
    return tag === "input" || tag === "textarea" || ae.isContentEditable;
  }

  function submitActiveInput() {
    const ae = document.activeElement;
    if (!ae) return false;
    const form = ae.closest ? ae.closest("form") : null;
    if (form && typeof form.requestSubmit === "function") {
      try { form.requestSubmit(); return true; } catch (_) {}
    }
    if (form && typeof form.submit === "function") {
      try { form.submit(); return true; } catch (_) {}
    }
    const searchBtn = document.querySelector("#search-icon-legacy, button[aria-label*='Search' i], button[aria-label*='Поиск' i]");
    if (searchBtn) {
      try { searchBtn.click(); return true; } catch (_) {}
    }
    return false;
  }

  function activate() {
    if (!currentEl || !currentEl.isConnected) {
      move("down");
    }
    if (!currentEl) return JSON.stringify({ ok: false, reason: "no_target" });

    const tag = (currentEl.tagName || "").toLowerCase();
    const isInput = tag === "input" || tag === "textarea" || currentEl.isContentEditable;
    try { currentEl.focus(); } catch (_) {}
    if (tag === "video") {
      if (currentEl.paused) currentEl.play().catch(() => {});
      else currentEl.pause();
    } else {
      try {
        currentEl.dispatchEvent(new MouseEvent("mousedown", { bubbles: true, cancelable: true }));
        currentEl.dispatchEvent(new MouseEvent("mouseup", { bubbles: true, cancelable: true }));
        currentEl.click();
      } catch (_) {}
    }
    drawRingFor(currentEl);
    return JSON.stringify({ ok: true, tag, isInput });
  }

  function isVisibleOverlay(el) {
    if (!el) return false;
    const st = window.getComputedStyle(el);
    if (!st || st.display === "none" || st.visibility === "hidden" || parseFloat(st.opacity || "1") < 0.05) return false;
    const r = el.getBoundingClientRect();
    return r.width > 40 && r.height > 40;
  }

  function dismissOverlay() {
    // 1. HTML5 fullscreen inside WebView
    if (document.fullscreenElement) {
      try { document.exitFullscreen().catch(() => {}); } catch (_) {}
      return JSON.stringify({ dismissed: true, what: "fullscreen" });
    }

    // 2. Active search box or open search suggestions
    if (isActiveInputFocused()) {
      try { document.activeElement.blur(); } catch (_) {}
      const dd = document.querySelector(".gstl_50, .sbdd_a, ytd-searchbox[has-focus]");
      if (dd) {
        try { document.body.click(); } catch (_) {}
      }
      return JSON.stringify({ dismissed: true, what: "input_blur" });
    }

    // 3. Expanded YouTube Guide drawer (#guide[opened] or tp-yt-app-drawer[opened])
    const drawer = document.querySelector("tp-yt-app-drawer[opened], ytd-mini-guide-renderer[opened], #guide[opened]");
    if (drawer && isVisibleOverlay(drawer)) {
      const guideBtn = document.querySelector("#guide-button button, button[aria-label*='Навигация' i], button[aria-label*='Guide' i]");
      if (guideBtn) {
        try { guideBtn.click(); return JSON.stringify({ dismissed: true, what: "guide_drawer" }); } catch (_) {}
      }
    }

    // 4. Open YouTube engagement panels (comments, transcript, description, live chat) or dialogs/menus
    const closeSelectors = [
      "ytd-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED'] #visibility-button button",
      "ytm-engagement-panel-section-list-renderer button[aria-label*='Закрыть' i]",
      "ytm-engagement-panel-section-list-renderer button[aria-label*='Close' i]",
      "tp-yt-paper-dialog:not([aria-hidden='true']) button[aria-label*='Закрыть' i]",
      "tp-yt-paper-dialog:not([aria-hidden='true']) button[aria-label*='Close' i]",
      "[role='dialog'] button[aria-label*='Закрыть' i]",
      "[role='dialog'] button[aria-label*='Close' i]"
    ];
    for (const sel of closeSelectors) {
      const btn = document.querySelector(sel);
      if (btn && isVisibleOverlay(btn.closest("ytd-engagement-panel-section-list-renderer, ytm-engagement-panel-section-list-renderer, tp-yt-paper-dialog, [role='dialog']") || btn)) {
        try { btn.click(); return JSON.stringify({ dismissed: true, what: sel }); } catch (_) {}
      }
    }

    // 5. Open iron-dropdown / popup menus (three-dots menu, settings popup, account menu)
    const openPopup = document.querySelector(
      "tp-yt-iron-dropdown:not([aria-hidden='true']), ytd-popup-container tp-yt-iron-dropdown:not([style*='display: none']), [role='menu']"
    );
    if (openPopup && isVisibleOverlay(openPopup)) {
      try {
        document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true }));
        document.dispatchEvent(new KeyboardEvent("keyup", { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true }));
        if (document.body) document.body.click();
        return JSON.stringify({ dismissed: true, what: "popup_menu" });
      } catch (_) {}
    }

    return JSON.stringify({ dismissed: false });
  }

  function playerAction(cmd) {
    const videos = Array.from(document.querySelectorAll("video")).filter((v) => {
      const r = v.getBoundingClientRect();
      return r.width > 60 && r.height > 60;
    });
    const video = videos[0] || document.querySelector("video");
    if (!video) return JSON.stringify({ ok: false, reason: "no_video" });

    switch (cmd) {
      case "togglePlay":
        if (video.paused) video.play().catch(() => {});
        else video.pause();
        break;
      case "pause":
        if (!video.paused) video.pause();
        break;
      case "play":
        if (video.paused) video.play().catch(() => {});
        break;
      case "seekForward":
        video.currentTime = Math.min(video.duration || (video.currentTime + 10), video.currentTime + 10);
        break;
      case "seekBack":
        video.currentTime = Math.max(0, video.currentTime - 10);
        break;
      case "toggleFullscreen": {
        const fsBtn = document.querySelector(".ytp-fullscreen-button, button[aria-label*='Fullscreen' i], button[aria-label*='Весь экран' i]");
        if (fsBtn) fsBtn.click();
        else if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
        else if (video.requestFullscreen) video.requestFullscreen().catch(() => {});
        break;
      }
      case "toggleMute":
        video.muted = !video.muted;
        break;
      default:
        return JSON.stringify({ ok: false, reason: "unknown_cmd" });
    }
    return JSON.stringify({
      ok: true,
      paused: !!video.paused,
      currentTime: Math.floor(video.currentTime || 0),
      duration: Math.floor(video.duration || 0)
    });
  }

  window.addEventListener("scroll", () => {
    if (currentEl) drawRingFor(currentEl);
  }, { passive: true });

  window.__tubePilotNav = {
    version: 2,
    move,
    activate,
    focusCurrentOrPickDown,
    isActiveInputFocused,
    submitActiveInput,
    dismissOverlay,
    playerAction,
    clearFocusRing
  };
})();
