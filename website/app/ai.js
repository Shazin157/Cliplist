(() => {
  'use strict';

  const C = window.ClipListApp;

  async function refineWithGemini(clipDraft, apiKey) {
    const sourceText = [
      `URL: ${clipDraft.url}`,
      `Platform: ${clipDraft.platform}`,
      `Initial Title: ${clipDraft.title}`,
      `Creator: ${clipDraft.creator}`,
      `User Notes: ${clipDraft.userNotes}`,
      `Caption / Description:\n${(clipDraft.rawCaption || '').slice(0, 5000)}`,
      `Transcript:\n${(clipDraft.rawTranscript || '').slice(0, 5000)}`,
    ].join('\n\n');

    const prompt = `Extract structured notes from this saved reel/short/link as strict JSON with keys:
"title" (string <= 120 chars),
"summary" (string 1-2 crisp sentences),
"category" (one of: ${C.CATEGORIES.join(', ')}),
"tags" (array of up to 5 lowercase tags),
"links" (array of {"label": string, "url": string}),
"items" (array of actionable checklist items: {"title": string, "details": string}).

Content:
${sourceText}`;

    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${encodeURIComponent(apiKey)}`;
    const res = await fetch(endpoint, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        contents: [{ parts: [{ text: prompt }] }],
        generationConfig: { responseMimeType: 'application/json', temperature: 0.2 },
      }),
    });
    if (!res.ok) throw new Error(`Gemini HTTP ${res.status}`);
    const payload = await res.json();
    const rawJson = payload?.candidates?.[0]?.content?.parts?.[0]?.text;
    if (!rawJson) return clipDraft;

    const parsed = JSON.parse(rawJson);
    return {
      ...clipDraft,
      title: parsed.title || clipDraft.title,
      summary: parsed.summary || clipDraft.summary,
      category: C.CATEGORIES.includes(parsed.category) ? parsed.category : clipDraft.category,
      tags: Array.isArray(parsed.tags) ? parsed.tags.slice(0, 6) : clipDraft.tags,
      links: Array.isArray(parsed.links) && parsed.links.length ? parsed.links : clipDraft.links,
      items: Array.isArray(parsed.items) && parsed.items.length
        ? parsed.items.map((it, idx) => ({
            id: `gem-${Date.now()}-${idx}`,
            title: String(it.title || '').slice(0, 180),
            details: String(it.details || '').slice(0, 400),
            done: false,
          })).filter((it) => it.title)
        : clipDraft.items,
      aiProvider: 'Gemini Flash (Web)',
    };
  }

  function mapServerSourceToClip(src) {
    const base = C.state.settings.serverUrl.trim().replace(/\/+$/, '');
    let thumb = src.thumbnail_url || '';
    if (thumb && thumb.startsWith('/')) thumb = `${base}${thumb}`;
    return {
      id: `srv-${src.id}`,
      serverId: src.id,
      url: src.url,
      normalizedUrl: src.normalized_url,
      platform: src.platform || 'web',
      title: src.title || src.url,
      creator: src.creator || '',
      thumbnailUrl: thumb,
      summary: src.summary || (src.status === 'queued' ? 'Processing on Cloud Server\u2026' : ''),
      category: src.category || 'Other',
      tags: src.tags || [],
      aiProvider: src.ai_provider || 'Cloud Server',
      links: src.links || [],
      items: (src.items || []).map((i) => ({
        id: `si-${i.id}`,
        serverItemId: i.id,
        title: i.title,
        details: i.details || '',
        done: Boolean(i.is_checked),
      })),
      rawCaption: src.raw_caption || '',
      rawTranscript: src.raw_transcript || '',
      userNotes: src.user_notes || '',
      createdAt: src.created_at || new Date().toISOString(),
      updatedAt: src.updated_at || new Date().toISOString(),
    };
  }

  async function syncFromCloudServer(silent = false) {
    const base = C.state.settings.serverUrl.trim().replace(/\/+$/, '');
    if (!base) {
      if (!silent) C.showToast('Add an HTTPS Cloud Server URL in Settings to sync.');
      return;
    }
    const headers = {};
    if (C.state.settings.serverToken.trim()) {
      headers['X-API-Key'] = C.state.settings.serverToken.trim();
    }
    const res = await fetch(`${base}/sync`, { headers });
    if (!res.ok) throw new Error(`Sync failed (${res.status})`);
    const data = await res.json();
    const mapped = (data.sources || []).map(mapServerSourceToClip);

    const byId = new Map(C.state.clips.map((c) => [c.id, c]));
    for (const m of mapped) {
      byId.set(m.id, m);
      await C.dbPutClip(m);
    }
    C.state.clips = Array.from(byId.values());
    C.renderLibrary();
    if (!silent) C.showToast(`Synced ${mapped.length} server clip${mapped.length === 1 ? '' : 's'}`);
  }

  async function saveViaCloudServer(url, notes) {
    const base = C.state.settings.serverUrl.trim().replace(/\/+$/, '');
    if (!base) throw new Error('Set your HTTPS Cloud Server URL in Settings first.');
    const headers = { 'Content-Type': 'application/json' };
    if (C.state.settings.serverToken.trim()) {
      headers['X-API-Key'] = C.state.settings.serverToken.trim();
    }
    const shareRes = await fetch(`${base}/sources/share`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ url, notes }),
    });
    if (!shareRes.ok) {
      const errBody = await shareRes.text();
      throw new Error(`Server error ${shareRes.status}: ${errBody.slice(0, 120)}`);
    }
    const data = await shareRes.json();
    await syncFromCloudServer(true);
    return data.message || 'Queued on Cloud Server';
  }

  async function extractAndSave(url, notes, forcedCategory) {
    const trimmedUrl = url.trim();
    const trimmedNotes = notes.trim();
    if (!trimmedUrl && !trimmedNotes) {
      throw new Error('Paste a link or type a note first.');
    }

    if (trimmedUrl && C.state.settings.engine === 'server' && C.state.settings.serverUrl.trim()) {
      const msg = await saveViaCloudServer(trimmedUrl, trimmedNotes);
      C.showToast(msg);
      return null;
    }

    let clipDraft;
    if (!trimmedUrl) {
      const lines = trimmedNotes.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
      clipDraft = {
        id: `note-${Date.now()}`,
        url: '',
        platform: 'manual',
        title: (lines[0] || 'Quick Note').slice(0, 90),
        creator: 'Personal Note',
        thumbnailUrl: '',
        summary: trimmedNotes.slice(0, 260),
        category: forcedCategory !== 'auto' ? forcedCategory : 'How-To & Tips',
        tags: ['note'],
        aiProvider: 'Web Vault',
        links: [],
        items: lines.map((line, i) => ({ id: `n-${Date.now()}-${i}`, title: line, details: '', done: false })),
        rawCaption: trimmedNotes,
        rawTranscript: '',
        userNotes: trimmedNotes,
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
      };
    } else {
      const res = await fetch('/api/extract', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ url: trimmedUrl, notes: trimmedNotes }),
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || `Extract failed (${res.status})`);
      clipDraft = data.clip;
      if (forcedCategory && forcedCategory !== 'auto') clipDraft.category = forcedCategory;
      if (data.warning) C.showToast(data.warning);
    }

    if (C.state.settings.geminiKey.trim() && (C.state.settings.engine === 'gemini' || C.state.settings.engine === 'cloudflare')) {
      try {
        clipDraft = await refineWithGemini(clipDraft, C.state.settings.geminiKey.trim());
        if (forcedCategory && forcedCategory !== 'auto') clipDraft.category = forcedCategory;
      } catch (gemErr) {
        console.warn('Gemini refinement skipped:', gemErr);
      }
    }

    const existingIdx = clipDraft.normalizedUrl
      ? C.state.clips.findIndex((c) => c.normalizedUrl === clipDraft.normalizedUrl)
      : -1;
    if (existingIdx >= 0) {
      clipDraft.id = C.state.clips[existingIdx].id;
      clipDraft.createdAt = C.state.clips[existingIdx].createdAt;
      C.state.clips[existingIdx] = clipDraft;
    } else {
      C.state.clips.unshift(clipDraft);
    }

    await C.dbPutClip(clipDraft);
    C.renderLibrary();
    return clipDraft;
  }

  async function syncItemCheckToServer(clip, item) {
    if (!clip.serverId || !item.serverItemId || !C.state.settings.serverUrl.trim()) return;
    const base = C.state.settings.serverUrl.trim().replace(/\/+$/, '');
    const headers = { 'Content-Type': 'application/json' };
    if (C.state.settings.serverToken.trim()) headers['X-API-Key'] = C.state.settings.serverToken.trim();
    try {
      await fetch(`${base}/items/${item.serverItemId}`, {
        method: 'PATCH',
        headers,
        body: JSON.stringify({ is_checked: item.done }),
      });
    } catch {}
  }

  function buildFullLibraryDigest(clips) {
    return clips.map((c, idx) => {
      const itemsText = (c.items || [])
        .map((i) => `  - [${i.done ? 'x' : ' '}] ${i.title}${i.details ? ` (${i.details})` : ''}`)
        .join('\n');
      const linksText = (c.links || []).map((l) => `  * ${l.label}: ${l.url}`).join('\n');
      return [
        `[${idx + 1}] ID="${c.id}" | ${c.platform} | ${c.category} | "${c.title}" (${c.creator || 'unknown'})`,
        `Summary: ${c.summary}`,
        itemsText ? `Steps:\n${itemsText}` : '',
        linksText ? `Links:\n${linksText}` : '',
        c.rawCaption ? `Caption snippet: ${c.rawCaption.slice(0, 320)}` : '',
      ].filter(Boolean).join('\n');
    }).join('\n---\n');
  }

  function localSmartAnswer(question, targetClips) {
    const q = question.toLowerCase();
    const stop = ['the', 'and', 'for', 'with', 'all', 'what', 'show', 'list', 'from', 'this', 'that', 'saved'];
    const tokens = q.split(/[^a-z0-9]+/).filter((t) => t.length >= 2 && !stop.includes(t));

    if (q.includes('unfinished') || q.includes('todo') || q.includes('left')) {
      const pending = [];
      const cited = [];
      for (const c of targetClips) {
        const todo = (c.items || []).filter((i) => !i.done);
        if (todo.length > 0) {
          cited.push(c);
          pending.push(`\u2022 ${c.title}: ${todo.map((i) => i.title).join('; ')}`);
        }
      }
      return {
        text: pending.length
          ? `Checked all ${targetClips.length} clips. Here are your unfinished checklist steps:\n\n${pending.join('\n')}`
          : `Checked all ${targetClips.length} clips \u2014 every checklist item is done!`,
        cited,
      };
    }

    if (q.includes('link') || q.includes('tool') || q.includes('url')) {
      const lines = [];
      const cited = [];
      for (const c of targetClips) {
        if ((c.links || []).length || c.category === 'Tools & Apps') {
          cited.push(c);
          const linkStr = (c.links || []).map((l) => `${l.label || 'Link'} (${l.url})`).join(', ');
          lines.push(`\u2022 ${c.title}: ${linkStr || c.url}`);
        }
      }
      if (lines.length) {
        return {
          text: `Scanned all ${targetClips.length} clips and found ${cited.length} relevant saves with tools & links:\n\n${lines.join('\n')}`,
          cited,
        };
      }
    }

    const scored = targetClips.map((c) => {
      const blob = [
        c.title, c.creator, c.category, c.summary, c.userNotes, c.rawCaption, c.rawTranscript,
        ...(c.tags || []),
        ...(c.items || []).map((i) => `${i.title} ${i.details}`),
        ...(c.links || []).map((l) => `${l.label} ${l.url}`),
      ].join(' ').toLowerCase();
      let score = 0;
      for (const tok of tokens) {
        if (blob.includes(tok)) score += (c.title || '').toLowerCase().includes(tok) ? 3 : 1;
      }
      return { clip: c, score };
    });

    const matches = tokens.length
      ? scored.filter((s) => s.score > 0).sort((a, b) => b.score - a.score)
      : scored.slice(0, 6);

    if (matches.length === 0) {
      return {
        text: `Searched all ${targetClips.length} saved clip(s), and none matched "${question}". Try a broader keyword or add your free Gemini API Key in Settings for full natural-language answers.`,
        cited: [],
      };
    }

    const top = matches.slice(0, 6).map((m) => m.clip);
    const lines = top.map((c) => {
      const topSteps = (c.items || []).slice(0, 3).map((i) => i.title).join(' | ');
      return `\u2022 ${c.title} (${c.category}): ${c.summary || topSteps || c.url}`;
    });
    return {
      text: `Searched all ${targetClips.length} clip(s). Top ${top.length} matches:\n\n${lines.join('\n')}`,
      cited: top,
    };
  }

  async function askLibraryAi(question) {
    const targetClips = C.state.chatFocusClipId
      ? C.state.clips.filter((c) => c.id === C.state.chatFocusClipId)
      : C.state.clips;

    if (targetClips.length === 0) {
      return { text: 'Your library is empty right now. Save a Reel, Short, or Note first!', cited: [] };
    }

    const key = C.state.settings.geminiKey.trim();
    if (!key) return localSmartAnswer(question, targetClips);

    const digest = buildFullLibraryDigest(targetClips);
    const sysPrompt = `You are ClipList AI. Answer the user's question accurately using ALL relevant clips from the saved library below \u2014 do NOT skim only one clip if multiple apply. Cite exact clip IDs at the very end on one line as CITED_IDS: id1, id2

Saved Library (${targetClips.length} clips):
${digest.slice(0, 95000)}

Question: ${question}`;

    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${encodeURIComponent(key)}`;
    const res = await fetch(endpoint, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        contents: [{ parts: [{ text: sysPrompt }] }],
        generationConfig: { temperature: 0.3 },
      }),
    });
    if (!res.ok) return localSmartAnswer(question, targetClips);

    const payload = await res.json();
    let answer = payload?.candidates?.[0]?.content?.parts?.[0]?.text || 'No response from Gemini.';
    let cited = [];
    const match = answer.match(/CITED_IDS:\s*(.+)$/m);
    if (match) {
      const ids = match[1].split(',').map((s) => s.trim().replace(/^["']|["']$/g, ''));
      cited = targetClips.filter((c) => ids.includes(c.id));
      answer = answer.replace(/\n*CITED_IDS:\s*.+$/m, '').trim();
    }
    return { text: answer, cited };
  }

  Object.assign(C, {
    extractAndSave,
    syncFromCloudServer,
    syncItemCheckToServer,
    askLibraryAi,
  });
})();
