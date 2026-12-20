(() => {
  'use strict';

  const CATEGORIES = [
    'Places & Travel',
    'Food & Recipes',
    'Tools & Apps',
    'Books & Media',
    'Business & Content',
    'Fitness & Health',
    'Shopping',
    'How-To & Tips',
    'Other',
  ];

  const ENGINES = [
    { id: 'cloudflare', label: 'Web AI', icon: '\u26A1' },
    { id: 'gemini', label: 'Gemini', icon: '\u2726' },
    { id: 'server', label: 'Server', icon: '\u2601' },
  ];

  const SETTINGS_KEY = 'cliplist.settings.v1';
  const SCHEME_KEY = 'cliplist.colorScheme';
  const BANNER_DISMISSED_KEY = 'cliplist.iosBannerDismissed';
  const SAMPLES_SEEDED_KEY = 'cliplist.samplesSeeded.v1';
  const DB_NAME = 'cliplist_web_vault';
  const DB_STORE = 'clips';

  const dom = {
    libraryStatus: document.getElementById('libraryStatus'),
    categoryChips: document.getElementById('categoryChips'),
    clipsGrid: document.getElementById('clipsGrid'),
    emptyState: document.getElementById('emptyState'),
    emptyStateText: document.getElementById('emptyStateText'),
    searchInput: document.getElementById('searchInput'),
    clearSearchBtn: document.getElementById('clearSearchBtn'),
    iosInstallBanner: document.getElementById('iosInstallBanner'),
    dockEngineBtn: document.getElementById('dockEngineBtn'),
    dockEngineLabel: document.getElementById('dockEngineLabel'),
    dockAskAiBtn: document.getElementById('dockAskAiBtn'),
    dockSaveBtn: document.getElementById('dockSaveBtn'),
    saveDialog: document.getElementById('saveDialog'),
    saveForm: document.getElementById('saveForm'),
    saveUrlInput: document.getElementById('saveUrlInput'),
    saveNotesInput: document.getElementById('saveNotesInput'),
    saveCategorySelect: document.getElementById('saveCategorySelect'),
    saveStatusBanner: document.getElementById('saveStatusBanner'),
    saveSubmitBtn: document.getElementById('saveSubmitBtn'),
    detailDialog: document.getElementById('detailDialog'),
    detailPlatformBadge: document.getElementById('detailPlatformBadge'),
    detailOriginalLink: document.getElementById('detailOriginalLink'),
    detailHeroWrap: document.getElementById('detailHeroWrap'),
    detailThumbImg: document.getElementById('detailThumbImg'),
    detailTitle: document.getElementById('detailTitle'),
    detailMeta: document.getElementById('detailMeta'),
    detailSummary: document.getElementById('detailSummary'),
    detailChecklistCount: document.getElementById('detailChecklistCount'),
    detailChecklist: document.getElementById('detailChecklist'),
    addStepForm: document.getElementById('addStepForm'),
    newStepInput: document.getElementById('newStepInput'),
    detailLinksSection: document.getElementById('detailLinksSection'),
    detailLinksList: document.getElementById('detailLinksList'),
    detailRawSection: document.getElementById('detailRawSection'),
    detailRawText: document.getElementById('detailRawText'),
    chatDialog: document.getElementById('chatDialog'),
    chatContextSub: document.getElementById('chatContextSub'),
    chatMessages: document.getElementById('chatMessages'),
    chatPromptSuggestions: document.getElementById('chatPromptSuggestions'),
    chatForm: document.getElementById('chatForm'),
    chatInput: document.getElementById('chatInput'),
    chatSendBtn: document.getElementById('chatSendBtn'),
    settingsDialog: document.getElementById('settingsDialog'),
    themeSegmented: document.getElementById('themeSegmented'),
    engineModeSelect: document.getElementById('engineModeSelect'),
    geminiKeyInput: document.getElementById('geminiKeyInput'),
    serverUrlInput: document.getElementById('serverUrlInput'),
    serverTokenInput: document.getElementById('serverTokenInput'),
    serverTestStatus: document.getElementById('serverTestStatus'),
    importFileInput: document.getElementById('importFileInput'),
    toast: document.getElementById('toast'),
  };

  function loadSettings() {
    try {
      const parsed = JSON.parse(localStorage.getItem(SETTINGS_KEY) || '{}');
      return {
        engine: ['cloudflare', 'gemini', 'server'].includes(parsed.engine) ? parsed.engine : 'cloudflare',
        geminiKey: typeof parsed.geminiKey === 'string' ? parsed.geminiKey : '',
        serverUrl: typeof parsed.serverUrl === 'string' ? parsed.serverUrl : '',
        serverToken: typeof parsed.serverToken === 'string' ? parsed.serverToken : '',
      };
    } catch {
      return { engine: 'cloudflare', geminiKey: '', serverUrl: '', serverToken: '' };
    }
  }

  const state = {
    clips: [],
    selectedCategory: 'All',
    searchQuery: '',
    activeClipId: null,
    chatFocusClipId: null,
    chatMessages: [],
    settings: loadSettings(),
  };

  function updateDockEngineUI() {
    const current = ENGINES.find((e) => e.id === state.settings.engine) || ENGINES[0];
    dom.dockEngineLabel.textContent = current.label;
    const iconSpan = dom.dockEngineBtn.querySelector('.dock-icon');
    if (iconSpan) iconSpan.textContent = current.icon;
  }

  function saveSettings() {
    try {
      localStorage.setItem(SETTINGS_KEY, JSON.stringify(state.settings));
    } catch {}
    updateDockEngineUI();
  }

  function getSavedScheme() {
    try {
      const val = localStorage.getItem(SCHEME_KEY);
      return val === 'light' || val === 'dark' ? val : 'system';
    } catch {
      return 'system';
    }
  }

  function applyColorScheme(mode) {
    const meta = document.querySelector('meta[name="color-scheme"]');
    if (mode === 'light' || mode === 'dark') {
      try { localStorage.setItem(SCHEME_KEY, mode); } catch {}
      if (meta) meta.content = mode;
    } else {
      try { localStorage.removeItem(SCHEME_KEY); } catch {}
      if (meta) meta.content = 'light dark';
    }
    for (const btn of dom.themeSegmented.querySelectorAll('.seg-btn')) {
      btn.setAttribute('aria-checked', String(btn.dataset.theme === mode));
    }
  }

  function showToast(msg) {
    dom.toast.textContent = msg;
    dom.toast.hidden = false;
    clearTimeout(showToast._t);
    showToast._t = setTimeout(() => { dom.toast.hidden = true; }, 2800);
  }

  function el(tag, attrs = {}, children = []) {
    const node = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
      if (k === 'className') node.className = v;
      else if (k === 'text') node.textContent = v;
      else if (k === 'dataset') Object.assign(node.dataset, v);
      else if (v !== undefined && v !== null) node.setAttribute(k, String(v));
    }
    for (const child of children) {
      if (child != null) node.append(typeof child === 'string' ? document.createTextNode(child) : child);
    }
    return node;
  }

  function openDb() {
    return new Promise((resolve, reject) => {
      if (!('indexedDB' in window)) {
        reject(new Error('IndexedDB unavailable'));
        return;
      }
      const req = indexedDB.open(DB_NAME, 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains(DB_STORE)) {
          db.createObjectStore(DB_STORE, { keyPath: 'id' });
        }
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  }

  async function dbGetAllClips() {
    try {
      const db = await openDb();
      return await new Promise((resolve, reject) => {
        const tx = db.transaction(DB_STORE, 'readonly');
        const req = tx.objectStore(DB_STORE).getAll();
        req.onsuccess = () => resolve(req.result || []);
        req.onerror = () => reject(req.error);
      });
    } catch {
      try {
        return JSON.parse(localStorage.getItem('cliplist.clips.fallback') || '[]');
      } catch {
        return [];
      }
    }
  }

  async function dbPutClip(clip) {
    try {
      const db = await openDb();
      await new Promise((resolve, reject) => {
        const tx = db.transaction(DB_STORE, 'readwrite');
        tx.objectStore(DB_STORE).put(clip);
        tx.oncomplete = resolve;
        tx.onerror = () => reject(tx.error);
      });
    } catch {
      try {
        localStorage.setItem('cliplist.clips.fallback', JSON.stringify(state.clips));
      } catch {}
    }
  }

  async function dbDeleteClip(id) {
    try {
      const db = await openDb();
      await new Promise((resolve, reject) => {
        const tx = db.transaction(DB_STORE, 'readwrite');
        tx.objectStore(DB_STORE).delete(id);
        tx.oncomplete = resolve;
        tx.onerror = () => reject(tx.error);
      });
    } catch {
      try {
        localStorage.setItem('cliplist.clips.fallback', JSON.stringify(state.clips));
      } catch {}
    }
  }

  async function dbClearAll() {
    try {
      const db = await openDb();
      await new Promise((resolve, reject) => {
        const tx = db.transaction(DB_STORE, 'readwrite');
        tx.objectStore(DB_STORE).clear();
        tx.oncomplete = resolve;
        tx.onerror = () => reject(tx.error);
      });
    } catch {}
    try { localStorage.removeItem('cliplist.clips.fallback'); } catch {}
  }

  function buildSampleClips() {
    const now = new Date().toISOString();
    return [
      {
        id: 'sample-tokyo-ramen',
        url: 'https://www.youtube.com/shorts/aqz-KE-bpKQ',
        platform: 'youtube',
        title: 'Tokyo Late-Night Ramen & Coffee Route',
        creator: '@tokyotravel',
        thumbnailUrl: 'https://i.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg',
        summary: 'Quick 3-stop Shinjuku & Shibuya food walk from a saved travel Short with cash & timing reminders.',
        category: 'Places & Travel',
        tags: ['tokyo', 'ramen', 'travel', 'food'],
        aiProvider: 'Sample Vault',
        links: [{ label: 'Shinjuku Food Map', url: 'https://maps.google.com/?q=Shinjuku+Ramen' }],
        items: [
          { id: 'i-1', title: 'Fuunji Tsukemen \u2014 arrive before 11:15 AM', details: 'Counter seating, vending machine ticket at entrance', done: false },
          { id: 'i-2', title: 'Glitch Coffee Roasters Jinbocho', details: 'Ask for single-origin pour-over flight', done: true },
          { id: 'i-3', title: 'Bring 5,000 JPY cash for ticket machines', details: 'Small stalls do not accept foreign cards', done: false },
        ],
        rawCaption: 'Tokyo food route: Fuunji Tsukemen in Shinjuku, Glitch Coffee in Jinbocho, keep JPY cash handy for ticket machines.',
        userNotes: 'Save for autumn trip',
        createdAt: now,
        updatedAt: now,
      },
      {
        id: 'sample-devops-tools',
        url: 'https://www.instagram.com/reel/ClipListSample/',
        platform: 'instagram',
        title: '5 Free Self-Hosted Tools to Replace SaaS',
        creator: '@indiebuilder',
        thumbnailUrl: '',
        summary: 'Checklist of lightweight self-hosted apps extracted from a tech creator Reel.',
        category: 'Tools & Apps',
        tags: ['tools', 'selfhosted', 'productivity'],
        aiProvider: 'Sample Vault',
        links: [
          { label: 'Cloudflare Workers Docs', url: 'https://developers.cloudflare.com/workers/' },
          { label: 'Coolify GitHub', url: 'https://github.com/coollabsio/coolify' },
        ],
        items: [
          { id: 'i-21', title: 'Coolify \u2014 open-source Heroku/Render alternative', details: 'One-command Docker deployment on any VPS', done: false },
          { id: 'i-22', title: 'Umami \u2014 privacy-friendly web analytics', details: 'No cookies needed', done: false },
          { id: 'i-23', title: 'n8n \u2014 workflow automation', details: 'Schedule webhooks & AI pipelines', done: false },
        ],
        rawCaption: 'Replace $100/mo SaaS with Coolify, Umami Analytics, and n8n on a single VPS.',
        userNotes: '',
        createdAt: now,
        updatedAt: now,
      },
    ];
  }

  function resolveThumbSrc(rawUrl) {
    if (!rawUrl) return '';
    if (rawUrl.startsWith('data:') || rawUrl.startsWith('/')) return rawUrl;
    if (rawUrl.startsWith('https://i.ytimg.com/') || rawUrl.startsWith('https://img.youtube.com/')) {
      return rawUrl;
    }
    return `/api/thumb?url=${encodeURIComponent(rawUrl)}`;
  }

  function platformLabel(platform) {
    const map = {
      instagram: 'IG REEL',
      youtube: 'YT SHORT',
      tiktok: 'TIKTOK',
      x: 'X POST',
      reddit: 'REDDIT',
      github: 'GITHUB',
      manual: 'NOTE',
      web: 'WEB',
    };
    return map[(platform || '').toLowerCase()] || 'CLIP';
  }

  window.ClipListApp = {
    CATEGORIES,
    ENGINES,
    SCHEME_KEY,
    BANNER_DISMISSED_KEY,
    SAMPLES_SEEDED_KEY,
    state,
    dom,
    updateDockEngineUI,
    saveSettings,
    getSavedScheme,
    applyColorScheme,
    showToast,
    el,
    dbGetAllClips,
    dbPutClip,
    dbDeleteClip,
    dbClearAll,
    buildSampleClips,
    resolveThumbSrc,
    platformLabel,
  };
})();
