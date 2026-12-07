/**
 * StandBy mode for Muse Phone PWA.
 * Apple iPhone StandBy style with live clock and Home Assistant controls.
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

  init() {
    this.startClock();
    this.setupTouchListener();
    this.updateHaUI();
  }

  /** Start the live clock (updates every second) */
  startClock() {
    this.updateClock();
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
    }, 300);
  }

  /** Update HA UI based on sign-in status */
  updateHaUI(signedIn) {
    // Check if already signed in from localStorage
    if (signedIn === undefined) {
      const ha = window.haInstance;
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
    }
  }

  loadHaEntities() {
    const ha = window.haInstance;
    if (!ha || !ha.isSignedIn) return this.showSignIn();
    
    ha.getStates().then(entities => {
      this.haControls.innerHTML = '';
      
      // Entity cards header
      const header = document.createElement('div');
      header.style.fontSize = '12px';
      header.style.color = '#787369';
      header.style.textTransform = 'uppercase';
      header.style.letterSpacing = '1px';
      header.textContent = 'Entities';
      this.haControls.appendChild(header);
      
      entities.slice(0, 6).forEach(entity => {
        const card = this.createEntityCard(entity);
        this.haControls.appendChild(card);
      });
      
      // Scenes section
      ha.getScenes().then(scenes => {
        if (scenes.length > 0) {
          const sceneTitle = document.createElement('div');
          sceneTitle.style.fontSize = '12px';
          sceneTitle.style.color = '#787369';
          sceneTitle.style.textTransform = 'uppercase';
          sceneTitle.style.letterSpacing = '1px';
          sceneTitle.style.marginTop = '16px';
          sceneTitle.textContent = 'Scenes';
          this.haControls.appendChild(sceneTitle);
          
          scenes.slice(0, 4).forEach(scene => {
            const card = this.createSceneCard(scene);
            this.haControls.appendChild(card);
          });
        }
      });
    }).catch(err => {
      console.error('Failed to load HA entities:', err);
      this.showSignIn();
    });
  }

  createEntityCard(entity) {
    const card = document.createElement('div');
    card.className = 'ha-entity-card';
    card.innerHTML = `
      <span class="ha-entity-icon">${entity.icon}</span>
      <span class="ha-entity-name">${entity.name}</span>
      <span class="ha-entity-state ${entity.isOn ? 'on' : 'off'}">${entity.isOn ? 'On' : 'Off'}</span>
    `;
    
    card.addEventListener('click', () => {
      // Animate press
      card.style.transform = 'scale(0.96)';
      setTimeout(() => card.style.transform = '', 80);
      
      // Toggle entity
      ha.toggleEntity(entity.id).then(success => {
        if (success) {
          // Update display
          const stateEl = card.querySelector('.ha-entity-state');
          stateEl.textContent = ha.isOn(entity.state) ? 'On' : 'Off';
          stateEl.className = `ha-entity-state ${ha.isOn(entity.state) ? 'on' : 'off'}`;
        }
      });
    });
    
    card.addEventListener('touchstart', (e) => {
      e.preventDefault();
      card.style.transform = 'scale(0.96)';
    });
    
    card.addEventListener('touchend', () => {
      card.style.transform = '';
    });
    
    return card;
  }

  createSceneCard(scene) {
    const card = document.createElement('div');
    card.className = 'ha-entity-card';
    card.innerHTML = `
      <span class="ha-entity-icon">🎬</span>
      <span class="ha-entity-name">${scene.name}</span>
      <span class="ha-entity-state">Play</span>
    `;
    
    card.addEventListener('click', () => {
      card.style.transform = 'scale(0.96)';
      setTimeout(() => card.style.transform = '', 80);
      
      ha.triggerScene(scene.id).then(success => {
        if (success) {
          // Could show a brief confirmation
        }
      });
    });
    
    card.addEventListener('touchstart', (e) => {
      e.preventDefault();
      card.style.transform = 'scale(0.96)';
    });
    
    card.addEventListener('touchend', () => {
      card.style.transform = '';
    });
    
    return card;
  }

  showSignIn() {
    this.signinPrompt.style.display = 'block';
    this.haTitle.style.display = 'none';
    this.haControls.style.display = 'none';
  }
}

// Initialize on DOMContent
document.addEventListener('DOMContentLoaded', () => {
  window.standbyMode = new StandByMode();
  window.haInstance = new HomeAssistant();
  
  // Load stored auth
  window.haInstance.loadStoredAuth();
  window.standbyMode.updateHaUI();
  
  // Sign in modal handlers
  const signinBtn = document.getElementById('ha-signin-btn');
  const urlInput = document.getElementById('ha-url');
  const tokenInput = document.getElementById('ha-token');
  
  signinBtn.addEventListener('click', () => {
    const url = urlInput.value.trim();
    const token = tokenInput.value.trim();
    if (url && token) {
      window.haInstance.setUrl(url);
      window.haInstance.setToken(token);
      window.standbyMode.updateHaUI(true);
    }
  });
  
  // Sign out
  const signoutBtn = document.getElementById('ha-signout-btn');
  signoutBtn.addEventListener('click', () => {
    window.haInstance.signOut();
    window.standbyMode.updateHaUI();
  });
  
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
  document.getElementById('ha-signin-modal').addEventListener('click', (e) => {
    if (e.target === e.currentTarget) {
      document.getElementById('ha-signin-modal').classList.add('hidden');
    }
  });
  
  // Standby exit (tap anywhere)
  document.getElementById('standby-screen').addEventListener('click', (e) => {
    if (e.target.closest('.ha-entity-card')) return; // Don't exit if clicking entity
    window.standbyMode.returnToMuse();
  });
  
  // Idle timer start on first interaction
  window.standbyMode.startIdleTimer();
});