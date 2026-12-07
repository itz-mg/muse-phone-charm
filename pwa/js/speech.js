/* Muse Phone PWA - port of SpeechOutput.kt using the Web Speech API. */
'use strict';

(function () {
  class SpeechOutput {
    constructor(onState) {
      this.onState = onState || (() => {});
      this.queue = [];
      this.speaking = false;
      this.closed = false;
      this.voice = null;
      this.synth = window.speechSynthesis || null;
      if (this.synth) {
        const pick = () => {
          const voices = this.synth.getVoices();
          this.voice = voices.find((v) => /en-US/i.test(v.lang) && /natural|google|samantha/i.test(v.name)) ||
            voices.find((v) => /en-US/i.test(v.lang)) || voices[0] || null;
        };
        pick();
        this.synth.onvoiceschanged = pick;
      }
    }

    get hasPlayback() { return this.speaking || this.queue.length > 0; }

    speak(text) {
      if (this.closed || !text || !text.trim()) return;
      if (!this.synth) { this.onState('SPEECH UNAVAILABLE'); return; }
      for (const part of chunkText(text, 180)) this.queue.push(part);
      this.drain();
    }

    drain() {
      if (this.speaking || this.queue.length === 0) return;
      const text = this.queue.shift();
      const utterance = new SpeechSynthesisUtterance(text);
      utterance.rate = 1;
      utterance.pitch = 1;
      utterance.volume = 1;
      if (this.voice) utterance.voice = this.voice;
      utterance.onstart = () => { this.speaking = true; this.onState('MUSE IS SPEAKING'); };
      utterance.onend = () => {
        this.speaking = false;
        if (this.queue.length) this.drain();
        else this.onState('READY');
      };
      utterance.onerror = () => {
        this.speaking = false;
        this.queue = [];
        this.onState('SPEECH FAILED');
      };
      this.synth.speak(utterance);
    }

    stop() {
      this.queue = [];
      this.speaking = false;
      if (this.synth) this.synth.cancel();
    }

    close() { this.closed = true; this.stop(); }
  }

  function chunkText(text, size) {
    if (text.length <= size) return [text];
    const parts = [];
    let rest = text;
    while (rest.length > size) {
      let cut = rest.lastIndexOf('. ', size);
      if (cut < size * 0.5) cut = rest.lastIndexOf(' ', size);
      if (cut < size * 0.5) cut = size;
      parts.push(rest.slice(0, cut + 1).trim());
      rest = rest.slice(cut + 1).trim();
    }
    if (rest) parts.push(rest);
    return parts.length ? parts : [text];
  }

  window.SpeechOutput = SpeechOutput;
})();
