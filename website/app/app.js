(() => {
  'use strict';

  const C = window.ClipListApp;

  function wireDialogs() {
    if (!('closedBy' in HTMLDialogElement.prototype)) {
      const isOutside = (e, dialog) => {
        const r = dialog.getBoundingClientRect();
        return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
      };
      for (const dialog of document.querySelectorAll('dialog[closedby="any"]')) {
        let pressedOutside = false;
        dialog.addEventListener('pointerdown', (e) => { pressedOutside = isOutside(e, dialog); });
        dialog.addEventListener('pointerup', (e) => {
          if (pressedOutside && isOutside(e, dialog)) dialog.close();
        });
      }
    }

    for (const btn of document.querySelectorAll('[data-close-dialog]')) {
      btn.addEventListener('click', () => {
        const target = document.getElementById(btn.dataset.closeDialog);
        if (target && target.open) target.close();
      });
    }
  }

  async function submitChatPrompt(rawText) {
    const q = rawText.trim();
    if (!q) return;
    C.dom.chatInput.value = '';
    C.state.chatMessages.push({ role: 'user', text: q });
    const thinking = { role: 'assistant', text: 'Searching your saved clips\u2026', cited: [] };
    C.state.chatMessages.push(thinking);
    C.renderChatMessages();

    try {
      const reply = await C.askLibraryAi(q);
      thinking.text = reply.text;
      thinking.cited = reply.cited;
    } catch (err) {
      thinking.text = `Error: ${err.message}`;
    }
    C.renderChatMessages();
  }

  function wireEvents() {
    C.dom.searchInput.addEventListener('input', () => {
      C.state.searchQuery = C.dom.searchInput.value;
      C.dom.clearSearchBtn.hidden = !C.state.searchQuery;
      C.renderLibrary();
    });
    C.dom.clearSearchBtn.addEventListener('click', () => {
      C.dom.searchInput.value = '';
      C.state.searchQuery = '';
      C.dom.clearSearchBtn.hidden = true;
      C.renderLibrary();
    });

    for (const cat of C.CATEGORIES) {
      C.dom.saveCategorySelect.append(C.el('option', { value: cat, text: cat }));
    }

    document.getElementById('btnSettings').addEventListener('click', () => {
      C.dom.engineModeSelect.value = C.state.settings.engine;
      C.dom.geminiKeyInput.value = C.state.settings.geminiKey;
      C.dom.serverUrlInput.value = C.state.settings.serverUrl;
      C.dom.serverTokenInput.value = C.state.settings.serverToken;
      C.applyColorScheme(C.getSavedScheme());
      C.dom.settingsDialog.showModal();
    });

    document.getElementById('btnRefreshSync').addEventListener('click', async () => {
      if (C.state.settings.serverUrl.trim()) {
        try {
          await C.syncFromCloudServer(false);
        } catch (err) {
          C.showToast(err.message);
        }
      } else {
        C.renderLibrary();
        C.showToast('Library refreshed');
      }
    });

    const isIos = /iphone|ipad|ipod/i.test(navigator.userAgent);
    const isStandalone = window.matchMedia('(display-mode: standalone)').matches || navigator.standalone === true;
    const dismissed = localStorage.getItem(C.BANNER_DISMISSED_KEY) === '1';
    if (!isStandalone && !dismissed && (isIos || window.innerWidth <= 640)) {
      C.dom.iosInstallBanner.hidden = false;
    }
    document.getElementById('btnDismissIosBanner').addEventListener('click', () => {
      C.dom.iosInstallBanner.hidden = true;
      try { localStorage.setItem(C.BANNER_DISMISSED_KEY, '1'); } catch {}
    });
    document.getElementById('btnShowIosGuide').addEventListener('click', () => {
      C.dom.settingsDialog.showModal();
      document.getElementById('iosShortcutGuide').scrollIntoView({ behavior: 'smooth' });
    });

    C.dom.dockEngineBtn.addEventListener('click', () => {
      const idx = C.ENGINES.findIndex((e) => e.id === C.state.settings.engine);
      const next = C.ENGINES[(idx + 1) % C.ENGINES.length];
      C.state.settings.engine = next.id;
      C.saveSettings();
      C.showToast(`Engine: ${next.label}`);
    });
    C.dom.dockAskAiBtn.addEventListener('click', () => C.openChatDialog(null));
    C.dom.dockSaveBtn.addEventListener('click', () => C.openSaveDialog(''));

    document.getElementById('btnEmptySave').addEventListener('click', () => C.openSaveDialog(''));
    document.getElementById('btnLoadSamples').addEventListener('click', async () => {
      const samples = C.buildSampleClips();
      for (const s of samples) {
        if (!C.state.clips.some((c) => c.id === s.id)) {
          C.state.clips.push(s);
          await C.dbPutClip(s);
        }
      }
      C.renderLibrary();
      C.showToast('Loaded sample clips');
    });

    document.getElementById('btnPasteClipboard').addEventListener('click', async () => {
      try {
        const text = await navigator.clipboard.readText();
        C.dom.saveUrlInput.value = text.trim();
      } catch {
        C.showToast('Clipboard blocked \u2014 long-press field and tap Paste');
      }
    });

    C.dom.saveForm.addEventListener('submit', async (e) => {
      e.preventDefault();
      C.dom.saveSubmitBtn.disabled = true;
      C.dom.saveSubmitBtn.textContent = 'Extracting\u2026';
      C.dom.saveStatusBanner.hidden = true;
      try {
        await C.extractAndSave(C.dom.saveUrlInput.value, C.dom.saveNotesInput.value, C.dom.saveCategorySelect.value);
        C.dom.saveDialog.close();
        C.showToast('Saved to ClipList Vault');
      } catch (err) {
        C.dom.saveStatusBanner.textContent = err.message;
        C.dom.saveStatusBanner.hidden = false;
      } finally {
        C.dom.saveSubmitBtn.disabled = false;
        C.dom.saveSubmitBtn.textContent = 'Extract & Save';
      }
    });

    C.dom.addStepForm.addEventListener('submit', async (e) => {
      e.preventDefault();
      const title = C.dom.newStepInput.value.trim();
      const clip = C.state.clips.find((c) => c.id === C.state.activeClipId);
      if (!title || !clip) return;
      clip.items = clip.items || [];
      clip.items.push({ id: `step-${Date.now()}`, title, details: '', done: false });
      clip.updatedAt = new Date().toISOString();
      C.dom.newStepInput.value = '';
      await C.dbPutClip(clip);
      C.renderDetailChecklist(clip);
      C.renderLibrary();
    });

    document.getElementById('btnAskAboutClip').addEventListener('click', () => {
      const id = C.state.activeClipId;
      C.dom.detailDialog.close();
      C.openChatDialog(id);
    });

    document.getElementById('btnRescanClip').addEventListener('click', async () => {
      const clip = C.state.clips.find((c) => c.id === C.state.activeClipId);
      if (!clip || !clip.url) {
        C.showToast('Nothing to rescan on manual note');
        return;
      }
      C.showToast('Rescanning link\u2026');
      try {
        const updated = await C.extractAndSave(clip.url, clip.userNotes || '', clip.category || 'auto');
        if (updated) C.openDetailDialog(updated.id);
      } catch (err) {
        C.showToast(err.message);
      }
    });

    document.getElementById('btnDeleteClip').addEventListener('click', async () => {
      const clip = C.state.clips.find((c) => c.id === C.state.activeClipId);
      if (!clip) return;
      C.state.clips = C.state.clips.filter((c) => c.id !== clip.id);
      await C.dbDeleteClip(clip.id);
      C.dom.detailDialog.close();
      C.renderLibrary();
      C.showToast('Deleted clip');
    });

    // IME-safe Enter submit per Modern Web Guidance
    C.dom.chatInput.addEventListener('keydown', (event) => {
      if (event.key === 'Enter' && !event.shiftKey) {
        event.preventDefault();
        if (event.isComposing || event.keyCode === 229) return;
        C.dom.chatForm.requestSubmit();
      }
    });
    C.dom.chatForm.addEventListener('submit', (e) => {
      e.preventDefault();
      submitChatPrompt(C.dom.chatInput.value);
    });
    for (const chip of C.dom.chatPromptSuggestions.querySelectorAll('.prompt-chip')) {
      chip.addEventListener('click', () => submitChatPrompt(chip.dataset.prompt || ''));
    }
    document.getElementById('btnClearChat').addEventListener('click', () => {
      C.state.chatMessages = [];
      C.openChatDialog(C.state.chatFocusClipId);
    });

    for (const btn of C.dom.themeSegmented.querySelectorAll('.seg-btn')) {
      btn.addEventListener('click', () => C.applyColorScheme(btn.dataset.theme));
    }
    window.addEventListener('storage', (e) => {
      if (e.key === C.SCHEME_KEY) C.applyColorScheme(C.getSavedScheme());
    });

    C.dom.engineModeSelect.addEventListener('change', () => {
      C.state.settings.engine = C.dom.engineModeSelect.value;
      C.saveSettings();
    });
    C.dom.geminiKeyInput.addEventListener('input', () => {
      C.state.settings.geminiKey = C.dom.geminiKeyInput.value;
      C.saveSettings();
    });
    C.dom.serverUrlInput.addEventListener('input', () => {
      C.state.settings.serverUrl = C.dom.serverUrlInput.value;
      C.saveSettings();
    });
    C.dom.serverTokenInput.addEventListener('input', () => {
      C.state.settings.serverToken = C.dom.serverTokenInput.value;
      C.saveSettings();
    });

    document.getElementById('btnTestServer').addEventListener('click', async () => {
      const base = C.state.settings.serverUrl.trim().replace(/\/+$/, '');
      if (!base) {
        C.dom.serverTestStatus.textContent = 'Enter your Cloud Server URL first.';
        return;
      }
      C.dom.serverTestStatus.textContent = 'Testing connection\u2026';
      try {
        const headers = {};
        if (C.state.settings.serverToken.trim()) headers['X-API-Key'] = C.state.settings.serverToken.trim();
        const res = await fetch(`${base}/health`, { headers });
        const data = await res.json();
        C.dom.serverTestStatus.textContent = `Connected! Status: ${data.status}, Auth: ${data.authenticated ? 'OK' : 'Required'}`;
      } catch (err) {
        C.dom.serverTestStatus.textContent = `Connection failed: ${err.message}`;
      }
    });

    document.getElementById('btnSyncServerNow').addEventListener('click', async () => {
      try {
        await C.syncFromCloudServer(false);
        C.dom.settingsDialog.close();
      } catch (err) {
        C.dom.serverTestStatus.textContent = err.message;
      }
    });

    document.getElementById('btnCopyShareBase').addEventListener('click', async () => {
      const shareBase = `${window.location.origin}/app/?share=`;
      try {
        await navigator.clipboard.writeText(shareBase);
        C.showToast('Copied iPhone Share URL base');
      } catch {
        C.showToast(shareBase);
      }
    });

    document.getElementById('btnExportJson').addEventListener('click', () => {
      const blob = new Blob([JSON.stringify({ exportedAt: new Date().toISOString(), clips: C.state.clips }, null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `cliplist-vault-${new Date().toISOString().slice(0, 10)}.json`;
      a.click();
      URL.revokeObjectURL(url);
    });

    document.getElementById('btnImportJson').addEventListener('click', () => C.dom.importFileInput.click());
    C.dom.importFileInput.addEventListener('change', async () => {
      const file = C.dom.importFileInput.files?.[0];
      if (!file) return;
      try {
        const text = await file.text();
        const parsed = JSON.parse(text);
        const imported = Array.isArray(parsed) ? parsed : (parsed.clips || []);
        for (const item of imported) {
          if (item && item.id) await C.dbPutClip(item);
        }
        C.state.clips = await C.dbGetAllClips();
        C.renderLibrary();
        C.showToast(`Imported ${imported.length} clip(s)`);
      } catch {
        C.showToast('Invalid backup JSON file');
      }
      C.dom.importFileInput.value = '';
    });

    document.getElementById('btnResetLibrary').addEventListener('click', async () => {
      if (!confirm('Clear all saved clips stored in this browser?')) return;
      await C.dbClearAll();
      C.state.clips = [];
      C.renderLibrary();
      C.dom.settingsDialog.close();
      C.showToast('Library cleared');
    });
  }

  async function init() {
    C.applyColorScheme(C.getSavedScheme());
    C.updateDockEngineUI();
    wireDialogs();
    wireEvents();

    C.state.clips = await C.dbGetAllClips();
    if (C.state.clips.length === 0 && localStorage.getItem(C.SAMPLES_SEEDED_KEY) !== '1') {
      C.state.clips = C.buildSampleClips();
      for (const c of C.state.clips) await C.dbPutClip(c);
      try { localStorage.setItem(C.SAMPLES_SEEDED_KEY, '1'); } catch {}
    }

    C.renderLibrary();

    if ('serviceWorker' in navigator) {
      navigator.serviceWorker.register('/app/sw.js').catch(() => {});
    }

    const params = new URLSearchParams(window.location.search);
    const sharedText = params.get('share') || params.get('url') || params.get('text');
    if (sharedText && sharedText.trim()) {
      const urlMatch = sharedText.match(/https?:\/\/[^\s]+/i);
      const extracted = urlMatch ? urlMatch[0] : '';
      C.openSaveDialog(extracted || sharedText.trim());
      if (extracted && sharedText.trim() !== extracted) {
        C.dom.saveNotesInput.value = sharedText.replace(extracted, '').trim();
      }
      window.history.replaceState({}, document.title, '/app/');
    }
  }

  init();
})();
