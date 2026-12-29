(function () {
  "use strict";
  if (window.__tubePilotNav && window.__tubePilotNav.version >= 49) return;

  if (!document.getElementById("__tp_tv_focus_reset")) {
    try {
      const fs = document.createElement("style");
      fs.id = "__tp_tv_focus_reset";
      fs.textContent = "*:focus, *:focus-visible { outline: none !important; }";
      (document.head || document.documentElement).appendChild(fs);
    } catch (_) {}
  }

  const RING_ID = "__tubepilot_focus_ring";
  const STRIP_ID = "__tp_active_essence_strip";
  let currentEl = null;
  let lastWakeTs = 0;
  let lastTvWatchWakeTs = 0;
  let tvWatchUpStreak = 0;
  let tvWatchUpTs = 0;
  let lastNavHref = location.href;
  let settleTimer = 0;
  let tvTopCheckTimer = 0;
  let activeEssenceCard = null;
  let activeEssenceCardTarget = null;
  let tvEssenceFocused = false;

  function ensureRing() {
    let ring = document.getElementById(RING_ID);
    if (!ring) {
      ring = document.createElement("div");
      ring.id = RING_ID;
      ring.style.cssText = [
        "position:fixed",
        "box-sizing:border-box",
        "z-index:2147483646",
        "pointer-events:none",
        "border:2.5px solid #E2E8F0",
        "box-shadow:0 0 0 1px rgba(15,23,42,0.85), 0 0 8px rgba(226,232,240,0.32)",
        "border-radius:8px",
        "transition:none",
        "will-change:left,top,width,height",
        "display:none"
      ].join(";");
      (document.body || document.documentElement).appendChild(ring);
    }
    return ring;
  }

  function clearFocusRing() {
    if (settleTimer) { clearTimeout(settleTimer); settleTimer = 0; }
    if (tvTopCheckTimer) { clearTimeout(tvTopCheckTimer); tvTopCheckTimer = 0; }
    tvEssenceFocused = false;
    hideActiveEssenceStrip();
    const ring = document.getElementById(RING_ID);
    if (ring) ring.style.display = "none";
  }

  function isTvWatchOsdHidden() {
    if (location.hash.indexOf("/watch") === -1) return false;
    const wd = document.querySelector("ytlr-watch-default");
    if (!wd) return false;
    if (wd.classList.contains("w5tnte")) return true;
    const hasVisibleCtrl = Array.from(wd.querySelectorAll("yt-button-container, ytlr-progress-bar")).some((el) => {
      const r = el.getBoundingClientRect();
      return r.width > 8 && r.height > 8 && (typeof el.checkVisibility !== "function" || el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true }));
    });
    return !hasVisibleCtrl;
  }

  function resolveRingTarget(el) {
    if (!el || !el.closest) return el;
    const card = el.closest(
      "yt-lockup-view-model, ytd-rich-item-renderer, ytm-video-with-context-renderer, ytm-rich-item-renderer, ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2, ytd-compact-video-renderer, ytd-video-renderer, ytd-grid-video-renderer, ytd-reel-item-renderer"
    );
    if (card && card !== el && el.tagName === "A") {
      const cr = card.getBoundingClientRect();
      if (cr.width >= 100 && cr.height >= 90 && cr.width < window.innerWidth * 0.92 && cr.height < window.innerHeight * 0.9) {
        return card;
      }
    }
    return el;
  }

  function getStickyHeaderBottom(targetEl) {
    if (document.fullscreenElement || isYoutubeTvPage()) return 0;
    if (targetEl && targetEl.closest && targetEl.closest("#masthead-container, ytd-masthead, #chips-wrapper, ytd-feed-filter-chip-bar-renderer, ytm-mobile-topbar-renderer, ytm-feed-filter-chip-bar-renderer, #player-container-id, .ytp-popup")) {
      return 0;
    }
    const sels = ["#masthead-container", "ytd-masthead", "#chips-wrapper", "ytm-mobile-topbar-renderer", "ytm-feed-filter-chip-bar-renderer", "#player-container-id.sticky-player"];
    const rects = [];
    for (let i = 0; i < sels.length; i++) {
      const h = document.querySelector(sels[i]);
      if (!h) continue;
      const st = window.getComputedStyle(h);
      if (st.display === "none" || st.visibility === "hidden" || parseFloat(st.opacity || "1") < 0.05) continue;
      if (st.position !== "fixed" && st.position !== "sticky") continue;
      const hr = h.getBoundingClientRect();
      if (hr.height > 10 && hr.top >= -4 && hr.bottom < window.innerHeight * 0.4) {
        rects.push({ top: hr.top, bottom: hr.bottom });
      }
    }
    rects.sort((a, b) => a.top - b.top);
    let bottom = 0;
    for (let i = 0; i < rects.length; i++) {
      if (rects[i].top <= bottom + 8 && rects[i].bottom > bottom) {
        bottom = rects[i].bottom;
      }
    }
    return bottom;
  }

  function drawRingFor(el) {
    if (isTvWatchOsdHidden()) {
      clearFocusRing();
      return;
    }
    if (!el || !el.isConnected) {
      clearFocusRing();
      return;
    }
    const target = resolveRingTarget(el);
    if (!target || target.id !== STRIP_ID) {
      updateActiveEssenceStrip(target);
    }
    const r = target.getBoundingClientRect();
    if (r.width <= 0 || r.height <= 0) {
      clearFocusRing();
      return;
    }
    const isProgress = !!(target.classList &&
      (target.classList.contains("ytp-progress-bar") || target.classList.contains("ytp-progress-bar-container")));
    let left = Math.max(0, r.left - 2);
    let rawTop = r.top - 2;
    let rawBottom = r.bottom + 2;
    let right = Math.min(window.innerWidth, r.right + 2);
    if (isProgress && rawBottom - rawTop < 18) {
      const midY = (rawTop + rawBottom) / 2;
      rawTop = midY - 9;
      rawBottom = midY + 9;
    }
    let minTop = getStickyHeaderBottom(target);
    let maxBottom = window.innerHeight;
    let minLeft = 0;
    let maxRight = window.innerWidth;
    const popupClip = target.closest && target.closest(".ytp-popup.ytp-settings-menu, tp-yt-iron-dropdown, tp-yt-paper-dialog, #guide-inner-content, tp-yt-app-drawer[opened], ytd-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED']");
    if (popupClip) {
      const pr = popupClip.getBoundingClientRect();
      if (pr.width > 20 && pr.height > 20) {
        minTop = Math.max(minTop, pr.top);
        maxBottom = Math.min(maxBottom, pr.bottom);
        minLeft = Math.max(minLeft, pr.left);
        maxRight = Math.min(maxRight, pr.right);
      }
    }
    left = Math.max(minLeft, left);
    const top = Math.max(minTop, rawTop);
    right = Math.min(maxRight, right);
    const bottom = Math.min(maxBottom, rawBottom);
    if (right <= left + 4 || bottom <= top + 4) {
      clearFocusRing();
      return;
    }
    const ring = ensureRing();
    ring.style.display = "block";
    ring.style.left = left + "px";
    ring.style.top = top + "px";
    ring.style.width = (right - left) + "px";
    ring.style.height = (bottom - top) + "px";
  }

  function wakeUpYouTubePlayerControls() {
    const now = Date.now();
    if (now - lastWakeTs < 900) return;
    lastWakeTs = now;
    const player = document.querySelector(".html5-video-player");
    if (player) {
      try {
        if (typeof player.wakeUpControls === "function") player.wakeUpControls();
      } catch (_) {}
      if (player.classList && player.classList.contains("ytp-autohide")) {
        try {
          const pr = player.getBoundingClientRect();
          player.dispatchEvent(new MouseEvent("mousemove", {
            bubbles: true,
            clientX: Math.max(10, pr.left + pr.width / 2),
            clientY: Math.max(10, pr.top + pr.height * 0.8)
          }));
        } catch (_) {}
      }
    }
    // Mobile YouTube (m.youtube.com/watch): reveal CC/settings/fullscreen controls overlay
    if (location.hostname.indexOf("m.youtube.com") !== -1 && location.pathname.indexOf("/watch") === 0) {
      const ccBtn = document.querySelector("button.ytmClosedCaptioningButtonButton");
      const ccVisible = ccBtn && ccBtn.getBoundingClientRect().width > 12;
      if (!ccVisible) {
        const a11yWake = document.querySelector("button.ytmA11yStylesHiddenButton");
        if (a11yWake) {
          try { a11yWake.click(); } catch (_) {}
        } else {
          const po = document.getElementById("player-control-overlay") || document.getElementById("movie_player") || document.getElementById("player-container-id");
          if (po) {
            try { po.click(); } catch (_) {}
          }
        }
      }
    }
  }

  function isElementVisibleFast(el, ariaCache, styleCache) {
    if (!el || el.id === RING_ID) return false;
    if (el.disabled || el.getAttribute("aria-disabled") === "true") return false;
    if (el.classList && (el.classList.contains("ytmA11yStylesHiddenButton") || el.classList.contains("ytwPlayerMiddleControlsA11ySeekButton"))) {
      return false;
    }

    const isTvGuide = el.tagName === "YTLR-GUIDE-ENTRY-RENDERER" ||
      (el.closest && !!el.closest("ytlr-guide-entry-renderer"));
    if (isTvGuide) {
      const st = window.getComputedStyle(el);
      return st.display !== "none" && st.visibility !== "hidden";
    }

    const isEssenceBtn = !!(el.classList && el.classList.contains("tp-feed-essence-btn"));
    const isMobileCard = isEssenceBtn ||
      el.tagName === "YTM-VIDEO-WITH-CONTEXT-RENDERER" ||
      el.tagName === "YTM-RICH-ITEM-RENDERER" ||
      el.tagName === "YTM-COMPACT-VIDEO-RENDERER" ||
      el.tagName === "YTM-SHORTS-LOCKUP-VIEW-MODEL" ||
      el.tagName === "YTM-SHORTS-LOCKUP-VIEW-MODEL-V2";

    // Fast native Chromium C++ visibility check avoids hundreds of getComputedStyle allocations per keypress
    if (typeof el.checkVisibility === "function") {
      if (!el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true })) {
        return false;
      }
      if (!isMobileCard && el.closest && el.closest("[aria-hidden='true']")) return false;
      return true;
    }

    let cur = el;
    let depth = 0;
    while (cur && cur !== document.body && depth < 8) {
      const hiddenAttr = ariaCache.get(cur);
      if (hiddenAttr === true && !isMobileCard) return false;
      if (hiddenAttr === undefined) {
        const isAriaHidden = !!(cur.getAttribute && cur.getAttribute("aria-hidden") === "true");
        ariaCache.set(cur, isAriaHidden);
        if (isAriaHidden && !isMobileCard) return false;
      }
      let st = styleCache.get(cur);
      if (!st) {
        st = window.getComputedStyle(cur);
        styleCache.set(cur, st);
      }
      if (st.display === "none" || st.visibility === "hidden" || (cur === el && parseFloat(st.opacity || "1") < 0.05)) {
        return false;
      }
      cur = cur.parentElement;
      depth++;
    }
    return true;
  }

  function isSingleElInteractive(el) {
    if (!el || !el.isConnected) return false;
    const r = el.getBoundingClientRect();
    if (r.width < 12 || r.height < 12) return false;
    if (r.top < -40 || r.left < -40 || r.top > window.innerHeight * 1.45 || r.left > window.innerWidth * 1.25) return false;
    return isElementVisibleFast(el, new WeakMap(), new WeakMap());
  }

  function findOpenPopupMenu() {
    const ytpSet = document.querySelector(".ytp-popup.ytp-settings-menu");
    if (ytpSet) {
      const pr = ytpSet.getBoundingClientRect();
      const st = window.getComputedStyle(ytpSet);
      if (pr.width > 20 && pr.height > 20 && st.display !== "none" && st.visibility !== "hidden" &&
        ytpSet.querySelector(".ytp-menuitem, [role='menuitem'], [role='menuitemcheckbox'], [role='menuitemradio'], button, input[type='range']")) {
        return ytpSet;
      }
    }
    const mobileSheet = document.querySelector("bottom-sheet-container, ytm-bottom-sheet-renderer.bottom-sheet-renderer-open, ytm-menu-popup-renderer");
    if (mobileSheet) {
      const sr = mobileSheet.getBoundingClientRect();
      const st = window.getComputedStyle(mobileSheet);
      if (sr.width > 160 && sr.height > 80 && st.display !== "none" && st.visibility !== "hidden" &&
        mobileSheet.querySelector("button, a, [role='menuitem'], [role='option'], ytm-menu-item, ytm-list-item-renderer, [role='button']")) {
        return mobileSheet;
      }
    }
    const dlgs = document.querySelectorAll("tp-yt-paper-dialog:not([aria-hidden='true']), ytd-popup-container tp-yt-paper-dialog");
    for (let i = dlgs.length - 1; i >= 0; i--) {
      const d = dlgs[i];
      if (!d.hasAttribute("aria-hidden") && d.offsetWidth > 100 && d.offsetHeight > 60 && window.getComputedStyle(d).display !== "none" &&
        d.querySelector("button, a[href], input, [role='checkbox'], tp-yt-paper-checkbox")) {
        return d;
      }
    }
    const ironDds = document.querySelectorAll("tp-yt-iron-dropdown:not([aria-hidden='true'])");
    for (let i = ironDds.length - 1; i >= 0; i--) {
      const dd = ironDds[i];
      if (dd.offsetWidth > 40 && dd.offsetHeight > 40 && window.getComputedStyle(dd).display !== "none" &&
        dd.querySelector("ytd-menu-service-item-renderer, ytd-menu-navigation-item-renderer, tp-yt-paper-item, [role='menuitem'], a[href], button")) {
        return dd;
      }
    }
    const drawer = document.querySelector("tp-yt-app-drawer[opened], #guide[opened]");
    if (drawer && drawer.offsetWidth > 80 && drawer.offsetHeight > 120 && window.getComputedStyle(drawer).display !== "none" &&
      drawer.querySelector("ytd-guide-entry-renderer a#endpoint, ytd-guide-entry-renderer a")) {
      return drawer.querySelector("#guide-content, #contentContainer") || drawer;
    }
    const engPanel = document.querySelector("ytd-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED'], ytm-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED']");
    if (engPanel && engPanel.offsetWidth > 120 && engPanel.offsetHeight > 120 && window.getComputedStyle(engPanel).display !== "none" &&
      (!currentEl || engPanel.contains(currentEl) || engPanel.getAttribute("target-id") === "engagement-panel-searchable-transcript" || isMobileYouTubePage())) {
      return engPanel;
    }
    return null;
  }

  function collectCandidates() {
    if (location.pathname.indexOf("/watch") === 0) {
      wakeUpYouTubePlayerControls();
    }

    const atTop = !canScrollUp();
    const openPopup = findOpenPopupMenu();
    const selector = openPopup ? (
      (openPopup.id === "guide-content" || openPopup.id === "contentContainer" || openPopup.tagName === "TP-YT-APP-DRAWER") ? [
        "ytd-guide-entry-renderer a#endpoint",
        "ytd-guide-entry-renderer a[href]"
      ].join(",") : (openPopup.tagName === "YTD-ENGAGEMENT-PANEL-SECTION-LIST-RENDERER" || openPopup.tagName === "YTM-ENGAGEMENT-PANEL-SECTION-LIST-RENDERER") ? [
        "ytd-transcript-segment-renderer",
        "transcript-segment-view-model",
        "ytd-macro-markers-list-item-renderer",
        "ytd-comment-thread-renderer #content-text",
        "ytd-comment-view-model #content-text",
        "ytm-comment-thread-renderer",
        "ytm-comment-renderer",
        "tp-yt-paper-button",
        "#more",
        "#less",
        "yt-chip-cloud-chip-renderer",
        "ytm-chip-cloud-chip-renderer",
        "button",
        "a[href]",
        "[role='tab']",
        "[role='button']"
      ].join(",") : [
        ".ytp-menuitem",
        "[role='menuitem']",
        "[role='menuitemcheckbox']",
        "[role='menuitemradio']",
        "[role='option']",
        "ytd-menu-service-item-renderer",
        "ytd-menu-navigation-item-renderer",
        "ytm-menu-item",
        "ytm-list-item-renderer",
        "tp-yt-paper-item",
        "a[href]",
        "button",
        "input[type='range']"
      ].join(",")
    ) : [
      "a.ytLockupViewModelContentImage",
      "ytd-rich-item-renderer a#video-title-link",
      "ytd-compact-video-renderer a#video-title",
      "ytd-video-renderer a#video-title",
      "ytd-rich-item-renderer a#thumbnail",
      "ytm-rich-item-renderer",
      "ytm-video-with-context-renderer",
      "ytm-compact-video-renderer",
      "ytm-shorts-lockup-view-model",
      "ytm-shorts-lockup-view-model-v2",
      "#above-the-fold #description-inline-expander:not([is-expanded])",
      "#above-the-fold #description-inline-expander #collapse",
      "yt-video-metadata-view-model",
      "ytm-video-description-header-renderer",
      "yt-channel-bar-header-view-model",
      "yt-video-metadata-carousel-view-model",
      "ytm-comments-entry-point-header-renderer",
      "ytd-comments#comments #content-text",
      "ytd-comments#comments tp-yt-paper-button",
      "ytd-comments#comments #more",
      "ytd-comments#comments #less",
      "ytd-comments#comments #more-replies button",
      "ytd-comments#comments #less-replies button",
      "ytd-comments#comments ytd-continuation-item-renderer button",
      "ytm-comment-thread-renderer",
      "button.ytp-subtitles-button",
      "button.ytp-settings-button",
      "button.ytp-fullscreen-button",
      ".ytp-progress-bar",
      ".ytPlayerProgressBarDragContainer",
      "button.ytmClosedCaptioningButtonButton",
      "button.player-settings-icon",
      "button.fullscreen-icon",
      "button.ytwPlayerTimeDisplayPill",
      "button.player-middle-controls-prev-next-button",
      "button.ytwAutonavToggleButtonHost",
      "button.player-control-play-pause-icon",
      "button.ytSpecButtonShapeNextHost",
      "yt-chip-cloud-chip-renderer",
      "ytm-chip-cloud-chip-renderer",
      "chip-bar-view-model button",
      "ytm-pivot-bar-item-renderer",
      "yt-searchbox input[name='search_query']",
      "yt-searchbox button.ytSearchboxComponentSearchButton",
      "ytd-searchbox input#search",
      "#search-icon-legacy",
      "#voice-search-button button",
      "button[aria-label*='Голосовой поиск' i]",
      "button[aria-label*='Voice' i]",
      "ytlr-tile-renderer",
      "ytlr-guide-entry-renderer",
      "ytlr-button-renderer",
      "ytlr-captions-button",
      "yt-button-container",
      "ytlr-progress-bar",
      "ytlr-button",
      "ytlr-text-box",
      ".tp-feed-essence-btn",
      "[hybridnavfocusable='true']",
      "a[href]",
      "button",
      "input:not([type='hidden'])",
      "textarea",
      "select",
      "[role='button']",
      "[role='link']",
      "[role='tab']",
      "[role='menuitem']",
      "[role='menuitemcheckbox']",
      "[role='menuitemradio']",
      ".ytp-menuitem",
      "[contenteditable='true']",
      "video"
    ].join(",");

    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const isMob = isMobileYouTubePage();
    const canUp = canScrollUp();
    const canDown = canScrollDown();
    const inPivotBar = !!(currentEl && currentEl.closest && currentEl.closest("ytm-pivot-bar-renderer"));
    const popRect = openPopup ? openPopup.getBoundingClientRect() : null;
    const all = (openPopup || document).querySelectorAll(selector);
    const items = [];
    const seen = new Set();
    const usedCards = new WeakSet();
    const usedEssence = new WeakSet();
    const ariaCache = new WeakMap();
    const styleCache = new WeakMap();

    for (let i = 0; i < all.length; i++) {
      const el = all[i];
      if (seen.has(el)) continue;

      if (!openPopup && isMob) {
        if (canUp && el.closest && el.closest("ytm-mobile-topbar-renderer, ytm-feed-filter-chip-bar-renderer")) continue;
        if (!inPivotBar && canDown && (el.tagName === "YTM-PIVOT-BAR-ITEM-RENDERER" || (el.closest && el.closest("ytm-pivot-bar-renderer")))) continue;
      }

      const r = el.getBoundingClientRect();
      // Reject zero-sized, offscreen-left/top skip links, fullscreen backdrops, and far off-screen elements
      if (r.width < 12 || r.height < 12) continue;
      if (el.tagName === "VIDEO" && isMobileWatchPage() && !document.fullscreenElement && (window.scrollY || 0) > 60) continue;
      if (atTop && r.bottom <= 4) continue;
      if (r.top < -vh * 0.45 || r.top > vh * 1.45) continue;
      if (r.left < -40 || r.left > vw * 1.25) continue;
      if (r.width > vw * 0.96 && r.height > vh * 0.92 && el.tagName !== "VIDEO") continue;

      if (popRect) {
        if (r.right < popRect.left + 4 || r.left > popRect.right - 4) continue;
        if (el.tagName !== "BUTTON" && el.tagName !== "INPUT" && el.tagName !== "A" &&
          el.querySelector("button, input[type='range'], [role='slider']")) {
          continue;
        }
      }

      if (!isElementVisibleFast(el, ariaCache, styleCache)) continue;

      // Collapse each feed/Short card, chip, or collapsed description box into a single primary stop
      if (!openPopup) {
        const chipHost = el.closest && el.closest("yt-chip-cloud-chip-renderer, ytm-chip-cloud-chip-renderer");
        if (chipHost && el !== chipHost) {
          continue;
        }
        const collapsedDesc = el.closest && el.closest("#description-inline-expander:not([is-expanded])");
        if (collapsedDesc && el !== collapsedDesc) {
          continue;
        }
        const mobileCarousel = el.closest && el.closest("yt-video-metadata-carousel-view-model, ytm-comments-entry-point-header-renderer");
        if (mobileCarousel && el !== mobileCarousel) {
          continue;
        }
        const mobileMeta = el.closest && el.closest("yt-video-metadata-view-model, ytm-video-description-header-renderer");
        if (mobileMeta && el !== mobileMeta && !el.closest("slim-video-action-bar-renderer, ytm-slim-video-action-bar-renderer, yt-channel-bar-header-view-model")) {
          continue;
        }
        const cardSelector = "ytd-rich-item-renderer, yt-lockup-view-model, ytd-grid-video-renderer, ytd-compact-video-renderer, ytd-video-renderer, ytm-rich-item-renderer, ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2, ytd-reel-item-renderer, ytlr-tile-renderer, ytlr-guide-entry-renderer, ytlr-button-renderer, ytlr-captions-button";
        let card = el.closest && el.closest(cardSelector);
        const isEssenceBtn = !!(el.classList && el.classList.contains("tp-feed-essence-btn"));
        if (card) {
          if ((card.tagName === "YT-LOCKUP-VIEW-MODEL" || card.tagName === "YTM-VIDEO-WITH-CONTEXT-RENDERER") && card.parentElement) {
            const outerCard = card.parentElement.closest("ytd-rich-item-renderer, ytd-compact-video-renderer, ytd-video-renderer, ytm-rich-item-renderer");
            if (outerCard) card = outerCard;
          }
          if (isEssenceBtn) {
            if (usedEssence.has(card)) continue;
            usedEssence.add(card);
          } else {
            const isYtlrSelf = (el === card);
            if (!isYtlrSelf && !card.tagName.startsWith("YTLR-")) {
              if (el.tagName === "BUTTON" || el.getAttribute("role") === "button" || /меню|actions|ещё|more|добавить|watch later|очередь/i.test(el.getAttribute("aria-label") || "")) {
                continue;
              }
            }
            if (usedCards.has(card)) continue;
            usedCards.add(card);
          }
        }
      }

      seen.add(el);
      items.push({ el, r });
    }
    return items;
  }

  function pickInitial(items) {
    if (isAnyWebWatchPage() && (window.scrollY || 0) < 180) {
      const video = getPlayerVideo();
      if (video) {
        const vr = video.getBoundingClientRect();
        if (vr.width > 120 && vr.height > 80 && vr.bottom > 80) {
          return video;
        }
      }
    }
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    let best = null;
    let bestScore = Infinity;
    for (let i = 0; i < items.length; i++) {
      const { el, r } = items[i];
      if (r.bottom < 0 || r.top > vh || r.right < 0 || r.left > vw) continue;
      const dist = Math.hypot(r.left + r.width / 2 - vw * 0.35, r.top + r.height / 2 - vh * 0.35);
      if (dist < bestScore) {
        bestScore = dist;
        best = el;
      }
    }
    return best || (items[0] && items[0].el) || null;
  }

  function isInDirection(curRect, candRect, dir, candEl) {
    const cx = curRect.left + curRect.width / 2;
    const cy = curRect.top + curRect.height / 2;
    const tx = candRect.left + candRect.width / 2;
    const ty = candRect.top + candRect.height / 2;
    switch (dir) {
      case "left":
        return tx - cx < -8 && candRect.left < curRect.left - 10;
      case "right":
        if (candEl && candEl.classList && candEl.classList.contains("tp-feed-essence-btn")) {
          return tx - cx > 8;
        }
        return tx - cx > 8 && candRect.right > curRect.right + 10;
      case "up": return ty - cy < -8;
      case "down": return ty - cy > 8;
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
      const gapY = cy < candRect.top ? (candRect.top - cy) : (cy > candRect.bottom ? (cy - candRect.bottom) : 0);
      cross = gapY > 0 ? (gapY * 3.0 + Math.abs(dy) * 0.4) : (Math.abs(dy) * 0.25);
      const ovY = Math.min(curRect.bottom, candRect.bottom) - Math.max(curRect.top, candRect.top);
      if (ovY > 0) overlapBonus = -Math.min(240, ovY * 2.0);
    } else {
      primary = Math.abs(dy);
      const gapX = cx < candRect.left ? (candRect.left - cx) : (cx > candRect.right ? (cx - candRect.right) : 0);
      cross = gapX > 0 ? (gapX * 2.4 + Math.abs(dx) * 0.35) : (Math.abs(dx) * 0.15);
      const ovX = Math.min(curRect.right, candRect.right) - Math.max(curRect.left, candRect.left);
      if (ovX > 0) overlapBonus = -Math.min(200, ovX * 1.5);
    }
    return primary + cross + overlapBonus;
  }

  function canScrollUp() {
    const se = document.scrollingElement || document.documentElement || document.body;
    const y = Math.max(window.scrollY || 0, window.pageYOffset || 0, se ? se.scrollTop : 0);
    return y > 14;
  }

  function canScrollDown() {
    const se = document.scrollingElement || document.documentElement || document.body;
    const y = Math.max(window.scrollY || 0, window.pageYOffset || 0, se ? se.scrollTop : 0);
    const maxY = (se ? se.scrollHeight : 0) - window.innerHeight;
    return y < maxY - 10;
  }

  function ensureTvWatchControlsVisible() {
    if (location.href.indexOf("youtube.com/tv#/watch") === -1) return false;
    const watchRoot = document.querySelector("ytlr-watch-default");
    const hasVisibleBtn = watchRoot && Array.from(watchRoot.querySelectorAll("yt-button-container")).some((b) => {
      const r = b.getBoundingClientRect();
      const st = window.getComputedStyle(b);
      return r.width > 12 && r.height > 12 && st.visibility !== "hidden" && st.display !== "none" && parseFloat(st.opacity || "1") >= 0.05;
    });
    if (watchRoot && !watchRoot.classList.contains("w5tnte") && hasVisibleBtn) return false;
    const now = Date.now();
    if (now - lastTvWatchWakeTs < 1500) return false;
    lastTvWatchWakeTs = now;
    try {
      const target = watchRoot || document.body || document;
      ["keydown", "keyup"].forEach((ev) => {
        target.dispatchEvent(new KeyboardEvent(ev, {
          key: "ArrowDown", code: "ArrowDown", keyCode: 40, which: 40, bubbles: true, cancelable: true
        }));
      });
      return true;
    } catch (_) {
      return false;
    }
  }

  function isYoutubeTvPage() {
    return location.href.indexOf("youtube.com/tv") !== -1;
  }

  function findTvFocusedElement() {
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const ae = document.activeElement;
    const zfList = Array.from(document.querySelectorAll(".zylon-focus"));
    const candidates = [];
    if (ae && ae !== document.body && ae !== document.documentElement) {
      candidates.push(ae);
    }
    for (let i = zfList.length - 1; i >= 0; i--) {
      candidates.push(zfList[i]);
    }
    for (let i = 0; i < candidates.length; i++) {
      const el = candidates[i];
      if (!el || !el.isConnected) continue;
      const tag = el.tagName || "";
      if (tag === "YTLR-APP" || tag === "YTLR-SURFACE-PAGE" || tag === "YTLR-TV-BROWSE-RENDERER" ||
          tag === "YTLR-TV-SURFACE-CONTENT-RENDERER" || tag === "YTLR-SECTION-LIST-RENDERER" ||
          tag === "YTLR-SHELF-RENDERER" || tag === "YTLR-HORIZONTAL-LIST-RENDERER" ||
          tag === "YT-VIRTUAL-LIST" || tag === "YTLR-WATCH-DEFAULT") continue;
      const r = el.getBoundingClientRect();
      if (r.width < 12 || r.height < 12) continue;
      if (r.width > vw * 0.85 && r.height > vh * 0.72) continue;
      const st = window.getComputedStyle(el);
      if (st.display === "none" || st.visibility === "hidden" || parseFloat(st.opacity || "1") < 0.05) continue;
      if (el.tagName === "YTLR-TILE-RENDERER") {
        try {
          const info = extractFeedVideoInfo(el);
          if (info && info.vid) lastTvTileInfo = info;
        } catch (_) {}
      }
      return el;
    }
    return null;
  }

  function dispatchTvKey(keyName, keyCode) {
    const target = (document.activeElement && document.activeElement !== document.body && document.activeElement.isConnected)
      ? document.activeElement
      : document;
    ["keydown", "keyup"].forEach((ev) => {
      target.dispatchEvent(new KeyboardEvent(ev, {
        key: keyName,
        code: keyName,
        keyCode: keyCode,
        which: keyCode,
        bubbles: true,
        cancelable: true
      }));
    });
  }

  function captureTvSceneSig() {
    const wd = document.querySelector("ytlr-watch-default");
    const wdCls = wd ? wd.className : "";
    const tiles = Array.from(document.querySelectorAll("ytlr-tile-renderer")).slice(0, 3)
      .map((t) => Math.round(t.getBoundingClientRect().left) + ":" + Math.round(t.getBoundingClientRect().top) + ":" + (t.innerText || "").slice(0, 12))
      .join("|");
    return wdCls + "#" + tiles;
  }

  function handleYoutubeTvMove(dir) {
    const map = { left: ["ArrowLeft", 37], right: ["ArrowRight", 39], up: ["ArrowUp", 38], down: ["ArrowDown", 40] };
    const pair = map[dir];
    if (!pair) return JSON.stringify({ ok: false, hitTopEdge: false });

    const beforeEl = findTvFocusedElement();
    const beforeRect = beforeEl ? beforeEl.getBoundingClientRect() : null;
    const beforeHref = location.href;
    const beforeSig = captureTvSceneSig();
    const wdBefore = document.querySelector("ytlr-watch-default");
    const wasWatchHidden = !!(wdBefore && wdBefore.classList && wdBefore.classList.contains("w5tnte"));
    const aeBefore = document.activeElement;
    const onTvWatch = beforeHref.indexOf("/watch") !== -1;
    const hasOpenTvDialog = !!Array.from(
      document.querySelectorAll("ytlr-overlay-section-renderer, ytlr-overlay-panel-renderer, [role='dialog']")
    ).find((d) => {
      const r = d.getBoundingClientRect();
      return r.width > 40 && r.height > 40;
    });

    const isSeekBarNode = (el) => !!(
      el && (
        el.tagName === "YTLR-MULTI-MARKERS-PLAYER-BAR-RENDERER" ||
        el.tagName === "YTLR-PROGRESS-BAR" ||
        (el.closest && el.closest("ytlr-multi-markers-player-bar-renderer, ytlr-progress-bar"))
      )
    );
    const isChapterNode = (el) => !!(
      el && (
        el.tagName === "YTLR-CHAPTER-RENDERER" ||
        (el.closest && el.closest("ytlr-chapter-renderer, yt-horizontal-list-renderer"))
      )
    );
    const wasOnWatchSeekBar = isSeekBarNode(beforeEl) || isSeekBarNode(aeBefore);
    const wasOnWatchChapters = isChapterNode(beforeEl) || isChapterNode(aeBefore) ||
      !!(wdBefore && wdBefore.classList && wdBefore.classList.contains("LRnN2e"));

    if (dir === "up" && onTvWatch && !hasOpenTvDialog) {
      const now = Date.now();
      tvWatchUpStreak = (now - tvWatchUpTs < 6500) ? (tvWatchUpStreak + 1) : 1;
      tvWatchUpTs = now;
      if (wasOnWatchSeekBar || wasOnWatchChapters || (wasWatchHidden && tvWatchUpStreak >= 2)) {
        tvWatchUpStreak = 0;
        clearFocusRing();
        if (window.TubePilotNative && typeof window.TubePilotNative.focusTopBar === "function") {
          window.TubePilotNative.focusTopBar();
        }
        return JSON.stringify({ ok: true, hitTopEdge: true, leanback: true });
      }
    } else {
      tvWatchUpStreak = 0;
    }

    // Separate "✨ Суть" strip directly above active YouTube TV tile
    if (!hasOpenTvDialog && !onTvWatch) {
      if (tvEssenceFocused) {
        if (dir === "down" && activeEssenceCard && activeEssenceCard.isConnected) {
          tvEssenceFocused = false;
          currentEl = activeEssenceCard;
          drawRingFor(activeEssenceCard);
          return JSON.stringify({ ok: true, hitTopEdge: false, leanback: true });
        }
        tvEssenceFocused = false;
      } else if (dir === "up" && beforeEl && beforeEl.tagName === "YTLR-TILE-RENDERER") {
        const info = extractFeedVideoInfo(beforeEl);
        if (info && info.vid) {
          updateActiveEssenceStrip(beforeEl);
          const strip = document.getElementById(STRIP_ID);
          if (strip && strip.style.display !== "none") {
            tvEssenceFocused = true;
            currentEl = strip;
            drawRingFor(strip);
            return JSON.stringify({ ok: true, hitTopEdge: false, leanback: true, essenceFocused: true });
          }
        }
      }
    }

    dispatchTvKey(pair[0], pair[1]);

    if (tvTopCheckTimer) clearTimeout(tvTopCheckTimer);
    if (settleTimer) clearTimeout(settleTimer);

    // Wait 110ms for Leanback async focus & shelf transform, then sync yellow ring or pass DPAD_UP to toolbar
    tvTopCheckTimer = setTimeout(() => {
      tvTopCheckTimer = 0;
      const afterEl = findTvFocusedElement();
      const afterRect = afterEl ? afterEl.getBoundingClientRect() : null;
      const afterSig = captureTvSceneSig();
      const wdAfter = document.querySelector("ytlr-watch-default");
      const isWatchHiddenNow = !!(wdAfter && wdAfter.classList && wdAfter.classList.contains("w5tnte"));
      const movedRect = !!(beforeRect && afterRect &&
        (Math.abs(beforeRect.top - afterRect.top) > 3 || Math.abs(beforeRect.left - afterRect.left) > 3));
      const anythingChanged = beforeEl !== afterEl || movedRect || beforeHref !== location.href || beforeSig !== afterSig;

      // On youtube.com/tv#/watch, UP from SeekBar/Chapters/collapsed OSD should reach TubePilot toolbar instead of looping
      const escapedWatchTop = dir === "up" && onTvWatch && !hasOpenTvDialog &&
        (wasOnWatchSeekBar || wasOnWatchChapters || (!wasWatchHidden && isWatchHiddenNow));

      if (dir === "up" && !hasOpenTvDialog && (!anythingChanged || escapedWatchTop)) {
        tvWatchUpStreak = 0;
        clearFocusRing();
        if (window.TubePilotNative && typeof window.TubePilotNative.focusTopBar === "function") {
          window.TubePilotNative.focusTopBar();
        }
        return;
      }

      if (afterEl) {
        currentEl = afterEl;
        drawRingFor(afterEl);
      } else {
        clearFocusRing();
      }
    }, 110);

    // Snap ring again after Leanback's 200ms carousel/shelf glide animation finishes
    settleTimer = setTimeout(() => {
      settleTimer = 0;
      if (!isYoutubeTvPage()) return;
      const settled = findTvFocusedElement();
      if (settled) {
        currentEl = settled;
        drawRingFor(settled);
      }
    }, 240);

    const immediate = findTvFocusedElement();
    if (immediate) {
      currentEl = immediate;
      drawRingFor(immediate);
    }
    return JSON.stringify({ ok: true, hitTopEdge: false, leanback: true });
  }

  function isMobileYouTubePage() {
    return location.hostname.indexOf("m.youtube.com") !== -1;
  }

  function isDesktopWatchPage() {
    return location.pathname.indexOf("/watch") === 0 && !isYoutubeTvPage() && !isMobileYouTubePage();
  }

  function isMobileWatchPage() {
    return location.pathname.indexOf("/watch") === 0 && isMobileYouTubePage();
  }

  function isAnyWebWatchPage() {
    return isDesktopWatchPage() || isMobileWatchPage();
  }

  function getPlayerVideo() {
    const videos = Array.from(document.querySelectorAll(".html5-video-player video, video")).filter((v) => {
      const r = v.getBoundingClientRect();
      return r.width > 80 && r.height > 60;
    });
    return videos[0] || document.querySelector("video");
  }

  function getPlayerProgressBar() {
    const el = document.querySelector(".html5-video-player .ytp-progress-bar, .ytp-progress-bar-container .ytp-progress-bar, .ytp-progress-bar-container, .ytPlayerProgressBarDragContainer, ytm-progress-bar .progress-bar-line");
    if (!el) return null;
    const r = el.getBoundingClientRect();
    return (r.width > 40 && r.height >= 4) ? el : null;
  }

  function getPlayerControlButtons() {
    const root = isMobileWatchPage()
      ? (document.querySelector("#player-control-overlay, #movie_player, #player-container-id") || document)
      : document.querySelector(".html5-video-player .ytp-chrome-controls");
    if (!root) return [];
    const selector = isMobileWatchPage()
      ? "button.ytwAutonavToggleButtonHost, button.ytmClosedCaptioningButtonButton, button.player-settings-icon, button.player-middle-controls-prev-next-button, button.player-control-play-pause-icon, button.ytwPlayerTimeDisplayPill, button.fullscreen-icon"
      : "button, a.ytp-next-button";
    const btns = Array.from(root.querySelectorAll(selector)).filter((b) => {
      if (b.disabled || b.getAttribute("aria-disabled") === "true") return false;
      if (b.classList && (
        b.classList.contains("ytp-time-contents") ||
        b.classList.contains("ytmA11yStylesHiddenButton") ||
        b.classList.contains("ytwPlayerMiddleControlsA11ySeekButton")
      )) return false;
      const r = b.getBoundingClientRect();
      if (r.width < 12 || r.height < 12) return false;
      const st = window.getComputedStyle(b);
      return st.display !== "none" && st.visibility !== "hidden" && parseFloat(st.opacity || "1") >= 0.05;
    });
    btns.sort((a, b) => {
      const ar = a.getBoundingClientRect();
      const br = b.getBoundingClientRect();
      if (Math.abs(ar.top - br.top) > 28) return ar.top - br.top;
      return ar.left - br.left;
    });
    return btns;
  }

  function focusPlayerEl(el, labelOverride) {
    currentEl = el;
    try { el.focus({ preventScroll: true }); } catch (_) {}
    drawRingFor(el);
    const label = labelOverride || (el.getAttribute("aria-label") || el.getAttribute("title") || el.innerText || "")
      .replace(/\s+/g, " ")
      .trim()
      .slice(0, 80);
    return JSON.stringify({ ok: true, hitTopEdge: false, hitBottomEdge: false, tag: (el.tagName || "").toLowerCase(), isInput: false, label, playerZone: true });
  }

  let lastPlayerCtrlBtn = null;

  function getWatchAboveFoldRowButtons() {
    const selectors = [
      "#above-the-fold #top-row #owner a[href]",
      "#above-the-fold #top-row #subscribe-button button",
      "#above-the-fold #top-row #actions button",
      "#above-the-fold #top-row ytd-toggle-button-renderer button",
      "#above-the-fold #top-row button-view-model button",
      "ytm-slim-video-information-renderer button",
      "ytm-slim-video-action-bar-renderer button",
      "slim-video-action-bar-renderer button",
      "yt-channel-bar-header-view-model",
      "yt-channel-bar-header-view-model a[href]",
      "yt-channel-bar-header-view-model button",
      "ytm-slim-video-metadata-section-renderer button.ytSpecButtonShapeNextHost",
      "yt-video-metadata-view-model button.ytSpecButtonShapeNextHost"
    ].join(",");
    const raw = Array.from(document.querySelectorAll(selectors)).filter((el) => isSingleElInteractive(el));
    const uniq = [];
    const seen = new Set();
    let seenOwnerLink = false;
    raw.forEach((el) => {
      if (el.closest && el.closest("ytm-video-with-context-renderer, ytm-rich-item-renderer, ytm-mobile-topbar-renderer")) return;
      const r = el.getBoundingClientRect();
      if (r.width < 12 || r.height < 12) return;
      // Avoid focusing both channel avatar <a> and channel title <a> inside #owner
      if (el.tagName === "A" && el.closest && el.closest("#owner")) {
        const hasTxt = ((el.innerText || el.getAttribute("aria-label") || "").trim().length > 0);
        if (!hasTxt) return;
        if (seenOwnerLink) return;
        seenOwnerLink = true;
      }
      if (seen.has(el)) return;
      seen.add(el);
      uniq.push({ el, r });
    });
    uniq.sort((a, b) => a.r.left - b.r.left);
    return uniq;
  }

  function pickWatchAboveFoldByX(refRect) {
    const row = getWatchAboveFoldRowButtons();
    if (!row.length) return null;
    if (!refRect) {
      const likeItem = row.find((it) => /нрав|like/i.test(it.el.getAttribute("aria-label") || ""));
      return (likeItem || row[0]).el;
    }
    const cx = refRect.left + refRect.width / 2;
    let best = row[0].el;
    let bestDx = Infinity;
    for (let i = 0; i < row.length; i++) {
      const it = row[i];
      const tx = it.r.left + it.r.width / 2;
      const dx = Math.abs(tx - cx);
      if (dx < bestDx) {
        bestDx = dx;
        best = it.el;
      }
    }
    return best;
  }

  function handleWatchAboveFoldNav(dir) {
    if (!isAnyWebWatchPage() || !currentEl || !currentEl.isConnected) return null;
    const isMobWatch = isMobileWatchPage();
    if (isMobWatch) {
      const curTag = currentEl.tagName || "";
      const isMobMeta = curTag === "YT-VIDEO-METADATA-VIEW-MODEL" || curTag === "YTM-VIDEO-DESCRIPTION-HEADER-RENDERER";
      const isMobComments = curTag === "YT-VIDEO-METADATA-CAROUSEL-VIEW-MODEL" || curTag === "YTM-COMMENTS-ENTRY-POINT-HEADER-RENDERER";
      if (isMobMeta) {
        if (dir === "down") {
          const target = pickWatchAboveFoldByX(null);
          if (target) {
            try { target.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
            return focusPlayerEl(target);
          }
        } else if (dir === "up") {
          if ((window.scrollY || 0) > 0) window.scrollTo(0, 0);
          wakeUpYouTubePlayerControls();
          const btns = getPlayerControlButtons();
          if (btns.length) {
            const target = (lastPlayerCtrlBtn && btns.indexOf(lastPlayerCtrlBtn) !== -1) ? lastPlayerCtrlBtn : btns[0];
            lastPlayerCtrlBtn = target;
            return focusPlayerEl(target);
          }
          const bar = getPlayerProgressBar();
          if (bar) return focusPlayerEl(bar, "Полоса перемотки");
          const v = getPlayerVideo();
          if (v) return focusPlayerEl(v, "Видео");
        }
        return null;
      }
      if (isMobComments) {
        if (dir === "up") {
          const target = pickWatchAboveFoldByX(currentEl.getBoundingClientRect());
          if (target) {
            try { target.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
            return focusPlayerEl(target);
          }
        }
        return null;
      }
    }

    const inTopRow = !!(
      (isMobWatch && currentEl.tagName === "YT-CHANNEL-BAR-HEADER-VIEW-MODEL") ||
      (isMobWatch && currentEl.classList && currentEl.classList.contains("ytSpecButtonShapeNextHost") &&
        currentEl.closest && currentEl.closest("ytm-slim-video-metadata-section-renderer")) ||
      (currentEl.closest && (
        currentEl.closest("#above-the-fold #top-row") ||
        currentEl.closest("ytm-slim-video-action-bar-renderer") ||
        currentEl.closest("slim-video-action-bar-renderer") ||
        currentEl.closest("yt-channel-bar-header-view-model")
      ))
    );
    if (!inTopRow) return null;

    const allRow = getWatchAboveFoldRowButtons();
    if (!allRow.length) return null;
    const curRect = currentEl.getBoundingClientRect();
    const row = isMobWatch
      ? allRow.filter((it) => Math.abs((it.r.top + it.r.height / 2) - (curRect.top + curRect.height / 2)) <= 30)
      : allRow;
    if (!row.length) return null;

    if (dir === "left" || dir === "right") {
      let idx = row.findIndex((it) => it.el === currentEl || (it.el.contains && it.el.contains(currentEl)) || (currentEl.contains && currentEl.contains(it.el)));
      if (idx === -1) {
        const curCx = curRect.left + curRect.width / 2;
        idx = 0;
        let minDx = Infinity;
        row.forEach((it, i) => {
          const dx = Math.abs((it.r.left + it.r.width / 2) - curCx);
          if (dx < minDx) { minDx = dx; idx = i; }
        });
      }
      if (dir === "left") {
        const target = row[Math.max(0, idx - 1)].el;
        try { target.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
        return focusPlayerEl(target);
      }
      const nextIdx = idx + 1;
      if (nextIdx < row.length) {
        const target = row[nextIdx].el;
        try { target.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
        return focusPlayerEl(target);
      }
      // At far right edge, keep on row unless #secondary right sidebar is actually side-by-side
      const sec = document.querySelector("#secondary");
      const secRect = sec ? sec.getBoundingClientRect() : null;
      if (secRect && secRect.width > 120 && secRect.left > row[idx].r.right + 16 && secRect.top < row[idx].r.bottom + 80) {
        return null;
      }
      return focusPlayerEl(row[idx].el);
    }

    if (dir === "down" && isMobWatch) {
      const mobComm = document.querySelector("yt-video-metadata-carousel-view-model, ytm-comments-entry-point-header-renderer");
      if (mobComm && isSingleElInteractive(mobComm)) {
        try { mobComm.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
        return focusPlayerEl(mobComm);
      }
    }

    if (dir === "up") {
      if (isMobWatch) {
        const mobMeta = document.querySelector("yt-video-metadata-view-model, ytm-video-description-header-renderer");
        if (mobMeta && isSingleElInteractive(mobMeta)) {
          try { mobMeta.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
          return focusPlayerEl(mobMeta);
        }
        const higherRow = allRow.some((it) => it.r.bottom <= curRect.top + 6);
        if (higherRow) return null;
      }
      const btns = getPlayerControlButtons();
      if (btns.length) {
        wakeUpYouTubePlayerControls();
        const cx = curRect.left + curRect.width / 2;
        let bestBtn = btns[0];
        let bestDx = Infinity;
        btns.forEach((b) => {
          const br = b.getBoundingClientRect();
          const dx = Math.abs((br.left + br.width / 2) - cx);
          if (dx < bestDx) { bestDx = dx; bestBtn = b; }
        });
        lastPlayerCtrlBtn = bestBtn;
        try { bestBtn.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
        return focusPlayerEl(bestBtn);
      }
    }
    return null;
  }

  function handleClassicPlayerNav(dir) {
    if (!isAnyWebWatchPage() || findOpenPopupMenu()) return null;
    const isMobWatch = isMobileWatchPage();
    const video = getPlayerVideo();
    if (!video) return null;
    const player = document.querySelector(".html5-video-player, #movie_player, #player-container-id");
    const isProgress = !!(currentEl && currentEl.classList && (
      currentEl.classList.contains("ytp-progress-bar") ||
      currentEl.classList.contains("ytp-progress-bar-container") ||
      currentEl.classList.contains("ytPlayerProgressBarDragContainer") ||
      currentEl.classList.contains("progress-bar-line")
    ));
    const inControls = !isProgress && !!(currentEl && (
      (currentEl.closest && currentEl.closest(".ytp-chrome-controls")) ||
      (isMobWatch && currentEl.matches && currentEl.matches(
        "button.ytwAutonavToggleButtonHost, button.ytmClosedCaptioningButtonButton, button.player-settings-icon, button.player-middle-controls-prev-next-button, button.player-control-play-pause-icon, button.ytwPlayerTimeDisplayPill, button.fullscreen-icon"
      ))
    ));
    const onVideo = !!(currentEl && currentEl.tagName === "VIDEO");
    const isAutohide = !!(player && player.classList && player.classList.contains("ytp-autohide"));

    if (!onVideo && !isProgress && !inControls) {
      if (document.fullscreenElement) {
        wakeUpYouTubePlayerControls();
        const bar = getPlayerProgressBar();
        if (bar) return focusPlayerEl(bar, "Полоса перемотки");
      }
      // If user hasn't focused anything yet at top of Watch page, treat <video> as active so 1st DOWN opens SeekBar cleanly
      if (!currentEl && (window.scrollY || 0) < 180) {
        if (dir === "down") {
          wakeUpYouTubePlayerControls();
          const bar = getPlayerProgressBar();
          if (bar) return focusPlayerEl(bar, "Полоса перемотки");
          const btns = getPlayerControlButtons();
          if (btns.length) {
            lastPlayerCtrlBtn = btns[0];
            return focusPlayerEl(btns[0]);
          }
        } else if (dir === "left" || dir === "right") {
          currentEl = video;
          // fall through into onVideo left/right seek
        }
      }
      if (!currentEl || (currentEl !== video)) {
        return handleWatchAboveFoldNav(dir);
      }
    }

    // Wake player controls whenever navigating inside the player
    wakeUpYouTubePlayerControls();

    if (currentEl === video) {
      if (dir === "down") {
        const bar = getPlayerProgressBar();
        if (bar) return focusPlayerEl(bar, "Полоса перемотки");
        const btns = getPlayerControlButtons();
        if (btns.length) {
          lastPlayerCtrlBtn = btns[0];
          return focusPlayerEl(btns[0]);
        }
      } else if (dir === "left") {
        video.currentTime = Math.max(0, (video.currentTime || 0) - 10);
        return focusPlayerEl(video, "−10 сек");
      } else if (dir === "right") {
        video.currentTime = Math.min(video.duration || ((video.currentTime || 0) + 10), (video.currentTime || 0) + 10);
        return focusPlayerEl(video, "+10 сек");
      } else if (dir === "up") {
        if (document.fullscreenElement) return focusPlayerEl(video, "Видео");
        // Fall through to spatial nav to reach masthead / TubePilot toolbar even when ytp-autohide is active
        return null;
      }
      return null;
    }

    if (isProgress) {
      if (dir === "left") {
        video.currentTime = Math.max(0, (video.currentTime || 0) - 10);
        return focusPlayerEl(currentEl, "−10 сек");
      } else if (dir === "right") {
        video.currentTime = Math.min(video.duration || ((video.currentTime || 0) + 10), (video.currentTime || 0) + 10);
        return focusPlayerEl(currentEl, "+10 сек");
      } else if (dir === "down") {
        const btns = getPlayerControlButtons();
        if (btns.length) {
          const fallbackPlay = btns.find((b) => b.classList && (b.classList.contains("ytp-play-button") || b.classList.contains("player-control-play-pause-icon"))) || btns[0];
          const target = (lastPlayerCtrlBtn && btns.indexOf(lastPlayerCtrlBtn) !== -1) ? lastPlayerCtrlBtn : fallbackPlay;
          lastPlayerCtrlBtn = target;
          return focusPlayerEl(target);
        }
      } else if (dir === "up") {
        return focusPlayerEl(video, "Видео");
      }
      return null;
    }

    if (inControls) {
      const btns = getPlayerControlButtons();
      if (!btns.length) return null;
      let idx = btns.indexOf(currentEl);
      if (idx === -1) idx = 0;
      if (dir === "left") {
        const target = btns[Math.max(0, idx - 1)];
        lastPlayerCtrlBtn = target;
        return focusPlayerEl(target);
      } else if (dir === "right") {
        const target = btns[Math.min(btns.length - 1, idx + 1)];
        lastPlayerCtrlBtn = target;
        return focusPlayerEl(target);
      } else if (dir === "up") {
        const bar = getPlayerProgressBar();
        if (bar) return focusPlayerEl(bar, "Полоса перемотки");
        return focusPlayerEl(video, "Видео");
      } else if (dir === "down") {
        if (document.fullscreenElement) return focusPlayerEl(btns[idx]);
        if (isMobWatch) {
          const mobMeta = document.querySelector("yt-video-metadata-view-model, ytm-video-description-header-renderer");
          if (mobMeta && isSingleElInteractive(mobMeta)) {
            try { mobMeta.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
            return focusPlayerEl(mobMeta);
          }
        }
        // Step straight down below the player aligned horizontally with active control button
        const refRect = currentEl.getBoundingClientRect();
        const alignedBtn = pickWatchAboveFoldByX(refRect);
        if (alignedBtn) {
          try { alignedBtn.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
          return focusPlayerEl(alignedBtn);
        }
        const belowCandidates = Array.from(document.querySelectorAll(
          "#above-the-fold #subscribe-button button, #above-the-fold #owner a, #above-the-fold #actions button, #above-the-fold #description-inline-expander, #below #actions button, #below a[href], yt-channel-bar-header-view-model a, yt-channel-bar-header-view-model button, button.ytSpecButtonShapeNextHost"
        ));
        const belowBtn = belowCandidates.find((b) => isSingleElInteractive(b)) || null;
        if (belowBtn) {
          try { belowBtn.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
          return focusPlayerEl(belowBtn);
        }
        window.scrollBy(0, 220);
        currentEl = null;
        clearFocusRing();
        return JSON.stringify({ ok: true, scrolled: true, hitTopEdge: false, hitBottomEdge: false });
      }
    }
    return null;
  }

  function move(dir) {
    if (lastNavHref !== location.href) {
      lastNavHref = location.href;
      currentEl = null;
      lastPlayerCtrlBtn = null;
      clearFocusRing();
    }
    if (isYoutubeTvPage()) {
      return handleYoutubeTvMove(dir);
    }
    const classicRes = handleClassicPlayerNav(dir);
    if (classicRes !== null) {
      return classicRes;
    }
    if (ensureTvWatchControlsVisible()) {
      // Let YouTube TV OSD controls appear first instead of jumping straight to toolbar
      setTimeout(() => {
        const playBtn = document.querySelector(
          "ytlr-watch-default yt-button-container[aria-label*='Воспроизвести' i], ytlr-watch-default yt-button-container[aria-label*='Приостановить' i], ytlr-watch-default yt-button-container[aria-label*='Пауза' i], ytlr-watch-default yt-button-container[aria-label*='Play' i], ytlr-watch-default yt-button-container[aria-label*='Pause' i]"
        ) || document.querySelector("ytlr-watch-default yt-button-container, ytlr-watch-default ytlr-progress-bar");
        if (playBtn && isSingleElInteractive(playBtn)) {
          currentEl = playBtn;
          try { playBtn.focus({ preventScroll: true }); } catch (_) {}
          drawRingFor(playBtn);
        }
      }, 180);
      return JSON.stringify({ ok: true, hitTopEdge: false, hitBottomEdge: false, wokeControls: true });
    }
    if (findBlockingChallengeIframe()) {
      clearFocusRing();
      return JSON.stringify({ ok: false, blockedByIframe: true, hitTopEdge: (dir === "up"), reason: "blocking_iframe" });
    }
    const items = collectCandidates();
    if (!items.length) {
      if (dir === "up" && !canScrollUp()) {
        clearFocusRing();
        return JSON.stringify({ ok: false, hitTopEdge: true, hitBottomEdge: false, reason: "no_candidates" });
      }
      if (dir === "down" && !canScrollDown()) {
        return JSON.stringify({ ok: false, hitTopEdge: false, hitBottomEdge: true, reason: "no_candidates" });
      }
      window.scrollBy(0, dir === "down" ? 280 : dir === "up" ? -280 : 0);
      return JSON.stringify({ ok: false, scrolled: true, reason: "no_candidates" });
    }

    let hitTopEdge = false;
    let hitBottomEdge = false;
    let didScrollWithoutMoving = false;
    const openPopup = findOpenPopupMenu();
    if (openPopup) {
      const idx = items.findIndex((it) => it.el === currentEl);
      if (idx === -1) {
        currentEl = items[0].el;
      } else if (dir === "down" || dir === "right") {
        currentEl = items[Math.min(items.length - 1, idx + 1)].el;
      } else if (dir === "up" || dir === "left") {
        currentEl = items[Math.max(0, idx - 1)].el;
      }
    } else if (!currentEl || !currentEl.isConnected || (currentEl.id !== STRIP_ID && !isSingleElInteractive(currentEl))) {
      currentEl = pickInitial(items);
    } else if (currentEl.id === STRIP_ID && dir === "down" && activeEssenceCardTarget && activeEssenceCardTarget.isConnected) {
      currentEl = activeEssenceCardTarget;
    } else if (dir === "up" && currentEl.id !== STRIP_ID && activeEssenceCard &&
      (currentEl === activeEssenceCard || currentEl === activeEssenceCardTarget || (currentEl.closest && activeEssenceCard.contains(currentEl))) &&
      !(currentEl.closest && currentEl.closest("#masthead-container, ytd-masthead, ytm-mobile-topbar-renderer, yt-searchbox"))) {
      updateActiveEssenceStrip(activeEssenceCard);
      const strip = document.getElementById(STRIP_ID);
      if (strip && strip.style.display !== "none") {
        currentEl = strip;
        drawRingFor(strip);
        return JSON.stringify({ ok: true, hitTopEdge: false, tag: "button", isInput: false, label: "✨ Суть" });
      }
      hitTopEdge = currentEl.getBoundingClientRect().top <= 64;
    } else if (dir === "up" &&
      currentEl.getBoundingClientRect().top <= 64 &&
      currentEl.closest && currentEl.closest("#masthead-container, ytd-masthead, ytm-mobile-topbar-renderer, yt-searchbox")) {
      hitTopEdge = true;
    } else {
      const anchorEl = (currentEl.id === STRIP_ID && (dir === "left" || dir === "right") && activeEssenceCard && activeEssenceCard.isConnected)
        ? activeEssenceCard
        : currentEl;
      const curRect = anchorEl.getBoundingClientRect();
      let best = null;
      let bestRect = null;
      let bestScore = Infinity;
      for (let i = 0; i < items.length; i++) {
        const cand = items[i].el;
        if (cand === currentEl || cand === anchorEl || (currentEl.id === STRIP_ID && activeEssenceCard && activeEssenceCard.contains(cand))) continue;
        const candRect = items[i].r;
        if (!isInDirection(curRect, candRect, dir, cand)) continue;
        const s = directionScore(curRect, candRect, dir);
        if (s < bestScore) {
          bestScore = s;
          best = cand;
          bestRect = candRect;
        }
      }
      if (best && bestRect) {
        if (dir === "down" && bestRect.top > window.innerHeight * 1.4 && canScrollDown()) {
          window.scrollBy(0, 300);
          didScrollWithoutMoving = true;
        } else if (dir === "up" && bestRect.bottom < -window.innerHeight * 0.4 && canScrollUp()) {
          window.scrollBy(0, -300);
          didScrollWithoutMoving = true;
        } else {
          currentEl = best;
        }
      } else {
        if (dir === "down") {
          if (canScrollDown()) {
            window.scrollBy(0, 300);
            didScrollWithoutMoving = true;
          } else {
            hitBottomEdge = true;
          }
        } else if (dir === "up") {
          if (canScrollUp()) {
            window.scrollBy(0, -300);
            didScrollWithoutMoving = true;
          } else {
            hitTopEdge = true;
          }
        }
      }
    }

    if (hitTopEdge) {
      clearFocusRing();
      return JSON.stringify({ ok: true, hitTopEdge: true, hitBottomEdge: false });
    }
    if (hitBottomEdge) {
      return JSON.stringify({ ok: true, hitTopEdge: false, hitBottomEdge: true });
    }
    if (didScrollWithoutMoving) {
      clearFocusRing();
      return JSON.stringify({ ok: true, scrolled: true, hitTopEdge: false, hitBottomEdge: false });
    }

    if (currentEl) {
      const scrollTarget = resolveRingTarget(currentEl);
      const activePopup = findOpenPopupMenu();
      if (activePopup && activePopup.contains(scrollTarget)) {
        // Scroll the popup's own scrollable container (.ytp-panel etc.), NOT the outer page window
        let sc = scrollTarget.parentElement;
        while (sc && sc !== document.body) {
          if (sc.scrollHeight > sc.clientHeight + 2) {
            const ov = window.getComputedStyle(sc).overflowY;
            if (ov === "auto" || ov === "scroll" || ov === "overlay" || sc === activePopup || sc.classList.contains("ytp-panel") || sc.id === "guide-inner-content") {
              break;
            }
          }
          if (sc === activePopup) { sc = null; break; }
          sc = sc.parentElement;
        }
        if (sc) {
          const er = scrollTarget.getBoundingClientRect();
          const pr = sc.getBoundingClientRect();
          if (er.top < pr.top + 4) {
            sc.scrollTop = Math.max(0, sc.scrollTop - (pr.top + 6 - er.top));
          } else if (er.bottom > pr.bottom - 4) {
            sc.scrollTop = Math.min(sc.scrollHeight - sc.clientHeight, sc.scrollTop + (er.bottom - pr.bottom + 6));
          }
        }
      } else {
        const sr = scrollTarget.getBoundingClientRect();
        const headerBottom = getStickyHeaderBottom(scrollTarget);
        if (sr.top < headerBottom + 6) {
          if (headerBottom > 0) {
            window.scrollBy(0, sr.top - headerBottom - 12);
          } else {
            try { scrollTarget.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
          }
        } else if (sr.bottom > window.innerHeight - 16) {
          try {
            scrollTarget.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" });
          } catch (_) {
            try { scrollTarget.scrollIntoView(false); } catch (_) {}
          }
        }
      }
      const tagLow = (currentEl.tagName || "").toLowerCase();
      const isTextEl = tagLow === "input" || tagLow === "textarea" || currentEl.isContentEditable;
      if (!isTextEl) {
        try { currentEl.focus({ preventScroll: true }); } catch (_) {}
      }
      drawRingFor(currentEl);
      if (settleTimer) clearTimeout(settleTimer);
      const targetRef = currentEl;
      settleTimer = setTimeout(() => {
        settleTimer = 0;
        if (currentEl === targetRef && currentEl.isConnected) {
          drawRingFor(currentEl);
        }
      }, 200);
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
    if (lastNavHref !== location.href) {
      lastNavHref = location.href;
      currentEl = null;
      lastPlayerCtrlBtn = null;
      clearFocusRing();
    }
    if (isYoutubeTvPage()) {
      const target = findTvFocusedElement() || document.querySelector("ytlr-tile-renderer, ytlr-button, yt-button-container");
      if (target) {
        currentEl = target;
        try { target.focus({ preventScroll: true }); } catch (_) {}
        drawRingFor(target);
        return JSON.stringify({ ok: true, leanback: true });
      }
      return JSON.stringify({ ok: false });
    }
    const items = collectCandidates();
    if (!currentEl || !currentEl.isConnected || !isSingleElInteractive(currentEl)) {
      currentEl = pickInitial(items);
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
    const searchBtn = document.querySelector(
      "#search-icon-legacy, button.ytSearchboxComponentSearchButton, yt-searchbox button[aria-label*='Search' i], yt-searchbox button[aria-label*='Поиск' i], button[aria-label*='Search' i], button[aria-label*='Поиск' i]"
    );
    if (searchBtn) {
      try { searchBtn.click(); return true; } catch (_) {}
    }
    return false;
  }

  function activate() {
    if (isYoutubeTvPage()) {
      if (tvEssenceFocused) {
        const strip = document.getElementById(STRIP_ID);
        const vid = strip ? (strip.getAttribute("data-tp-vid") || "") : "";
        const title = strip ? (strip.getAttribute("data-tp-title") || "YouTube видео") : "YouTube видео";
        const url = strip ? (strip.getAttribute("data-tp-url") || "") : "";
        if (vid && window.TubePilotNative && typeof window.TubePilotNative.summarizeFeedVideo === "function") {
          try { window.TubePilotNative.summarizeFeedVideo(vid, title, url); } catch (_) {}
        }
        return JSON.stringify({ ok: true, essence: true, videoId: vid, leanback: true });
      }
      dispatchTvKey("Enter", 13);
      setTimeout(() => {
        if (!isYoutubeTvPage()) return;
        const nextEl = findTvFocusedElement();
        if (nextEl) {
          currentEl = nextEl;
          drawRingFor(nextEl);
        }
      }, 180);
      const ae = document.activeElement;
      const t = (ae && ae.tagName || "").toLowerCase();
      return JSON.stringify({ ok: true, tag: t, isInput: t === "input" || t === "textarea" || !!(ae && ae.isContentEditable), leanback: true });
    }
    if (!currentEl || !currentEl.isConnected) {
      move("down");
    }
    if (!currentEl) return JSON.stringify({ ok: false, reason: "no_target" });

    const tag = (currentEl.tagName || "").toLowerCase();
    const isInput = tag === "input" || tag === "textarea" || currentEl.isContentEditable;
    if (currentEl.classList && currentEl.classList.contains("tp-feed-essence-btn")) {
      const vid = currentEl.getAttribute("data-tp-vid") || "";
      const title = currentEl.getAttribute("data-tp-title") || "YouTube видео";
      const url = currentEl.getAttribute("data-tp-url") || "";
      if (vid && window.TubePilotNative && typeof window.TubePilotNative.summarizeFeedVideo === "function") {
        try { window.TubePilotNative.summarizeFeedVideo(vid, title, url); } catch (_) {}
      } else {
        try { currentEl.click(); } catch (_) {}
      }
      drawRingFor(currentEl);
      return JSON.stringify({ ok: true, tag, isInput: false, essence: true, videoId: vid });
    }
    const isVoiceBtn = !!(currentEl.id === "voice-search-button" ||
      (currentEl.closest && currentEl.closest("#voice-search-button")) ||
      /голосовой поиск|voice search/i.test(currentEl.getAttribute("aria-label") || ""));
    if (isVoiceBtn && window.TubePilotNative && typeof window.TubePilotNative.startVoiceSearch === "function") {
      try { window.TubePilotNative.startVoiceSearch(); } catch (_) {}
      drawRingFor(currentEl);
      return JSON.stringify({ ok: true, tag, isInput: false, voice: true });
    }
    try { currentEl.focus(); } catch (_) {}
    const isProgress = !!(currentEl.classList && (
      currentEl.classList.contains("ytp-progress-bar") ||
      currentEl.classList.contains("ytp-progress-bar-container") ||
      currentEl.classList.contains("ytPlayerProgressBarDragContainer") ||
      currentEl.classList.contains("progress-bar-line")
    ));
    if (tag === "video") {
      if (currentEl.paused) currentEl.play().catch(() => {});
      else currentEl.pause();
    } else if (isProgress) {
      const v = getPlayerVideo();
      if (v) {
        if (v.paused) v.play().catch(() => {});
        else v.pause();
      }
    } else if (currentEl.classList && currentEl.classList.contains("ytp-fullscreen-button") &&
      window.TubePilotNative && typeof window.TubePilotNative.tapNormalizedPoint === "function") {
      const r = currentEl.getBoundingClientRect();
      window.TubePilotNative.tapNormalizedPoint((r.left + r.width / 2) / window.innerWidth, (r.top + r.height / 2) / window.innerHeight);
    } else {
      try {
        if (location.pathname.indexOf("/watch") === 0) wakeUpYouTubePlayerControls();
        const isMobileCardTag = tag === "ytm-rich-item-renderer" ||
          tag === "ytm-video-with-context-renderer" ||
          tag === "ytm-compact-video-renderer" ||
          tag === "ytm-shorts-lockup-view-model" ||
          tag === "ytm-shorts-lockup-view-model-v2";
        const useNativeTouch = isMobileYouTubePage() &&
          window.TubePilotNative &&
          typeof window.TubePilotNative.tapNormalizedPoint === "function" &&
          !!(
            (currentEl.matches && currentEl.matches(
              "button.ytwAutonavToggleButtonHost, button.ytmClosedCaptioningButtonButton, button.player-settings-icon, button.player-middle-controls-prev-next-button, button.player-control-play-pause-icon, button.ytwPlayerTimeDisplayPill, button.fullscreen-icon, button.ytSpecButtonShapeNextHost, yt-channel-bar-header-view-model, yt-video-metadata-view-model, ytm-video-description-header-renderer, yt-video-metadata-carousel-view-model, ytm-comments-entry-point-header-renderer, yt-chip-cloud-chip-renderer, ytm-chip-cloud-chip-renderer, chip-bar-view-model button"
            )) ||
            (currentEl.closest && currentEl.closest("bottom-sheet-container, ytm-bottom-sheet-renderer.bottom-sheet-renderer-open"))
          );
        const inMiniGuide = currentEl.closest && currentEl.closest("ytd-mini-guide-entry-renderer");
        const isMiniMore = inMiniGuide && (
          currentEl.getAttribute("href") === "#" ||
          /ещё|more/i.test(currentEl.getAttribute("aria-label") || currentEl.innerText || "")
        );
        if (isMiniMore) {
          const guideBtn = document.querySelector("#guide-button button, button[aria-label*='Гид' i], button[aria-label*='Guide' i]");
          if (guideBtn) guideBtn.click();
        } else if (isMobileCardTag) {
          const cardLink = currentEl.querySelector("a.media-item-thumbnail-container, a[href*='/watch'], a[href*='/shorts'], a[href], h3 a, a") || currentEl;
          if (typeof cardLink.click === "function") {
            cardLink.click();
          } else {
            cardLink.dispatchEvent(new MouseEvent("click", { bubbles: true, cancelable: true }));
          }
        } else if (useNativeTouch) {
          const r = currentEl.getBoundingClientRect();
          if (r.width > 4 && r.height > 4 && r.left >= 0 && r.right <= window.innerWidth && r.top >= 0 && r.bottom <= window.innerHeight) {
            window.TubePilotNative.tapNormalizedPoint((r.left + r.width / 2) / window.innerWidth, (r.top + r.height / 2) / window.innerHeight);
          } else if (typeof currentEl.click === "function") {
            currentEl.click();
          }
        } else if (currentEl.id === "description-inline-expander" && !currentEl.hasAttribute("is-expanded")) {
          const expander = currentEl;
          const expandBtn = expander.querySelector("#expand");
          if (expandBtn && expandBtn.getBoundingClientRect().width > 8) expandBtn.click();
          else expander.click();
          setTimeout(() => {
            if (!expander.isConnected) return;
            const headerBottom = getStickyHeaderBottom(expander);
            const er = expander.getBoundingClientRect();
            if (er.top < headerBottom + 4) {
              window.scrollBy(0, er.top - headerBottom - 8);
            }
            const collapseBtn = expander.querySelector("#collapse");
            const firstInner = expander.querySelector("a[href], button, tp-yt-paper-button");
            const nextEl = (firstInner && firstInner.getBoundingClientRect().height > 8 && firstInner.getBoundingClientRect().bottom < window.innerHeight - 10)
              ? firstInner
              : (collapseBtn && collapseBtn.getBoundingClientRect().height > 8 ? collapseBtn : expander);
            currentEl = nextEl;
            drawRingFor(currentEl);
          }, 220);
        } else if (currentEl.id === "collapse" && currentEl.closest && currentEl.closest("#description-inline-expander")) {
          const expander = currentEl.closest("#description-inline-expander");
          currentEl.click();
          setTimeout(() => {
            if (expander && expander.isConnected) {
              currentEl = expander;
              drawRingFor(expander);
            }
          }, 180);
        } else if (currentEl.id === "content-text" && currentEl.closest && currentEl.closest("ytd-comment-view-model, ytd-comment-renderer")) {
          const host = currentEl.closest("ytd-comment-view-model, ytd-comment-renderer");
          const moreBtn = host && host.querySelector("#more:not([hidden]), #less:not([hidden])");
          if (moreBtn && moreBtn.getBoundingClientRect().height > 6) {
            moreBtn.click();
            setTimeout(() => { if (currentEl && currentEl.isConnected) drawRingFor(currentEl); }, 140);
          }
        } else {
          const clickTarget = (tag === "yt-chip-cloud-chip-renderer" ||
            (currentEl.querySelector && currentEl.querySelector("button.ytChipShapeButtonReset")))
            ? (currentEl.querySelector("button.ytChipShapeButtonReset, button, [role='tab']") || currentEl)
            : currentEl;
          if (typeof clickTarget.click === "function") {
            clickTarget.click();
          } else {
            clickTarget.dispatchEvent(new MouseEvent("click", { bubbles: true, cancelable: true }));
          }
        }
      } catch (_) {}
    }
    drawRingFor(currentEl);
    const syncPopupFocus = () => {
      if (isYoutubeTvPage()) return;
      const popup = findOpenPopupMenu();
      if (popup) {
        const items = collectCandidates();
        if (items.length > 0) {
          const curItem = items.find((it) => it.el === currentEl);
          if (!curItem) {
            currentEl = items[0].el;
            try { currentEl.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" }); } catch (_) {}
          }
          drawRingFor(currentEl);
        }
      }
    };
    setTimeout(syncPopupFocus, 160);
    setTimeout(syncPopupFocus, 420);
    return JSON.stringify({ ok: true, tag, isInput });
  }

  function isVisibleOverlay(el) {
    if (!el) return false;
    if (typeof el.checkVisibility === "function" && !el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true })) return false;
    const r = el.getBoundingClientRect();
    return r.width > 40 && r.height > 40;
  }

  function dismissOverlay() {
    if (document.fullscreenElement) {
      try { document.exitFullscreen().catch(() => {}); } catch (_) {}
      return JSON.stringify({ dismissed: true, what: "fullscreen" });
    }

    const searchDd = document.querySelector(".gstl_50, .sbdd_a, .ytSearchboxComponentSuggestionsContainer, [role='listbox']");
    const searchDdVis = searchDd && isVisibleOverlay(searchDd);
    const inSearchBox = !!(document.activeElement && document.activeElement.closest &&
      document.activeElement.closest("yt-searchbox, ytd-searchbox, .ytSearchboxComponentSuggestionsContainer, [role='listbox']"));
    if (isActiveInputFocused() || searchDdVis || inSearchBox) {
      try { if (document.activeElement && document.activeElement.blur) document.activeElement.blur(); } catch (_) {}
      try {
        document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true }));
        document.dispatchEvent(new KeyboardEvent("keyup", { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true }));
      } catch (_) {}
      try {
        const neutral = document.querySelector("ytd-topbar-logo-renderer, #logo, ytm-home-logo") || document.body;
        if (neutral && neutral.click) neutral.click();
      } catch (_) {}
      return JSON.stringify({ dismissed: true, what: "input_blur" });
    }

    const drawer = document.querySelector("tp-yt-app-drawer[opened], ytd-mini-guide-renderer[opened], #guide[opened]");
    if (drawer && isVisibleOverlay(drawer)) {
      const guideBtn = document.querySelector("#guide-button button, button[aria-label*='Навигация' i], button[aria-label*='Guide' i]");
      if (guideBtn) {
        try { guideBtn.click(); return JSON.stringify({ dismissed: true, what: "guide_drawer" }); } catch (_) {}
      }
    }

    const closeSelectors = [
      "ytd-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED'] #visibility-button button",
      "ytm-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED'] button[aria-label*='Закрыть' i]",
      "ytm-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED'] button[aria-label*='Close' i]",
      "ytm-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED'] ytm-engagement-panel-title-header-renderer button",
      "ytm-bottom-sheet-renderer.bottom-sheet-renderer-open button[aria-label*='Закрыть' i]",
      "ytm-bottom-sheet-renderer.bottom-sheet-renderer-open button[aria-label*='Close' i]",
      "bottom-sheet-container button[aria-label*='Закрыть' i]",
      "bottom-sheet-container button[aria-label*='Close' i]",
      "ytm-menu-popup-renderer button[aria-label*='Закрыть' i]",
      "ytm-menu-popup-renderer button[aria-label*='Close' i]",
      "tp-yt-paper-dialog:not([aria-hidden='true']) button[aria-label*='Закрыть' i]",
      "tp-yt-paper-dialog:not([aria-hidden='true']) button[aria-label*='Close' i]",
      "[role='dialog'] button[aria-label*='Закрыть' i]",
      "[role='dialog'] button[aria-label*='Close' i]"
    ];
    for (let i = 0; i < closeSelectors.length; i++) {
      const sel = closeSelectors[i];
      const btn = document.querySelector(sel);
      if (btn && isVisibleOverlay(btn.closest("ytd-engagement-panel-section-list-renderer, ytm-engagement-panel-section-list-renderer, bottom-sheet-container, ytm-bottom-sheet-renderer, ytm-menu-popup-renderer, tp-yt-paper-dialog, [role='dialog']") || btn)) {
        try {
          if (isMobileYouTubePage() && window.TubePilotNative && typeof window.TubePilotNative.tapNormalizedPoint === "function") {
            const br = btn.getBoundingClientRect();
            if (br.width > 4 && br.height > 4 && br.top >= 0 && br.bottom <= window.innerHeight) {
              window.TubePilotNative.tapNormalizedPoint((br.left + br.width / 2) / window.innerWidth, (br.top + br.height / 2) / window.innerHeight);
              return JSON.stringify({ dismissed: true, what: sel + "_tap" });
            }
          }
          btn.click();
          return JSON.stringify({ dismissed: true, what: sel });
        } catch (_) {}
      }
    }

    const mobileSheet = document.querySelector("bottom-sheet-container .bottom-sheet-content, bottom-sheet-container, ytm-bottom-sheet-renderer.bottom-sheet-renderer-open:not(.media-item-menu), ytm-menu-popup-renderer");
    if (mobileSheet && mobileSheet.getBoundingClientRect().width > 160 && mobileSheet.getBoundingClientRect().height > 80 && isVisibleOverlay(mobileSheet)) {
      const backdrop = document.querySelector(".bottom-sheet-backdrop, .scrim, tp-yt-iron-overlay-backdrop.opened");
      if (backdrop) {
        try {
          backdrop.click();
          return JSON.stringify({ dismissed: true, what: "mobile_sheet_backdrop" });
        } catch (_) {}
      }
      if (window.TubePilotNative && typeof window.TubePilotNative.tapNormalizedPoint === "function") {
        window.TubePilotNative.tapNormalizedPoint(0.5, 0.14);
        return JSON.stringify({ dismissed: true, what: "mobile_sheet_backdrop_tap" });
      }
    }

    const ytpPopup = document.querySelector(".ytp-popup.ytp-settings-menu");
    if (ytpPopup && isVisibleOverlay(ytpPopup)) {
      const panelBack = ytpPopup.querySelector(".ytp-panel-back-button");
      if (panelBack && panelBack.getBoundingClientRect().width > 8 && panelBack.getBoundingClientRect().height > 8) {
        try {
          panelBack.click();
          setTimeout(() => {
            const items = collectCandidates();
            if (items.length > 0) {
              currentEl = items[0].el;
              drawRingFor(currentEl);
            }
          }, 160);
          return JSON.stringify({ dismissed: true, what: "ytp_settings_subpanel_back" });
        } catch (_) {}
      }
      const sBtn = document.querySelector(".ytp-settings-button");
      if (sBtn) {
        try {
          sBtn.click();
          currentEl = sBtn;
          drawRingFor(sBtn);
          return JSON.stringify({ dismissed: true, what: "ytp_settings" });
        } catch (_) {}
      }
    }

    const openPopup = document.querySelectorAll(
      "tp-yt-iron-dropdown:not([aria-hidden='true']), ytd-popup-container tp-yt-iron-dropdown, [role='menu']"
    );
    for (let i = openPopup.length - 1; i >= 0; i--) {
      const dd = openPopup[i];
      if (dd.hasAttribute("aria-hidden")) continue;
      if (window.getComputedStyle(dd).display === "none") continue;
      if (!isVisibleOverlay(dd)) continue;
      try {
        if (typeof dd.close === "function") {
          dd.close();
          return JSON.stringify({ dismissed: true, what: "popup_menu_close" });
        }
        dd.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true }));
        dd.dispatchEvent(new KeyboardEvent("keyup", { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true }));
        if (document.body) document.body.click();
        return JSON.stringify({ dismissed: true, what: "popup_menu" });
      } catch (_) {}
    }

    if (isYoutubeTvPage()) {
      const tvPanels = Array.from(document.querySelectorAll("ytlr-overlay-section-renderer, ytlr-overlay-panel-renderer, [role='dialog']"));
      const hasTvPanel = tvPanels.some((d) => isVisibleOverlay(d) && d.getBoundingClientRect().width > 40);
      if (hasTvPanel) {
        try {
          ["keydown", "keyup"].forEach((ev) => {
            document.dispatchEvent(new KeyboardEvent(ev, { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true, cancelable: true }));
          });
          return JSON.stringify({ dismissed: true, what: "yt_tv_overlay_esc" });
        } catch (_) {}
      }
    }

    const paperDlgs = document.querySelectorAll(
      "tp-yt-paper-dialog:not([aria-hidden='true']), ytd-popup-container tp-yt-paper-dialog, [role='dialog']"
    );
    for (let i = paperDlgs.length - 1; i >= 0; i--) {
      const dlg = paperDlgs[i];
      if (dlg.hasAttribute("aria-hidden")) continue;
      if (window.getComputedStyle(dlg).display === "none") continue;
      if (!isVisibleOverlay(dlg)) continue;
      try {
        const closeBtn = dlg.querySelector("button[aria-label*='Закрыть' i], button[aria-label*='Close' i], #close-button button");
        if (closeBtn && closeBtn.getBoundingClientRect().width > 8) {
          closeBtn.click();
          return JSON.stringify({ dismissed: true, what: "dialog_close_btn" });
        }
        if (typeof dlg.close === "function") {
          dlg.close();
          return JSON.stringify({ dismissed: true, what: "dialog_close_fn" });
        }
        dlg.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true }));
        return JSON.stringify({ dismissed: true, what: "dialog_esc" });
      } catch (_) {}
    }

    const expandedExpander = document.querySelector("#description-inline-expander[is-expanded]");
    if (expandedExpander) {
      const collapseBtns = Array.from(expandedExpander.querySelectorAll("#collapse, tp-yt-paper-button#collapse"));
      const visCollapse = collapseBtns.find((b) => {
        const r = b.getBoundingClientRect();
        return r.width > 10 && r.height > 10;
      });
      if (visCollapse) {
        try {
          visCollapse.click();
          setTimeout(() => {
            if (expandedExpander.isConnected) {
              const headerBottom = getStickyHeaderBottom(expandedExpander);
              const er = expandedExpander.getBoundingClientRect();
              if (er.top < headerBottom + 4) {
                window.scrollBy(0, er.top - headerBottom - 10);
              }
              currentEl = expandedExpander;
              drawRingFor(expandedExpander);
            }
          }, 160);
          return JSON.stringify({ dismissed: true, what: "description_collapse" });
        } catch (_) {}
      }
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
        const tapFsBtn = () => {
          const fsBtn = document.querySelector(".ytp-fullscreen-button, button[aria-label*='Fullscreen' i], button[aria-label*='Весь экран' i]");
          if (!fsBtn) {
            if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
            else if (video.requestFullscreen) video.requestFullscreen().catch(() => {});
            return;
          }
          let r = fsBtn.getBoundingClientRect();
          const vw = (document.documentElement && document.documentElement.clientWidth) || window.innerWidth || 1;
          const vh = (document.documentElement && document.documentElement.clientHeight) || window.innerHeight || 1;
          if (!document.fullscreenElement && (r.top < 0 || r.bottom > vh)) {
            window.scrollTo(0, 0);
            r = fsBtn.getBoundingClientRect();
          }
          if (r.width > 4 && r.height > 4 && r.left >= 0 && r.top >= 0 && r.right <= vw && r.bottom <= vh &&
              window.TubePilotNative && typeof window.TubePilotNative.tapNormalizedPoint === "function") {
            window.TubePilotNative.tapNormalizedPoint((r.left + r.width / 2) / vw, (r.top + r.height / 2) / vh);
          } else {
            fsBtn.click();
          }
        };
        const player = document.querySelector(".html5-video-player");
        const wasHidden = player && player.classList.contains("ytp-autohide");
        wakeUpYouTubePlayerControls();
        if (wasHidden) setTimeout(tapFsBtn, 85);
        else tapFsBtn();
        break;
      }
      case "toggleMute":
        video.muted = !video.muted;
        break;
      case "cycleSpeed": {
        const rates = [1, 1.25, 1.5, 2, 0.75];
        const cur = video.playbackRate || 1;
        let nextIdx = 0;
        for (let i = 0; i < rates.length; i++) {
          if (Math.abs(cur - rates[i]) < 0.05) {
            nextIdx = (i + 1) % rates.length;
            break;
          }
        }
        video.playbackRate = rates[nextIdx];
        break;
      }
      default:
        return JSON.stringify({ ok: false, reason: "unknown_cmd" });
    }
    return JSON.stringify({
      ok: true,
      paused: !!video.paused,
      playbackRate: video.playbackRate || 1,
      currentTime: Math.floor(video.currentTime || 0),
      duration: Math.floor(video.duration || 0)
    });
  }

  let scrollTimer = 0;
  window.addEventListener("scroll", () => {
    if (!currentEl) return;
    if (scrollTimer) return;
    scrollTimer = requestAnimationFrame(() => {
      scrollTimer = 0;
      if (currentEl) drawRingFor(currentEl);
    });
  }, { passive: true });

  document.addEventListener("click", (ev) => {
    if (!ev.isTrusted) return;
    const tgt = ev.target && ev.target.closest
      ? ev.target.closest("#voice-search-button, button[aria-label*='Голосовой поиск' i], button[aria-label*='Voice search' i]")
      : null;
    if (tgt && window.TubePilotNative && typeof window.TubePilotNative.startVoiceSearch === "function") {
      ev.preventDefault();
      ev.stopPropagation();
      try { window.TubePilotNative.startVoiceSearch(); } catch (_) {}
    }
  }, true);

  let lastTvTileInfo = null;

  function resetNavForUrlChange() {
    lastNavHref = location.href;
    currentEl = null;
    lastPlayerCtrlBtn = null;
    lastTvTileInfo = null;
    clearFocusRing();
    if (window.TubePilotNative && typeof window.TubePilotNative.onSpaUrlChanged === "function") {
      try { window.TubePilotNative.onSpaUrlChanged(lastNavHref); } catch (_) {}
    }
    if (typeof scheduleFeedAnnotate === "function") scheduleFeedAnnotate();
  }
  window.addEventListener("popstate", resetNavForUrlChange, { passive: true });
  window.addEventListener("hashchange", resetNavForUrlChange, { passive: true });
  document.addEventListener("yt-navigate-start", resetNavForUrlChange, { passive: true });
  document.addEventListener("yt-navigate-finish", resetNavForUrlChange, { passive: true });

  setInterval(() => {
    if (lastNavHref !== location.href) {
      resetNavForUrlChange();
      return;
    }
    const ring = document.getElementById(RING_ID);
    if (!ring || ring.style.display === "none") return;
    if (isTvWatchOsdHidden()) {
      clearFocusRing();
      return;
    }
    if (document.fullscreenElement ||
      (location.pathname.indexOf("/watch") === 0 && currentEl && currentEl.closest && currentEl.closest(".html5-video-player.ytp-autohide"))) {
      clearFocusRing();
      return;
    }
    if (!isYoutubeTvPage()) {
      if (!currentEl || !currentEl.isConnected || currentEl.getBoundingClientRect().width < 4 || !isElementVisibleFast(currentEl, new WeakMap(), new WeakMap())) {
        clearFocusRing();
      }
    }
  }, 500);

  function scrollToComments() {
    const candidates = Array.from(document.querySelectorAll("ytd-comments#comments, ytd-comments, #comments, ytm-comment-section-renderer"));
    const c = candidates.find((el) => {
      const r = el.getBoundingClientRect();
      return r.width > 50 && r.height > 20;
    }) || candidates.find((el) => el.id === "comments") || null;
    if (c) {
      const headerBottom = getStickyHeaderBottom(c);
      const targetY = Math.max(0, c.getBoundingClientRect().top + window.scrollY - headerBottom - 10);
      try { window.scrollTo({ top: targetY, behavior: "instant" }); } catch (_) { window.scrollTo(0, targetY); }
    } else {
      window.scrollBy(0, 600);
    }
    const focusFirstComment = () => {
      const target = document.querySelector("ytd-comment-thread-renderer #content-text, ytd-comment-thread-renderer a#author-text, ytm-comment-thread-renderer") || c;
      if (target) {
        currentEl = target;
        try { target.focus({ preventScroll: true }); } catch (_) {}
        drawRingFor(target);
      }
    };
    setTimeout(focusFirstComment, 800);
    setTimeout(focusFirstComment, 1800);
    return JSON.stringify({ ok: !!c, foundTotal: candidates.length });
  }

  function openContextMenu() {
    if (isYoutubeTvPage() || !currentEl || !currentEl.isConnected) {
      return JSON.stringify({ opened: false });
    }
    if (currentEl.tagName === "VIDEO" ||
        (currentEl.closest && currentEl.closest(".html5-video-player, .ytp-chrome-controls, .ytp-popup, .ytp-progress-bar"))) {
      return JSON.stringify({ opened: false });
    }
    const card = currentEl.closest && currentEl.closest(
      "ytd-rich-item-renderer, yt-lockup-view-model, ytd-compact-video-renderer, ytd-video-renderer, ytd-grid-video-renderer, ytd-playlist-video-renderer, ytm-video-with-context-renderer, ytm-rich-item-renderer"
    );
    if (!card) {
      return JSON.stringify({ opened: false });
    }
    const menuBtn = card.querySelector(
      "button[aria-label*='Ещё' i], button[aria-label*='More actions' i], button[aria-label*='Action menu' i], button[aria-label*='Меню' i], button[aria-label*='More' i]"
    );
    if (!menuBtn) {
      return JSON.stringify({ opened: false });
    }
    try {
      menuBtn.click();
      const focusFirstMenuItem = () => {
        const popup = findOpenPopupMenu();
        if (!popup) return;
        const items = collectCandidates();
        if (items.length > 0) {
          currentEl = items[0].el;
          try { currentEl.focus({ preventScroll: true }); } catch (_) {}
          drawRingFor(currentEl);
        }
      };
      setTimeout(focusFirstMenuItem, 180);
      setTimeout(focusFirstMenuItem, 420);
      return JSON.stringify({ opened: true, what: "card_menu" });
    } catch (_) {
      return JSON.stringify({ opened: false });
    }
  }

  function findBlockingChallengeIframe() {
    try {
      if (location.hostname.indexOf("youtube.com") !== -1) return null;
      const frames = document.querySelectorAll("iframe");
      for (let i = 0; i < frames.length; i++) {
        const f = frames[i];
        const r = f.getBoundingClientRect();
        if (r.width < 220 || r.height < 180) continue;
        const st = window.getComputedStyle(f);
        if (st.display === "none" || st.visibility === "hidden" || parseFloat(st.opacity || "1") < 0.1) continue;
        const src = (f.getAttribute("src") || f.src || "").toLowerCase();
        const looksInteractive = /hcaptcha|recaptcha|turnstile|cloudflare|geetest|arkose|captcha|challenge|oauth|signin/.test(src);
        const cx = Math.min(window.innerWidth - 2, Math.max(2, r.left + r.width / 2));
        const cy = Math.min(window.innerHeight - 2, Math.max(2, r.top + r.height / 2));
        const hit = document.elementFromPoint(cx, cy);
        const isOnTop = hit === f || (hit && f.contains && f.contains(hit));
        if (isOnTop || looksInteractive) {
          let isSameOrigin = false;
          try {
            if (!src || src.indexOf(location.origin) === 0) isSameOrigin = true;
          } catch (_) {}
          if (!isSameOrigin || looksInteractive) {
            return f;
          }
        }
      }
    } catch (_) {}
    return null;
  }

  function hasBlockingIframe() {
    return !!findBlockingChallengeIframe();
  }

  function fitBlockingChallengeViewport() {
    try {
      if (location.hostname.indexOf("youtube.com") !== -1) return;
      const iw = window.innerWidth || document.documentElement.clientWidth || 0;
      const ih = window.innerHeight || document.documentElement.clientHeight || 0;
      if (!(iw > ih && ih >= 380 && ih < 780)) return;
      const f = findBlockingChallengeIframe();
      if (!f) return;
      const r = f.getBoundingClientRect();
      if (r.width < 220 || r.height < 220) return;

      // Climb to modal box inside document.body or fullscreen backdrop
      let modal = f.parentElement || f;
      while (
        modal.parentElement &&
        modal.parentElement !== document.body &&
        (modal.parentElement.offsetWidth || iw) < iw * 0.92 &&
        (modal.parentElement.offsetHeight || 9999) <= (f.offsetHeight || r.height) + 180
      ) {
        modal = modal.parentElement;
      }

      const fitKey = ih + "x" + Math.round(f.offsetWidth || r.width);
      if (modal.dataset.tpFitKey === fitKey && modal.style.top === "4px") {
        return;
      }

      const backdrop = modal.parentElement;
      if (backdrop && backdrop !== document.body) {
        const bSt = window.getComputedStyle(backdrop);
        if (bSt.display === "flex") {
          backdrop.style.setProperty("align-items", "flex-start", "important");
          backdrop.style.setProperty("justify-content", "center", "important");
          backdrop.style.setProperty("padding-top", "4px", "important");
        }
        backdrop.style.setProperty("overflow", "visible", "important");
      }

      // Reset transform temporarily to measure true unscaled height once
      modal.style.removeProperty("transform");
      const mRect = modal.getBoundingClientRect();
      const natH = Math.max(modal.scrollHeight || 0, modal.offsetHeight || 0, mRect.height || 0, (f.offsetHeight || r.height) + 52, 620);
      const availH = Math.max(300, ih - 14);
      const scale = Math.max(0.56, Math.min(1.0, availH / natH));

      modal.style.setProperty("position", "fixed", "important");
      modal.style.setProperty("top", "4px", "important");
      modal.style.setProperty("left", "50%", "important");
      modal.style.setProperty("bottom", "auto", "important");
      modal.style.setProperty("margin", "0", "important");
      modal.style.setProperty("max-height", "none", "important");
      modal.style.setProperty("display", "flex", "important");
      modal.style.setProperty("flex-direction", "column", "important");
      modal.style.setProperty("align-items", "center", "important");
      modal.style.setProperty("gap", "6px", "important");
      modal.style.setProperty("transform-origin", "top center", "important");
      modal.style.setProperty("transform", "translateX(-50%) scale(" + scale.toFixed(3) + ")", "important");
      modal.style.setProperty("z-index", "2147483647", "important");
      modal.dataset.tpFitKey = fitKey;
      if ((window.scrollY || 0) > 0) window.scrollTo(0, 0);
    } catch (_) {}
  }

  function ensureFeedEssenceStyles() {
    if (document.getElementById("__tp_feed_essence_style")) return;
    try {
      const st = document.createElement("style");
      st.id = "__tp_feed_essence_style";
      st.textContent = [
        ".tp-feed-essence-btn,.tp-feed-essence-strip{",
        "position:fixed!important;z-index:2147483000!important;",
        "display:none;align-items:center!important;justify-content:center!important;",
        "height:24px!important;padding:0 10px!important;border-radius:8px!important;",
        "background:rgba(11,17,32,0.96)!important;border:1.5px solid #38BDF8!important;",
        "color:#FACC15!important;font-family:Roboto,Arial,sans-serif!important;",
        "font-size:12px!important;font-weight:700!important;line-height:1.2!important;",
        "box-sizing:border-box!important;box-shadow:0 4px 12px rgba(0,0,0,0.55)!important;",
        "cursor:pointer!important;pointer-events:auto!important;user-select:none!important;}",
        ".tp-feed-essence-strip:hover,.tp-feed-essence-strip:focus{",
        "background:rgba(30,41,59,0.98)!important;border-color:#FACC15!important;color:#FFFFFF!important;}"
      ].join("");
      (document.head || document.documentElement).appendChild(st);
    } catch (_) {}
  }

  function ensureActiveEssenceStrip() {
    ensureFeedEssenceStyles();
    let btn = document.getElementById(STRIP_ID);
    if (!btn) {
      btn = document.createElement("button");
      btn.type = "button";
      btn.id = STRIP_ID;
      btn.className = "tp-feed-essence-btn tp-feed-essence-strip";
      btn.textContent = "✨ Суть";
      btn.setAttribute("role", "button");
      const stop = function (ev) {
        try {
          ev.preventDefault();
          ev.stopPropagation();
          if (typeof ev.stopImmediatePropagation === "function") ev.stopImmediatePropagation();
        } catch (_) {}
      };
      ["pointerdown", "mousedown", "touchstart", "mouseup", "touchend"].forEach((evName) => {
        btn.addEventListener(evName, stop, { capture: true, passive: false });
      });
      btn.addEventListener("click", function (ev) {
        stop(ev);
        const v = btn.getAttribute("data-tp-vid") || "";
        const t = btn.getAttribute("data-tp-title") || "YouTube видео";
        const u = btn.getAttribute("data-tp-url") || "";
        if (v && window.TubePilotNative && typeof window.TubePilotNative.summarizeFeedVideo === "function") {
          window.TubePilotNative.summarizeFeedVideo(v, t, u);
        }
      }, { capture: true });
      (document.body || document.documentElement).appendChild(btn);
    }
    return btn;
  }

  function hideActiveEssenceStrip() {
    activeEssenceCard = null;
    activeEssenceCardTarget = null;
    const btn = document.getElementById(STRIP_ID);
    if (btn) btn.style.display = "none";
  }

  function updateActiveEssenceStrip(el) {
    try {
      if (location.hostname.indexOf("youtube.com") === -1) {
        hideActiveEssenceStrip();
        return;
      }
      if (!el || !el.isConnected) {
        hideActiveEssenceStrip();
        return;
      }
      if (el.id === STRIP_ID) return;
      const cardSel = "ytd-rich-item-renderer, ytd-compact-video-renderer, ytd-video-renderer, ytd-grid-video-renderer, yt-lockup-view-model, ytm-rich-item-renderer, ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2, ytlr-tile-renderer";
      const card = (el.matches && el.matches(cardSel)) ? el : (el.closest ? el.closest(cardSel) : null);
      if (!card) {
        hideActiveEssenceStrip();
        return;
      }
      const info = extractFeedVideoInfo(card);
      if (!info || !info.vid) {
        hideActiveEssenceStrip();
        return;
      }
      const anchor = info.host || card;
      const r = anchor.getBoundingClientRect();
      if (r.width < 80 || r.height < 40 || r.bottom < 12 || r.top > window.innerHeight - 10) {
        hideActiveEssenceStrip();
        return;
      }
      const strip = ensureActiveEssenceStrip();
      const headerBottom = getStickyHeaderBottom(anchor);
      const top = Math.max(headerBottom + 2, Math.round(r.top - 26));
      const left = Math.max(4, Math.round(r.left));
      const width = Math.max(96, Math.round(Math.min(r.width, window.innerWidth - left - 6)));
      strip.style.top = top + "px";
      strip.style.left = left + "px";
      strip.style.width = width + "px";
      strip.style.display = "flex";
      strip.setAttribute("data-tp-vid", info.vid);
      strip.setAttribute("data-tp-title", info.title || "YouTube видео");
      strip.setAttribute("data-tp-url", info.url || "");
      strip.setAttribute("aria-label", "Суть видео: " + (info.title || ""));
      activeEssenceCard = card;
      activeEssenceCardTarget = el;
    } catch (_) {
      hideActiveEssenceStrip();
    }
  }

  function extractFeedVideoInfo(card) {
    if (!card) return null;
    const isTvTile = card.tagName === "YTLR-TILE-RENDERER";
    const link = card.querySelector("a[href*='/watch?v='], a[href*='/shorts/'], a[href*='/live/']");
    let href = link ? (link.getAttribute("href") || link.href || "") : "";
    let vid = "";
    if (href) {
      const vm = href.match(/[?&]v=([a-zA-Z0-9_-]{6,})/);
      if (vm) vid = vm[1];
      else {
        const sm = href.match(/\/(?:shorts|live)\/([a-zA-Z0-9_-]{6,})/);
        if (sm) vid = sm[1];
      }
    }
    if (!vid) {
      const mediaEl = card.querySelector("[style*='/vi'], img[src*='/vi'], [style*='ytimg.com']");
      const srcStr = mediaEl
        ? ((mediaEl.getAttribute && mediaEl.getAttribute("style")) || mediaEl.currentSrc || mediaEl.src || "")
        : ((card.getAttribute && card.getAttribute("style")) || "");
      const tm = srcStr.match(/\/vi(?:_webp)?\/([a-zA-Z0-9_-]{6,})\//);
      if (tm) vid = tm[1];
    }
    if (!vid) return null;
    if (!href) href = isYoutubeTvPage()
      ? ("https://www.youtube.com/tv#/watch?v=" + vid)
      : ("https://www.youtube.com/watch?v=" + vid);
    const titleEl = card.querySelector("#video-title, h3, .media-item-headline, span.yt-core-attributed-string, .ytlr-tile-metadata-renderer");
    let rawTitle = (
      (titleEl && (titleEl.innerText || titleEl.textContent)) ||
      (link && (link.getAttribute("title") || link.getAttribute("aria-label"))) ||
      card.getAttribute("aria-label") ||
      card.innerText ||
      ""
    ).replace(/\s+/g, " ").replace(/^✨\s*Суть\s+/i, "").trim();
    if (isTvTile) {
      rawTitle = rawTitle.replace(/^\d+:\d+(?::\d+)?\s+/, "");
    }
    let absUrl = href;
    try { absUrl = new URL(href, location.origin).toString(); } catch (_) {}
    const thumbHost = card.querySelector(
      "ytlr-tile-header-renderer, ytd-thumbnail, yt-thumbnail-view-model, .media-item-thumbnail-container, a.ytLockupViewModelContentImage, a#thumbnail"
    ) || link || card;
    return { vid, title: rawTitle.slice(0, 140), url: absUrl, host: thumbHost };
  }

  function getFocusedVideoInfo() {
    if (currentEl && currentEl.isConnected && currentEl.classList && currentEl.classList.contains("tp-feed-essence-btn")) {
      const vid = currentEl.getAttribute("data-tp-vid") || "";
      if (vid) {
        return JSON.stringify({
          vid,
          title: currentEl.getAttribute("data-tp-title") || "YouTube видео",
          url: currentEl.getAttribute("data-tp-url") || ""
        });
      }
    }
    let target = currentEl;
    if ((!target || !target.isConnected) && isYoutubeTvPage()) {
      target = document.querySelector("ytlr-tile-renderer.zylon-focus") || findTvFocusedElement();
    }
    if (target && target.isConnected) {
      const card = (target.closest && target.closest(
        "ytd-rich-item-renderer, ytd-compact-video-renderer, ytd-video-renderer, ytd-grid-video-renderer, yt-lockup-view-model, ytm-rich-item-renderer, ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2, ytlr-tile-renderer"
      )) || target;
      const info = extractFeedVideoInfo(card);
      if (info && info.vid) {
        return JSON.stringify({ vid: info.vid, title: info.title || "YouTube видео", url: info.url || "" });
      }
    }
    if (isYoutubeTvPage() && lastTvTileInfo && lastTvTileInfo.vid) {
      return JSON.stringify({ vid: lastTvTileInfo.vid, title: lastTvTileInfo.title || "YouTube видео", url: lastTvTileInfo.url || "" });
    }
    return "";
  }

  function annotateFeedVideoCards() {
    try {
      // Remove any legacy per-card overlay buttons; active row strip #__tp_active_essence_strip handles all 3 modes cleanly
      const legacy = document.querySelectorAll(".tp-feed-essence-btn:not(#" + STRIP_ID + ")");
      for (let i = 0; i < legacy.length; i++) {
        try { legacy[i].remove(); } catch (_) {}
      }
      if (currentEl && currentEl.isConnected && currentEl.id !== STRIP_ID) {
        updateActiveEssenceStrip(currentEl);
      }
    } catch (_) {}
  }

  let feedAnnotateTimer = 0;
  function scheduleFeedAnnotate() {
    if (feedAnnotateTimer) return;
    feedAnnotateTimer = setTimeout(() => {
      feedAnnotateTimer = 0;
      fitBlockingChallengeViewport();
      if (typeof window.requestIdleCallback === "function") {
        window.requestIdleCallback(annotateFeedVideoCards, { timeout: 350 });
      } else {
        annotateFeedVideoCards();
      }
    }, 480);
  }

  if (!window.__tpFeedAnnotatorInstalled && typeof MutationObserver !== "undefined") {
    window.__tpFeedAnnotatorInstalled = true;
    try {
      const obs = new MutationObserver((mutations) => {
        for (let i = 0; i < mutations.length; i++) {
          const added = mutations[i].addedNodes;
          if (added && added.length > 0) {
            for (let j = 0; j < added.length; j++) {
              if (added[j].nodeType === 1) {
                scheduleFeedAnnotate();
                return;
              }
            }
          }
        }
      });
      const root = document.body || document.documentElement;
      if (root) obs.observe(root, { childList: true, subtree: true });
      window.addEventListener("scroll", scheduleFeedAnnotate, { passive: true });
      window.addEventListener("yt-navigate-finish", scheduleFeedAnnotate, { passive: true });
    } catch (_) {}
  }
  annotateFeedVideoCards();
  fitBlockingChallengeViewport();
  if (!window.__tpChallengeFitInterval && location.hostname.indexOf("youtube.com") === -1) {
    window.__tpChallengeFitInterval = setInterval(fitBlockingChallengeViewport, 1200);
  }

  function resetFocus() {
    currentEl = null;
    lastPlayerCtrlBtn = null;
    tvEssenceFocused = false;
    clearFocusRing();
  }

  window.__tubePilotNav = {
    version: 49,
    move,
    activate,
    openContextMenu,
    focusCurrentOrPickDown,
    isActiveInputFocused,
    submitActiveInput,
    dismissOverlay,
    playerAction,
    scrollToComments,
    clearFocusRing,
    hasBlockingIframe,
    getFocusedVideoInfo,
    resetFocus
  };
})();
