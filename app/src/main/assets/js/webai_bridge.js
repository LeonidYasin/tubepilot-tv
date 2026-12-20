(function () {
  "use strict";
  if (window.__tubePilotWebAi) return;

  function sleep(ms) {
    return new Promise((r) => setTimeout(r, ms));
  }

  function isVisible(el) {
    if (!el) return false;
    const style = window.getComputedStyle(el);
    if (style.display === "none" || style.visibility === "hidden" || style.opacity === "0") return false;
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  }

  function findInput(provider) {
    for (const sel of provider?.inputSelectors || []) {
      try {
        for (const el of document.querySelectorAll(sel)) {
          if (isVisible(el) && !el.disabled) return el;
        }
      } catch (_) {}
    }
    for (const el of document.querySelectorAll('textarea, div[contenteditable="true"], [role="textbox"]')) {
      if (isVisible(el) && !el.disabled) return el;
    }
    return null;
  }

  function collectAssistantNodes(provider) {
    const picked = [];
    for (const sel of provider?.assistantSelectors || []) {
      try {
        const list = Array.from(document.querySelectorAll(sel));
        if (list.length > 0) {
          for (const n of list) {
            if (!picked.some((ex) => ex === n || ex.contains(n) || n.contains(ex))) {
              picked.push(n);
            }
          }
          if (picked.length > 0) break;
        }
      } catch (_) {}
    }
    return picked;
  }

  function findSendButton(provider, inputEl) {
    for (const sel of provider?.sendSelectors || []) {
      try {
        for (const btn of document.querySelectorAll(sel)) {
          if (!isVisible(btn)) continue;
          if (btn.disabled || btn.getAttribute("aria-disabled") === "true") continue;
          return btn;
        }
      } catch (_) {}
    }
    const container =
      inputEl?.closest("form") ||
      inputEl?.closest('[class*="composer" i]') ||
      inputEl?.closest('[class*="input" i]') ||
      inputEl?.parentElement?.parentElement?.parentElement ||
      document.body;
    const candidates = Array.from(container.querySelectorAll('button, div[role="button"]'));
    const valid = [];
    for (const btn of candidates) {
      if (!isVisible(btn)) continue;
      if (btn.disabled || btn.getAttribute("aria-disabled") === "true") continue;
      const rect = btn.getBoundingClientRect();
      if (rect.width < 16 || rect.width > 140 || rect.height < 16 || rect.height > 140) continue;
      const label = ((btn.textContent || "") + " " + (btn.getAttribute("aria-label") || "")).toLowerCase();
      if (/think|мышл|search|поиск|attach|file|файл|voice|mic/.test(label) || btn.querySelector('input[type="file"]')) {
        continue;
      }
      let score = rect.left + rect.top;
      if (btn.querySelector("svg, path")) score += 400;
      if (/send|отправ|submit/.test(label)) score += 1000;
      valid.push({ btn, score });
    }
    valid.sort((a, b) => b.score - a.score);
    return valid[0]?.btn || null;
  }

  function inlineChildrenToMd(node) {
    let out = "";
    for (const child of node.childNodes || []) {
      out += nodeToMd(child, { inline: true });
    }
    return out;
  }

  function tableToMd(tableEl) {
    const rows = Array.from(tableEl.querySelectorAll("tr"));
    if (rows.length === 0) return "";
    const matrix = rows.map((tr) =>
      Array.from(tr.querySelectorAll("th, td")).map((cell) =>
        inlineChildrenToMd(cell).replace(/\|/g, "\\|").replace(/\s+/g, " ").trim()
      )
    );
    const colCount = Math.max(...matrix.map((r) => r.length), 1);
    const header = matrix[0];
    while (header.length < colCount) header.push("");
    const sep = Array(colCount).fill("---");
    const lines = [`| ${header.join(" | ")} |`, `| ${sep.join(" | ")} |`];
    for (let r = 1; r < matrix.length; r++) {
      const row = matrix[r];
      while (row.length < colCount) row.push("");
      lines.push(`| ${row.join(" | ")} |`);
    }
    return `\n\n${lines.join("\n")}\n\n`;
  }

  function nodeToMd(node, ctx = {}) {
    if (!node) return "";
    if (node.nodeType === 3) {
      return ctx.pre ? node.nodeValue || "" : (node.nodeValue || "").replace(/\s+/g, " ");
    }
    if (node.nodeType !== 1) return "";
    const tag = node.tagName.toLowerCase();
    if (tag === "button" || tag === "svg" || tag === "style" || tag === "script") return "";
    const cls = typeof node.className === "string" ? node.className.toLowerCase() : "";
    if (cls.includes("ds-think") || cls.includes("thinking-content") || node.getAttribute("data-testid") === "thinking") {
      const inner = inlineChildrenToMd(node).trim();
      return inner ? `\n\n<think>\n${inner}\n</think>\n\n` : "";
    }
    if (tag === "br") return "\n";
    if (tag === "hr") return "\n\n---\n\n";
    if (tag === "strong" || tag === "b") {
      const t = inlineChildrenToMd(node).trim();
      return t ? `**${t}**` : "";
    }
    if (tag === "em" || tag === "i") {
      const t = inlineChildrenToMd(node).trim();
      return t ? `*${t}*` : "";
    }
    if (tag === "code") {
      if (node.parentElement && node.parentElement.tagName.toLowerCase() === "pre") return node.textContent || "";
      const t = (node.textContent || "").trim();
      return t ? `\`${t}\`` : "";
    }
    if (tag === "pre") {
      const codeEl = node.querySelector("code");
      const langMatch = (codeEl?.className || "").match(/language-([a-z0-9_-]+)/i);
      const lang = langMatch ? langMatch[1] : "";
      const codeTxt = (codeEl ? codeEl.textContent : node.textContent || "").replace(/\n+$/, "");
      return `\n\n\`\`\`${lang}\n${codeTxt}\n\`\`\`\n\n`;
    }
    if (tag === "a") {
      const href = node.getAttribute("href") || "";
      const label = inlineChildrenToMd(node).trim();
      return href && /^https?:\/\//i.test(href) && label ? `[${label}](${href})` : label;
    }
    if (/^h[1-6]$/.test(tag)) {
      const lvl = Math.min(4, Number(tag[1]));
      const t = inlineChildrenToMd(node).trim();
      return t ? `\n\n${"#".repeat(lvl)} ${t}\n\n` : "";
    }
    if (tag === "blockquote") {
      const inner = inlineChildrenToMd(node).trim();
      if (!inner) return "";
      return `\n\n${inner.split("\n").map((l) => `> ${l.trim()}`).join("\n")}\n\n`;
    }
    if (tag === "ul" || tag === "ol") {
      const items = [];
      let idx = 1;
      for (const child of node.children) {
        if (child.tagName.toLowerCase() !== "li") continue;
        const itemText = inlineChildrenToMd(child).replace(/\n{2,}/g, "\n  ").trim();
        if (!itemText) continue;
        items.push(tag === "ol" ? `${idx}. ${itemText}` : `- ${itemText}`);
        idx += 1;
      }
      return items.length ? `\n\n${items.join("\n")}\n\n` : "";
    }
    if (tag === "table") return tableToMd(node);
    const inner = inlineChildrenToMd(node);
    if (/^(p|div|section|article)$/.test(tag)) {
      const trimmed = inner.trim();
      return trimmed ? `\n\n${trimmed}\n\n` : "";
    }
    return inner;
  }

  function extractMarkdownFromElement(el) {
    if (!el) return "";
    return nodeToMd(el)
      .replace(/[ \t]+\n/g, "\n")
      .replace(/\n{3,}/g, "\n\n")
      .trim();
  }

  function checkReady(provider) {
    const input = findInput(provider);
    const titleLower = (document.title || "").toLowerCase();
    const bodySnippet = (document.body?.innerText || "").slice(0, 1200).toLowerCase();

    if (!input && (titleLower.includes("just a moment") || bodySnippet.includes("verify you are human"))) {
      return {
        ready: false,
        reason: "challenge",
        message: "Во вкладке ИИ открыта проверка (Cloudflare/CAPTCHA). Откройте вкладку ИИ из меню и пройдите её вручную."
      };
    }
    if (!input && (window.location.pathname.includes("login") || window.location.pathname.includes("auth") || /sign in|log in|войти/.test(bodySnippet))) {
      return {
        ready: false,
        reason: "login_required",
        message: `Требуется вход в ${provider?.name || "веб-ИИ"}. Откройте вкладку ИИ из меню и авторизуйтесь.`
      };
    }
    if (!input) {
      return {
        ready: false,
        reason: "no_input",
        message: "Поле ввода не найдено (страница ещё загружается или изменилась вёрстка)."
      };
    }
    const existing = collectAssistantNodes(provider);
    const lastText = existing.length ? extractMarkdownFromElement(existing[existing.length - 1]) : "";
    return { ready: true, assistantCount: existing.length, lastText };
  }

  async function injectAndSubmit(provider, promptText) {
    const input = findInput(provider);
    if (!input) {
      return { ok: false, error: "Поле ввода во вкладке веб-ИИ не найдено." };
    }
    const preNodes = collectAssistantNodes(provider);
    const preCount = preNodes.length;
    const preLastText = preCount > 0 ? extractMarkdownFromElement(preNodes[preCount - 1]) : "";

    input.focus();
    const tag = (input.tagName || "").toLowerCase();
    if (tag === "textarea" || tag === "input") {
      const proto = tag === "textarea" ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      const setter = Object.getOwnPropertyDescriptor(proto, "value")?.set;
      if (setter) setter.call(input, promptText);
      else input.value = promptText;
      input.dispatchEvent(new InputEvent("input", { bubbles: true, inputType: "insertText", data: promptText }));
      input.dispatchEvent(new Event("change", { bubbles: true }));
    } else {
      input.focus();
      try {
        const sel = window.getSelection();
        const range = document.createRange();
        range.selectNodeContents(input);
        sel.removeAllRanges();
        sel.addRange(range);
        if (!document.execCommand("insertText", false, promptText)) {
          input.textContent = promptText;
        }
      } catch (_) {
        input.textContent = promptText;
      }
      input.dispatchEvent(new InputEvent("input", { bubbles: true, inputType: "insertText", data: promptText }));
    }

    await sleep(260);
    const sendBtn = findSendButton(provider, input);
    if (sendBtn) {
      sendBtn.click();
    } else {
      input.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true, cancelable: true }));
      input.dispatchEvent(new KeyboardEvent("keyup", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true, cancelable: true }));
    }

    await sleep(250);
    return { ok: true, preCount, preLastText };
  }

  function readProgress(provider, preCount, preLastText) {
    const nodes = collectAssistantNodes(provider);
    const hasNewNode = nodes.length > preCount;
    const latestNode = nodes.length > 0 ? nodes[nodes.length - 1] : null;
    const latestText = latestNode ? extractMarkdownFromElement(latestNode) : "";
    const textChanged = latestText && latestText !== preLastText;

    let isGenerating = false;
    for (const sel of provider?.stopSelectors || []) {
      try {
        for (const el of document.querySelectorAll(sel)) {
          if (isVisible(el)) { isGenerating = true; break; }
        }
      } catch (_) {}
      if (isGenerating) break;
    }

    return {
      hasResponse: Boolean(hasNewNode || textChanged),
      isGenerating,
      text: hasNewNode || textChanged ? latestText : "",
      count: nodes.length
    };
  }

  function triggerNewChat(provider) {
    for (const sel of provider?.newChatSelectors || []) {
      try {
        for (const el of document.querySelectorAll(sel)) {
          if (isVisible(el)) { el.click(); return true; }
        }
      } catch (_) {}
    }
    return false;
  }

  window.__tubePilotWebAi = {
    checkReady(provider) {
      return JSON.stringify(checkReady(provider));
    },
    injectAndSubmit(requestId, provider, promptText) {
      injectAndSubmit(provider, promptText)
        .then((res) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onWebAiInjectResult(requestId, JSON.stringify(res));
          }
        })
        .catch((err) => {
          if (window.TubePilotNative) {
            window.TubePilotNative.onWebAiInjectResult(
              requestId,
              JSON.stringify({ ok: false, error: String(err && err.message ? err.message : err) })
            );
          }
        });
    },
    readProgress(provider, preCount, preLastText) {
      return JSON.stringify(readProgress(provider, preCount, preLastText));
    },
    triggerNewChat(provider) {
      return JSON.stringify({ clicked: triggerNewChat(provider) });
    }
  };
})();
