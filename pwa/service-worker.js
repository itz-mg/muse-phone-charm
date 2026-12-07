const CACHE_NAME = 'muse-phone-v2';
const ASSETS = [
  './',
  './index.html',
  './manifest.json',
  './css/style.css',
  './icons/muse_character.png',
  './js/crypto.js',
  './js/wire.js',
  './js/noise.js',
  './js/replies.js',
  './js/museconnection.js',
  './js/voice.js',
  './js/speech.js',
  './js/history.js',
  './js/pairing.js',
  './js/homeassistant.js',
  './js/standby.js',
  './js/app.js'
];

self.addEventListener('install', (event) => {
  event.waitUntil(caches.open(CACHE_NAME).then((cache) => cache.addAll(ASSETS).catch(() => {})));
  self.skipWaiting();
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) => Promise.all(keys.filter((key) => key !== CACHE_NAME).map((key) => caches.delete(key)))),
  );
  self.clients.claim();
});

self.addEventListener('fetch', (event) => {
  const request = event.request;
  if (request.method !== 'GET') return;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin) return;
  event.respondWith(
    caches.match(request).then((cached) => cached || fetch(request).catch(() => caches.match('./index.html'))),
  );
});
