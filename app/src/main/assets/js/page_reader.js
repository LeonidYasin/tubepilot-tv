(function () {
  if (window.__tubePilotPageReader) return;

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
      'a[href], button, input, textarea, select, [role="button"], [role="link"], [role="tab"], [contenteditable="true"]'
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
      if (!text && tag !== 'input' && tag !== 'textarea') continue;
      var selector = buildSelector(el, idx);
      var href = (tag === 'a' ? (el.getAttribute('href') || '') : '').slice(0, 140);
      out.push({
        el: idx,
        tag: tag,
        type: type,
        text: text.slice(0, 110),
        href: href,
        selector: selector
      });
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
      return '[' + it.el + '] (' + kind + ') ' + (it.text || '<без подписи>') + extra;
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
    if (action.el) {
      var byAttr = document.querySelector('[data-tp-el="' + action.el + '"]');
      if (byAttr) return byAttr;
    }
    if (action.selector) {
      try {
        var bySel = document.querySelector(action.selector);
        if (bySel) return bySel;
      } catch (_) {}
    }
    if (action.text) {
      var needle = String(action.text).trim().toLowerCase();
      if (needle) {
        var nodes = Array.from(document.querySelectorAll(
          'a[href], button, [role="button"], [role="link"], [role="tab"], input[type="submit"], input[type="button"], [role="menuitem"]'
        ));
        var hit = nodes.find(function (n) {
          if (!isVisible(n)) return false;
          var label = cleanLabel(n.innerText || n.value || n.getAttribute('aria-label') || n.getAttribute('title') || '').toLowerCase();
          return label.indexOf(needle) !== -1;
        });
        if (hit) return hit;
      }
    }
    return null;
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
      target.scrollIntoView({ behavior: 'auto', block: 'center' });
      if (op === 'click') {
        target.click();
        return JSON.stringify({
          ok: true,
          op: op,
          text: cleanLabel(target.innerText || target.getAttribute('aria-label') || '').slice(0, 80),
          detail: 'click ' + (action.el || action.selector || action.text || '')
        });
      }
      if (op === 'type') {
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

  window.__tubePilotPageReader = {
    readPage: readPage,
    readGoogleResults: readGoogleResults,
    executeAction: executeAction
  };
})();
