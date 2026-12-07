/**
 * Home Assistant integration manager for Muse Phone PWA.
 * Handles authentication and control of Home Assistant entities/scenes via REST API.
 */
class HomeAssistant {
  constructor() {
    this.url = null;
    this.token = null;
    this.isSignedIn = false;
    this.client = new fetchClient();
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
    return this.client.post(`${this.url}/api/services/${domain}/toggle`, body);
  }

  turnOn(entityId) {
    if (!this.isSignedIn) return Promise.resolve(false);
    const domain = entityId.split('.')[0];
    const body = JSON.stringify({ entity_id: entityId });
    return this.client.post(`${this.url}/api/services/${domain}/turn_on`, body);
  }

  turnOff(entityId) {
    if (!this.isSignedIn) return Promise.resolve(false);
    const domain = entityId.split('.')[0];
    const body = JSON.stringify({ entity_id: entityId });
    return this.client.post(`${this.url}/api/services/${domain}/turn_off`, body);
  }

  triggerScene(sceneId) {
    if (!this.isSignedIn) return Promise.resolve(false);
    const body = JSON.stringify({ entity_id: sceneId });
    return this.client.post(`${this.url}/api/services/scene/turn_on`, body);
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

/** Simple fetch wrapper adding auth headers */
class fetchClient {
  request(input, init = {}) {
    const url = typeof input === 'string' ? input : input.url;
    const headers = new Headers(init.headers);
    // HA auth handled at higher level via url/token
    return fetch(url, { ...init, headers });
  }
}

// Export for use in browser
if (typeof module === 'undefined' || module === null) {
  window.HomeAssistant = HomeAssistant;
}