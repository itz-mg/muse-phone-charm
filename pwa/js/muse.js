/**
 * Muse SDK / BLE integration for Muse Phone PWA.
 * Uses Web Bluetooth API for BLE connection and MediaRecorder for voice.
 * Note: Full Noise-encrypted Muse protocol port is complex;
 * this provides the BLE/voice infrastructure skeleton.
 */
class MuseSDK {
  constructor() {
    this.bluetoothAdapter = null;
    this.connectedDevice = null;
    this.museConnection = null;
    this.recorder = null;
    this.isRecording = false;
    this.voiceChunks = [];
    this.onVoiceCallback = null;
    this.onTranscriptCallback = null;
    this.statusEl = document.getElementById('status-text');
  }

  /** Check if Web Bluetooth is supported */
  get supported() {
    return !!navigator.bluetooth;
  }

  /** Scan for Muse devices */
  async scan(callback) {
    if (!this.supported) {
      callback({error: 'Web Bluetooth not supported'});
      return;
    }
    
    try {
      this.bluetoothAdapter = await navigator.bluetooth.requestDevice({
        filters: [{ namePrefix: 'Muse' }, { services: ['generic'] }],
        optionalServices: ['battery_service']
      });
      
      this.connectedDevice = this.bluetoothAdapter;
      callback({success: true, device: this.connectedDevice});
      
      // Listen for disconnect
      this.connectedDevice.addEventListener('gattserverdisconnected', () => {
        this.connected = false;
        this.statusEl.textContent = 'DISCONNECTED';
      });
      
    } catch (err) {
      callback({error: err.message});
    }
  }

  /** Connect to a previously-scanned Muse device */
  async connect() {
    if (!this.connectedDevice) {
      // Request new device
      await this.scan();
    }
    
    if (!this.connectedDevice) return;
    
    try {
      this.museServer = await this.connectedDevice.gatt.connect();
      this.statusEl.textContent = 'SCANNING SERVICES...';
      
      // Discover services - this is where the Muse service UUID would be found
      const services = await this.museServer.getServices();
      this.statusEl.textContent = 'DEVICE FOUND';
      
      return true;
    } catch (err) {
      console.error('Connection failed:', err);
      this.statusEl.textContent = 'CONNECTION FAILED';
      return false;
    }
  }

  /** Start voice recording using MediaRecorder */
  startRecording() {
    if (this.isRecording) return;
    
    navigator.mediaDevices.getUserMedia({ audio: true })
      .then(stream => {
        this.recorder = new MediaRecorder(stream, {
          mimeType: 'audio/wav'
        });
        
        this.recorder.ondataavailable = (e) => {
          if (e.data.size > 0) {
            this.voiceChunks.push(e.data);
          }
        };
        
        this.recorder.onstop = () => {
          const blob = new Blob(this.voiceChunks, { type: 'audio/wav' });
          this.processRecording(blob);
        };
        
        this.recorder.start();
        this.isRecording = true;
        this.voiceChunks = [];
        this.statusEl.textContent = 'LISTENING';
      })
      .catch(err => {
        console.error('Mic error:', err);
        this.statusEl.textContent = 'MIC PERMISSION DENIED';
      });
  }

  stopRecording() {
    if (!this.recorder || !this.isRecording) return;
    this.recorder.stop();
    this.isRecording = false;
    this.statusEl.textContent = 'READY';
  }

  /** Process recorded audio - send to Muse or fetch transcript */
  processRecording(blob) {
    if (this.onVoiceCallback) {
      this.onVoiceCallback(blob);
    }
    
    // Try to get transcript via Web Speech API or backend
    this.getTranscriptFromBlob(blob);
  }

  async getTranscriptFromBlob(blob) {
    // Create a file from blob for Web Speech API
    const file = new File([blob], 'recording.wav', { type: 'audio/wav' });
    
    // Use Web Speech API for basic speech-to-text
    const speechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (speechRecognition) {
      const recognition = new speechRecognition();
      recognition.interimResults = false;
      recognition.lang = 'en-US';
      
      return new Promise((resolve) => {
        recognition.onresult = (e) => {
          const transcript = e.results[0][0].transcript;
          resolve(transcript);
        };
        
        recognition.onerror = () => resolve('');
        recognition.start();
        
        // Stop after 10 seconds
        setTimeout(() => { recognition.stop(); resolve(''); }, 10000);
      }).then(transcript => {
        if (this.onTranscriptCallback) {
          this.onTranscriptCallback(transcript);
        }
        this.statusEl.textContent = 'READY';
      });
    } else {
      // No SpeechRecognition - placeholder for backend transcript fetch
      this.statusEl.textContent = 'READY';
    }
  }

  /** Text-to-Speech using Web Speech API */
  speak(text) {
    const speechSynthesis = window.speechSynthesis;
    if (!speechSynthesis) return;
    
    const utterance = new SpeechSynthesisUtterance(text);
    utterance.rate = 1;
    utterance.pitch = 1;
    utterance.volume = 1;
    
    // Try to use a natural voice
    const voices = speechSynthesis.getVoices();
    const naturalVoice = voices.find(v => v.name.includes('Google') || v.name.includes('Samantha'));
    if (naturalVoice) utterance.voice = naturalVoice;
    
    speechSynthesis.speak(utterance);
  }

  /** Disconnect from Muse device */
  disconnect() {
    if (this.museServer) {
      this.museServer.disconnect();
    }
    if (this.recorder) {
      this.recorder.stop();
    }
    this.isRecording = false;
    this.statusEl.textContent = 'NOT PAIRED';
  }
}

// Export
if (typeof module === 'undefined' || module === null) {
  window.MuseSDK = MuseSDK;
}