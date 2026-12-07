/* Muse Phone PWA - port of pairing/PairingCrypto.kt and pairing/BleFraming.kt (Apache-2.0, Meta Platforms). */
'use strict';

(function () {
  const C = window.MuseCrypto;
  const MAGIC = 0xfe;
  const MAX_MESSAGE = 8192;

  const BleFraming = {
    chunks(data, mtu) {
      const packet = Math.min(Math.max(mtu - 3, 20), 160);
      const payload = packet - 3;
      const count = Math.max(1, Math.ceil(data.length / payload));
      if (count > 255) throw new Error('message too large');
      const out = [];
      for (let i = 0; i < count; i++) {
        const from = i * payload;
        const to = Math.min(data.length, from + payload);
        out.push(C.u8(Uint8Array.of(MAGIC, i, count), data.slice(from, to)));
      }
      return out;
    },

    Assembler: class {
      constructor() { this.reset(); }
      reset() { this.total = 0; this.next = 0; this.data = new Uint8Array(0); }
      feed(packet) {
        if (packet.length < 3 || (packet[0] & 0xff) !== MAGIC) return packet.slice();
        const index = packet[1] & 0xff;
        const incomingTotal = packet[2] & 0xff;
        if (incomingTotal === 0) { this.reset(); return null; }
        if (index === 0 || incomingTotal !== this.total) { this.reset(); this.total = incomingTotal; }
        if (index !== this.next || index >= this.total || this.data.length + packet.length - 3 > MAX_MESSAGE) {
          this.reset();
          return null;
        }
        this.data = C.u8(this.data, packet.slice(3));
        this.next++;
        if (this.next !== this.total) return null;
        const out = this.data;
        this.reset();
        return out;
      }
    },
  };

  class PairingCrypto {
    constructor(deviceId, nodeId, mac, version) {
      this.deviceId = deviceId;
      this.nodeId = nodeId;
      this.mac = mac;
      this.version = version || '1.0.0';
      this.reset();
    }

    reset() {
      this.rx = null; this.tx = null; this.session = '';
      this.rxCounter = 0; this.txCounter = 0; this.deadline = 0; this.consent = false;
    }

    get confirmed() { return this.consent && !this._expired(); }

    _now() { return Date.now(); }
    _expired() { return !this.rx || this._now() > this.deadline; }

    async hello(message) {
      this.reset();
      try {
        if (typeof message.version !== 'number' || message.version !== 5 ||
            message.pairing_auth !== 'none' || message.pairing_policy !== 'confirm_app') throw new Error('bad hello');
        const mobilePub = C.b64urlDecode(message.mobile_pub);
        const mobileNonce = C.b64urlDecode(message.mobile_nonce);
        if (mobilePub.length !== 65 || mobilePub[0] !== 4 || mobileNonce.length !== 16) throw new Error('bad hello');

        const pair = await crypto.subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
        const peer = await crypto.subtle.importKey('raw', mobilePub, { name: 'ECDH', namedCurve: 'P-256' }, false, []);
        const secret = new Uint8Array(await crypto.subtle.deriveBits({ name: 'ECDH', public: peer }, pair.privateKey, 256));
        const devicePub = new Uint8Array(await crypto.subtle.exportKey('raw', pair.publicKey));
        const deviceNonce = crypto.getRandomValues(new Uint8Array(16));
        const devicePubText = C.b64urlEncode(devicePub);
        const deviceNonceText = C.b64urlEncode(deviceNonce);
        const mobilePubText = message.mobile_pub;
        const mobileNonceText = message.mobile_nonce;

        const transcript = [
          'hatch-link-pairing-v5', 'version=5', 'initiator_role=mobile', 'responder_role=link',
          'device_id=' + this.deviceId, 'node_id=' + this.nodeId, 'mac=' + this.mac, 'model=hatch_link',
          'firmware_version=' + this.version, 'selected_cipher_suite=p256-hkdf-sha256-aes-gcm-v1',
          'pairing_auth=none', 'pairing_auth_epoch=0', 'pairing_policy=confirm_app',
          'confirm_timeout_seconds=0', 'mobile_pub=' + mobilePubText, 'device_pub=' + devicePubText,
          'mobile_nonce=' + mobileNonceText, 'device_nonce=' + deviceNonceText,
        ].join('\n');
        const hash = await C.sha256(C.TE.encode(transcript));
        const salt = await C.sha256(C.u8(mobileNonce, deviceNonce, hash));
        const root = await C.hkdfInfo(secret, salt, C.TE.encode('hatch-link ble setup v1'), 32);
        this.rx = await C.expand(root, C.TE.encode('mobile->device'), 32);
        this.tx = await C.expand(root, C.TE.encode('device->mobile'), 32);
        this.session = C.b64urlEncode((await C.sha256(C.u8(C.TE.encode('hatch-link session id v1'), hash, secret))).slice(0, 16));
        this.deadline = this._now() + 60000;
        return {
          type: 'pairing_ready', version: 5, device_id: this.deviceId, node_id: this.nodeId, mac: this.mac,
          model: 'hatch_link', firmware_version: this.version, pairing_auth: 'none', pairing_auth_epoch: 0,
          pairing_policy: 'confirm_app', device_pub: devicePubText, device_nonce: deviceNonceText,
          transcript_hash: C.b64urlEncode(hash), session_id: this.session,
        };
      } catch (error) {
        this.reset();
        throw new Error('pairing hello failed: ' + (error && error.message ? error.message : error));
      }
    }

    async decrypt(envelope) {
      try {
        if (this._expired() || envelope.session_id !== this.session) throw new Error('bad session');
        if (!/^[0-9]+$/.test(String(envelope.counter)) || Number(envelope.counter) !== this.rxCounter) throw new Error('bad counter');
        const ciphertext = C.b64urlDecode(envelope.ciphertext);
        const tag = C.b64urlDecode(envelope.tag);
        if (tag.length !== 16) throw new Error('bad tag');
        const plain = await this._crypt('decrypt', this.rx, 0, this.rxCounter, C.u8(ciphertext, tag));
        this.rxCounter++;
        return JSON.parse(C.TD.decode(plain));
      } catch (error) {
        this.reset();
        throw new Error('pairing decrypt failed');
      }
    }

    confirm(command) {
      const keys = Object.keys(command || {});
      const valid = !this._expired() && this.rxCounter === 1 && keys.length === 1 &&
        command.action === 'pairing_client_finished';
      if (!valid) this.reset();
      else { this.consent = true; this.deadline = this._now() + 120000; }
      return valid;
    }

    async encrypt(value) {
      if (this._expired()) return null;
      const counter = this.txCounter++;
      const sealed = await this._crypt('encrypt', this.tx, 1, counter, C.TE.encode(JSON.stringify(value)));
      return {
        type: 'pairing_encrypted', session_id: this.session, counter: String(counter),
        ciphertext: C.b64urlEncode(sealed.slice(0, sealed.length - 16)),
        tag: C.b64urlEncode(sealed.slice(sealed.length - 16)),
      };
    }

    extend() { if (!this._expired()) this.deadline = this._now() + 120000; }

    async _crypt(mode, key, direction, counter, data) {
      const nonce = new Uint8Array(12);
      nonce[0] = direction;
      let v = BigInt(counter);
      for (let i = 11; i >= 4; i--) { nonce[i] = Number(v & 255n); v >>= 8n; }
      const arrow = direction === 0 ? 'm2d' : 'd2m';
      const ad = C.TE.encode('hatch-link ble setup v1|' + this.session + '|' + arrow + '|' + counter);
      if (mode === 'encrypt') return C.aesGcmEncrypt(key, nonce, ad, data);
      return C.aesGcmDecrypt(key, nonce, ad, data);
    }
  }

  window.BleFraming = BleFraming;
  window.PairingCrypto = PairingCrypto;
})();
