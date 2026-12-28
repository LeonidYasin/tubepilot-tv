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

  function isButtonDisabled(btn) {
    if (!btn) return true;
    if (btn.disabled) return true;
    if (btn.getAttribute("aria-disabled") === "true") return true;
    const cls = typeof btn.className === "string" ? btn.className.toLowerCase() : "";
    if (cls.includes("ds-button--disabled") || cls.includes("is-disabled")) return true;
    return false;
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

  function findComposerContainer(inputEl) {
    if (!inputEl) return document.body;
    const direct = inputEl.closest("form") || inputEl.closest('[class*="composer" i]');
    if (direct) return direct;
    let cur = inputEl;
    for (let i = 0; i < 6 && cur.parentElement && cur.parentElement !== document.body; i++) {
      cur = cur.parentElement;
    }
    return cur || document.body;
  }

  function isStopLikeButton(btn) {
    if (!btn) return false;
    if (btn.querySelector(".ds-loading")) return true;
    const aria = ((btn.getAttribute("aria-label") || "") + " " + (btn.getAttribute("title") || "")).toLowerCase();
    return /\bstop\b|стоп|прерв|останов/.test(aria);
  }

  function findSendButton(provider, inputEl, includeDisabled = false) {
    const composer = findComposerContainer(inputEl);
    for (const scope of [composer, document]) {
      for (const sel of provider?.sendSelectors || []) {
        try {
          for (const btn of scope.querySelectorAll(sel)) {
            if (!isVisible(btn)) continue;
            if (isStopLikeButton(btn)) continue;
            if (!includeDisabled && isButtonDisabled(btn)) continue;
            return btn;
          }
        } catch (_) {}
      }
    }
    const candidates = Array.from(composer.querySelectorAll('button, div[role="button"]'));
    const valid = [];
    for (const btn of candidates) {
      if (!isVisible(btn)) continue;
      if (isStopLikeButton(btn)) continue;
      if (!includeDisabled && isButtonDisabled(btn)) continue;
      const rect = btn.getBoundingClientRect();
      if (rect.width < 16 || rect.width > 140 || rect.height < 16 || rect.height > 140) continue;
      const label = ((btn.textContent || "") + " " + (btn.getAttribute("aria-label") || "")).toLowerCase();
      if (/think|мышл|search|поиск|attach|file|файл|voice|mic/.test(label) || btn.querySelector('input[type="file"]')) {
        continue;
      }
      const cls = typeof btn.className === "string" ? btn.className.toLowerCase() : "";
      let score = rect.left + rect.top;
      if (cls.includes("ds-button--primary") || cls.includes("primary")) score += 2000;
      if (btn.querySelector("svg, path")) score += 400;
      if (/send|отправ|submit/.test(label)) score += 1000;
      valid.push({ btn, score });
    }
    valid.sort((a, b) => b.score - a.score);
    return valid[0]?.btn || null;
  }

  function triggerReactClick(el) {
    let curr = el;
    for (let depth = 0; depth < 4 && curr; depth++) {
      try {
        for (const key of Object.keys(curr)) {
          if (key.startsWith("__reactProps$") || key.startsWith("__reactEventHandlers$")) {
            const props = curr[key];
            if (props && typeof props.onClick === "function") {
              props.onClick({
                preventDefault() {},
                stopPropagation() {},
                bubbles: true,
                nativeEvent: { isTrusted: true }
              });
              return true;
            }
          }
        }
      } catch (_) {}
      curr = curr.parentElement;
    }
    return false;
  }

  function clickReliable(btn) {
    if (!btn) return;
    if (triggerReactClick(btn)) return;
    try {
      btn.dispatchEvent(new PointerEvent("pointerdown", { bubbles: true, cancelable: true }));
      btn.dispatchEvent(new MouseEvent("mousedown", { bubbles: true, cancelable: true }));
      btn.dispatchEvent(new PointerEvent("pointerup", { bubbles: true, cancelable: true }));
      btn.dispatchEvent(new MouseEvent("mouseup", { bubbles: true, cancelable: true }));
      btn.click();
    } catch (_) {
      try { btn.click(); } catch (_) {}
    }
  }

  function setPromptValue(input, promptText) {
    input.focus();
    const tag = (input.tagName || "").toLowerCase();
    if (tag === "textarea" || tag === "input") {
      const proto = tag === "textarea" ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      const setter = Object.getOwnPropertyDescriptor(proto, "value")?.set;
      if (setter) {
        setter.call(input, "");
        setter.call(input, promptText);
      } else {
        input.value = promptText;
      }
      input.dispatchEvent(new InputEvent("input", { bubbles: true, inputType: "insertText", data: promptText }));
      input.dispatchEvent(new Event("change", { bubbles: true }));
    } else {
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
  }

  function getInputLength(input) {
    if (!input) return 0;
    const tag = (input.tagName || "").toLowerCase();
    if (tag === "textarea" || tag === "input") return (input.value || "").trim().length;
    return (input.textContent || "").trim().length;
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

  function detectChallengeMessage(provider) {
    const titleLower = (document.title || "").toLowerCase();
    const bodyText = document.body?.innerText || "";
    const bodyHead = bodyText.slice(0, 1200).toLowerCase();
    const bodyTail = bodyText.slice(-900).toLowerCase();
    const frames = document.querySelectorAll("iframe");
    for (let i = 0; i < frames.length; i++) {
      const f = frames[i];
      const src = (f.getAttribute("src") || f.src || "").toLowerCase();
      if (!/hcaptcha\.com|challenges\.cloudflare\.com|recaptcha|arkoselabs|geetest/.test(src)) continue;
      const r = f.getBoundingClientRect();
      const st = window.getComputedStyle(f);
      if (st.display === "none" || st.visibility === "hidden" || parseFloat(st.opacity || "1") < 0.05) continue;
      if (src.includes("frame=challenge") || (r.width > 120 && r.height > 120)) {
        return `${provider?.name || "Веб-ИИ"} запросил проверку «Я человек» (капча hCaptcha / Turnstile). Нажмите «🖱 Пройти проверку» и пройдите её мышью.`;
      }
    }
    if (
      titleLower.includes("just a moment") ||
      /verify you(?:'re| are) human|please verify you're human|подтвердите,?\s*что вы человек|закономерность ряда/.test(bodyHead) ||
      /verify you(?:'re| are) human|please verify you're human|подтвердите,?\s*что вы человек/.test(bodyTail)
    ) {
      return `${provider?.name || "Веб-ИИ"} запросил проверку «Я человек» (капча). Нажмите «🖱 Пройти проверку» и подтвердите вход.`;
    }
    return "";
  }

  function checkReady(provider) {
    const input = findInput(provider);
    const challengeMsg = detectChallengeMessage(provider);
    if (challengeMsg) {
      return {
        ready: false,
        reason: "challenge",
        message: challengeMsg
      };
    }
    const bodySnippet = (document.body?.innerText || "").slice(0, 1200).toLowerCase();
    if (!input && (window.location.pathname.includes("login") || window.location.pathname.includes("auth") || /sign in|log in|войти/.test(bodySnippet))) {
      return {
        ready: false,
        reason: "login_required",
        message: `Требуется вход в ${provider?.name || "веб-ИИ"}. Откройте вкладку ИИ и авторизуйтесь.`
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
    const hasFileInput = !!document.querySelector('input[type="file"]');
    return { ready: true, assistantCount: existing.length, lastText, hasFileInput };
  }

  async function attachTextFile(inputEl, fileName, textContent) {
    const fileInput = document.querySelector('input[type="file"]');
    if (!fileInput) {
      return { ok: false, reason: "no_file_input" };
    }
    try {
      const dt = new DataTransfer();
      const file = new File([textContent], fileName || "transcript.txt", { type: "text/plain;charset=utf-8" });
      dt.items.add(file);
      fileInput.files = dt.files;
      fileInput.dispatchEvent(new Event("input", { bubbles: true }));
      fileInput.dispatchEvent(new Event("change", { bubbles: true }));
      return { ok: true };
    } catch (err) {
      return { ok: false, reason: String(err && err.message ? err.message : err) };
    }
  }

  async function injectAndSubmit(provider, promptText, attachmentName = "", attachmentText = "") {
    const preChallenge = detectChallengeMessage(provider);
    if (preChallenge) {
      return { ok: false, challenge: true, error: preChallenge };
    }
    const input = findInput(provider);
    if (!input) {
      return { ok: false, error: "Поле ввода во вкладке веб-ИИ не найдено." };
    }
    const preNodes = collectAssistantNodes(provider);
    const preCount = preNodes.length;
    const preLastText = preCount > 0 ? extractMarkdownFromElement(preNodes[preCount - 1]) : "";
    const startUrl = window.location.href;

    setPromptValue(input, promptText);
    await sleep(220);

    let attached = false;
    if (attachmentText && attachmentName) {
      const attRes = await attachTextFile(input, attachmentName, attachmentText);
      if (attRes.ok) {
        attached = true;
        // Wait for WebAI to upload & parse the attached .txt file
        await sleep(1600);
        for (let i = 0; i < 18; i++) {
          const compText = (findComposerContainer(input)?.innerText || "").toLowerCase();
          const stillUploading = /uploading|загрузк|обработ|parsing/.test(compText);
          const readyBtn = findSendButton(provider, input, false);
          if (readyBtn && !stillUploading) break;
          await sleep(500);
        }
      }
    }

    const sendBtn = findSendButton(provider, input, false) || findSendButton(provider, input, true);
    if (sendBtn && !isButtonDisabled(sendBtn)) {
      clickReliable(sendBtn);
    } else {
      input.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true, cancelable: true }));
      input.dispatchEvent(new KeyboardEvent("keyup", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true, cancelable: true }));
    }

    for (let w = 0; w < 22; w++) {
      await sleep(300);
      const midChallenge = detectChallengeMessage(provider);
      if (midChallenge) {
        return { ok: false, challenge: true, error: midChallenge };
      }
      if (getInputLength(input) === 0 || window.location.href !== startUrl || collectAssistantNodes(provider).length > preCount) {
        break;
      }
      if (w === 6) {
        const retryBtn = findSendButton(provider, input, false);
        if (retryBtn) {
          clickReliable(retryBtn);
        } else {
          input.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true, cancelable: true }));
        }
      }
    }

    const postChallenge = detectChallengeMessage(provider);
    if (postChallenge) {
      return { ok: false, challenge: true, error: postChallenge };
    }

    const cleared =
      getInputLength(input) === 0 ||
      window.location.href !== startUrl ||
      collectAssistantNodes(provider).length > preCount;
    return { ok: true, preCount, preLastText, attached, cleared };
  }

  function readProgress(provider, preCount, preLastText) {
    const challengeMsg = detectChallengeMessage(provider);
    if (challengeMsg) {
      return {
        hasResponse: false,
        isGenerating: false,
        challenge: true,
        error: challengeMsg,
        count: 0
      };
    }
    const nodes = collectAssistantNodes(provider);
    const hasNewNode = nodes.length > preCount;
    const latestNode = nodes.length > 0 ? nodes[nodes.length - 1] : null;
    const latestText = latestNode ? extractMarkdownFromElement(latestNode) : "";
    const textChanged = Boolean(latestText && latestText !== preLastText);

    let isGenerating = false;
    for (const sel of provider?.stopSelectors || []) {
      try {
        for (const el of document.querySelectorAll(sel)) {
          if (isVisible(el)) { isGenerating = true; break; }
        }
      } catch (_) {}
      if (isGenerating) break;
    }

    // DeepSeek primary circle button turns into Stop (with <rect> or square path) during generation
    if (!isGenerating && provider?.id === "deepseek") {
      try {
        const primary = document.querySelector("div.ds-button--primary.ds-button--filled");
        if (primary && isVisible(primary) && !isButtonDisabled(primary)) {
          const inp = findInput(provider);
          if (inp && getInputLength(inp) === 0 && primary.querySelector("rect, svg")) {
            // When input is empty and primary button is enabled, DeepSeek is actively streaming (stop button)
            isGenerating = true;
          }
        }
      } catch (_) {}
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
          if (isVisible(el)) { clickReliable(el); return true; }
        }
      } catch (_) {}
    }
    return false;
  }

  window.__tubePilotWebAi = {
    checkReady(provider) {
      return JSON.stringify(checkReady(provider));
    },
    injectAndSubmit(requestId, provider, promptText, attachmentName, attachmentText) {
      injectAndSubmit(provider, promptText, attachmentName || "", attachmentText || "")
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
