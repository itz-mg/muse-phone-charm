/* Muse Phone PWA - port of VoiceRecorder.kt (16 kHz mono PCM16 WAV). */
'use strict';

(function () {
  const RATE = 16000;
  const MAX_SECONDS = 20;
  const MIN_SECONDS = 0.3;

  function encodeWav(pcm) {
    if (pcm.length % 2 !== 0) throw new Error('pcm must be 16-bit');
    const header = new ArrayBuffer(44);
    const view = new DataView(header);
    const writeAscii = (offset, text) => { for (let i = 0; i < text.length; i++) view.setUint8(offset + i, text.charCodeAt(i)); };
    writeAscii(0, 'RIFF');
    view.setUint32(4, 36 + pcm.length, true);
    writeAscii(8, 'WAVEfmt ');
    view.setUint32(16, 16, true);
    view.setUint16(20, 1, true);
    view.setUint16(22, 1, true);
    view.setUint32(24, RATE, true);
    view.setUint32(28, RATE * 2, true);
    view.setUint16(32, 2, true);
    view.setUint16(34, 16, true);
    writeAscii(36, 'data');
    view.setUint32(40, pcm.length, true);
    return concat(new Uint8Array(header), pcm);
  }

  function concat(a, b) {
    const out = new Uint8Array(a.length + b.length);
    out.set(a, 0);
    out.set(b, a.length);
    return out;
  }

  class VoiceRecorder {
    constructor(onLimit, onError) {
      this.onLimit = onLimit || (() => {});
      this.onError = onError || (() => {});
      this.ctx = null;
      this.stream = null;
      this.source = null;
      this.processor = null;
      this.chunks = [];
      this.samples = 0;
      this.active = false;
      this.limited = false;
    }

    async start() {
      if (this.active) throw new Error('already recording');
      this.stream = await navigator.mediaDevices.getUserMedia({
        audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true },
      });
      this.ctx = new (window.AudioContext || window.webkitAudioContext)({ sampleRate: RATE });
      this.source = this.ctx.createMediaStreamSource(this.stream);
      this.processor = this.ctx.createScriptProcessor(4096, 1, 1);
      this.chunks = [];
      this.samples = 0;
      this.limited = false;
      this.processor.onaudioprocess = (event) => {
        if (!this.active) return;
        const input = event.inputBuffer.getChannelData(0);
        this.chunks.push(new Float32Array(input));
        this.samples += input.length;
        if (this.samples >= RATE * MAX_SECONDS) {
          this.limited = true;
          this.onLimit();
        }
      };
      this.source.connect(this.processor);
      this.processor.connect(this.ctx.destination);
      this.active = true;
    }

    async finish() {
      if (!this.active && !this.ctx) return null;
      this.active = false;
      try { if (this.processor) this.processor.disconnect(); } catch (_) {}
      try { if (this.source) this.source.disconnect(); } catch (_) {}
      try { if (this.stream) this.stream.getTracks().forEach((t) => t.stop()); } catch (_) {}
      try { if (this.ctx) await this.ctx.close(); } catch (_) {}
      this.ctx = null; this.stream = null; this.source = null; this.processor = null;

      const rate = RATE;
      const total = this.samples;
      const floats = new Float32Array(total);
      let off = 0;
      for (const chunk of this.chunks) {
        const take = Math.min(chunk.length, total - off);
        floats.set(chunk.subarray(0, take), off);
        off += take;
        if (off >= total) break;
      }
      this.chunks = [];
      this.samples = 0;
      if (total < Math.floor(rate * MIN_SECONDS)) return null;
      const pcm = new Uint8Array(total * 2);
      const view = new DataView(pcm.buffer);
      for (let i = 0; i < total; i++) {
        const clamped = Math.max(-1, Math.min(1, floats[i]));
        view.setInt16(i * 2, clamped < 0 ? clamped * 0x8000 : clamped * 0x7fff, true);
      }
      return encodeWav(pcm);
    }
  }

  window.VoiceRecorder = VoiceRecorder;
  window.wavRate = RATE;
})();
