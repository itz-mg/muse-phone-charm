/* Muse Phone PWA - Home Assistant REST client. */
'use strict';

(function () {
  const URL_KEY = 'ha_url';
  const TOKEN_KEY = 'ha_token';

  class HomeAssistant {
    constructor() {
      this.url = null;
      this.token = null;
      const url = localStorage.getItem(URL_KEY);
      const token = localStorage.getItem(TOKEN_KEY);
      if (url && token) { this.url = url; this.token = token; }
    }

    get isSignedIn() { return !!(this.url && this.token); }

    save(url, token) {
      this.url = String(url || '').trim().replace(/\/+$/, '');
      this.token = String(token || '').trim();
      localStorage.setItem(URL_KEY, this.url);
      localStorage.setItem(TOKEN_KEY, this.token);
    }

    signOut() {
      this.url = null;
      this.token = null;
      localStorage.removeItem(URL_KEY);
      localStorage.removeItem(TOKEN_KEY);
    }

    _headers() { return { Authorization: 'Bearer ' + this.token, 'Content-Type': 'application/json' }; }

    async _fetch(path, init) {
      if (!this.isSignedIn) throw new Error('not signed in');
      const response = await fetch(this.url + path, Object.assign({ headers: this._headers() }, init || {}));
      if (!response.ok) throw new Error('Home Assistant error ' + response.status);
      return response;
    }

    async getStates() {
      if (!this.isSignedIn) return [];
      const response = await this._fetch('/api/states');
      const states = await response.json();
      return (Array.isArray(states) ? states : [])
        .filter((s) => this.isControllable(s.entity_id))
        .map((s) => this._entity(s));
    }

    async getScenes() {
      if (!this.isSignedIn) return [];
      const response = await this._fetch('/api/states');
      const states = await response.json();
      return (Array.isArray(states) ? states : [])
        .filter((s) => s.entity_id && s.entity_id.indexOf('scene.') === 0)
        .map((s) => this._entity(s));
    }

    _entity(s) {
      const attributes = s.attributes || {};
      return {
        id: s.entity_id,
        name: attributes.friendly_name || s.entity_id,
        state: s.state,
        isOn: this.isOn(s.state),
        icon: this.iconFor(s.entity_id),
      };
    }

    toggleEntity(entityId) {
      const domain = String(entityId).split('.')[0];
      return this._fetch('/api/services/' + domain + '/toggle', {
        method: 'POST', body: JSON.stringify({ entity_id: entityId }),
      }).then(() => true);
    }

    turnOn(entityId) {
      const domain = String(entityId).split('.')[0];
      return this._fetch('/api/services/' + domain + '/turn_on', {
        method: 'POST', body: JSON.stringify({ entity_id: entityId }),
      }).then(() => true);
    }

    turnOff(entityId) {
      const domain = String(entityId).split('.')[0];
      return this._fetch('/api/services/' + domain + '/turn_off', {
        method: 'POST', body: JSON.stringify({ entity_id: entityId }),
      }).then(() => true);
    }

    triggerScene(sceneId) {
      return this._fetch('/api/services/scene/turn_on', {
        method: 'POST', body: JSON.stringify({ entity_id: sceneId }),
      }).then(() => true);
    }

    isOn(state) { return ['on', 'open', 'playing', 'unlocked'].indexOf(state) !== -1; }

    iconFor(entityId) {
      const domain = String(entityId).split('.')[0];
      return {
        light: '💡', switch: '🔌', fan: '🌀', cover: '🪟', climate: '🌡️',
        media_player: '🔊', lock: '🔒', input_boolean: '⬜', script: '📜',
        automation: '⚙️', scene: '🎬',
      }[domain] || '📱';
    }

    isControllable(entityId) {
      const domain = String(entityId).split('.')[0];
      return ['light', 'switch', 'fan', 'cover', 'climate', 'media_player', 'lock', 'input_boolean', 'script', 'automation'].indexOf(domain) !== -1;
    }
  }

  window.HomeAssistant = HomeAssistant;
})();
