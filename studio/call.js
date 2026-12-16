/* 16 дек: голосовые звонки в «Друзьях» (тест).
   - Звонить можно только другу, второй человек сам нажимает «Ответить». Микрофон спрашиваем только когда звонишь или отвечаешь.
   - Звук идёт через сервер YOMPIX (server/call.js), а не напрямую: собеседник не видит твой IP.
   - Звук шифруется здесь, на устройстве: ключ из ключей переписки + случайные числа обеих сторон, новый на каждый звонок.
     Сервер пересылает зашифрованные кусочки и не может их прослушать. Записи нет.
   - Голос: Opus 16 кбит/с, моно, кадры по 60 мс, тишина почти не передаётся. Нужен браузер с WebCodecs (свежий Chrome, Edge, Safari, Firefox). */
(function () {
  const Y = window.YOMP; if (!Y) return;
  const t = (k) => Y.t(k) || k, esc = Y.esc;
  const can = () => !!(window.AudioEncoder && window.AudioDecoder && window.AudioWorkletNode && window.EncodedAudioChunk && navigator.mediaDevices && navigator.mediaDevices.getUserMedia && window.WebSocket && window.crypto && crypto.subtle && window.YCrypt && YCrypt.callKey);
  const X = () => (window.YSocial && window.YSocial.callCtx ? window.YSocial.callCtx() : null);
  const rnd = () => { const b = crypto.getRandomValues(new Uint8Array(16)); return btoa(String.fromCharCode(...b)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); };
  const base = () => (typeof SUPPORT !== 'undefined' && SUPPORT.api ? SUPPORT.api.replace(/^http/, 'ws').replace(/\/api\/site\/?$/, '') : '');
  const C = { ws: null, opening: false, fails: 0, hiddenAt: 0, call: null, pingT: 0, media: null, subs: [] };   // media — чей сейчас звук (звонок или «Эхо»)

  // ---------- связь с сервером (чтобы входящий звонок дошёл сразу) ----------
  async function connect() {
    if (C.ws || C.opening || !can() || !base()) return false;
    const x = X(); if (!x || !x.ready) return false;
    C.opening = true;
    try {
      const j = await Y.api('s/call/ticket', 'POST', {});
      if (!j || !j.ok) { C.fails++; return false; }
      const ws = new WebSocket(base() + j.path + '?t=' + encodeURIComponent(j.t));
      ws.binaryType = 'arraybuffer';
      await new Promise((res, rej) => { ws.onopen = res; ws.onerror = rej; setTimeout(rej, 10000); });
      C.ws = ws; C.fails = 0;
      ws.onmessage = (e) => (typeof e.data === 'string' ? onJson(e.data) : onFrame(e.data));
      ws.onclose = () => { if (C.ws === ws) C.ws = null; clearInterval(C.pingT); if (C.call) finish('lost', true); emit({ t: 'e_lost' }); };
      clearInterval(C.pingT); C.pingT = setInterval(() => send({ t: 'ping' }), 25000);
      return true;
    } catch (e) { C.fails++; return false; } finally { C.opening = false; }
  }
  const send = (o) => { try { if (C.ws && C.ws.readyState === 1) C.ws.send(JSON.stringify(o)); } catch (e) {} };
  setInterval(() => {
    if (document.hidden) {   // вкладка скрыта больше 3 минут и звонка нет — отключаемся, чтобы не держать сервер
      if (!C.hiddenAt) C.hiddenAt = Date.now();
      if (C.ws && !C.call && !C.media && Date.now() - C.hiddenAt > 180000) { const w = C.ws; C.ws = null; try { w.close(); } catch (e) {} }
      return;
    }
    C.hiddenAt = 0;
    if (!C.ws && C.fails < 6) connect();
  }, 10000);
  document.addEventListener('visibilitychange', () => { if (!document.hidden) { C.hiddenAt = 0; C.fails = Math.min(C.fails, 3); connect(); } });
  setTimeout(connect, 3000);

  // ---------- окошко звонка (поверх любой страницы сайта) ----------
  let box = null, timerT = 0;
  function panel(html) {
    if (!box) { box = document.createElement('div'); box.className = 'yc-box pxc'; box.setAttribute('role', 'dialog'); box.setAttribute('aria-live', 'polite'); document.body.appendChild(box); box.addEventListener('click', onClick); }
    box.innerHTML = html; box.hidden = false;
  }
  const hide = () => { if (box) { box.hidden = true; box.innerHTML = ''; } clearInterval(timerT); };
  const who = (u) => esc((u && u.nick) || '…');
  const testTag = () => '<small class="yc-test">' + esc(t('c_test')) + '</small>';
  function drawOut() { panel('<b>📞 ' + esc(t('c_calling')).replace('%n', who(C.call.peer)) + '</b> ' + testTag() + '<div class="yc-row"><button class="btn btn-o" data-yc="end">' + esc(t('c_cancel')) + '</button></div>'); }
  function drawIn() { panel('<b>📞 ' + esc(t('c_ring')).replace('%n', who(C.call.peer)) + '</b> ' + testTag() + '<p class="yc-small">' + esc(t('c_how')) + '</p><div class="yc-row"><button class="btn btn-w" data-yc="answer">' + esc(t('c_answer')) + '</button><button class="btn btn-o" data-yc="end">' + esc(t('c_decline')) + '</button></div>'); }
  function drawLive() {
    const c = C.call; if (!c) return;
    const left = () => { const s = Math.max(0, Math.round((Date.now() - c.liveAt) / 1000)); return String(Math.floor(s / 60)).padStart(2, '0') + ':' + String(s % 60).padStart(2, '0'); };
    panel('<b>🔊 ' + who(c.peer) + '</b> <span class="yc-time" id="yctime">' + left() + '</span> ' + testTag() + '<p class="yc-small">🔒 ' + esc(t('c_live')) + '</p>' +
      '<div class="yc-row"><button class="btn btn-o" data-yc="mute">' + esc(c.muted ? t('c_unmute') : t('c_mute')) + '</button><button class="btn btn-w yc-red" data-yc="end">' + esc(t('c_end')) + '</button></div>');
    clearInterval(timerT); timerT = setInterval(() => { const el = document.getElementById('yctime'); if (el) el.textContent = left(); }, 1000);
  }
  async function onClick(e) {
    const b = e.target.closest('[data-yc]'); if (!b || !C.call) return;
    const a = b.dataset.yc;
    if (a === 'end') { send({ t: 'end', id: C.call.id }); return finish('', true); }
    if (a === 'mute') { C.call.muted = !C.call.muted; if (C.call.stream) C.call.stream.getAudioTracks().forEach((tr) => { tr.enabled = !C.call.muted; }); return drawLive(); }
    if (a === 'answer') {
      b.disabled = true;
      const c = C.call;
      if (!(await mic(c))) { send({ t: 'end', id: c.id }); return finish('', true); }
      if (C.call !== c) return stopAll(c);
      c.mine = rnd(); send({ t: 'accept', id: c.id, n: c.mine });
      panel('<b>📞 ' + who(c.peer) + '</b> ' + testTag() + '<p class="yc-small">…</p>');
    }
  }
  let ringT = 0;
  function ringTone(on) {   // короткий сигнал, пока звонят (браузер может не дать звук без нажатия — тогда только окошко и вибрация)
    clearInterval(ringT); if (!on) return;
    const beep = () => { try { if (navigator.vibrate) navigator.vibrate(200); const ac = C.toneAc || (C.toneAc = new AudioContext()); const o = ac.createOscillator(), g = ac.createGain(); o.frequency.value = 520; g.gain.value = 0.06; o.connect(g); g.connect(ac.destination); o.start(); o.stop(ac.currentTime + 0.35); } catch (e) {} };
    beep(); ringT = setInterval(beep, 2000);
  }

  // ---------- звонок ----------
  async function mic(c) {
    try {
      c.stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true, channelCount: 1 } });
      return true;
    } catch (e) { Y.note(t('c_nomic')); return false; }
  }
  async function start(u) {
    if (!can()) return Y.note(t('c_nobrowser'));
    if (C.call || C.media) return Y.note(t('c_f_busy_me'));
    const x = X(); if (!x || !x.ready || !u || !u.id || !u.pk) return Y.note(t('e_net'));
    if (!x.keyOk(u)) return Y.note(t('c_key'));
    if (!C.ws && !(await connect())) return Y.note(t('e_net'));
    const c = C.call = { peer: u, id: '', role: 1, mine: rnd(), state: 'out' };
    drawOut();
    if (!(await mic(c))) { C.call = null; return hide(); }
    if (C.call !== c) return stopAll(c);
    c.sent = true; send({ t: 'call', to: u.id, n: c.mine });
  }
  async function onJson(raw) {
    let m; try { m = JSON.parse(raw); } catch (e) { return; }
    if (typeof m.t === 'string' && m.t.indexOf('e_') === 0) return emit(m);   // «Эхо» (echo.js)
    const c = C.call;
    if (m.t === 'ringing') {
      if (c && c.role === 1 && !c.id) c.id = m.id;
      else if (C.cancelNext) send({ t: 'end', id: m.id });   // отменили раньше, чем сервер выдал номер звонка
      C.cancelNext = false; return;
    }
    if (m.t === 'fail') { if (c && c.role === 1 && !c.id) { Y.note(t('c_f_' + m.why) || t('e_net')); finish('', true); } return; }
    if (m.t === 'ring') {
      if (c || C.media) return;   // уже разговариваем — сервер сам скажет звонящему «занято» в следующий раз
      const x = X(); if (!x || !x.ready) return;
      C.call = { peer: m.from, id: m.id, role: 2, theirs: m.n, state: 'in' };
      drawIn(); ringTone(true);
      const u = await x.peer(m.from.id);   // ключ звонящего — тот же, что в переписке; сменился — не отвечаем вслепую
      if (C.call && C.call.id === m.id) { if (!u || !u.pk || !x.keyOk(u)) { send({ t: 'end', id: m.id }); finish('', true); return Y.note(t('c_key')); } C.call.peer = u; }
      return;
    }
    if (!c || m.id !== c.id) return;
    if (m.t === 'live') {
      ringTone(false);
      if (c.role === 1) c.theirs = m.n;
      c.liveAt = Date.now(); c.state = 'live';
      try { c.key = await YCrypt.callKey(X().jwk, c.peer.pk, c.role === 1 ? c.mine : c.theirs, c.role === 1 ? c.theirs : c.mine); await audio(c); } catch (e) { send({ t: 'end', id: c.id }); Y.note(t('c_nobrowser')); return finish('', true); }
      return drawLive();
    }
    if (m.t === 'end') {
      if (m.why === 'elsewhere') return finish('', true);
      if (m.why === 'cancel' || m.why === 'noanswer') return finish(c.role === 2 ? 'missed' : 'noanswer');
      return finish(m.why);
    }
  }
  function stopAll(c) {
    if (C.media === c) C.media = null;
    try { if (c.stream) c.stream.getTracks().forEach((tr) => tr.stop()); } catch (e) {}
    try { if (c.enc && c.enc.state !== 'closed') c.enc.close(); } catch (e) {}
    try { if (c.dec && c.dec.state !== 'closed') c.dec.close(); } catch (e) {}
    try { if (c.ac) c.ac.close(); } catch (e) {}
    c.key = null;
  }
  function finish(why, quiet) {
    const c = C.call; C.call = null; ringTone(false); hide();
    if (c) { stopAll(c); if (c.role === 1 && c.sent && !c.id) C.cancelNext = true; }
    if (!quiet && why) Y.note((t('c_e_' + why) || t('c_e_hangup')).replace('%n', c && c.peer ? c.peer.nick || '' : ''));
  }

  // ---------- звук: микрофон → Opus → шифр → сервер → шифр → Opus → динамик ----------
  async function audio(c) {   // c.key, c.role (1 или 2), c.stream уже есть
    C.media = c;
    c.ctr = 0; c.rctr = -1; c.rts = 0;
    const ac = c.ac = new AudioContext({ sampleRate: 48000, latencyHint: 'interactive' });
    if (ac.state === 'suspended') try { await ac.resume(); } catch (e) {}
    await ac.audioWorklet.addModule('call-worklet.js?v=1');
    const rate = ac.sampleRate;
    const full = { codec: 'opus', sampleRate: rate, numberOfChannels: 1, bitrate: 16000, opus: { frameDuration: 60000, complexity: 5, usedtx: true, signal: 'voice', application: 'voip' } };
    const lite = { codec: 'opus', sampleRate: rate, numberOfChannels: 1, bitrate: 16000 };
    const cfg = (await AudioEncoder.isConfigSupported(full).catch(() => ({}))).supported ? full : lite;
    if (!(await AudioEncoder.isConfigSupported(cfg)).supported) throw new Error('opus');
    c.enc = new AudioEncoder({ output: (chunk) => seal(c, chunk), error: () => {} });
    c.enc.configure(cfg);
    c.dec = new AudioDecoder({ output: (d) => { try { const f = new Float32Array(d.numberOfFrames); d.copyTo(f, { planeIndex: 0, format: 'f32-planar' }); c.play.port.postMessage(f, [f.buffer]); } catch (e) {} d.close(); }, error: () => {} });
    c.dec.configure({ codec: 'opus', sampleRate: rate, numberOfChannels: 1 });
    c.play = new AudioWorkletNode(ac, 'yplay', { numberOfInputs: 0, numberOfOutputs: 1, outputChannelCount: [1] });
    c.play.connect(ac.destination);
    const src = ac.createMediaStreamSource(c.stream);
    const micN = new AudioWorkletNode(ac, 'ymic', { numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [1] });
    const sink = ac.createGain(); sink.gain.value = 0;
    src.connect(micN); micN.connect(sink); sink.connect(ac.destination);
    let buf = new Float32Array(960), n = 0, ts = 0;   // кусками по 20 мс
    micN.port.onmessage = (e) => {
      if (!c.enc || c.enc.state !== 'configured' || C.media !== c) return;
      const d = e.data; let i = 0;
      while (i < d.length) {
        const k = Math.min(buf.length - n, d.length - i); buf.set(d.subarray(i, i + k), n); n += k; i += k;
        if (n === buf.length) {
          if (!c.muted && c.enc.encodeQueueSize < 20) { const a = new AudioData({ format: 'f32', sampleRate: rate, numberOfFrames: n, numberOfChannels: 1, timestamp: ts, data: buf }); c.enc.encode(a); a.close(); }
          ts += Math.round((n / rate) * 1e6); buf = new Float32Array(960); n = 0;
        }
      }
    };
  }
  async function seal(c, chunk) {
    if (!c.key || !C.ws || C.media !== c) return;
    const data = new Uint8Array(chunk.byteLength); chunk.copyTo(data);
    const iv = new Uint8Array(12); iv[0] = c.role; new DataView(iv.buffer).setUint32(8, ++c.ctr); new DataView(iv.buffer).setUint32(4, Math.floor(c.ctr / 4294967296));
    try {
      const ct = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, c.key, data));
      const out = new Uint8Array(12 + ct.length); out.set(iv); out.set(ct, 12);
      if (C.ws && C.ws.readyState === 1 && C.ws.bufferedAmount < 32768) C.ws.send(out);
    } catch (e) {}
  }
  async function onFrame(ab) {
    const c = C.media; if (!c || !c.key || !c.dec) return;
    const b = new Uint8Array(ab); if (b.length < 29 || b[0] !== 3 - c.role) return;   // кадр не от собеседника — мимо
    const dv = new DataView(b.buffer, b.byteOffset), ctr = dv.getUint32(4) * 4294967296 + dv.getUint32(8);
    if (ctr <= c.rctr) return;   // повтор старого кадра — мимо
    try {
      const pt = new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: b.slice(0, 12) }, c.key, b.slice(12)));
      c.rctr = Math.max(c.rctr, ctr);
      if (c.dec.state === 'configured') { c.dec.decode(new EncodedAudioChunk({ type: 'key', timestamp: c.rts, data: pt })); c.rts += 60000; }
    } catch (e) {}
  }
  addEventListener('pagehide', () => { if (C.call) send({ t: 'end', id: C.call.id }); });

  function emit(m) { C.subs.forEach((f) => { try { f(m); } catch (e) {} }); }
  // для «Эха»: та же связь с сервером и тот же звук (Opus 16 кбит/с, шифр на устройстве)
  const engine = { connect, send, on: (f) => C.subs.push(f), mic, audio, stop: stopAll, open: () => !!(C.ws && C.ws.readyState === 1), busy: () => !!C.call };
  window.YCall = { can, start, connect, active: () => !!C.call || !!C.media, engine };
})();
