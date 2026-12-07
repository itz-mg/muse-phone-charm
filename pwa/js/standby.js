/**
 * StandBy mode for Muse Phone PWA.
 * Apple iPhone StandBy style with live clock and Home Assistant controls.
 * E-ink inspired minimalistic toggle buttons.
 */
class StandByMode {
  constructor() {
    this.clockEl = document.getElementById('standby-clock');
    this.dateEl = document.getElementById('standby-date');
    this.haControls = document.getElementById('ha-controls');
    this.signinPrompt = document.getElementById('signin-prompt');
    this.haTitle = document.querySelector('.standby-ha-title');
    this.lastTouchTime = Date.now();

    this.clockHandler = null;
    this.idleTimeout = null;
    this.idleMs = 30000; // 30 seconds

    this.init();
  }

  /** Convenience accessor for the shared HomeAssistant instance */
  get ha() {
    return window.haInstance;
  }

  init() {
    this.startClock();
    this.setupTouchListener();
    this.updateHaUI();
  }

  /** Start the live clock (updates every second) */
  startClock() {
    this.updateClock();
    clearInterval(this.clockHandler);
    this.clockHandler = setInterval(() => this.updateClock(), 1000);
  }

  updateClock() {
    const now = new Date();
    const hours = now.getHours();
    const minutes = now.getMinutes();
    const amPm = hours >= 12 ? 'PM' : 'AM';
    const displayHour = hours % 12 || 12;
    this.clockEl.textContent = `${displayHour}:${minutes < 10 ? '0' : ''}${minutes} ${amPm}`;

    const days = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
    const months = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
    this.dateEl.textContent = `${days[now.getDay()]}, ${months[now.getMonth()]} ${now.getDate()}`;
  }

  /** Start idle timeout - returns to Muse screen after 30s of inactivity */
  startIdleTimer() {
    this.lastTouchTime = Date.now();
    clearTimeout(this.idleTimeout);
    this.idleTimeout = setTimeout(() => this.returnToMuse(), this.idleMs);
  }

  setupTouchListener() {
    document.addEventListener('touchstart', () => {
      this.lastTouchTime = Date.now();
      this.startIdleTimer();
    }, { passive: true });

    document.addEventListener('mousedown', () => {
      this.lastTouchTime = Date.now();
      this.startIdleTimer();
    });
  }

  /** Return to Muse screen */
  returnToMuse() {
    clearInterval(this.clockHandler);
    document.body.classList.add('transition-out');
    setTimeout(() => {
      document.getElementById('muse-screen').classList.add('active');
      document.getElementById('standby-screen').classList.remove('active');
      document.body.classList.remove('transition-out');
      // Restart the clock when StandBy is opened again
      this.startClock();
    }, 300);
  }

  /** Update HA UI based on sign-in status */
  updateHaUI(signedIn) {
    // Check if already signed in from localStorage
    if (signedIn === undefined) {
      const ha = this.ha;
      signedIn = ha && ha.isSignedIn;
    }

    if (signedIn) {
      this.signinPrompt.style.display = 'none';
      this.haTitle.style.display = 'block';
      this.haControls.style.display = 'block';
      this.loadHaEntities();
    } else {
      this.signinPrompt.style.display = 'block';
      this.haTitle.style.display = 'none';
      this.haControls.style.display = 'none';
      this.haControls.innerHTML = '';
    }
  }

  loadHaEntities() {
    const ha = this.ha;
    if (!ha || !ha.isSignedIn) return this.showSignIn();

    ha.getStates().then(entities => {
      this.haControls.innerHTML = '';

      // Entity cards header
      const header = this.createSectionHeader('Devices');
      this.haControls.appendChild(header);

      entities.slice(0, 6).forEach(entity => {
        const card = this.createEntityCard(entity);
        this.haControls.appendChild(card);
      });

      // Scenes section
      return ha.getScenes().then(scenes => {
        if (scenes.length > 0) {
          const sceneTitle = this.createSectionHeader('Scenes');
          sceneTitle.style.marginTop = '20px';
          this.haControls.appendChild(sceneTitle);

          scenes.slice(0, 4).forEach(scene => {
            const card = this.createSceneCard(scene);
            this.haControls.appendChild(card);
          });
        }
      });
    }).catch(err => {
      console.error('Failed to load HA entities:', err);
      this.renderError();
    });
  }

  createSectionHeader(text) {
    const header = document.createElement('div');
    header.className = 'ha-section-header';
    header.textContent = text;
    return header;
  }

  /** Shown when the API call fails (offline / bad URL) without kicking to sign-in */
  renderError() {
    this.haControls.innerHTML = '';
    const msg = document.createElement('div');
    msg.className = 'ha-offline-msg';
    msg.textContent = 'Home Assistant unreachable — check connection';
    this.haControls.appendChild(msg);

    const retry = document.createElement('button');
    retry.type = 'button';
    retry.className = 'ha-retry-btn';
    retry.textContent = 'Retry';
    retry.addEventListener('click', (e) => {
      e.stopPropagation();
      this.loadHaEntities();
    });
    this.haControls.appendChild(retry);
  }

