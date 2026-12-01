/* Shared helpers for index.html and host.html. Vanilla ES2020, no dependencies. */
(function (global) {
  'use strict';

  const LETTERS = 'ABCDEF';

  const $ = (sel, root) => (root || document).querySelector(sel);
  const $$ = (sel, root) => Array.from((root || document).querySelectorAll(sel));

  /** Create an element; children are added with textContent / appendChild only (never innerHTML). */
  function el(tag, props, ...kids) {
    const node = document.createElement(tag);
    if (props) {
      for (const [k, v] of Object.entries(props)) {
        if (v == null || v === false) continue;
        if (k === 'class') node.className = v;
        else if (k === 'text') node.textContent = v;
        else if (k === 'dataset') Object.assign(node.dataset, v);
        else if (k.startsWith('on') && typeof v === 'function') node.addEventListener(k.slice(2), v);
        else node.setAttribute(k, v === true ? '' : v);
      }
    }
    for (const kid of kids.flat()) {
      if (kid == null || kid === false) continue;
      node.appendChild(typeof kid === 'string' ? document.createTextNode(kid) : kid);
    }
    return node;
  }

  function clear(node) {
    while (node.firstChild) node.removeChild(node.firstChild);
    return node;
  }

  /** Show exactly one .view (by id) inside root; hide the others. */
  function showView(id, root) {
    $$('.view', root || document).forEach((v) => { v.hidden = v.id !== id; });
    document.body.dataset.view = id;
  }

  function wsUrl(path) {
    return `${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}${path}`;
  }

  function store(key, value) {
    try {
      if (value === undefined) sessionStorage.removeItem(key);
      else sessionStorage.setItem(key, JSON.stringify(value));
    } catch (e) { /* storage may be blocked */ }
  }
  function load(key) {
    try { return JSON.parse(sessionStorage.getItem(key)); } catch (e) { return null; }
  }

  /**
   * WebSocket with automatic reconnect (exponential backoff, 0.7s .. 8s).
   * handlers: getUrl(), onOpen(), onMessage(obj), onDown()
   */
  function createSocket(h) {
    let ws = null;
    let tries = 0;
    let timer = null;
    let closed = false;

    function open() {
      if (closed) return;
      let url;
      try { url = h.getUrl(); } catch (e) { return; }
      const sock = new WebSocket(url);
      ws = sock;
      sock.onopen = () => { tries = 0; if (h.onOpen) h.onOpen(); };
      sock.onmessage = (ev) => {
        let msg;
        try { msg = JSON.parse(ev.data); } catch (e) { return; }
        if (msg && typeof msg === 'object' && h.onMessage) h.onMessage(msg);
      };
      sock.onerror = () => { /* onclose follows */ };
      sock.onclose = () => {
        if (ws !== sock || closed) return;
        if (h.onDown) h.onDown(tries);
        const delay = Math.min(8000, 700 * Math.pow(2, tries++));
        timer = setTimeout(open, delay);
      };
    }

    open();
    return {
      send(obj) {
        if (ws && ws.readyState === WebSocket.OPEN) { ws.send(JSON.stringify(obj)); return true; }
        return false;
      },
      get isOpen() { return !!ws && ws.readyState === WebSocket.OPEN; },
      close() {
        closed = true;
        clearTimeout(timer);
        if (ws) { try { ws.close(); } catch (e) { /* ignore */ } }
      }
    };
  }

  /**
   * Display-only countdown. Deadline = now + remainingMs. onTick(remainingMs, fraction 0..1).
   * Returns a stop() function.
   */
  function countdown(totalMs, remainingMs, onTick) {
    const deadline = Date.now() + remainingMs;
    let raf = 0;
    let stopped = false;
    function frame() {
      if (stopped) return;
      const left = Math.max(0, deadline - Date.now());
      onTick(left, totalMs > 0 ? Math.min(1, left / totalMs) : 0);
      if (left > 0) raf = setTimeout(frame, 100);
    }
    frame();
    return function stop() { stopped = true; clearTimeout(raf); };
  }

  /** Tile colour class for option index (letters A-F). */
  function tileClass(i) { return 'tile-' + 'abcdef'[i % 6]; }

  global.QC = { LETTERS, $, $$, el, clear, showView, wsUrl, store, load, createSocket, countdown, tileClass };
})(window);
