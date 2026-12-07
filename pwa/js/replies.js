/* Muse Phone PWA - port of transport/ReplyTracker.kt (Apache-2.0, Meta Platforms). */
'use strict';

(function () {
  class ReplyTracker {
    constructor(onUserTranscript, onReply) {
      this.onUserTranscript = onUserTranscript || (() => {});
      this.onReply = onReply || (() => {});
      this.active = false;
      this.acked = false;
      this.lastSeq = 0;
      this.userMessageId = null;
      this.userIds = new Set();
      this.messageIds = new Set();
      this.finished = new Set();
      this.lengths = new Map();
      this.pending = [];
      this.userText = null;
    }

    begin() {
      this.active = true;
      this.acked = false;
      this.userMessageId = null;
      this.userText = null;
      this.userIds.clear();
      this.messageIds.clear();
      this.finished.clear();
      this.lengths.clear();
      this.pending = [];
    }

    cancel() { this.active = false; this.pending = []; }

    ack(text) {
      const json = JSON.parse(text);
      const payload = json.result || json;
      this.userMessageId = (payload.message_id && String(payload.message_id).trim()) || null;
      for (const key of ['message_id', 'reply_to_message_id']) {
        const value = payload[key];
        if (value && String(value).trim()) this.userIds.add(String(value));
      }
      if (this.userIds.size === 0) throw new Error('missing turn acknowledgement');
      this.acked = true;
      for (const p of this.pending) this.deliver(p);
      this.pending = [];
    }

    event(text) {
      if (!text || !text.trim()) return;
      let json;
      try { json = JSON.parse(text); } catch (_) { throw new Error('invalid subscription event'); }
      if (json.type !== 'event') return;
      const seq = Number(json.seq || 0);
      if (seq > 0 && seq <= this.lastSeq && json.event !== 'message.user') return;
      this.lastSeq = Math.max(seq, this.lastSeq);
      if (!this.active) return;
      if (!this.acked) {
        if (this.pending.length >= 128) throw new Error('too many early events');
        this.pending.push(json);
      } else {
        this.deliver(json);
      }
    }

    deliver(json) {
      const event = json.event;
      if (!['message.user', 'delta.message_start', 'delta.text_append', 'delta.message_done', 'message.assistant'].includes(event)) return;
      const payload = json.payload;
      if (!payload) return;
      const id = [payload.message_id, json.message_id, payload.id].find((v) => v && String(v).length) || '';
      if (event === 'message.user') {
        if (id === this.userMessageId) {
          const text = transcriptionText(payload);
          if (text && text !== this.userText) { this.userText = text; this.onUserTranscript(text); }
        }
        return;
      }
      const parent = [payload.reply_to_message_id, payload.parent_message_id].find((v) => v && String(v).length) || '';
      if (!id || this.finished.has(id)) return;
      if (!this.messageIds.has(id)) {
        if (parent && !this.userIds.has(parent) && !this.messageIds.has(parent)) return;
        if (this.messageIds.size >= 16) throw new Error('too many reply messages');
        this.messageIds.add(id);
      }
      if (event === 'delta.text_append') {
        const text = payload.text || '';
        this.lengths.set(id, (this.lengths.get(id) || 0) + text.length);
        this.onReply(id, text, false);
      }
      if (event === 'delta.message_done' || (event === 'message.assistant' && payload.display_text_ready !== false)) {
        const text = replyText(payload);
        if (!text && !(this.lengths.get(id) || 0)) return;
        this.finished.add(id);
        this.onReply(id, text, true);
      }
    }
  }

  function replyText(payload) {
    for (const key of ['display_text', 'content']) {
      const value = payload[key];
      if (typeof value === 'string' && value.trim()) return value;
    }
    const messages = payload.transcript && payload.transcript.messages;
    if (!Array.isArray(messages)) return '';
    const texts = [];
    for (const message of messages) {
      if (!message || message.role !== 'assistant') continue;
      const blocks = message.content;
      if (!Array.isArray(blocks)) continue;
      let joined = '';
      for (const block of blocks) {
        if (block && block.type === 'text' && typeof block.text === 'string') joined += block.text;
      }
      if (joined) texts.push(joined);
    }
    return texts.join('\n\n');
  }

  function transcriptionText(payload) {
    const value = payload.display_text;
    if (typeof value !== 'string') return null;
    const text = value.split('\n[file:')[0].trim();
    return text && text !== '[Voice note]' ? text : null;
  }

  /** WAV transcription is exposed only on the exact acknowledged user message. */
  function userTranscript(history, messageId) {
    if (!messageId || !history || !history.ok) return null;
    const events = history.result && history.result.chat_events;
    if (!Array.isArray(events)) return null;
    for (const event of events) {
      if (!event || event.event_name !== 'message.user' || event.message_id !== messageId) continue;
      const text = transcriptionText(event);
      if (text) return text;
    }
    return null;
  }

  window.ReplyTracker = ReplyTracker;
  window.replyUserTranscript = userTranscript;
})();
