/* Teacher page: quiz picker, lobby, live question, reveal, end. Protocol: docs/SPEC.md section 4. */
(function () {
  'use strict';
  const { LETTERS, $, el, clear, showView, wsUrl, store, load, createSocket, countdown, tileClass } = window.QC;

  const KEY = 'quiz.host';
  let game = null;       // {pin, hostToken, joinUrl}
  let sock = null;
  let stopTimer = null;
  let lastQ = null;      // last question message (kept for the reveal screen)
  let players = [];
  let phase = 'lobby';   // 'lobby' | 'started' | 'ended': lobby messages only switch views while 'lobby'
  let lastAnswered = 0;
  let pendingDelete = null;

  const banner = $('#banner');

  /* ---------- API helper ---------- */
  async function api(path, opts) {
    const res = await fetch(path, opts);
    let body = null;
    const text = await res.text();
    try { body = text ? JSON.parse(text) : null; } catch (e) { body = null; }
    if (!res.ok) {
      const err = new Error((body && body.error) || `Request failed (${res.status})`);
      err.status = res.status;
      throw err;
    }
    return body;
  }

  function setView(id) {
    if (stopTimer && id !== 'v-question') { stopTimer(); stopTimer = null; }
    showView(id);
  }

  /* =========================================================
     Quiz picker
     ========================================================= */
  async function loadQuizzes() {
    setView('v-quizzes');
    $('#picker-error').textContent = '';
    try {
      renderQuizzes(await api('/api/quizzes'));
    } catch (e) {
      clear($('#quiz-grid'));
      $('#picker-error').textContent = e.message;
    }
  }

  function renderQuizzes(list) {
    const grid = clear($('#quiz-grid'));
    $('#quiz-empty').hidden = list.length > 0;
    list.forEach((q) => {
      const n = q.questionCount;
      grid.appendChild(el('article', { class: 'quiz-card' },
        el('h3', { text: q.title }),
        el('div', { class: 'qcount', text: `${n} question${n === 1 ? '' : 's'}` }),
        el('div', { class: 'actions' },
          el('button', { class: 'btn', type: 'button', text: 'Start game', onclick: (ev) => startGame(q, ev.currentTarget) }),
          el('button', { class: 'btn ghost small', type: 'button', text: 'Delete', 'aria-label': `Delete ${q.title}`, onclick: () => askDelete(q) }))));
    });
  }

  async function startGame(q, btn) {
    btn.disabled = true;
    $('#picker-error').textContent = '';
    try {
      const g = await api('/api/games', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ quizId: q.id })
      });
      game = { pin: g.pin, hostToken: g.hostToken, joinUrl: g.joinUrl };
      store(KEY, game);
      players = []; phase = 'lobby';
      openSocket();
      renderLobby({ players: [] });
      setView('v-lobby');
    } catch (e) {
      $('#picker-error').textContent = e.message;
      btn.disabled = false;
    }
  }

  /* ----- import ----- */
  const importPanel = $('#import-panel');
  $('#import-toggle').addEventListener('click', () => {
    importPanel.hidden = !importPanel.hidden;
    if (!importPanel.hidden) $('#import-text').focus();
  });
  $('#import-cancel').addEventListener('click', () => {
    importPanel.hidden = true; $('#import-error').textContent = '';
  });
  $('#import-file').addEventListener('change', async (e) => {
    const f = e.target.files && e.target.files[0];
    if (!f) return;
    try { $('#import-text').value = await f.text(); $('#import-error').textContent = ''; }
    catch (err) { $('#import-error').textContent = 'Could not read that file.'; }
  });
  $('#import-submit').addEventListener('click', async () => {
    const text = $('#import-text').value.trim();
    const errBox = $('#import-error');
    if (!text) { errBox.textContent = 'Choose a file or paste the quiz JSON first.'; return; }
    errBox.textContent = '';
    const btn = $('#import-submit');
    btn.disabled = true;
    try {
      await api('/api/quizzes', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: text });
      $('#import-text').value = ''; $('#import-file').value = '';
      importPanel.hidden = true;
      await loadQuizzes();
    } catch (e) {
      errBox.textContent = e.message;   // server's 400 message, rendered as text
    } finally { btn.disabled = false; }
  });

  /* ----- delete with in-page confirm ----- */
  const confirmBox = $('#confirm');
  let lastFocus = null;
  function askDelete(q) {
    pendingDelete = q;
    lastFocus = document.activeElement;
    $('#confirm-msg').textContent = `"${q.title}" and all its questions will be removed. This cannot be undone.`;
    confirmBox.hidden = false;
    $('#confirm-no').focus();
  }
  function closeConfirm() {
    confirmBox.hidden = true; pendingDelete = null;
    if (lastFocus && lastFocus.focus) lastFocus.focus();
  }
  $('#confirm-no').addEventListener('click', closeConfirm);
  confirmBox.addEventListener('click', (e) => { if (e.target === confirmBox) closeConfirm(); });
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && !confirmBox.hidden) closeConfirm(); });
  $('#confirm-yes').addEventListener('click', async () => {
    const q = pendingDelete;
    if (!q) return;
    closeConfirm();
    try { await api(`/api/quizzes/${q.id}`, { method: 'DELETE' }); }
    catch (e) { $('#picker-error').textContent = e.message; return; }
    loadQuizzes();
  });

  /* =========================================================
     Socket
     ========================================================= */
  function openSocket() {
    closeSocket();
    sock = createSocket({
      getUrl: () => wsUrl(`/ws/host/${encodeURIComponent(game.pin)}?token=${encodeURIComponent(game.hostToken)}`),
      onOpen() { banner.hidden = true; },
      onMessage: handle,
      onDown() {
        banner.hidden = false;
        verifyGame();
      }
    });
  }
  function closeSocket() {
    if (sock) { sock.close(); sock = null; }
    banner.hidden = true;
  }
  let verifying = false;
  async function verifyGame() {
    if (verifying || !game) return;
    verifying = true;
    try {
      const res = await fetch(`/api/games/${encodeURIComponent(game.pin)}`);
      if (res.status === 404) leaveGame();
    } catch (e) { /* server unreachable: keep retrying */ }
    verifying = false;
  }
  function leaveGame() {
    closeSocket();
    store(KEY, undefined);
    game = null; lastQ = null; players = []; phase = 'lobby';
    loadQuizzes();
  }

  function send(obj) { if (sock) sock.send(obj); }

  function handle(m) {
    switch (m.type) {
      case 'lobby':
        if (m.pin) game.pin = m.pin;
        if (m.joinUrl) game.joinUrl = m.joinUrl;
        store(KEY, game);
        if (phase === 'lobby') { renderLobby(m); setView('v-lobby'); }
        else if (phase === 'started') {
          players = m.players || [];
          if (document.body.dataset.view === 'v-question') renderProgress({ answered: lastAnswered, playerCount: players.length });
        }
        break;
      case 'question': phase = 'started'; renderQuestion(m); break;
      case 'progress': renderProgress(m); break;
      case 'reveal': phase = 'started'; renderReveal(m); break;
      case 'end': phase = 'ended'; renderEnd(m); break;
      case 'error':
        // Typically: bad token / game gone after a restart.
        if (document.body.dataset.view === 'v-lobby' || !lastQ) {
          verifyGame();
        }
        $('#picker-error').textContent = m.message || '';
        break;
      default: break;
    }
  }

  /* =========================================================
     Lobby
     ========================================================= */
  function qrSrc(text) { return `/api/qr?text=${encodeURIComponent(text)}`; }

  function renderLobby(m) {
    $('#l-pin').textContent = game.pin;
    $('#l-url').textContent = 'Join at ' + (game.joinUrl || '').replace(/^https?:\/\//, '').replace(/\/?\?pin=.*/, '');
    const qr = $('#l-qr');
    const want = qrSrc(game.joinUrl || '');
    if (qr.getAttribute('src') !== want) qr.setAttribute('src', want);

    players = m.players || [];
    $('#l-count').textContent = String(players.length);
    $('#l-empty').hidden = players.length > 0;
    const box = clear($('#l-players'));
    players.forEach((p, i) => {
      box.appendChild(el('span', { class: `chip ${tileClass(i)}${p.connected === false ? ' off' : ''}` },
        el('span', { class: 'nm', text: p.nickname }),
        el('button', { class: 'kick', type: 'button', 'aria-label': `Remove ${p.nickname}`, title: 'Remove', text: '×',
          onclick: () => send({ type: 'kick', playerId: p.id }) })));
    });
    $('#start-btn').disabled = players.length < 1;
  }

  $('#start-btn').addEventListener('click', () => { $('#start-btn').disabled = true; send({ type: 'start' }); });
  $('#lobby-cancel').addEventListener('click', () => { send({ type: 'end' }); leaveGame(); });

  /* =========================================================
     Question
     ========================================================= */
  function renderQuestion(m) {
    lastQ = m;
    const q = m.question || {};
    const total = (q.timeLimit || 20) * 1000;

    $('#m-pin').textContent = game ? game.pin : '';
    $('#m-url').textContent = game && game.joinUrl ? game.joinUrl.replace(/^https?:\/\//, '').replace(/\?pin=.*/, '') : '';
    if (game && game.joinUrl) $('#m-qr').setAttribute('src', qrSrc(game.joinUrl));
    $('#h-qcount').textContent = `Question ${m.index + 1} / ${m.total}`;
    $('#h-meta').textContent = `${typeLabel(q.type)}  •  ${q.points} pts`;
    $('#h-text').textContent = q.text || '';

    const box = clear($('#h-answers'));
    if (q.type === 'MCQ') {
      const wrap = el('div', { class: 'tiles' });
      (q.options || []).forEach((o, i) => wrap.appendChild(
        el('div', { class: `tile ${tileClass(i)}` }, el('span', { class: 'badge', text: LETTERS[i] }), el('span', { class: 'tile-text', text: o }))));
      box.appendChild(wrap);
    } else if (q.type === 'TF') {
      const wrap = el('div', { class: 'tiles' });
      wrap.appendChild(el('div', { class: 'tile tile-d' }, el('span', { class: 'badge', text: 'T' }), el('span', { class: 'tile-text', text: 'True' })));
      wrap.appendChild(el('div', { class: 'tile tile-b' }, el('span', { class: 'badge', text: 'F' }), el('span', { class: 'tile-text', text: 'False' })));
      box.appendChild(wrap);
    } else {
      box.appendChild(el('div', { class: 'fib-hint', text: 'Type your answer on your phone' }));
    }

    renderProgress({ answered: m.answered || 0, playerCount: m.playerCount || 0 });
    $('#skip-btn').disabled = false;
    setView('v-question');

    const timer = $('#h-timer');
    const secs = $('#h-secs');
    if (stopTimer) stopTimer();
    stopTimer = countdown(total, m.remainingMs != null ? m.remainingMs : total, (left, frac) => {
      timer.style.setProperty('--p', frac.toFixed(4));
      secs.textContent = String(Math.ceil(left / 1000));
      timer.classList.toggle('low', left > 0 && left <= 5000);
    });
  }

  function typeLabel(t) {
    return t === 'MCQ' ? 'Multiple choice' : t === 'TF' ? 'True or false' : 'Fill in the blank';
  }

  function renderProgress(m) {
    lastAnswered = m.answered;
    const a = $('#h-answered');
    clear(a);
    a.appendChild(el('b', { text: `${m.answered} / ${m.playerCount}` }));
    a.appendChild(document.createTextNode('answered'));
  }

  $('#skip-btn').addEventListener('click', () => { $('#skip-btn').disabled = true; send({ type: 'reveal' }); });

  /* =========================================================
     Reveal
     ========================================================= */
  function renderReveal(m) {
    const q = (lastQ && lastQ.question) || {};
    $('#r-qcount').textContent = lastQ ? `Question ${lastQ.index + 1} / ${lastQ.total}` : '';
    $('#r-text').textContent = q.text || '';
    $('#r-correct').textContent = m.correctAnswer || '';

    const labels = m.labels || [];
    const counts = m.counts || [];
    const max = Math.max(1, ...counts);
    const chart = clear($('#r-chart'));
    const isMcq = q.type === 'MCQ';
    labels.forEach((label, i) => {
      const c = counts[i] || 0;
      let cls = tileClass(i);
      let badge = LETTERS[i];
      if (q.type === 'TF') { cls = i === 0 ? 'tile-d' : 'tile-b'; badge = i === 0 ? 'T' : 'F'; }
      else if (!isMcq) { cls = i === 0 ? 'tile-d' : 'tile-b'; badge = i === 0 ? '✓' : '✗'; }
      chart.appendChild(el('div', { class: `bar-col ${cls}${i === m.correctBucket ? ' correct' : ''}` },
        el('div', { class: 'bar-area', style: `--h:${Math.round((c / max) * 82)}%` },
          el('div', { class: 'bar-count', text: String(c) }),
          el('div', { class: 'bar', style: `animation-delay:${i * 0.08}s` })),
        el('div', { class: 'bar-name' }, el('span', { class: 'badge', text: badge }), el('span', { text: label }))));
    });

    const board = clear($('#r-board'));
    (m.leaderboard || []).slice(0, 5).forEach((p, i) => {
      board.appendChild(el('li', null,
        el('span', { class: 'pos', text: String(i + 1) }),
        el('span', { class: 'nm', text: p.nickname }),
        p.streak >= 2 ? el('span', { class: 'streak', text: `streak ×${p.streak}` }) : null,
        el('span', { class: 'sc', text: String(p.score) })));
    });

    const last = lastQ && lastQ.index + 1 >= lastQ.total;
    const next = $('#next-btn');
    next.textContent = last ? 'Final results' : 'Next question';
    next.disabled = false;
    setView('v-reveal');
  }

  $('#next-btn').addEventListener('click', () => { $('#next-btn').disabled = true; send({ type: 'next' }); });

  /* =========================================================
     End
     ========================================================= */
  function renderEnd(m) {
    const lb = m.leaderboard || [];
    const pod = clear($('#e-podium'));
    lb.slice(0, 3).forEach((p, i) => {
      pod.appendChild(el('div', { class: `pod p${i + 1}` },
        el('div', { class: 'who', text: p.nickname }),
        el('div', { class: 'pts', text: `${p.score} pts` }),
        el('div', { class: 'block', text: String(i + 1) })));
    });
    const board = clear($('#e-board'));
    lb.forEach((p, i) => {
      board.appendChild(el('li', { class: i === 0 ? 'gold' : null },
        el('span', { class: 'pos', text: String(p.rank ?? i + 1) }),
        el('span', { class: 'nm', text: p.nickname }),
        el('span', { class: 'sc', text: String(p.score) })));
    });
    $('#csv-link').setAttribute('href', m.csvUrl || (game ? `/api/games/${game.pin}/results.csv` : '#'));
    setView('v-end');
  }

  $('#back-btn').addEventListener('click', leaveGame);

  /* =========================================================
     Boot
     ========================================================= */
  (async function boot() {
    const saved = load(KEY);
    if (saved && saved.pin && saved.hostToken) {
      try {
        const res = await fetch(`/api/games/${encodeURIComponent(saved.pin)}`);
        if (res.ok) {
          game = saved;
          showView('none');   // hide everything until the server sends the current state
          openSocket();
          return;
        }
      } catch (e) { /* fall through to picker */ }
      store(KEY, undefined);
    }
    loadQuizzes();
  })();
})();
