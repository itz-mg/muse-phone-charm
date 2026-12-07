/* Muse Phone PWA - port of transport/NoiseSession.kt (Noise_XX_25519_AESGCM_SHA256). */
'use strict';

(function () {
  const C = window.MuseCrypto;
  const { Wire, NoiseReassembler } = window.MuseWire;

  const PROTOCOL = 'Noise_XX_25519_AESGCM_SHA256';

  function protocolNamePadded() {
    const name = C.TE.encode(PROTOCOL);
    const out = new Uint8Array(32);
    out.set(name.slice(0, 32));
    return out;
  }

  function nonceFor(counter) {
    const n = new Uint8Array(12);
    let v = BigInt(counter);
    for (let i = 0; i < 8; i++) { n[4 + i] = Number(v & 255n); v >>= 8n; }
    return n;
  }

  class NoiseHandshake {
    constructor() { this._ready = this._init(); }
    async _init() {
      this.h = await C.sha256(protocolNamePadded());
      this.ck = this.h;
      this.k = null;
      this.n = 0n;
      this.eph = C.generateX25519();
      this.static = C.generateX25519();
      this.re = null;
      this.rs = null;
      await this.mixHash(new Uint8Array(0)); // empty prologue
    }

    async mixHash(data) { this.h = await C.sha256(C.u8(this.h, data)); }

    async mixKey(dh) {
      const out = await C.hkdf(this.ck, dh, 64);
      this.ck = out.slice(0, 32);
      this.k = out.slice(32, 64);
      this.n = 0n;
    }

    async encryptAndHash(plain) {
      if (this.k) {
        const cipher = await C.aesGcmEncrypt(this.k, nonceFor(this.n), this.h, plain);
        this.n++;
        await this.mixHash(cipher);
        return cipher;
      }
      await this.mixHash(plain);
      return plain;
    }

    async decryptAndHash(cipher) {
      if (this.k) {
        const plain = await C.aesGcmDecrypt(this.k, nonceFor(this.n), this.h, cipher);
        this.n++;
        await this.mixHash(cipher);
        return plain;
      }
      await this.mixHash(cipher);
      return cipher;
    }

    /** Pattern XX -> e */
    async message1() {
      await this._ready;
      const e = this.eph.pub;
      await this.mixHash(e);
      const payload = await this.encryptAndHash(new Uint8Array(0));
      return C.u8(e, payload);
    }

    /** Pattern XX <- e, ee, s, es */
    async message2(data) {
      await this._ready;
      if (data.length < 96) throw new Error('short handshake message');
      const re = data.slice(0, 32);
      await this.mixHash(re);
      this.re = re;
      await this.mixKey(C.x25519(this.eph.priv, re));
      const s = await this.decryptAndHash(data.slice(32, 80));
      if (s.length !== 32) throw new Error('bad static key');
      this.rs = s;
      await this.mixKey(C.x25519(this.eph.priv, s));
      await this.decryptAndHash(data.slice(80)); // empty payload
    }

    /** Pattern XX -> s, se; returns message3 and final transport keys. */
    async message3() {
      await this._ready;
      if (!this.re) throw new Error('handshake out of order');
      const s = await this.encryptAndHash(this.static.pub);
      await this.mixKey(C.x25519(this.static.priv, this.re));
      const payload = await this.encryptAndHash(new Uint8Array(0));
      const out = C.u8(s, payload);
      const split = await C.hkdf(this.ck, new Uint8Array(0), 64);
      return { message3: out, send: split.slice(0, 32), receive: split.slice(32, 64) };
    }

    destroy() { this.h = this.ck = this.k = null; }
  }

  class NoiseCipherPair {
    constructor(sendKey, receiveKey) {
      this.sendKey = sendKey;
      this.receiveKey = receiveKey;
      this.sendCounter = 0n;
      this.receiveCounter = 0n;
      this.assembler = new NoiseReassembler();
    }

    async encrypt(payload) {
      const frames = Wire.noiseFrames(payload);
      const out = [];
      for (const plain of frames) {
        out.push(await C.aesGcmEncrypt(this.sendKey, nonceFor(this.sendCounter++), new Uint8Array(0), plain));
      }
      return out;
    }

    async decrypt(cipher) {
      const plain = await C.aesGcmDecrypt(this.receiveKey, nonceFor(this.receiveCounter++), new Uint8Array(0), cipher);
      return this.assembler.add(plain);
    }

    destroy() { this.sendKey = this.receiveKey = null; }
  }

  window.MuseNoise = { NoiseHandshake, NoiseCipherPair };
})();
