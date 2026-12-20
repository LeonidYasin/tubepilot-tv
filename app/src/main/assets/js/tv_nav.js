(function () {
  "use strict";
  if (window.__tubePilotNav) return;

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
        "box-shadow:0 0 0 2px rgba(15,23,42,0.85), 0 0 18px rgba(250,204,21,0.55)",
        "border-radius:8px",
        "transition:all 80ms ease-out",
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

  function isInteractive(el) {
    if (!el || el.id === RING_ID) return false;
    const style = window.getComputedStyle(el);
    if (style.display === "none" || style.visibility === "hidden" || parseFloat(style.opacity || "1") < 0.05) {
      return false;
    }
    if (el.disabled || el.getAttribute("aria-disabled") === "true") return false;
    const r = el.getBoundingClientRect();
    if (r.width < 12 || r.height < 12) return false;
    if (r.width > window.innerWidth * 0.96 && r.height > window.innerHeight * 0.92 && el.tagName !== "VIDEO") {
      return false;
    }
    return true;
  }

  function collectCandidates() {
    const selector = [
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
      "[tabindex]:not([tabindex='-1'])",
      "ytd-rich-item-renderer a#thumbnail",
      "ytd-compact-video-renderer a#thumbnail",
      "ytd-video-renderer a#thumbnail",
      "ytm-video-with-context-renderer a",
      "video"
    ].join(",");

    const all = Array.from(document.querySelectorAll(selector));
    const unique = [];
    const seen = new Set();
    for (const el of all) {
      if (seen.has(el) || !isInteractive(el)) continue;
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
      case "left": return dx < -4;
      case "right": return dx > 4;
      case "up": return dy < -4;
      case "down": return dy > 4;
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
      if (ovY > 0) overlapBonus = -Math.min(180, ovY * 1.4);
    } else {
      primary = Math.abs(dy);
      cross = Math.abs(dx);
      const ovX = Math.min(curRect.right, candRect.right) - Math.max(curRect.left, candRect.left);
      if (ovX > 0) overlapBonus = -Math.min(180, ovX * 1.4);
    }
    return primary + cross * 2.1 + overlapBonus;
  }

  function move(dir) {
    const candidates = collectCandidates();
    if (!candidates.length) {
      window.scrollBy(0, dir === "down" ? 260 : dir === "up" ? -260 : 0);
      return JSON.stringify({ ok: false, reason: "no_candidates" });
    }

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
        currentEl = best;
      } else {
        if (dir === "down") window.scrollBy(0, 260);
        else if (dir === "up") window.scrollBy(0, -260);
      }
    }

    if (currentEl) {
      try {
        currentEl.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" });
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
      return JSON.stringify({ ok: true, tag, isInput, label });
    }
    return JSON.stringify({ ok: false });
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
    move,
    activate,
    playerAction,
    clearFocusRing
  };
})();
