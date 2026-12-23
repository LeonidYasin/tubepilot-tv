(function () {
  if (window.__tubePilotPageReaderVersion === 3) return;
  window.__tubePilotPageReaderVersion = 3;

  function isVisible(el) {
    if (!el || !el.getBoundingClientRect) return false;
    var r = el.getBoundingClientRect();
    if (r.width < 4 || r.height < 4) return false;
    var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
    if (st && (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) === 0)) return false;
    return true;
  }

  function buildSelector(el, idx) {
    try {
      el.setAttribute('data-tp-el', String(idx));
    } catch (_) {}
    if (el.id && /^[A-Za-z_][A-Za-z0-9_-]*$/.test(el.id)) {
      return '#' + el.id;
    }
    return '[data-tp-el="' + idx + '"]';
  }

  function cleanLabel(s) {
    return String(s || '').replace(/\s+/g, ' ').trim();
  }

  function collectElements(limit) {
    var nodes = Array.from(document.querySelectorAll(
      'a[href], button, input, textarea, select, label, [role="button"], [role="link"], [role="tab"], [role="checkbox"], [role="radio"], [role="switch"], [role="option"], [role="menuitem"], [role="combobox"], [contenteditable="true"]'
    ));
    var out = [];
    var idx = 1;
    for (var i = 0; i < nodes.length && out.length < limit; i++) {
      var el = nodes[i];
      if (!isVisible(el)) continue;
      var tag = (el.tagName || '').toLowerCase();
      var type = (el.getAttribute('type') || '').toLowerCase();
      if (type === 'hidden') continue;
      var text = cleanLabel(
        el.innerText || el.value || el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.getAttribute('title') || ''
      );
      if (!text && tag !== 'input' && tag !== 'textarea' && tag !== 'select') continue;
      var selector = buildSelector(el, idx);
      var marker = el.getAttribute('data-marker') || '';
      var placeholder = el.getAttribute('placeholder') || '';
      var href = (tag === 'a' ? (el.getAttribute('href') || '') : '').slice(0, 140);
      var item = {
        el: idx,
        tag: tag,
        type: type,
        text: text.slice(0, 110),
        href: href,
        selector: selector
      };
      if (marker) item.marker = marker.slice(0, 80);
      if (placeholder) item.placeholder = placeholder.slice(0, 60);
      if (type === 'checkbox' || type === 'radio' || el.getAttribute('aria-checked') != null) {
        item.checked = !!(el.checked || el.getAttribute('aria-checked') === 'true');
      }
      out.push(item);
      idx++;
    }
    return out;
  }

  function extractReadableText(maxChars) {
    var clone = document.body ? document.body.cloneNode(true) : null;
    if (!clone) return '';
    var noise = clone.querySelectorAll('script, style, noscript, svg, template');
    for (var i = 0; i < noise.length; i++) {
      noise[i].remove();
    }
    var raw = cleanLabel((clone.innerText || clone.textContent || ''));
    // Re-run keeping line breaks for readability
    var structured = String((document.body && document.body.innerText) || '')
      .split('\n')
      .map(function (l) { return l.replace(/\s+/g, ' ').trim(); })
      .filter(function (l) { return l.length > 0; })
      .join('\n');
    var finalTxt = structured || raw;
    return finalTxt.slice(0, maxChars || 45000);
  }

  function readPage(maxChars, maxElements) {
    var els = collectElements(maxElements || 80);
    var mapLines = els.map(function (it) {
      var kind = it.tag + (it.type ? ':' + it.type : '');
      var extra = it.href ? ' -> ' + it.href : '';
      var mk = it.marker ? ' [marker=' + it.marker + ']' : '';
      return '[' + it.el + '] (' + kind + ') ' + (it.text || it.placeholder || '<без подписи>') + mk + extra;
    }).join('\n');

    return JSON.stringify({
      ok: true,
      url: window.location.href || '',
      title: document.title || '',
      scrollY: Math.round(window.scrollY || 0),
      scrollHeight: Math.round((document.documentElement && document.documentElement.scrollHeight) || 0),
      innerHeight: Math.round(window.innerHeight || 0),
      text: extractReadableText(maxChars || 45000),
      elements: els,
      elementsMap: mapLines
    });
  }

  function setNativeValue(el, text) {
    try {
      el.focus();
      if (el.isContentEditable) {
        el.innerText = text;
        el.dispatchEvent(new InputEvent('input', { bubbles: true, data: text }));
        return true;
      }
      var proto = (el.tagName === 'TEXTAREA') ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      var setter = Object.getOwnPropertyDescriptor(proto, 'value');
      if (setter && setter.set) {
        setter.set.call(el, text);
      } else {
        el.value = text;
      }
      el.dispatchEvent(new InputEvent('input', { bubbles: true, data: text, inputType: 'insertText' }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return true;
    } catch (e) {
      return false;
    }
  }

  function findTarget(action) {
    var nth = Math.max(0, Number(action.nth || 0));
    if (action.el) {
      var byAttr = document.querySelector('[data-tp-el="' + action.el + '"]');
      if (byAttr) return byAttr;
    }
    if (action.marker) {
      var mk = String(action.marker).trim();
      var exactMk = Array.from(document.querySelectorAll('[data-marker]')).filter(function (n) {
        return isVisible(n) && (n.getAttribute('data-marker') || '') === mk;
      });
      if (exactMk[nth]) return exactMk[nth];
      var subMk = Array.from(document.querySelectorAll('[data-marker]')).filter(function (n) {
        return isVisible(n) && (n.getAttribute('data-marker') || '').indexOf(mk) !== -1;
      });
      if (subMk[nth]) return subMk[nth];
    }
    if (action.selector) {
      try {
        var allSel = Array.from(document.querySelectorAll(action.selector)).filter(isVisible);
        if (allSel[nth]) return allSel[nth];
        var bySel = document.querySelector(action.selector);
        if (bySel) return bySel;
      } catch (_) {}
    }
    if (action.placeholder) {
      var phNeedle = String(action.placeholder).trim().toLowerCase();
      if (phNeedle) {
        var inputs = Array.from(document.querySelectorAll('input, textarea, [contenteditable="true"]')).filter(isVisible);
        var phHit = inputs.filter(function (n) {
          var ph = cleanLabel(n.getAttribute('placeholder') || n.getAttribute('aria-label') || '').toLowerCase();
          return ph.indexOf(phNeedle) !== -1;
        });
        if (phHit[nth]) return phHit[nth];
      }
    }
    if (action.text) {
      var needle = String(action.text).trim().toLowerCase();
      if (needle) {
        var nodes = Array.from(document.querySelectorAll(
          'a[href], button, label, [role="button"], [role="link"], [role="tab"], [role="checkbox"], [role="radio"], [role="switch"], [role="option"], [role="menuitem"], [role="combobox"], input[type="submit"], input[type="button"], [data-marker]'
        )).filter(isVisible);
        var getLbl = function (n) {
          return cleanLabel(n.innerText || n.value || n.getAttribute('aria-label') || n.getAttribute('title') || n.getAttribute('placeholder') || '').toLowerCase();
        };
        var exact = nodes.filter(function (n) { return getLbl(n) === needle; });
        if (exact[nth]) return exact[nth];
        var prefix = nodes.filter(function (n) { return getLbl(n).indexOf(needle) === 0; });
        if (prefix[nth]) return prefix[nth];
        var sub = nodes.filter(function (n) { return getLbl(n).indexOf(needle) !== -1; });
        if (sub[nth]) return sub[nth];
      }
    }
    return null;
  }

  function dispatchReactClick(target) {
    try {
      var r = target.getBoundingClientRect();
      var cx = Math.round(r.left + r.width / 2);
      var cy = Math.round(r.top + r.height / 2);
      var evOpts = { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy };
      if (typeof PointerEvent === 'function') {
        target.dispatchEvent(new PointerEvent('pointerdown', evOpts));
        target.dispatchEvent(new PointerEvent('pointerup', evOpts));
      }
      target.dispatchEvent(new MouseEvent('mousedown', evOpts));
      target.dispatchEvent(new MouseEvent('mouseup', evOpts));
    } catch (_) {}
    target.click();
  }

  function executeAction(action) {
    try {
      var op = String((action && action.op) || '').toLowerCase();
      if (op === 'scroll') {
        var dir = String(action.dir || 'down').toLowerCase();
        var px = Number(action.pixels || 0);
        if (dir === 'top') {
          window.scrollTo({ top: 0, behavior: 'auto' });
        } else if (dir === 'bottom') {
          window.scrollTo({ top: (document.documentElement && document.documentElement.scrollHeight) || 99999, behavior: 'auto' });
        } else {
          var delta = px !== 0 ? px : Math.round(window.innerHeight * 0.78);
          var dy = dir === 'up' ? -Math.abs(delta) : Math.abs(delta);
          if (action.selector) {
            var sc = document.querySelector(action.selector);
            if (sc) sc.scrollBy({ top: dy, behavior: 'auto' });
            else window.scrollBy({ top: dy, behavior: 'auto' });
          } else {
            window.scrollBy({ top: dy, behavior: 'auto' });
          }
        }
        return JSON.stringify({
          ok: true,
          op: op,
          scrollY: Math.round(window.scrollY || 0),
          scrollHeight: Math.round((document.documentElement && document.documentElement.scrollHeight) || 0)
        });
      }
      if (op === 'open' && action.url) {
        window.location.href = String(action.url);
        return JSON.stringify({ ok: true, op: op, detail: String(action.url) });
      }
      if (op === 'back') {
        window.history.back();
        return JSON.stringify({ ok: true, op: op, detail: 'history.back' });
      }
      var target = findTarget(action || {});
      if (!target && op === 'type') {
        var ae = document.activeElement;
        if (ae && (ae.tagName === 'INPUT' || ae.tagName === 'TEXTAREA' || ae.isContentEditable)) {
          target = ae;
        }
      }
      if (!target) {
        return JSON.stringify({ ok: false, op: op, error: 'Элемент не найден (' + (action.el || action.selector || action.text || '?') + ')' });
      }
      var preRect = target.getBoundingClientRect ? target.getBoundingClientRect() : null;
      var vh = window.innerHeight || 600;
      if (!preRect || preRect.top < 56 || preRect.bottom > vh - 16) {
        target.scrollIntoView({ behavior: 'auto', block: 'center' });
      }
      if (op === 'click') {
        var r = target.getBoundingClientRect ? target.getBoundingClientRect() : null;
        var vw = window.innerWidth || 360;
        var nx = r && vw > 0 ? Math.max(0.01, Math.min(0.99, (r.left + r.width / 2) / vw)) : null;
        var ny = r && vh > 0 ? Math.max(0.01, Math.min(0.99, (r.top + r.height / 2) / vh)) : null;
        if (!action.nativeOnly) {
          dispatchReactClick(target);
        }
        return JSON.stringify({
          ok: true,
          op: op,
          nx: nx,
          ny: ny,
          text: cleanLabel(target.innerText || target.getAttribute('aria-label') || '').slice(0, 80),
          marker: target.getAttribute('data-marker') || '',
          detail: 'click ' + (action.el || action.marker || action.selector || action.text || '')
        });
      }
      if (op === 'type') {
        if (action.clear !== false) {
          setNativeValue(target, '');
        }
        var okType = setNativeValue(target, String(action.text || ''));
        if (action.submit) {
          target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
          target.dispatchEvent(new KeyboardEvent('keypress', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
          target.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
          var form = target.closest ? target.closest('form') : null;
          if (form && typeof form.requestSubmit === 'function') {
            try { form.requestSubmit(); } catch (_) {}
          } else if (form && typeof form.submit === 'function') {
            try { form.submit(); } catch (_) {}
          }
        }
        return JSON.stringify({ ok: okType, op: op, detail: 'type ' + (action.el || action.selector || 'active') });
      }
      return JSON.stringify({ ok: false, op: op, error: 'Неизвестная операция: ' + op });
    } catch (e) {
      return JSON.stringify({ ok: false, error: String(e) });
    }
  }

  function cleanGoogleUrl(rawHref) {
    if (!rawHref) return '';
    try {
      var u = new URL(rawHref, window.location.origin);
      if (u.pathname === '/url') {
        var target = u.searchParams.get('q') || u.searchParams.get('url');
        if (target && /^https?:\/\//i.test(target)) return target;
      }
      return u.href;
    } catch (_) {
      return String(rawHref);
    }
  }

  function readGoogleResults(maxResults, maxChars) {
    var limit = Math.max(1, Math.min(20, maxResults || 10));
    var els = collectElements(120);
    var bodyTxt = String((document.body && document.body.innerText) || '');
    var captchaDetected = /unusual traffic|our systems have detected|recaptcha|g-recaptcha|captcha|подозрительный трафик|я не робот/i.test(bodyTxt) ||
      !!document.querySelector('form#captcha-form, iframe[src*="recaptcha"], #recaptcha');

    var answerEl = document.querySelector('#m-x-content, .Y3BBE, #search .wDYxhc, #search .IZ6rdc, #search .hgKElc, [data-attrid="wa:/description"]');
    var answerBox = answerEl ? cleanLabel(answerEl.innerText || answerEl.textContent || '').slice(0, 1200) : '';

    var results = [];
    var seenUrls = {};
    var root = document.querySelector('#search') || document.querySelector('#rso') || document.body;
    var headings = root ? root.querySelectorAll('h3') : [];
    for (var i = 0; i < headings.length && results.length < limit; i++) {
      var h3 = headings[i];
      if (!isVisible(h3)) continue;
      var link = h3.closest ? h3.closest('a[href]') : null;
      if (!link && h3.parentElement) link = h3.parentElement.querySelector('a[href]');
      if (!link) continue;
      var href = cleanGoogleUrl(link.getAttribute('href') || link.href || '');
      if (!href || !/^https?:\/\//i.test(href)) continue;
      if (href.indexOf('https://www.google.com/search') === 0 || href.indexOf('https://accounts.google.com') === 0) continue;
      if (seenUrls[href]) continue;
      seenUrls[href] = true;

      var idx = 0;
      var attrIdx = link.getAttribute('data-tp-el');
      if (attrIdx && /^\d+$/.test(attrIdx)) {
        idx = parseInt(attrIdx, 10);
      } else {
        idx = els.length + results.length + 1;
        try { link.setAttribute('data-tp-el', String(idx)); } catch (_) {}
      }

      var card = (h3.closest && (h3.closest('.MjjYud') || h3.closest('.g') || h3.closest('[data-hveid]'))) || link.parentElement;
      var snippet = '';
      if (card) {
        var snEl = card.querySelector('.VwiC3b, [data-sncf], .IsZvec, .st');
        if (snEl) snippet = cleanLabel(snEl.innerText || snEl.textContent || '');
        if (!snippet) {
          var cardTxt = cleanLabel(card.innerText || '');
          var titleTxt = cleanLabel(h3.innerText || '');
          if (titleTxt && cardTxt.indexOf(titleTxt) !== -1) {
            cardTxt = cardTxt.replace(titleTxt, '').trim();
          }
          snippet = cardTxt;
        }
      }

      results.push({
        rank: results.length + 1,
        el: idx,
        title: cleanLabel(h3.innerText || link.innerText || '').slice(0, 180),
        url: href,
        snippet: snippet.slice(0, 320)
      });
    }

    return JSON.stringify({
      ok: true,
      url: window.location.href || '',
      title: document.title || '',
      captchaDetected: captchaDetected,
      answerBox: answerBox,
      count: results.length,
      results: results,
      pageText: extractReadableText(maxChars || 8000)
    });
  }

  function parseRubInt(txt) {
    var digits = String(txt || '').replace(/[^\d]/g, '');
    return digits ? parseInt(digits, 10) : null;
  }

  function readAvitoSerp(maxResults) {
    var limit = Math.max(1, Math.min(50, maxResults || 20));
    var items = [];
    var seen = {};
    var idx = 1;

    var cards = Array.from(document.querySelectorAll('a[data-marker="item/link"]'));
    if (cards.length === 0) {
      cards = Array.from(document.querySelectorAll('[data-marker="item"]'));
    }

    for (var i = 0; i < cards.length && items.length < limit; i++) {
      var card = cards[i];
      if (!isVisible(card)) continue;
      var link = (card.tagName === 'A') ? card : (card.querySelector('a[data-marker="item-title"], a[href*="_"]'));
      if (!link) continue;
      var rawHref = link.getAttribute('href') || link.href || '';
      var absUrl = cleanGoogleUrl(rawHref);
      if (!absUrl || seen[absUrl]) continue;
      seen[absUrl] = true;

      var elIdx = 0;
      var attrIdx = link.getAttribute('data-tp-el');
      if (attrIdx && /^\d+$/.test(attrIdx)) {
        elIdx = parseInt(attrIdx, 10);
      } else {
        elIdx = 1000 + idx;
        try { link.setAttribute('data-tp-el', String(elIdx)); } catch (_) {}
      }
      idx++;

      var idMatch = absUrl.match(/_(\d+)(?:\?|$)/);
      var itemId = (card.getAttribute && card.getAttribute('data-item-id')) || (idMatch ? idMatch[1] : '');

      var titleEl = card.querySelector('[data-marker="snippetTitle"], [itemprop="name"], [data-marker="item-title"]');
      var priceEl = card.querySelector('[data-marker="snippetPriceCurrentText"], [data-marker="item-price"], meta[itemprop="price"]');
      var oldPriceEl = card.querySelector('[data-marker="snippetPricePreviousValue"]');
      var sellerEl = card.querySelector('[data-marker="snippetSellerInfo"]');
      var geoEl = card.querySelector('[data-marker="snippetGeoDistance"], [data-marker="item-address"]');
      var dateEl = card.querySelector('[data-marker="snippetSortTime"], [data-marker="item-date"]');
      var deliveryEl = card.querySelector('[data-marker="snippetDeliveryTerms"]');
      var badgeEl = card.querySelector('[data-marker="snippetBadgeBar"]');

      var title = cleanLabel(titleEl ? (titleEl.innerText || titleEl.textContent) : (link.getAttribute('title') || link.innerText || ''));
      var priceText = cleanLabel(priceEl ? (priceEl.innerText || priceEl.getAttribute('content') || '') : '');
      var priceRub = /бесплатно/i.test(priceText) ? 0 : parseRubInt(priceText);

      items.push({
        rank: items.length + 1,
        el: elIdx,
        itemId: itemId,
        title: title.slice(0, 180),
        priceRub: priceRub,
        priceText: priceText,
        oldPriceText: cleanLabel(oldPriceEl ? oldPriceEl.innerText : ''),
        seller: cleanLabel(sellerEl ? sellerEl.innerText : ''),
        location: cleanLabel(geoEl ? geoEl.innerText : ''),
        dateText: cleanLabel(dateEl ? dateEl.innerText : ''),
        deliveryText: cleanLabel(deliveryEl ? deliveryEl.innerText : ''),
        badges: cleanLabel(badgeEl ? badgeEl.innerText : ''),
        url: absUrl
      });
    }

    var h1 = document.querySelector('h1[data-marker="search-title/heading"], h1');
    var geoBtn = document.querySelector('button[data-marker="entry-button/button-geo"]');
    var sortBtn = document.querySelector('button[data-marker="entry-button/button-sort"]');
    var chips = Array.from(document.querySelectorAll('button[data-marker^="catalog-sections("]'))
      .filter(isVisible)
      .slice(0, 20)
      .map(function (b) { return cleanLabel(b.innerText); });

    return JSON.stringify({
      ok: true,
      url: window.location.href || '',
      title: document.title || '',
      heading: cleanLabel(h1 ? h1.innerText : ''),
      geoLabel: cleanLabel(geoBtn ? geoBtn.innerText : ''),
      sortLabel: cleanLabel(sortBtn ? sortBtn.innerText : ''),
      availableChips: chips,
      count: items.length,
      items: items
    });
  }

  function readAvitoItem() {
    var bodyTxt = String((document.body && document.body.innerText) || '');
    var lines = bodyTxt.split('\n').map(function (l) { return cleanLabel(l); }).filter(Boolean);
    var h1 = document.querySelector('h1');
    var title = cleanLabel(h1 ? h1.innerText : '');
    if (!title) {
      title = cleanLabel((document.title || '').split(' купить ')[0]);
    }
    var priceEl = document.querySelector('[data-marker="item-view/item-price"], [itemprop="price"]');
    var priceText = cleanLabel(priceEl ? (priceEl.innerText || priceEl.getAttribute('content') || '') : '');
    if (!priceText) {
      for (var i = 0; i < Math.min(lines.length, 25); i++) {
        if (/^\d[\d\s\u00A0]*₽$/.test(lines[i]) || /^Бесплатно$/i.test(lines[i])) {
          priceText = lines[i];
          break;
        }
      }
    }
    var priceRub = /бесплатно/i.test(priceText) ? 0 : parseRubInt(priceText);
    var reserved = /товар зарезервирован/i.test(bodyTxt);
    var deliveryAvailable = /авито доставк/i.test(bodyTxt);

    var chars = {};
    var descLines = [];
    var mode = '';
    for (var j = 0; j < lines.length; j++) {
      var l = lines[j];
      if (l === 'Характеристики') { mode = 'chars'; continue; }
      if (l === 'Описание') { mode = 'desc'; continue; }
      if (l === 'Спросите у продавца' || l === 'Рекомендации' || l === 'Похожие объявления') { mode = ''; continue; }
      if (mode === 'chars' && l.indexOf(':') !== -1) {
        var idxCol = l.indexOf(':');
        var k = l.slice(0, idxCol).trim();
        var v = l.slice(idxCol + 1).trim();
        if (k && v && k.length < 48) chars[k] = v;
      } else if (mode === 'desc') {
        descLines.push(l);
      }
    }

    var loc = '';
    var locIdx = lines.indexOf('Местоположение');
    if (locIdx !== -1 && lines[locIdx + 1]) loc = lines[locIdx + 1];

    var els = collectElements(40);
    return JSON.stringify({
      ok: true,
      url: window.location.href || '',
      title: title,
      priceRub: priceRub,
      priceText: priceText,
      reserved: reserved,
      deliveryAvailable: deliveryAvailable,
      location: loc,
      characteristics: chars,
      description: descLines.join('\n').slice(0, 4000),
      elements: els.slice(0, 20)
    });
  }

  window.__tubePilotPageReader = {
    readPage: readPage,
    readGoogleResults: readGoogleResults,
    readAvitoSerp: readAvitoSerp,
    readAvitoItem: readAvitoItem,
    executeAction: executeAction
  };
})();
