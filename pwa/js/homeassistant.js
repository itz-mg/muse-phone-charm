/**
 * Home Assistant integration manager for Muse Phone PWA.
 * Handles authentication and control of Home Assistant entities/scenes via REST API.
 */
class HomeAssistant {
  constructor() {
    this.url = null;
    this.token = null;
    this.isSignedIn = false;
    this.client = new fetchClient(this);
  }

  setUrl(url) {
    this.url = url.trimEnd('/');
    this.persistAuth();
    this.isSignedIn = !!this.url && !!this.token;
  }

  setToken(token) {
    this.token = token.trim();
    this.persistAuth();
    this.isSignedIn = !!this.url && !!this.token;
  }

  signOut() {
    this.url = null;
    this.token = null;
    this.isSignedIn = false;
    // Remove from storage
    localStorage.removeItem('ha_url');
    localStorage.removeItem('ha_token');
  }

  getStates() {
    if (!this.isSignedIn) return Promise.resolve([]);
    return this.client.get(`${this.url}/api/states`)
      .then(resp => {
        if (!resp.ok) throw new Error('HA API error');
        return resp.json();
      })
      .then(states => {
        return states
          .filter(s => this.isControllable(s.entity_id))
          .map(s => ({
            id: s.entity_id,
            name: s.attributes.friendly_name || s.entity_id,
            state: s.state,
            isOn: this.isOn(s.state),
            icon: this.iconFor(s.entity_id)
          }));
      });
  }

  getScenes() {
    if (!this.isSignedIn) return Promise.resolve([]);
    return this.client.get(`${this.url}/api/states`)
      .then(resp => {
        if (!resp.ok) throw new Error('HA API error');
        return resp.json();
      })
      .then(states => {
        return states
          .filter(s => s.entity_id.startsWith('scene.'))
          .map(s => ({
            id: s.entity_id,
            name: s.attributes.friendly_name || s.entity_id,
            state: s.state,
            icon: this.iconFor(s.entity_id)
          }));
      });
  }

  toggleEntity(entityId) {
    if (!this.isSignedIn) return Promise.resolve(false);
    const domain = entityId.split('.')[0];
    const body = JSON.stringify({ entity_id: entityId });
    return this.client.post(`${this.url}/api/services/${domain}/toggle`, body)
      .then(resp => resp.ok);
  }

  turnOn(entityId) {
    if (!this.isSignedIn) return Promise.resolve(false);
    const domain = entityId.split('.')[0];
    const body = JSON.stringify({ entity_id: entityId });
    return this.client.post(`${this.url}/api/services/${domain}/turn_on`, body)
      .then(resp => resp.ok);
  }

  turnOff(entityId) {
    if (!this.isSignedIn) return Promise.resolve(false);
    const domain = entityId.split('.')[0];
    const body = JSON.stringify({ entity_id: entityId });
    return this.client.post(`${this.url}/api/services/${domain}/turn_off`, body)
      .then(resp => resp.ok);
  }

  triggerScene(sceneId) {
    if (!this.isSignedIn) return Promise.resolve(false);
    const body = JSON.stringify({ entity_id: sceneId });
    return this.client.post(`${this.url}/api/services/scene/turn_on`, body)
      .then(resp => resp.ok);
  }

  // Utils
  isOn(state) {
    return ['on', 'open', 'playing', 'unlocked'].includes(state);
  }

  iconFor(entityId) {
    const domain = entityId.split('.')[0];
    return {
      light: '💡', switch: '🔌', fan: '🌀', cover: '🪟',
      climate: '🌡️', media_player: '🔊', lock: '🔒',
      input_boolean: '⬜', script: '📜', automation: '⚙️',
      scene: '🎬'
    }[domain] || '📱';
  }

  isControllable(entityId) {
    const domain = entityId.split('.')[0];
    return [
      'light', 'switch', 'fan', 'cover', 'climate',
      'media_player', 'lock', 'input_boolean', 'script', 'automation'
    ].includes(domain);
  }

  persistAuth() {
    if (this.url && this.token) {
      localStorage.setItem('ha_url', this.url);
      localStorage.setItem('ha_token', this.token);
    } else {
      localStorage.removeItem('ha_url');
      localStorage.removeItem('ha_token');
    }
  }

  loadStoredAuth() {
    const url = localStorage.getItem('ha_url');
    const token = localStorage.getItem('ha_token');
    if (url && token) {
      this.setUrl(url);
      this.setToken(token);
    }
  }
}

/** Simple fetch wrapper adding Home Assistant auth headers */
class fetchClient {
  constructor(ha) {
    this.ha = ha || null;
  }

  buildHeaders(init = {}) {
    const headers = new Headers(init.headers);
    if (!headers.has('Authorization') && this.ha && this.ha.token) {
      headers.set('Authorization', `Bearer ${this.ha.token}`);
    }
    return headers;
  }

  request(input, init = {}) {
    const url = typeof input === 'string' ? input : input.url;
    return fetch(url, { ...init, headers: this.buildHeaders(init) });
  }

  get(url, init = {}) {
    return fetch(url, { ...init, method: 'GET', headers: this.buildHeaders(init) });
  }

  post(url, body, init = {}) {
    const headers = this.buildHeaders(init);
    if (!headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json');
    }
    return fetch(url, { ...init, method: 'POST', body, headers });
  }
}

// Export for use in browser (script tags have no `module`, so this always runs there)
if (typeof module === 'undefined') {
  window.HomeAssistant = HomeAssistant;
  window.fetchClient = fetchClient;
} else if (typeof window !== 'undefined') {
  // Dual-use: also expose on window when a browser global exists
  window.HomeAssistant = HomeAssistant;
  window.fetchClient = fetchClient;
}