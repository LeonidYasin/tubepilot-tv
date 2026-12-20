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
      el.dispatchEvent(new Event('input', { bubbles: true }));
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
    return null;
  }

  function executeAction(action) {
    try {
      var op = String((action && action.op) || '').toLowerCase();
      if (op === 'scroll') {
        var dir = String(action.dir || 'down').toLowerCase();
        var dy = dir === 'up' ? -Math.round(window.innerHeight * 0.75) : Math.round(window.innerHeight * 0.75);
        window.scrollBy({ top: dy, behavior: 'smooth' });
        return JSON.stringify({ ok: true, op: op, detail: 'scroll ' + dir });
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
      if (!target) {
        return JSON.stringify({ ok: false, op: op, error: 'Элемент #' + (action.el || '?') + ' не найден на странице' });
      }
      target.scrollIntoView({ behavior: 'auto', block: 'center' });
      if (op === 'click') {
        target.click();
        return JSON.stringify({ ok: true, op: op, detail: 'click #' + (action.el || '') });
      }
      if (op === 'type') {
        var okType = setNativeValue(target, String(action.text || ''));
        if (action.submit) {
          target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
          target.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
        }
        return JSON.stringify({ ok: okType, op: op, detail: 'type #' + (action.el || '') });
      }
      return JSON.stringify({ ok: false, op: op, error: 'Неизвестная операция: ' + op });
    } catch (e) {
      return JSON.stringify({ ok: false, error: String(e) });
    }
  }

  window.__tubePilotPageReader = {
    readPage: readPage,
    executeAction: executeAction
  };
})();
