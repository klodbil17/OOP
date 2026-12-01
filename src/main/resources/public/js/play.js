/* Student page: join, play, reconnect. Protocol: docs/SPEC.md section 4. */
(function () {
  'use strict';
  const { LETTERS, $, el, clear, showView, wsUrl, store, load, createSocket, countdown, tileClass } = window.QC;

  const KEY = 'quiz.player';
  let sock = null;
  let session = null;      // {pin, token} once joined
  let pendingNick = null;  // nickname to send on next socket open (first join)
  let pin = '';
  let stopTimer = null;
  let currentQ = null;     // last question message
  let answered = false;
  let ended = false;       // end / kicked: stop reconnecting
  let toastTimer = null;

  const banner = $('#banner');
  const joinError = $('#join-error');

  /* ---------- helpers ---------- */
  function toast(text) {
    const t = $('#toast');
    t.textContent = text;
    t.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { t.hidden = true; }, 3200);
  }

  function setView(id) {
    if (stopTimer && id !== 'v-question') { stopTimer(); stopTimer = null; }
    document.body.classList.remove('is-correct', 'is-wrong');
    showView(id);
    window.scrollTo(0, 0);
  }

  function closeSocket() {
    if (sock) { sock.close(); sock = null; }
    banner.hidden = true;
  }

  function resetToJoin(message) {
    closeSocket();
    store(KEY, undefined);
    session = null; pendingNick = null; ended = false; currentQ = null;
    joinError.textContent = message || '';
    $('#join-btn').disabled = false;
    setView('v-join');
  }

  /* ---------- socket ---------- */
  function connect() {
    closeSocket();
    ended = false;
    sock = createSocket({
      getUrl: () => wsUrl(`/ws/play/${encodeURIComponent(pin)}`),
      onOpen() {
        banner.hidden = true;
        if (session && session.token) sock.send({ type: 'rejoin', token: session.token });
        else if (pendingNick != null) sock.send({ type: 'join', nickname: pendingNick });
      },
      onMessage: handle,
      onDown(tries) {
        if (ended) return;
        // Before we ever joined there is nothing to hold on to: show an error after a few tries.
        if (!session) {
          if (tries >= 2) resetToJoin('Could not reach the game. Check the PIN and Wi-Fi, then try again.');
          return;
        }
        banner.hidden = false;
        checkGameStillExists();
      }
    });
  }

  let checking = false;
  async function checkGameStillExists() {
    if (checking || !session) return;
    checking = true;
    try {
      const res = await fetch(`/api/games/${encodeURIComponent(session.pin)}`);
      if (res.status === 404) resetToJoin('That game has ended.');
    } catch (e) { /* offline: keep retrying */ }
    checking = false;
  }

  /* ---------- message handling ---------- */
  function handle(msg) {
    switch (msg.type) {
      case 'joined':
        session = { pin, token: msg.token };
        pendingNick = null;
        store(KEY, session);
        $('#lobby-name').textContent = msg.nickname || '';
        // Stay on whatever view the following state message selects; default to lobby.
        if (document.body.dataset.view === 'v-join' || document.body.dataset.view === 'v-connecting') setView('v-lobby');
        break;
      case 'lobby':
        $('#lobby-count').textContent = msg.playerCount != null
          ? `${msg.playerCount} player${msg.playerCount === 1 ? '' : 's'} in the room` : '';
        // only switch views while still waiting; a late lobby broadcast must not interrupt a game
        if (['v-join', 'v-connecting', 'v-lobby'].includes(document.body.dataset.view)) setView('v-lobby');
        break;
      case 'question':
        showQuestion(msg);
        break;
      case 'locked':
        answered = true;
        if (stopTimer) { stopTimer(); stopTimer = null; }
        setView('v-locked');
        break;
      case 'result':
        showResult(msg);
        break;
      case 'end':
        showEnd(msg);
        break;
      case 'kicked':
        ended = true;
        store(KEY, undefined);
        session = null;
        closeSocket();
        setView('v-kicked');
        break;
      case 'error':
        handleError(msg.message || 'Something went wrong.');
        break;
      default: break;
    }
  }

  function handleError(message) {
    const view = document.body.dataset.view;
    if (!session && pendingNick != null) {
      // join was rejected
      pendingNick = null;
      closeSocket();
      joinError.textContent = message;
      $('#join-btn').disabled = false;
      setView('v-join');
    } else if (view === 'v-connecting' || view === 'v-join') {
      // rejoin rejected (stale token / game gone)
      resetToJoin(message);
    } else if (view === 'v-question') {
      toast(message);
      // let the player try again (server rejected the answer)
      answered = false;
      enableAnswers(true);
      $('#q-answers').querySelectorAll('.picked').forEach((b) => b.classList.remove('picked'));
    } else {
      toast(message);
    }
  }

  /* ---------- question ---------- */
  function showQuestion(msg) {
    currentQ = msg;
    answered = false;
    const q = msg.question || {};
    $('#q-count').textContent = `Question ${msg.index + 1} / ${msg.total}`;
    $('#q-text').textContent = q.text || '';
    const box = clear($('#q-answers'));

    if (q.type === 'MCQ') {
      const wrap = el('div', { class: 'tiles' });
      (q.options || []).forEach((opt, i) => {
        wrap.appendChild(el('button', {
          class: `tile ${tileClass(i)}`, type: 'button', dataset: { value: String(i) },
          'aria-label': `${LETTERS[i]}: ${opt}`,
          onclick: (e) => submit(String(i), e.currentTarget)
        }, el('span', { class: 'badge', text: LETTERS[i] }), el('span', { class: 'tile-text', text: opt })));
      });
      box.appendChild(wrap);
    } else if (q.type === 'TF') {
      const wrap = el('div', { class: 'tiles tf' });
      [['true', 'True', 'T', 'tile-d'], ['false', 'False', 'F', 'tile-b']].forEach(([val, label, letter, cls]) => {
        wrap.appendChild(el('button', {
          class: `tile ${cls}`, type: 'button', dataset: { value: val },
          onclick: (e) => submit(val, e.currentTarget)
        }, el('span', { class: 'badge', text: letter }), el('span', { class: 'tile-text', text: label })));
      });
      box.appendChild(wrap);
    } else {
      const input = el('input', {
        class: 'input', id: 'fib-input', type: 'text', maxlength: '200',
        placeholder: 'Type your answer', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false',
        'aria-label': 'Your answer'
      });
      const form = el('form', { class: 'fib-form', novalidate: true },
        input,
        el('button', { class: 'btn block', type: 'submit', text: 'Submit' }));
      form.addEventListener('submit', (e) => {
        e.preventDefault();
        const v = input.value.trim();
        if (!v) { toast('Type an answer first.'); input.focus(); return; }
        submit(v, null);
      });
      box.appendChild(form);
    }

    setView('v-question');
    const total = (q.timeLimit || 20) * 1000;
    const bar = $('#q-bar');
    const fill = $('i', bar);
    const secs = $('#q-secs');
    if (stopTimer) stopTimer();
    stopTimer = countdown(total, msg.remainingMs != null ? msg.remainingMs : total, (left, frac) => {
      fill.style.transform = `scaleX(${frac})`;
      secs.textContent = String(Math.ceil(left / 1000));
      bar.classList.toggle('low', left <= 5000);
      if (left === 0 && !answered) enableAnswers(false);
    });
    if (q.type === 'FIB') { const i = $('#fib-input'); if (i && matchMedia('(hover: hover)').matches) i.focus(); }
  }

  function enableAnswers(on) {
    $('#q-answers').querySelectorAll('button, input').forEach((b) => { b.disabled = !on; });
  }

  function submit(value, button) {
    if (answered || !sock) return;
    if (!sock.send({ type: 'answer', value })) { toast('Not connected. Reconnecting…'); return; }
    enableAnswers(false);
    if (button) button.classList.add('picked');
    answered = true; // optimistic; handleError re-opens if the server rejects; {type:"locked"} switches the view
  }

  /* ---------- result / end ---------- */
  function showResult(m) {
    const ok = !!m.correct;
    const badge = $('#r-badge');
    badge.textContent = ok ? 'Correct!' : 'Not quite';
    badge.className = 'result-badge ' + (ok ? 'ok' : 'no');
    $('#r-points').textContent = `+${m.points || 0}`;
    $('#r-rank').textContent = m.rank != null ? `#${m.rank}` : '-';
    $('#r-score').textContent = String(m.totalScore ?? 0);
    $('#r-streak').textContent = String(m.streak ?? 0);
    $('#r-correct').textContent = m.correctAnswer || '';
    $('#r-correct-box').hidden = !m.correctAnswer;
    setView('v-result');
    document.body.classList.add(ok ? 'is-correct' : 'is-wrong');
  }

  function ordinal(n) {
    const s = ['th', 'st', 'nd', 'rd'], v = n % 100;
    return n + (s[(v - 20) % 10] || s[v] || s[0]);
  }

  function showEnd(m) {
    ended = true;
    store(KEY, undefined);
    $('#e-rank').textContent = m.rank != null ? `You finished ${ordinal(m.rank)}!` : 'Thanks for playing!';
    $('#e-score').textContent = `${m.score ?? 0} pts`;
    $('#e-of').textContent = m.playerCount ? `out of ${m.playerCount} players` : '';
    const list = clear($('#e-top'));
    (m.top || []).slice(0, 3).forEach((p, i) => {
      list.appendChild(el('li', null,
        el('span', { class: 'pos', text: String(i + 1) }),
        el('span', { class: 'nm', text: p.nickname }),
        el('span', { class: 'sc', text: String(p.score) })));
    });
    session = null;
    closeSocket();
    setView('v-end');
  }

  /* ---------- join form ---------- */
  $('#join-form').addEventListener('submit', (e) => {
    e.preventDefault();
    const p = $('#pin').value.replace(/\D/g, '');
    const nick = $('#nick').value.trim();
    if (p.length !== 6) { joinError.textContent = 'Enter the 6-digit PIN shown on the board.'; $('#pin').focus(); return; }
    if (!nick) { joinError.textContent = 'Pick a nickname.'; $('#nick').focus(); return; }
    joinError.textContent = '';
    $('#join-btn').disabled = true;
    pin = p; session = null; pendingNick = nick;
    setView('v-connecting');
    connect();
  });
  $('#pin').addEventListener('input', (e) => { e.target.value = e.target.value.replace(/\D/g, '').slice(0, 6); });
  $('#again-btn').addEventListener('click', () => resetToJoin(''));
  $('#kicked-btn').addEventListener('click', () => resetToJoin(''));

  /* ---------- boot ---------- */
  (function boot() {
    const qs = new URLSearchParams(location.search);
    const urlPin = (qs.get('pin') || '').replace(/\D/g, '').slice(0, 6);
    if (urlPin) $('#pin').value = urlPin;
    const saved = load(KEY);
    if (saved && saved.pin && saved.token && (!urlPin || urlPin === saved.pin)) {
      pin = saved.pin; session = saved;
      setView('v-connecting');
      connect();
    } else {
      setView('v-join');
      if (urlPin) $('#nick').focus();
    }
  })();
})();
