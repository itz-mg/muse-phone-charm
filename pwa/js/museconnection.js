/* Muse Phone PWA - port of transport/MuseConnection.kt (Apache-2.0, Meta Platforms). */
'use strict';

(function () {
  const C = window.MuseCrypto;
  const { Wire } = window.MuseWire;
  const { NoiseHandshake, NoiseCipherPair } = window.MuseNoise;

  const CONNECT_TIMEOUT = 20000;
  const SUBSCRIBE_TIMEOUT = 20000;
  const CHAT_TIMEOUT = 30000;
  const HISTORY_TIMEOUT = 3000;

  function withTimeout(promise, ms, message) {
    let timer;
    return Promise.race([
      promise,
      new Promise((_, reject) => { timer = setTimeout(() => reject(new Error(message)), ms); }),
    ]).finally(() => clearTimeout(timer));
  }

  class Deferred {
    constructor() {
      this.promise = new Promise((resolve, reject) => { this._resolve = resolve; this._reject = reject; });
      this.settled = false;
    }
    resolve(v) { if (!this.settled) { this.settled = true; this._resolve(v); } }
    reject(e) { if (!this.settled) { this.settled = true; this._reject(e); } }
  }

  class MuseConnection {
    constructor(credentials, sdkToken, onCredentialsUpdated, onStatus, onReply, onUserTranscript) {
      this.credentials = credentials;
      this.sdkToken = sdkToken || null;
      this.onCredentialsUpdated = onCredentialsUpdated || (() => {});
      this.onStatus = onStatus || (() => {});
      this.onReply = onReply || (() => {});
      this.onUserTranscript = onUserTranscript || (() => {});
      this.nextId = 1;
      this.streams = new Map();
      this.ready = new Deferred();
      this.readyResolved = false;
      this.ws = null;
      this.handshake = null;
      this.noise = null;
      this.subscription = 0;
      this.closed = false;
      this.queue = Promise.resolve();
      this.replies = new window.ReplyTracker(this.onUserTranscript, this.onReply);
      this.transcriptAfterSeq = 0;
    }

    async connect() {
      this.onStatus('Connecting');
      try {
        let vm = await this.fetchVm(this.credentials.accessToken);
        if (!vm) { await this.refresh(); vm = await this.fetchVm(this.credentials.accessToken); }
        if (!vm) throw new Error('Muse is unavailable');
        if (this.closed || this.ws) throw new Error('already connected');
        this.open(vm);
        await withTimeout(this.ready.promise, CONNECT_TIMEOUT, 'Muse connection timed out');
        this.onStatus('Connected');
      } catch (error) {
        this.close();
        throw new Error('Muse connection failed: ' + (error && error.message ? error.message : error));
      }
    }

    async sendText(text) {
      if (!text || !text.trim()) throw new Error('empty message');
      return this.sendChat(C.TE.encode(JSON.stringify({ message: text, output_modality: 'text' })));
    }

    async sendVoice(wav) {
      if (!(wav.length >= 45 && wav.length <= 640044)) throw new Error('recording length is invalid');
      const item = {
        type: 'file', mime_type: 'audio/wav', filename: 'voice_note.wav',
        data_base64: C.bytesToBase64(wav),
      };
      let before = null;
      try {
        const history = await this.readHistory(null);
        if (!history.ok) throw new Error('history not ok');
        const rows = history.result.chat_events;
        before = rows && rows.length ? Number(rows[0].seq) : 0;
      } catch (_) {
        before = null;
      }
      const messageId = await this.sendChat(
        C.TE.encode(JSON.stringify({ message: '', output_modality: 'text', items: [item] })),
        before === null ? undefined : before,
      );
      return before !== null ? messageId : null;
    }

    async userTranscript(messageId) {
      const after = this.transcriptAfterSeq;
      if (this.closed || messageId !== this.replies.userMessageId) throw new Error('stale turn');
      const history = await this.readHistory(after);
      if (messageId !== this.replies.userMessageId) return null;
      const rows = history && history.result && history.result.chat_events;
      if (Array.isArray(rows)) {
        for (const row of rows) {
          if (row && typeof row.seq === 'number') this.transcriptAfterSeq = Math.max(this.transcriptAfterSeq, row.seq);
        }
      }
      return window.replyUserTranscript(history, messageId);
    }

    async readHistory(after) {
      const complete = new Deferred();
      const path = '/chat/history?limit=1' + (after !== null && after !== undefined ? '&after_seq=' + after : '');
      const id = await this.start('GET', path, [], complete);
      const stream = this.streams.get(id);
      try {
        await withTimeout(complete.promise, HISTORY_TIMEOUT, 'history timed out');
        return JSON.parse(C.TD.decode(stream ? stream.buf : new Uint8Array(0)));
      } finally {
        if (this.streams.delete(id) && !this.closed) this._sendFrame({ streamId: id, value: { type: 'reset', code: 1, reason: 'cancelled' } });
      }
    }

    close() {
      if (this.closed) return;
      this.closed = true;
      this.ready.reject(new Error('closed'));
      for (const stream of this.streams.values()) stream.complete && stream.complete.reject(new Error('closed'));
      this.streams.clear();
      try { if (this.ws) this.ws.close(); } catch (_) {}
      this.ws = null;
      if (this.noise) { this.noise.destroy(); this.noise = null; }
      if (this.handshake) { this.handshake.destroy(); this.handshake = null; }
      this.onStatus('Disconnected');
    }

    async sendChat(body, afterSeq) {
      if (!this.noise || this.subscription === 0 || !this.readyResolved) throw new Error('not connected');
      const complete = new Deferred();
      this.transcriptAfterSeq = afterSeq !== undefined ? afterSeq : this.replies.lastSeq;
      this.replies.begin();
      const id = await this.start('POST', '/chat/stream', [{ key: 'content-type', value: 'application/json' }], complete, false);
      try {
        let offset = 0;
        while (offset < body.length) {
          const end = Math.min(body.length, offset + 48 * 1024);
          await this._sendFrame({ streamId: id, value: { type: 'chunk', data: body.slice(offset, end), end: end === body.length } });
          offset = end;
        }
        await withTimeout(complete.promise, CHAT_TIMEOUT, 'chat timed out');
      } catch (error) {
        this.streams.delete(id);
        if (!this.closed) this._sendFrame({ streamId: id, value: { type: 'reset', code: 1, reason: 'cancelled' } });
        this.replies.cancel();
        throw error;
      }
      return this.replies.userMessageId;
    }

    async fetchVm(token) {
      const response = await fetch(this.apiRoot() + '/fetch_vms', {
        headers: { Authorization: 'Bearer ' + token, 'X-API-Version': '1.0.0' },
      });
      if (response.status === 401) return null;
      if (!response.ok) throw new Error('Muse account request failed');
      const json = await response.json();
      const list = json.vm_list || [];
      let first = null;
      for (const item of list) {
        const value = item.vm_auth_token, id = item.vm_id;
        const wsUrl = item.vm_ws_url || item.vm_url;
        if (!value || !id || !wsUrl) continue;
        const vm = { token: value, id };
        if (!first) first = vm;
        if (item.default) return vm;
      }
      return first;
    }

    async refresh() {
      const raw = this.credentials.refreshToken.split(':').pop();
      const body = { device_id: this.credentials.deviceId };
      if (this.sdkToken) body.sdk_token = this.sdkToken;
      const response = await fetch(this.apiRoot() + '/device_token/refresh', {
        method: 'POST',
        headers: { Authorization: 'Bearer hatch_refresh:' + raw, 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      });
      if (!response.ok) throw new Error('Pairing refresh failed');
      let json = await response.json();
      if (json.payload) json = json.payload;
      const access = json.access_token, refresh = json.refresh_token;
      if (!access || !refresh) throw new Error('Pairing refresh failed');
      if (this.closed) throw new Error('closed');
      this.credentials = {
        deviceId: this.credentials.deviceId, accessToken: access, refreshToken: refresh,
        apiUrlV2: this.credentials.apiUrlV2, noiseHost: this.credentials.noiseHost,
      };
      this.onCredentialsUpdated(this.credentials);
    }

    apiRoot() {
      const url = new URL(this.credentials.apiUrlV2.trim().replace(/\/+$/, ''));
      if (url.protocol !== 'https:' || url.username || url.password ||
          !(url.hostname === 'api.muse.ai' || url.hostname.endsWith('.api.muse.ai'))) {
        throw new Error('Invalid Muse endpoint');
      }
      return url.toString().replace(/\/+$/, '');
    }

    open(vm) {
      const host = String(this.credentials.noiseHost).toLowerCase();
      if (!(host === 'hatch.metaaivm.com' || host.endsWith('.metaaivm.com') || host.endsWith('.muse.ai'))) {
        throw new Error('Invalid Muse transport host');
      }
      const url = 'wss://' + host + '/v1/noise?vm_id=' + encodeURIComponent(vm.id);
      this.handshake = new NoiseHandshake();
      this.ws = new WebSocket(url);
      this.ws.binaryType = 'arraybuffer';
      this.ws.onopen = () => { this._enqueue(async () => this._onOpen(vm)); };
      this.ws.onmessage = (event) => {
        if (!(event.data instanceof ArrayBuffer)) { this.fail(); return; }
        const bytes = new Uint8Array(event.data);
        this._enqueue(async () => this._onMessage(bytes));
      };
      this.ws.onerror = () => this.fail();
      this.ws.onclose = () => this.fail();
    }

    _enqueue(fn) {
      this.queue = this.queue.then(fn).catch((error) => {
        console.error('Muse transport error', error);
        this.fail();
      });
    }

    async _onOpen(vm) {
      if (this.closed) return;
      const message1 = await this.handshake.message1();
      this._sendRaw(message1);
    }

    async _onMessage(bytes) {
      if (this.closed) return;
      if (this.handshake) {
        await this.handshake.message2(bytes);
        const { message3, send, receive } = await this.handshake.message3();
        this.noise = new NoiseCipherPair(send, receive);
        this.handshake.destroy();
        this.handshake = null;
        this._sendRaw(message3);
        this.subscription = await this.start('POST', '/chat/subscribe',
          [{ key: 'content-type', value: 'application/json' }, { key: 'accept', value: 'application/x-ndjson' }],
          this.ready, true, C.TE.encode('{}'));
        return;
      }
      const plain = await this.noise.decrypt(bytes);
      if (!plain) return;
      this._handle(Wire.decodeResponseEnvelope(plain));
    }

    _sendRaw(bytes) {
      if (!this.ws || this.ws.readyState !== 1) throw new Error('socket not open');
      this.ws.send(bytes);
    }

    _sendFrame(frame) {
      if (!this.noise) throw new Error('not connected');
      return this.noise.encrypt(Wire.requestEnvelope(frame)).then((frames) => {
        for (const frame of frames) this._sendRaw(frame);
      });
    }

    async start(method, path, headers, complete, withEnd, body) {
      if (this.closed) throw new Error('closed');
      const id = this.nextId++;
      this.streams.set(id, { path, complete, status: 0, buf: new Uint8Array(0), limit: 1024 * 1024 });
      const common = [
        { key: 'x-app-id', value: 'hatch-web' },
        { key: 'x-request-id', value: 'muse-r1-' + (crypto.randomUUID ? crypto.randomUUID() : String(Math.random())) },
      ];
      await this._sendFrame({
        streamId: id,
        value: {
          type: 'request', verb: method, path, headers: common.concat(headers || []),
          body: body || new Uint8Array(0), end: withEnd !== false,
        },
      });
      return id;
    }

    _handle(frame) {
      const stream = this.streams.get(frame.streamId);
      if (!stream) return;
      const value = frame.value;
      if (value.type === 'response') {
        stream.status = value.status;
        this._append(stream, value.body);
        if (value.status < 200 || value.status > 299) { this._finish(frame.streamId, stream); return; }
        if (stream.path === '/chat/subscribe') {
          this._consumeLines(stream);
          stream.complete && stream.complete.resolve();
          this.readyResolved = true;
        }
        if (value.end) this._finish(frame.streamId, stream);
      } else if (value.type === 'chunk') {
        this._append(stream, value.data);
        if (stream.path === '/chat/subscribe') this._consumeLines(stream);
        if (value.end) this._finish(frame.streamId, stream);
      } else if (value.type === 'reset') {
        this.streams.delete(frame.streamId);
        stream.complete && stream.complete.reject(new Error('Muse cancelled the request'));
        if (frame.streamId === this.subscription) this.fail();
      } else {
        throw new Error('unexpected response frame');
      }
    }

    _append(stream, bytes) {
      if (stream.buf.length + bytes.length > stream.limit) throw new Error('response too large');
      stream.buf = C.u8(stream.buf, bytes);
    }

    _consumeLines(stream) {
      const all = stream.buf;
      let start = 0;
      for (let i = 0; i < all.length; i++) {
        if (all[i] === 10) {
          this.replies.event(C.TD.decode(all.slice(start, i)));
          start = i + 1;
        }
      }
      if (start > 0) stream.buf = all.slice(start);
    }

    _finish(id, stream) {
      this.streams.delete(id);
      if (stream.status < 200 || stream.status > 299) {
        stream.complete && stream.complete.reject(new Error('Muse request failed (HTTP ' + stream.status + ')'));
        if (id === this.subscription) this.fail();
        return;
      }
      if (stream.path === '/chat/stream') {
        this.replies.ack(C.TD.decode(stream.buf));
        stream.complete && stream.complete.resolve();
      } else if (stream.path.indexOf('/chat/history?') === 0) {
        stream.complete && stream.complete.resolve();
      } else if (stream.path === '/chat/subscribe') {
        this.fail();
      }
    }

    fail() {
      if (this.closed) return;
      const error = new Error('Muse connection failed');
      this.ready.reject(error);
      for (const stream of this.streams.values()) stream.complete && stream.complete.reject(error);
      this.close();
      this.onStatus('Connection lost');
    }
  }

  window.MuseConnection = MuseConnection;
})();
