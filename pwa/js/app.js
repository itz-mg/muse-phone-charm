/**
 * Main app logic for Muse Phone PWA.
 * Ties together Muse SDK, StandBy mode, and Home Assistant.
 */
document.addEventListener('DOMContentLoaded', () => {
  // Initialize instances
  window.haInstance = new HomeAssistant();
  window.museInstance = new MuseSDK();
  window.standbyMode = new StandByMode();
  
  // Load stored auth
  window.haInstance.loadStoredAuth();
  
  // Muse instance callbacks
  window.museInstance.onVoiceCallback = (blob) => {
    console.log('Voice recorded:', blob.size, 'bytes');
    // In a full implementation, this would send to Muse server
    // and receive reply
  };
  
  window.museInstance.onTranscriptCallback = (transcript) => {
    if (transcript) {
      const conv = document.getElementById('conversation');
      const turn = document.createElement('div');
      turn.className = 'conversation-turn';
      turn.innerHTML = `<div class="user-message">${transcript}</div>`;
      conv.appendChild(turn);
      conv.scrollTop = conv.scrollHeight;
    }
  };
  
  // Status update
  window.museInstance.statusEl = document.getElementById('status-text');
  
  // Hold to Talk button
  const holdBtn = document.getElementById('hold-to-talk');
  if (holdBtn) {
    let isHolding = false;
    
    function startHold(e) {
      e.preventDefault();
      if (isHolding) return;
      isHolding = true;
      window.museInstance.startRecording();
    }
    
    function endHold(e) {
      e.preventDefault();
      if (!isHolding) return;
      isHolding = false;
      window.museInstance.stopRecording();
    }
    
    holdBtn.addEventListener('mousedown', startHold);
    holdBtn.addEventListener('mouseup', endHold);
    holdBtn.addEventListener('mouseleave', endHold);
    holdBtn.addEventListener('touchstart', startHold);
    holdBtn.addEventListener('touchend', endHold);
    holdBtn.addEventListener('touchcancel', endHold);
  }
  
  // Device controls button
  const controlsBtn = document.getElementById('device-controls');
  if (controlsBtn) {
    controlsBtn.addEventListener('click', () => {
      document.getElementById('controls-modal').classList.remove('hidden');
    });
  }
  
  // Controls modal handlers
  document.querySelectorAll('#controls-modal .modal-btn').forEach(btn => {
    btn.addEventListener('click', () => {
      const action = btn.dataset.action;
      switch (action) {
        case 'pair':
          window.museInstance.connect().then(success => {
            if (success) {
              document.getElementById('status-text').textContent = 'PAIRED';
            }
          });
          break;
        case 'settings':
          alert('Android settings not available in PWA. Use system settings.');
          break;
        case 'idle':
          document.getElementById('muse-screen').classList.remove('active');
          document.getElementById('standby-screen').classList.add('active');
          window.standbyMode.updateHaUI();
          window.standbyMode.startIdleTimer();
          break;
        case 'conversation':
          // Show conversation (already visible)
          break;
        case 'ha':
          document.getElementById('ha-signin-modal').classList.remove('hidden');
          break;
        case 'exit':
          alert('Exit to launcher not available in PWA');
          break;
        case 'close':
          document.getElementById('controls-modal').classList.add('hidden');
          break;
      }
      if (action !== 'close') {
        document.getElementById('controls-modal').classList.add('hidden');
      }
    });
  });
  
  // HA sign-in modal handlers
  const haSigninBtn = document.getElementById('ha-signin-btn');
  const haUrlInput = document.getElementById('ha-url');
  const haTokenInput = document.getElementById('ha-token');
  const haSignoutBtn = document.getElementById('ha-signout-btn');
  
  if (haSigninBtn) {
    haSigninBtn.addEventListener('click', () => {
      const url = haUrlInput.value.trim();
      const token = haTokenInput.value.trim();
      if (url && token) {
        window.haInstance.setUrl(url);
        window.haInstance.setToken(token);
        window.standbyMode.updateHaUI(true);
        document.getElementById('ha-signin-modal').classList.add('hidden');
      }
    });
  }
  
  if (haSignoutBtn) {
    haSignoutBtn.addEventListener('click', () => {
      window.haInstance.signOut();
      window.standbyMode.updateHaUI();
      document.getElementById('ha-signin-modal').classList.add('hidden');
    });
  }
  
  // Modal close buttons
  document.querySelectorAll('.modal-close').forEach(btn => {
    btn.addEventListener('click', () => {
      btn.closest('.modal').classList.add('hidden');
    });
  });
  
  // Close modal on outside click
  document.querySelectorAll('.modal').forEach(modal => {
    modal.addEventListener('click', (e) => {
      if (e.target === modal) {
        modal.classList.add('hidden');
      }
    });
  });
  
  // Standby exit (tap anywhere, except HA cards)
  const standbyScreen = document.getElementById('standby-screen');
  if (standbyScreen) {
    standbyScreen.addEventListener('click', (e) => {
      if (e.target.closest('.ha-entity-card')) return;
      window.standbyMode.returnToMuse();
    });
  }
  
  // Show Muse screen initially
  document.getElementById('muse-screen').classList.add('active');
  document.getElementById('standby-screen').classList.remove('active');
  
  // Start idle timer on Muse screen
  window.standbyMode.startIdleTimer();
  
  // Update HA UI with stored auth
  window.standbyMode.updateHaUI();
  
  // Show sign out button if already signed in
  if (window.haInstance.isSignedIn) {
    document.getElementById('ha-signout-btn').style.display = 'block';
  }
  
  // Landscape enforcement
  function lockLandscape() {
    if (screen.orientation && screen.orientation.lock) {
      screen.orientation.lock('landscape').catch(() => {});
    }
  }
  
  document.addEventListener('click', lockLandscape, { once: true });
  
  // Handle orientation change
  window.addEventListener('orientationchange', () => {
    if (window.orientation === 0 || window.orientation === 180) {
      // Portrait - lock to landscape
      lockLandscape();
    }
  });
});