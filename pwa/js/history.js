/* Muse Phone PWA - port of DisplayHistory.kt (local text-only conversation history). */
'use strict';

(function () {
  const KEY = 'muse-display-history';

  function encodeHistory(turns) {
    return JSON.stringify(turns.map((turn) => ({
      user: turn.user === undefined ? null : turn.user,
      replies: Array.from(turn.replies.entries()).map(([id, text]) => ({ id, text })),
    })));
  }

  function decodeHistory(text) {
    const rows = JSON.parse(text);
    if (!Array.isArray(rows)) return [];
    return rows.map((row) => {
      const replies = new Map();
      const list = Array.isArray(row.replies) ? row.replies : [];
      for (const reply of list) replies.set(reply.id, reply.text);
      return { user: row.user === null || row.user === undefined ? null : row.user, replies };
    });
  }

  class DisplayHistory {
    load() {
      try {
        const text = localStorage.getItem(KEY);
        return text ? decodeHistory(text) : [];
      } catch (_) {
        return [];
      }
    }

    save(turns) {
      try {
        localStorage.setItem(KEY, encodeHistory(turns));
        return true;
      } catch (_) {
        return false;
      }
    }

    clear() {
      try { localStorage.removeItem(KEY); } catch (_) {}
    }
  }

  function answerOf(turn) { return Array.from(turn.replies.values()).join('\n\n'); }

  window.DisplayHistory = DisplayHistory;
  window.answerOf = answerOf;
})();
