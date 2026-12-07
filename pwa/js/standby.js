/* Muse Phone PWA - StandBy mode (Apple StandBy-style clock + Home Assistant cards). */
'use strict';

(function () {
  class StandByMode {
    constructor(options) {
      this.ha = options.ha;
      this.onExit = options.onExit || (() => {});
      this.onSignIn = options.onSignIn || (() => {});
      this.isBusy = options.isBusy || (() => false);
      this.screen = document.getElementById('standby-screen');
      this.clockEl = document.getElementById('standby-clock');
      this.dateEl = document.getElementById('standby-date');
      this.listEl = document.getElementById('ha-list');
      this.signinEl = document.getElementById('ha-signin');
      this.timer = null;
      this.active = false;

      this.signinEl.addEventListener('click', (event) => {
        event.stopPropagation();
        this.onSignIn();
      });
      this.screen.addEventListener('click', (event) => {
        if (event.target.closest('.ha-card') || event.target.closest('.ha-signin')) return;
        this.exit();
      });
    }

    enter() {
      if (this.active) return;
      this.active = true;
      this.screen.classList.add('active');
      document.getElementById('muse-screen').classList.remove('active');
      this._updateClock();
      this.timer = setInterval(() => this._updateClock(), 1000);
      this.refresh();
    }

    exit() {
      if (!this.active) return;
      this.active = false;
      this.stop();
      this.screen.classList.remove('active');
      document.getElementById('muse-screen').classList.add('active');
      this.onExit();
    }

    stop() {
      if (this.timer) clearInterval(this.timer);
      this.timer = null;
    }

    _updateClock() {
      const now = new Date();
      const hours = now.getHours();
      const amPm = hours >= 12 ? 'PM' : 'AM';
      const hour = hours % 12 || 12;
      const minute = String(now.getMinutes()).padStart(2, '0');
      this.clockEl.textContent = hour + ':' + minute + ' ' + amPm;
      const days = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
      const months = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
      this.dateEl.textContent = days[now.getDay()] + ', ' + months[now.getMonth()] + ' ' + now.getDate();
    }

    async refresh() {
      if (!this.ha || !this.ha.isSignedIn) {
        this.signinEl.classList.remove('hidden');
        this.listEl.innerHTML = '';
        this.listEl.classList.add('hidden');
        return;
      }
      this.signinEl.classList.add('hidden');
      this.listEl.classList.remove('hidden');
      try {
        const entities = await this.ha.getStates();
        const scenes = await this.ha.getScenes();
        this._render(entities.slice(0, 8), scenes.slice(0, 4));
      } catch (error) {
        this.listEl.innerHTML = '';
        const note = document.createElement('div');
        note.className = 'ha-signin';
        note.textContent = 'Could not reach Home Assistant. Tap to update settings.';
        note.addEventListener('click', (event) => { event.stopPropagation(); this.onSignIn(); });
        this.listEl.appendChild(note);
      }
    }

    _render(entities, scenes) {
      this.listEl.innerHTML = '';
      for (const entity of entities) this.listEl.appendChild(this._card(entity, false));
      if (scenes.length) {
        const label = document.createElement('div');
        label.className = 'section-label';
        label.style.marginTop = '10px';
        label.textContent = 'Scenes';
        this.listEl.appendChild(label);
        for (const scene of scenes) this.listEl.appendChild(this._card(scene, true));
      }
      if (!entities.length && !scenes.length) {
        const empty = document.createElement('div');
        empty.className = 'empty';
        empty.textContent = 'No controllable devices found.';
        this.listEl.appendChild(empty);
      }
    }

    _card(entity, isScene) {
      const card = document.createElement('div');
      card.className = 'ha-card' + (entity.isOn ? ' on' : '');
      const icon = document.createElement('span');
      icon.className = 'ha-icon';
      icon.textContent = isScene ? '🎬' : entity.icon;
      const name = document.createElement('span');
      name.className = 'ha-name';
      name.textContent = entity.name;
      const state = document.createElement('span');
      state.className = 'ha-state';
      state.textContent = isScene ? 'Run' : (entity.isOn ? 'On' : 'Off');
      card.append(icon, name, state);

      card.addEventListener('click', async (event) => {
        event.stopPropagation();
        card.style.transform = 'scale(0.97)';
        setTimeout(() => { card.style.transform = ''; }, 90);
        try {
          if (isScene) await this.ha.triggerScene(entity.id);
          else await this.ha.toggleEntity(entity.id);
          this.refresh();
        } catch (_) { /* surfaced by refresh */ }
      });
      return card;
    }
  }

  window.StandByMode = StandByMode;
})();
