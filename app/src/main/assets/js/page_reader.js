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

  window.__tubePilotPageReader = {
    readPage: readPage,
    executeAction: executeAction
  };
})();
