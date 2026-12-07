/* Muse Phone PWA - main app wiring. */
'use strict';

(function () {
  const IDLE_MS = 30000;
  const STORE = {
    device: 'muse_device_id', access: 'muse_access', refresh: 'muse_refresh',
    sdk: 'muse_sdk', api: 'muse_api', noise: 'muse_noise',
  };

  const el = {
    status: document.getElementById('status-pill'),
    avatarWrap: document.getElementById('avatar-wrap'),
    transcript: document.getElementById('transcript'),
    talk: document.getElementById('hold-to-talk'),
    talkLabel: document.querySelector('.talk-label'),
    muse: document.getElementById('muse-screen'),
    settings: document.getElementById('settings'),
    openSettings: document.getElementById('open-settings'),
    closeSettings: document.getElementById('close-settings'),
    empty: document.getElementById('empty-hint'),
  };

  const ha = new window.HomeAssistant();
  const historyStore = new window.DisplayHistory();
  let turns = historyStore.load();
  let activeTurn = null;
  let connection = null;
  let connected = false;
  let recording = false;
  let sending = false;
  let recorder = null;
  let turnTimeout = null;
  let pollAbort = false;
  let idleTimer = null;
  let settingsOpen = false;

  const speech = new window.SpeechOutput((state) => {
    if (recording || sending) return;
    if (state === 'MUSE IS SPEAKING') setStatus('SPEAKING', 'busy');
    else if (state === 'READY') setStatus(connected ? 'READY' : 'NOT PAIRED', connected ? 'ready' : 'idle');
    else setStatus(state.replace(/_/g, ' '), 'error');
  });

  const standby = new window.StandByMode({
    ha,
    onExit: () => resetIdle(),
    onSignIn: () => openSettings(),
    isBusy: () => recording || sending,
  });

  function setStatus(text, state) {
    el.status.textContent = text;
    el.status.dataset.state = state || 'idle';
  }

  /* ---------- Persistence ---------- */
  function storedCredentials() {
    const deviceId = localStorage.getItem(STORE.device);
    const access = localStorage.getItem(STORE.access);
    const refresh = localStorage.getItem(STORE.refresh);
    if (!deviceId || !access || !refresh) return null;
    return {
      deviceId,
      accessToken: access,
      refreshToken: refresh,
      apiUrlV2: localStorage.getItem(STORE.api) || 'https://api.muse.ai',
      noiseHost: localStorage.getItem(STORE.noise) || 'hatch.metaaivm.com',
    };
  }

  function sdkToken() { return localStorage.getItem(STORE.sdk) || null; }

  function persistCredentials(creds, sdk) {
    localStorage.setItem(STORE.device, creds.deviceId);
    localStorage.setItem(STORE.access, creds.accessToken);
    localStorage.setItem(STORE.refresh, creds.refreshToken);
    localStorage.setItem(STORE.api, creds.apiUrlV2 || 'https://api.muse.ai');
    localStorage.setItem(STORE.noise, creds.noiseHost || 'hatch.metaaivm.com');
    if (sdk !== undefined) {
      if (sdk) localStorage.setItem(STORE.sdk, sdk);
      else localStorage.removeItem(STORE.sdk);
    }
  }

  /* ---------- Connection ---------- */
  async function connect() {
    if (connected || connection) return;
    const creds = storedCredentials();
    if (!creds) { setStatus('NOT PAIRED', 'idle'); return; }
    setStatus('CONNECTING', 'busy');
    connection = new window.MuseConnection(
      creds,
      sdkToken(),
      (updated) => { try { persistCredentials(updated); } catch (_) {} },
      onConnectionStatus,
      onReply,
      onUserTranscript,
    );
    try {
      await connection.connect();
      connected = true;
      setStatus('READY', 'ready');
    } catch (error) {
      console.error(error);
      connected = false;
      connection = null;
      setStatus('CONNECTION FAILED', 'error');
    }
  }

  function onConnectionStatus(value) {
    if (value === 'Connected') { connected = true; setStatus('READY', 'ready'); }
    else if (value === 'Connecting') setStatus('CONNECTING', 'busy');
    else if (value === 'Disconnected' || value === 'Connection lost') {
      connected = false;
      if (!recording && !sending) setStatus(value === 'Connection lost' ? 'CONNECTION LOST' : 'NOT PAIRED', value === 'Connection lost' ? 'error' : 'idle');
    }
  }

  function disconnect() {
    if (connection) connection.close();
    connection = null;
    connected = false;
    sending = false;
    if (turnTimeout) clearTimeout(turnTimeout);
    setStatus('NOT PAIRED', 'idle');
  }

  /* ---------- Conversation ---------- */
  function render() {
    el.transcript.innerHTML = '';
    if (!turns.length) {
      const empty = document.createElement('div');
      empty.className = 'empty';
      empty.textContent = connected ? 'Hold the button to talk' : 'Hold the button to talk';
      el.transcript.appendChild(empty);
      return;
    }
    for (const turn of turns) {
      const wrap = document.createElement('div');
      wrap.className = 'turn';
      if (turn.user) {
        const user = document.createElement('div');
        user.className = 'bubble user';
        user.textContent = turn.user;
        wrap.appendChild(user);
      }
      const answer = window.answerOf(turn);
      if (answer) {
        const muse = document.createElement('div');
        muse.className = 'bubble muse';
        muse.textContent = answer;
        wrap.appendChild(muse);
      } else if (turn === activeTurn && sending) {
        const thinking = document.createElement('div');
        thinking.className = 'bubble muse thinking';
        thinking.textContent = turn.user ? 'Thinking…' : 'Transcribing…';
        wrap.appendChild(thinking);
      }
      el.transcript.appendChild(wrap);
    }
    el.transcript.scrollTop = el.transcript.scrollHeight;
  }

  function saveHistory() { if (!historyStore.save(turns)) console.warn('Could not save display history'); }

  function onUserTranscript(text) {
    if (!activeTurn) return;
    activeTurn.user = text;
    saveHistory();
    render();
  }

  function onReply(id, text, done) {
    if (!activeTurn) return;
    const previous = activeTurn.replies.get(id) || '';
    const next = done && text ? text : previous + text;
    activeTurn.replies.set(id, next);
    saveHistory();
    render();
    if (done) {
      sending = false;
      if (turnTimeout) clearTimeout(turnTimeout);
      setStatus('REPLY RECEIVED', 'ready');
      speech.speak(window.answerOf(activeTurn));
    }
  }

  /* ---------- Voice ---------- */
  async function startRecording() {
    if (recording || sending || settingsOpen) return;
    if (!connected) {
      setStatus(localStorage.getItem(STORE.device) ? 'NOT CONNECTED' : 'NOT PAIRED', 'error');
      return;
    }
    speech.stop();
    recorder = new window.VoiceRecorder(
      () => finishRecording(true),
      () => { setStatus('MICROPHONE ERROR', 'error'); finishRecording(false); },
    );
    try {
      await recorder.start();
    } catch (error) {
      recorder = null;
      setStatus('MIC PERMISSION DENIED', 'error');
      return;
    }
    recording = true;
    el.avatarWrap.classList.add('listening');
    el.talk.classList.add('recording');
    el.talkLabel.textContent = 'LISTENING';
    setStatus('LISTENING', 'busy');
    resetIdle();
  }

  async function finishRecording(send) {
    if (!recording) return;
    recording = false;
    el.avatarWrap.classList.remove('listening');
    el.talk.classList.remove('recording');
    el.talkLabel.textContent = 'HOLD TO TALK';
    const current = recorder;
    recorder = null;
    let wav = null;
    try { wav = await current.finish(); } catch (_) { wav = null; }
    if (!send || !wav) {
      setStatus(connected ? 'READY' : 'NOT PAIRED', connected ? 'ready' : 'idle');
      resetIdle();
      return;
    }
    await sendVoiceTurn(wav);
    resetIdle();
  }

  async function sendVoiceTurn(wav) {
    activeTurn = { user: null, replies: new Map() };
    turns.push(activeTurn);
    saveHistory();
    render();
    sending = true;
    setStatus('SENDING', 'busy');
    try {
      const messageId = await connection.sendVoice(wav);
      if (messageId) pollTranscript(messageId);
      if (turnTimeout) clearTimeout(turnTimeout);
      turnTimeout = setTimeout(() => {
        if (!sending) return;
        sending = false;
        setStatus('REPLY TIMED OUT', 'error');
      }, 300000);
    } catch (error) {
      console.error(error);
      sending = false;
      setStatus('SEND FAILED', 'error');
      render();
    }
  }

  function pollTranscript(messageId) {
    pollAbort = false;
    (async () => {
      for (let i = 0; i < 15; i++) {
        if (pollAbort || !connection || !connected) return;
        try {
          const text = await connection.userTranscript(messageId);
          if (text) {
            if (activeTurn && !activeTurn.user) {
              activeTurn.user = text;
              saveHistory();
              render();
            }
            return;
          }
        } catch (_) { /* retry */ }
        await new Promise((r) => setTimeout(r, 2000));
      }
    })();
  }

  /* ---------- Idle ---------- */
  function resetIdle() {
    if (idleTimer) clearTimeout(idleTimer);
    idleTimer = null;
    if (recording || sending || settingsOpen || standby.active) return;
    idleTimer = setTimeout(() => {
      if (recording || sending || settingsOpen) return;
      if (el.muse.classList.contains('active')) standby.enter();
    }, IDLE_MS);
  }

  /* ---------- Settings ---------- */
  function openSettings() {
    settingsOpen = true;
    if (idleTimer) clearTimeout(idleTimer);
    const creds = storedCredentials();
    document.getElementById('cred-device').value = creds ? creds.deviceId : '';
    document.getElementById('cred-access').value = creds ? creds.accessToken : '';
    document.getElementById('cred-refresh').value = creds ? creds.refreshToken : '';
    document.getElementById('cred-sdk').value = sdkToken() || '';
    document.getElementById('cred-api').value = creds ? creds.apiUrlV2 : 'https://api.muse.ai';
    document.getElementById('cred-noise').value = creds ? creds.noiseHost : 'hatch.metaaivm.com';
    document.getElementById('ha-url').value = ha.url || '';
    document.getElementById('ha-token').value = ha.token || '';
    el.settings.classList.remove('hidden');
  }

  function closeSettings() {
    settingsOpen = false;
    el.settings.classList.add('hidden');
    resetIdle();
  }

  function wireSettings() {
    el.openSettings.addEventListener('click', openSettings);
    el.closeSettings.addEventListener('click', closeSettings);
    el.settings.addEventListener('click', (event) => { if (event.target === el.settings) closeSettings(); });

    document.getElementById('save-credentials').addEventListener('click', () => {
      const creds = {
        deviceId: document.getElementById('cred-device').value.trim(),
        accessToken: document.getElementById('cred-access').value.trim(),
        refreshToken: document.getElementById('cred-refresh').value.trim(),
        apiUrlV2: document.getElementById('cred-api').value.trim() || 'https://api.muse.ai',
        noiseHost: document.getElementById('cred-noise').value.trim() || 'hatch.metaaivm.com',
      };
      if (!creds.deviceId || !creds.accessToken || !creds.refreshToken) {
        setStatus('CREDENTIALS INCOMPLETE', 'error');
        return;
      }
      disconnect();
      persistCredentials(creds, document.getElementById('cred-sdk').value.trim());
      closeSettings();
      connect();
    });

    document.getElementById('disconnect').addEventListener('click', () => { disconnect(); closeSettings(); });

    document.getElementById('save-ha').addEventListener('click', () => {
      const url = document.getElementById('ha-url').value.trim();
      const token = document.getElementById('ha-token').value.trim();
      if (url && token) { ha.save(url, token); standby.refresh(); }
    });
    document.getElementById('signout-ha').addEventListener('click', () => { ha.signOut(); standby.refresh(); });

    document.getElementById('enter-standby').addEventListener('click', () => { closeSettings(); standby.enter(); });

    document.getElementById('clear-history').addEventListener('click', () => {
      turns = [];
      activeTurn = null;
      historyStore.clear();
      render();
      closeSettings();
    });
  }

  /* ---------- Talk button ---------- */
  function wireTalk() {
    let holding = false;
    const down = (event) => {
      event.preventDefault();
      if (holding) return;
      holding = true;
      startRecording();
    };
    const up = (event) => {
      if (!holding) return;
      event.preventDefault();
      holding = false;
      finishRecording(true);
    };
    el.talk.addEventListener('pointerdown', down);
    el.talk.addEventListener('pointerup', up);
    el.talk.addEventListener('pointercancel', up);
    el.talk.addEventListener('pointerleave', up);
    el.talk.addEventListener('keydown', (event) => {
      if (event.code === 'Space' || event.code === 'Enter') down(event);
    });
    el.talk.addEventListener('keyup', (event) => {
      if (event.code === 'Space' || event.code === 'Enter') up(event);
    });
  }

  /* ---------- Boot ---------- */
  function boot() {
    wireTalk();
    wireSettings();

    document.addEventListener('pointerdown', resetIdle, { passive: true });
    document.addEventListener('keydown', resetIdle);

    render();
    resetIdle();

    if (storedCredentials()) connect();
    else setStatus('NOT PAIRED', 'idle');
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();
