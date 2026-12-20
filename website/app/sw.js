const CACHE_NAME = 'cliplist-pwa-v4';
const SHELL_ASSETS = [
  '/app/',
  '/app/index.html',
  '/app/app.css?v=4',
  '/app/vault.js?v=4',
  '/app/ai.js?v=4',
  '/app/views.js?v=4',
  '/app/app.js?v=4',
  '/app/manifest.webmanifest',
  '/app/apple-touch-icon.png',
  '/app/icon-512.png',
  '/favicon.svg',
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(SHELL_ASSETS)).then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))
    ).then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url);
  if (event.request.method !== 'GET') return;
  if (url.pathname.startsWith('/api/') || url.pathname.startsWith('/downloads/')) return;
  if (url.origin !== self.location.origin) return;

  if (url.pathname.startsWith('/app')) {
    event.respondWith(
      fetch(event.request)
        .then((res) => {
          if (res.ok) {
            const copy = res.clone();
            caches.open(CACHE_NAME).then((c) => c.put(event.request, copy));
          }
          return res;
        })
        .catch(() => caches.match(event.request).then((m) => m || caches.match('/app/index.html')))
    );
  }
});