  /**
   * E-ink style entity button: name + actual toggle switch.
   * Clicking anywhere on the button toggles the entity.
   */
  createEntityCard(entity) {
    const ha = this.ha;
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = `ha-entity-card${entity.isOn ? ' is-on' : ''}`;

    const icon = document.createElement('span');
    icon.className = 'ha-entity-icon';
    icon.textContent = entity.icon || '●';

    const name = document.createElement('span');
    name.className = 'ha-entity-name';
    name.textContent = entity.name;

    // Real toggle switch (e-ink look: paper track, ink knob)
    const toggle = document.createElement('span');
    toggle.className = 'ha-toggle';
    const knob = document.createElement('span');
    knob.className = 'ha-toggle-knob';
    toggle.appendChild(knob);

    btn.appendChild(icon);
    btn.appendChild(name);
    btn.appendChild(toggle);

    const setState = (isOn) => {
      btn.classList.toggle('is-on', isOn);
    };

    const doToggle = () => {
      if (btn.disabled) return;
      btn.classList.add('is-busy');
      Promise.resolve(ha.toggleEntity(entity.id))
        .then(success => {
          if (success) {
            // Optimistically flip; next refresh corrects any drift
            entity.isOn = !entity.isOn;
            setState(entity.isOn);
          }
        })
        .catch(err => console.error('Toggle failed:', err))
        .finally(() => btn.classList.remove('is-busy'));
    };

    // Prevent the standby "tap anywhere to exit" handler from firing
    const stop = (e) => e.stopPropagation();
    btn.addEventListener('click', (e) => {
      stop(e);
      doToggle();
    });
    btn.addEventListener('touchstart', stop, { passive: true });

    return btn;
  }

  /** E-ink style scene button: name + "Run" affordance (scenes trigger, not toggle) */
  createSceneCard(scene) {
    const ha = this.ha;
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'ha-entity-card ha-scene-card';

    const icon = document.createElement('span');
    icon.className = 'ha-entity-icon';
    icon.textContent = '◆';

    const name = document.createElement('span');
    name.className = 'ha-entity-name';
    name.textContent = scene.name;

    const action = document.createElement('span');
    action.className = 'ha-scene-action';
    action.textContent = 'Run';

    btn.appendChild(icon);
    btn.appendChild(name);
    btn.appendChild(action);

    btn.addEventListener('click', (e) => {
      e.stopPropagation();
      if (btn.disabled) return;
      btn.classList.add('is-busy');
      Promise.resolve(ha.triggerScene(scene.id))
        .then(success => {
          if (success) {
            action.textContent = '✓';
            setTimeout(() => { action.textContent = 'Run'; }, 900);
          }
        })
        .catch(err => console.error('Scene trigger failed:', err))
        .finally(() => btn.classList.remove('is-busy'));
    });
    btn.addEventListener('touchstart', (e) => e.stopPropagation(), { passive: true });

    return btn;
  }

  showSignIn() {
    this.signinPrompt.style.display = 'block';
    this.haTitle.style.display = 'none';
    this.haControls.style.display = 'none';
  }
}

document.addEventListener('DOMContentLoaded', () => {
  if (window.__standbyInitialized) return; // app.js bootstrap owns handler wiring
  window.__standbyInitialized = true;

  if (!window.haInstance) window.haInstance = new HomeAssistant();
  if (!window.standbyMode) window.standbyMode = new StandByMode();

    // Sign in modal handlers
    const signinBtn = document.getElementById('ha-signin-btn');
    const urlInput = document.getElementById('ha-url');
    const tokenInput = document.getElementById('ha-token');

    if (signinBtn) {
      signinBtn.addEventListener('click', () => {
        const url = urlInput.value.trim();
        const token = tokenInput.value.trim();
        if (url && token) {
          window.haInstance.setUrl(url);
          window.haInstance.setToken(token);
          window.standbyMode.updateHaUI(true);
          document.getElementById('ha-signout-btn').style.display = 'block';
          document.getElementById('ha-signin-modal').classList.add('hidden');
        }
      });
    }

    // Sign out
    const signoutBtn = document.getElementById('ha-signout-btn');
    if (signoutBtn) {
      signoutBtn.addEventListener('click', () => {
        window.haInstance.signOut();
        window.standbyMode.updateHaUI();
        document.getElementById('ha-signin-modal').classList.add('hidden');
      });
    }

    // Modal open/close
    document.querySelectorAll('[data-action="ha"]').forEach(btn => {
      btn.addEventListener('click', () => {
        document.getElementById('ha-signin-modal').classList.remove('hidden');
      });
    });

    document.querySelectorAll('.modal-close').forEach(btn => {
      btn.addEventListener('click', () => {
        btn.closest('.modal').classList.add('hidden');
      });
    });

    // Close modal on outside click
    const haModal = document.getElementById('ha-signin-modal');
    if (haModal) {
      haModal.addEventListener('click', (e) => {
        if (e.target === haModal) {
          haModal.classList.add('hidden');
        }
      });
    }

    // Standby exit (tap anywhere except on an HA control)
    const standbyScreen = document.getElementById('standby-screen');
    if (standbyScreen) {
      standbyScreen.addEventListener('click', (e) => {
        if (e.target.closest('.ha-entity-card')) return; // Don't exit if clicking a control
        if (e.target.closest('.ha-retry-btn')) return;
        if (e.target.closest('#signin-prompt')) {
          document.getElementById('ha-signin-modal').classList.remove('hidden');
          return;
        }
        window.standbyMode.returnToMuse();
      });
    }

    // Idle timer start on first interaction
    window.standbyMode.startIdleTimer();
});
