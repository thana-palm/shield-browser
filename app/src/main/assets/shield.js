(function() {
  if (window.__shieldLoaded) return;
  window.__shieldLoaded = true;

  const TOKEN = "__SHIELD_SESSION_TOKEN__";
  const HOST = location.hostname || "local";
  const IS_TOP = (window === window.top);
  const MAX_BLOB_BYTES = 300 * 1024 * 1024;
  const CHUNK_BYTES = 1024 * 1024;

  let savedSelectors = [];
  let zapActive = false;
  let selectedEl = null;
  let undoStack = [];
  let debounceTimer = null;
  const activeBlobs = new Set();

  if (typeof URL !== "undefined" && typeof URL.revokeObjectURL === "function") {
    const origRevoke = URL.revokeObjectURL;
    URL.revokeObjectURL = function(u) {
      setTimeout(function() { try { origRevoke.call(URL, u); } catch (e) {} }, 30000);
    };
  }

  function sendBridge(type, data) {
    try {
      if (window.ShieldBridge && typeof window.ShieldBridge.postMessage === "function") {
        window.ShieldBridge.postMessage(JSON.stringify({
          token: TOKEN,
          type: type,
          host: HOST,
          data: data || {}
        }));
      }
    } catch (e) {}
  }

  function notify(msg) {
    sendBridge("STATUS", { msg: msg });
  }

  function onDomReady(fn) {
    if (document.readyState === "loading" || !document.documentElement) {
      document.addEventListener("DOMContentLoaded", fn, { once: true });
    } else {
      fn();
    }
  }

  function applySavedZaps() {
    const root = document.head || document.documentElement;
    if (!root) return;
    let style = document.getElementById("__shield_saved_css");
    if (!savedSelectors.length) {
      if (style) style.remove();
      return;
    }
    if (!style) {
      style = document.createElement("style");
      style.id = "__shield_saved_css";
      root.appendChild(style);
    }
    style.textContent = savedSelectors.join(",") + "{display:none !important;}";
  }

  if (window.ShieldBridge) {
    window.ShieldBridge.onmessage = function(ev) {
      try {
        const msg = JSON.parse(ev.data || "{}");
        if (msg.cmd === "APPLY_ZAPS" && Array.isArray(msg.selectors)) {
          savedSelectors = msg.selectors;
          onDomReady(applySavedZaps);
        }
      } catch (e) {}
    };
    sendBridge("INIT", {});
  }

  function buildSelector(el) {
    if (!el || el === document.body || el === document.documentElement) return null;
    if (el.id && !/^\d/.test(el.id) && typeof CSS !== "undefined" && CSS.escape) {
      return "#" + CSS.escape(el.id);
    }
    if (typeof el.className === "string" && el.className.trim() && typeof CSS !== "undefined" && CSS.escape) {
      const cls = el.className.trim().split(/\s+/).slice(0, 3).map(function(c) { return "." + CSS.escape(c); }).join("");
      if (cls) return el.tagName.toLowerCase() + cls;
    }
    return null;
  }

  function highlight(el) {
    if (selectedEl) selectedEl.style.outline = selectedEl.__oldOutline || "";
    selectedEl = el;
    if (selectedEl) {
      selectedEl.__oldOutline = selectedEl.style.outline || "";
      selectedEl.style.outline = "3px dashed #ff3b30";
    }
  }

  function onZapTap(e) {
    if (!zapActive) return;
    if (e.target && e.target.closest && e.target.closest("#__shield_zap_bar")) return;
    e.preventDefault();
    e.stopPropagation();
    highlight(e.target);
    notify("\u0E40\u0E25\u0E47\u0E07\u0E40\u0E1B\u0E49\u0E32\u0E41\u0E25\u0E49\u0E27 \u0E01\u0E14 [\u0E25\u0E1A\u0E1B\u0E49\u0E32\u0E22] \u0E2B\u0E23\u0E37\u0E2D [\u0E02\u0E22\u0E32\u0E22 +]");
  }

  function renderZapBar() {
    if (!IS_TOP || !document.documentElement) return;
    let bar = document.getElementById("__shield_zap_bar");
    if (bar) bar.remove();
    if (!zapActive) return;
    bar = document.createElement("div");
    bar.id = "__shield_zap_bar";
    bar.style.cssText = "position:fixed;top:8px;left:8px;right:8px;z-index:2147483647;background:#1e1e24;color:#fff;padding:8px;border-radius:10px;display:flex;gap:6px;flex-wrap:wrap;justify-content:center;box-shadow:0 4px 16px rgba(0,0,0,0.6);font:13px sans-serif;";
    function mkBtn(txt, bg, fn) {
      const b = document.createElement("button");
      b.textContent = txt;
      b.style.cssText = "background:" + bg + ";color:#fff;border:0;border-radius:6px;padding:6px 10px;font-weight:bold;";
      b.onclick = function(ev) { ev.preventDefault(); ev.stopPropagation(); fn(); };
      bar.appendChild(b);
    }
    mkBtn("\u0E02\u0E22\u0E32\u0E22 +", "#3a3a48", function() {
      if (selectedEl && selectedEl.parentElement && selectedEl.parentElement !== document.body && selectedEl.parentElement !== document.documentElement) {
        highlight(selectedEl.parentElement);
      }
    });
    mkBtn("\u0E25\u0E1A\u0E1B\u0E49\u0E32\u0E22", "#e53935", function() {
      if (!selectedEl) return;
      const target = selectedEl;
      highlight(null);
      const prevDisplay = target.style.display;
      target.style.setProperty("display", "none", "important");
      const sel = buildSelector(target);
      undoStack.push({ el: target, prev: prevDisplay, sel: sel });
      if (sel && savedSelectors.indexOf(sel) === -1) {
        savedSelectors.push(sel);
        sendBridge("SAVE_ZAPS", { selectors: savedSelectors });
        applySavedZaps();
      }
      notify("\u0E25\u0E1A\u0E1B\u0E49\u0E32\u0E22\u0E23\u0E01\u0E08\u0E2D\u0E41\u0E25\u0E30\u0E1A\u0E31\u0E19\u0E17\u0E36\u0E01\u0E04\u0E48\u0E32\u0E41\u0E25\u0E49\u0E27");
    });
    mkBtn("\u0E22\u0E49\u0E2D\u0E19\u0E01\u0E25\u0E31\u0E1A", "#546e7a", function() {
      const last = undoStack.pop();
      if (!last) return;
      last.el.style.display = last.prev || "";
      if (last.sel) {
        savedSelectors = savedSelectors.filter(function(x) { return x !== last.sel; });
        sendBridge("SAVE_ZAPS", { selectors: savedSelectors });
        applySavedZaps();
      }
      notify("\u0E04\u0E37\u0E19\u0E04\u0E48\u0E32\u0E1B\u0E49\u0E32\u0E22\u0E25\u0E48\u0E32\u0E2A\u0E38\u0E14\u0E41\u0E25\u0E49\u0E27");
    });
    mkBtn("\u0E25\u0E49\u0E32\u0E07\u0E04\u0E48\u0E32\u0E40\u0E27\u0E47\u0E1A\u0E19\u0E35\u0E49", "#6d4c41", function() {
      savedSelectors = [];
      sendBridge("SAVE_ZAPS", { selectors: [] });
      applySavedZaps();
      notify("\u0E25\u0E49\u0E32\u0E07\u0E04\u0E48\u0E32\u0E0B\u0E48\u0E2D\u0E19\u0E02\u0E2D\u0E07\u0E40\u0E27\u0E47\u0E1A\u0E19\u0E35\u0E49\u0E41\u0E25\u0E49\u0E27");
    });
    mkBtn("\u0E40\u0E2A\u0E23\u0E47\u0E08\u0E2A\u0E34\u0E49\u0E19", "#2e7d32", function() {
      toggleZapper(false);
      sendBridge("ZAP_EXIT", {});
    });
    document.documentElement.appendChild(bar);
  }

  function toggleZapper(enable) {
    if (!IS_TOP) return;
    zapActive = !!enable;
    if (!zapActive) highlight(null);
    document.removeEventListener("click", onZapTap, true);
    if (zapActive) document.addEventListener("click", onZapTap, true);
    onDomReady(renderZapBar);
  }

  function readSliceBase64(slice) {
    return new Promise(function(resolve, reject) {
      const reader = new FileReader();
      reader.onloadend = function() {
        const res = String(reader.result || "");
        const idx = res.indexOf(",");
        resolve(idx >= 0 ? res.slice(idx + 1) : res);
      };
      reader.onerror = function() { reject(new Error("read_error")); };
      reader.readAsDataURL(slice);
    });
  }

  function streamBlobToNative(blobUrl, filename) {
    if (!blobUrl || activeBlobs.has(blobUrl)) return;
    activeBlobs.add(blobUrl);
    setTimeout(function() { activeBlobs.delete(blobUrl); }, 10000);

    fetch(blobUrl).then(function(r) { return r.blob(); }).then(async function(blob) {
      if (blob.size > MAX_BLOB_BYTES) {
        notify("\u0E44\u0E1F\u0E25\u0E4C\u0E43\u0E2B\u0E0D\u0E48\u0E40\u0E01\u0E34\u0E19 300MB \u0E22\u0E01\u0E40\u0E25\u0E34\u0E01\u0E40\u0E1E\u0E37\u0E48\u0E2D\u0E01\u0E31\u0E19\u0E41\u0E2D\u0E1B\u0E04\u0E49\u0E32\u0E07");
        return;
      }
      const id = Date.now() + "_" + Math.random().toString(36).slice(2, 7);
      sendBridge("BLOB_START", {
        id: id,
        name: filename || "media_download",
        mime: blob.type || "application/octet-stream",
        size: blob.size
      });
      let offset = 0;
      while (offset < blob.size) {
        const end = Math.min(offset + CHUNK_BYTES, blob.size);
        const b64 = await readSliceBase64(blob.slice(offset, end));
        const pct = Math.min(100, Math.round((end / Math.max(1, blob.size)) * 100));
        sendBridge("BLOB_CHUNK", { id: id, b64: b64, pct: pct });
        offset = end;
      }
      sendBridge("BLOB_END", { id: id });
    }).catch(function() {
      notify("\u0E14\u0E36\u0E07\u0E44\u0E1F\u0E25\u0E4C\u0E0A\u0E31\u0E48\u0E27\u0E04\u0E23\u0E32\u0E27\u0E44\u0E21\u0E48\u0E2A\u0E33\u0E40\u0E23\u0E47\u0E08");
    });
  }

  document.addEventListener("click", function(e) {
    if (zapActive) return;
    const a = e.target && e.target.closest ? e.target.closest('a[href^="blob:"],a[href^="data:"]') : null;
    if (!a) return;
    if (a.href.indexOf("data:") === 0 && !a.hasAttribute("download")) return;
    e.preventDefault();
    e.stopPropagation();
    streamBlobToNative(a.href, a.getAttribute("download") || "media_download");
  }, true);

  function seekLocalVideo(delta) {
    const vids = Array.from(document.querySelectorAll("video"));
    if (!vids.length) return false;
    const v = vids.find(function(x) { return !x.paused && x.readyState > 0; }) || vids[0];
    const target = Math.max(0, (v.currentTime || 0) + delta);
    v.currentTime = isFinite(v.duration) ? Math.min(v.duration, target) : target;
    const m = Math.floor(v.currentTime / 60);
    const s = Math.floor(v.currentTime % 60);
    sendBridge("VIDEO_SEEKED", {
      msg: "\u0E40\u0E25\u0E37\u0E48\u0E2D\u0E19\u0E04\u0E25\u0E34\u0E1B -> " + m + ":" + (s < 10 ? "0" : "") + s
    });
    return true;
  }

  function seekAllFrames(delta) {
    seekLocalVideo(delta);
    document.querySelectorAll("iframe").forEach(function(f) {
      try { f.contentWindow.postMessage({ __shieldInternalSeek: true, delta: delta }, "*"); } catch (e) {}
    });
  }

  window.addEventListener("message", function(ev) {
    if (!ev.data || ev.data.__shieldInternalSeek !== true || typeof ev.data.delta !== "number") return;
    seekAllFrames(ev.data.delta);
  });

  function scanDomOnce() {
    if (document.hidden || !document.documentElement) return;
    document.querySelectorAll('.ytp-ad-skip-button,.ytp-skip-ad-button,.vast-skip-button,[class*="skip-ad"]').forEach(function(b) {
      if (b.offsetParent !== null) {
        b.click();
        notify("\u0E01\u0E14\u0E02\u0E49\u0E32\u0E21\u0E42\u0E06\u0E29\u0E13\u0E32\u0E2D\u0E31\u0E15\u0E42\u0E19\u0E21\u0E31\u0E15\u0E34\u0E41\u0E25\u0E49\u0E27");
      }
    });
    document.querySelectorAll('a[target="_blank"],div[style*="z-index"]').forEach(function(el) {
      if (el.__shieldChecked) return;
      el.__shieldChecked = true;
      const st = getComputedStyle(el);
      if (st.position === "fixed" && parseFloat(st.opacity) < 0.1 && el.offsetWidth > innerWidth * 0.7 && el.offsetHeight > innerHeight * 0.5) {
        el.remove();
        notify("\u0E25\u0E2D\u0E01\u0E41\u0E1C\u0E48\u0E19\u0E43\u0E2A\u0E14\u0E31\u0E01\u0E04\u0E25\u0E34\u0E01\u0E2D\u0E2D\u0E01\u0E41\u0E25\u0E49\u0E27");
      }
    });
  }

  onDomReady(function() {
    applySavedZaps();
    scanDomOnce();
    const obs = new MutationObserver(function() {
      if (document.hidden || debounceTimer) return;
      debounceTimer = setTimeout(function() {
        debounceTimer = null;
        scanDomOnce();
      }, 500);
    });
    obs.observe(document.documentElement, { childList: true, subtree: true });
  });

  window.__shieldCmd = function(tok, cmd, arg1, arg2) {
    if (tok !== TOKEN) return;
    if (cmd === "ZAP") toggleZapper(!!arg1);
    else if (cmd === "SEEK") seekAllFrames(Number(arg1) || 0);
    else if (cmd === "BLOB") streamBlobToNative(String(arg1 || ""), String(arg2 || "media_download"));
  };
})();