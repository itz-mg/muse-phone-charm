/* Muse Phone PWA - port of transport/WireCodec.kt (Apache-2.0, Meta Platforms). */
'use strict';

(function () {
  const { u8, randomBigInt63, TD, TE } = window.MuseCrypto;

  const Wire = {
    MAX_CHUNK: 65489,
    MAX_CHUNKS: 256,
    MAX_ASSEMBLY: 16 * 1024 * 1024,

    varint(v) {
      let x = BigInt(v);
      if (x < 0n) x = BigInt.asUintN(64, x);
      const out = [];
      do {
        let b = Number(x & 127n);
        x >>= 7n;
        if (x !== 0n) b |= 128;
        out.push(b);
      } while (x !== 0n);
      return Uint8Array.from(out);
    },
    field(n, v) { return u8(this.varint(BigInt(n) * 8n), this.varint(v)); },
    bytes(n, v) { return u8(this.varint(BigInt(n) * 8n + 2n), this.varint(v.length), v); },
    string(n, v) { return this.bytes(n, TE.encode(v)); },

    encodeHeader(h) {
      const parts = [];
      if (h.key) parts.push(this.string(1, h.key));
      if (h.value) parts.push(this.string(2, h.value));
      return u8(...parts);
    },

    encodeService(frame) {
      const v = frame.value;
      const parts = [];
      let kind;
      if (v.type === 'request') {
        kind = 2;
        if (v.verb) parts.push(this.string(1, v.verb));
        if (v.path) parts.push(this.string(2, v.path));
        for (const h of v.headers) parts.push(this.bytes(3, this.encodeHeader(h)));
        if (v.body && v.body.length) parts.push(this.bytes(4, v.body));
        if (v.end) parts.push(this.field(5, 1));
      } else if (v.type === 'response') {
        kind = 3;
        if (v.status) parts.push(this.field(1, v.status));
        for (const h of v.headers) parts.push(this.bytes(2, this.encodeHeader(h)));
        if (v.body && v.body.length) parts.push(this.bytes(3, v.body));
        if (v.end) parts.push(this.field(4, 1));
      } else if (v.type === 'chunk') {
        kind = 4;
        if (v.data && v.data.length) parts.push(this.bytes(1, v.data));
        if (v.end) parts.push(this.field(2, 1));
      } else if (v.type === 'reset') {
        kind = 5;
        if (v.code) parts.push(this.field(1, v.code));
        if (v.reason) parts.push(this.string(2, v.reason));
      } else {
        throw new Error('unknown service value');
      }
      const outer = [];
      if (frame.streamId !== 0) outer.push(this.field(1, frame.streamId));
      outer.push(this.bytes(kind, u8(...parts)));
      return u8(...outer);
    },

    requestEnvelope(frame) { return this.bytes(2, this.encodeService(frame)); },
    responseEnvelope(frame) { return this.bytes(1, this.encodeService(frame)); },

    encodeNoise(f) {
      const parts = [];
      if (f.chunkId !== 0n) parts.push(this.field(1, f.chunkId));
      if (f.index !== 0) parts.push(this.field(2, f.index));
      parts.push(this.field(3, f.total));
      if (f.payload && f.payload.length) parts.push(this.bytes(4, f.payload));
      return u8(...parts);
    },

    noiseFrames(data, id) {
      const total = Math.max(1, Math.ceil(data.length / this.MAX_CHUNK));
      if (total > this.MAX_CHUNKS) throw new Error('too many chunks');
      const chunkId = id !== undefined ? id : randomBigInt63();
      const out = [];
      for (let i = 0; i < total; i++) {
        out.push(this.encodeNoise({
          chunkId, index: i, total,
          payload: data.slice(i * this.MAX_CHUNK, Math.min(data.length, (i + 1) * this.MAX_CHUNK)),
        }));
      }
      return out;
    },

    _reader(b) {
      return {
        b, p: 0,
        vi() {
          let r = 0n, s = 0n;
          for (let i = 0; i < 10; i++) {
            if (this.p >= this.b.length) throw new Error('truncated varint');
            const x = this.b[this.p++] & 255;
            if (i === 9 && x > 1) throw new Error('malformed varint');
            r |= BigInt(x & 127) << s;
            if ((x & 128) === 0) return r;
            s += 7n;
          }
          throw new Error('malformed varint');
        },
        del() {
          const n = Number(this.vi());
          if (n > 2147483647 || this.p + n > this.b.length) throw new Error('truncated field');
          const out = this.b.slice(this.p, this.p + n);
          this.p += n;
          return out;
        },
        skip(w) {
          if (w === 0) this.vi();
          else if (w === 1) this.p += 8;
          else if (w === 2) this.del();
          else if (w === 5) this.p += 4;
          else throw new Error('invalid wire type');
          if (this.p > this.b.length) throw new Error('truncated field');
        },
      };
    },

    _fields(data, fn) {
      const r = this._reader(data);
      while (r.p < data.length) {
        const k = r.vi();
        const n = Number(k >> 3n);
        const w = Number(k & 7n);
        if (n === 0) throw new Error('invalid field');
        fn(n, w, r);
      }
    },

    decodeNoise(data) {
      let id = 0n, index = 0, total = 1, payload = new Uint8Array(0);
      this._fields(data, (n, w, r) => {
        if (n === 1) id = r.vi();
        else if (n === 2) index = Number(r.vi());
        else if (n === 3) total = Number(r.vi());
        else if (n === 4) payload = r.del();
        else r.skip(w);
      });
      return { chunkId: id, index, total, payload };
    },

    decodeHeader(data) {
      let key = '', value = '';
      this._fields(data, (n, w, r) => {
        if (n === 1) key = TD.decode(r.del());
        else if (n === 2) value = TD.decode(r.del());
        else r.skip(w);
      });
      return { key, value };
    },

    decodeResponseEnvelope(data) {
      let payload = null;
      this._fields(data, (n, w, r) => {
        if (n === 1) payload = r.del();
        else r.skip(w);
      });
      if (!payload) throw new Error('empty response envelope');
      return this.decodeService(payload);
    },

    decodeService(data) {
      let id = 0n, kind = 0, raw = null;
      this._fields(data, (n, w, r) => {
        if (n === 1) id = r.vi();
        else if (n >= 2 && n <= 5) { kind = n; raw = r.del(); }
        else r.skip(w);
      });
      let status = 0, headers = [], body = new Uint8Array(0), end = false, code = 0, reason = '';
      if (raw) {
        this._fields(raw, (n, w, r) => {
          if (kind === 3) {
            if (n === 1) status = Number(r.vi());
            else if (n === 2) headers.push(this.decodeHeader(r.del()));
            else if (n === 3) body = r.del();
            else if (n === 4) end = r.vi() !== 0n;
            else r.skip(w);
          } else if (kind === 4) {
            if (n === 1) body = r.del();
            else if (n === 2) end = r.vi() !== 0n;
            else r.skip(w);
          } else if (kind === 5) {
            if (n === 1) code = Number(r.vi());
            else if (n === 2) reason = TD.decode(r.del());
            else r.skip(w);
          } else {
            r.skip(w);
          }
        });
      }
      const streamId = Number(id);
      if (kind === 3) return { streamId, value: { type: 'response', status, headers, body, end } };
      if (kind === 4) return { streamId, value: { type: 'chunk', data: body, end } };
      if (kind === 5) return { streamId, value: { type: 'reset', code, reason } };
      throw new Error('unexpected service frame');
    },
  };

  class NoiseReassembler {
    constructor() { this.pending = new Map(); }
    add(encoded) {
      const now = Date.now();
      for (const [key, a] of this.pending) if (now - a.at > 60000) this.pending.delete(key);
      const f = Wire.decodeNoise(encoded);
      if (f.total < 1 || f.total > Wire.MAX_CHUNKS || f.index < 0 || f.index >= f.total || f.payload.length > Wire.MAX_CHUNK) {
        throw new Error('invalid noise frame');
      }
      const key = f.chunkId.toString();
      let a = this.pending.get(key);
      if (!a) {
        if (this.pending.size >= 16) throw new Error('too many assemblies');
        a = { total: f.total, at: now, chunks: new Map(), bytes: 0 };
        this.pending.set(key, a);
      }
      if (a.total !== f.total || a.chunks.has(f.index)) {
        this.pending.delete(key);
        throw new Error('inconsistent or duplicate chunk');
      }
      a.chunks.set(f.index, f.payload);
      a.bytes += f.payload.length;
      if (a.bytes > Wire.MAX_ASSEMBLY) { this.pending.delete(key); throw new Error('assembly too large'); }
      if (a.chunks.size < a.total) return null;
      this.pending.delete(key);
      const parts = [];
      for (let i = 0; i < a.total; i++) parts.push(a.chunks.get(i));
      return u8(...parts);
    }
  }

  window.MuseWire = { Wire, NoiseReassembler };
})();
