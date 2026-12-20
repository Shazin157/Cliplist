(() => {
  'use strict';

  const C = window.ClipListApp;

  function renderChips() {
    C.dom.categoryChips.textContent = '';
    const usedCats = new Set(C.state.clips.map((c) => c.category).filter(Boolean));
    const chips = ['All', ...C.CATEGORIES.filter((c) => usedCats.has(c) || c === C.state.selectedCategory)];

    for (const cat of chips) {
      const count = cat === 'All'
        ? C.state.clips.length
        : C.state.clips.filter((c) => c.category === cat).length;
      const btn = C.el('button', {
        type: 'button',
        className: 'chip',
        role: 'tab',
        'aria-selected': String(C.state.selectedCategory === cat),
        text: cat === 'All' ? `All (${count})` : `${cat} (${count})`,
      });
      btn.addEventListener('click', () => {
        C.state.selectedCategory = cat;
        renderLibrary();
      });
      C.dom.categoryChips.append(btn);
    }
  }

  function getFilteredClips() {
    const q = C.state.searchQuery.trim().toLowerCase();
    return C.state.clips
      .filter((clip) => {
        if (C.state.selectedCategory !== 'All' && clip.category !== C.state.selectedCategory) {
          return false;
        }
        if (!q) return true;
        const haystack = [
          clip.title,
          clip.creator,
          clip.summary,
          clip.category,
          clip.userNotes,
          clip.rawCaption,
          clip.rawTranscript,
          ...(clip.tags || []),
          ...(clip.items || []).map((i) => `${i.title} ${i.details || ''}`),
          ...(clip.links || []).map((l) => `${l.label} ${l.url}`),
        ]
          .filter(Boolean)
          .join('\n')
          .toLowerCase();
        return haystack.includes(q);
      })
      .sort((a, b) => (b.updatedAt || b.createdAt || '').localeCompare(a.updatedAt || a.createdAt || ''));
  }

  function renderLibrary() {
    renderChips();
    const list = getFilteredClips();
    C.dom.libraryStatus.textContent = `${C.state.clips.length} saved clip${C.state.clips.length === 1 ? '' : 's'} \u2022 Offline-ready`;
    C.dom.clipsGrid.textContent = '';

    if (list.length === 0) {
      C.dom.emptyState.hidden = false;
      C.dom.emptyStateText.textContent = C.state.clips.length === 0
        ? 'Tap + Save below to turn any YouTube Short, Instagram Reel, or web article into a searchable checklist.'
        : 'No saved clips match your filter or search right now.';
      return;
    }

    C.dom.emptyState.hidden = true;
    for (const clip of list) {
      const doneCount = (clip.items || []).filter((i) => i.done).length;
      const totalCount = (clip.items || []).length;
      const card = C.el('button', {
        type: 'button',
        className: 'clip-card',
        'aria-label': `Open ${clip.title || 'Saved Clip'}`,
      });

      const thumbWrap = C.el('div', {
        className: 'clip-thumb-wrap',
        dataset: { platform: clip.platform || 'web' },
      });

      const thumbSrc = C.resolveThumbSrc(clip.thumbnailUrl);
      if (thumbSrc) {
        const img = C.el('img', {
          className: 'clip-thumb-img',
          src: thumbSrc,
          alt: '',
          loading: 'lazy',
        });
        img.addEventListener('error', () => img.remove());
        thumbWrap.append(img);
      }

      thumbWrap.append(C.el('span', { className: 'clip-platform-tag', text: C.platformLabel(clip.platform) }));

      const body = C.el('div', { className: 'clip-body' }, [
        C.el('span', { className: 'clip-cat-pill', text: clip.category || 'Other' }),
        C.el('div', { className: 'clip-title', text: clip.title || clip.url || 'Untitled Clip' }),
        C.el('div', { className: 'clip-meta-line' }, [
          C.el('span', {
            text: totalCount > 0 ? `${doneCount}/${totalCount} steps` : (clip.creator || 'Saved note'),
          }),
          C.el('span', { text: clip.aiProvider || '' }),
        ]),
      ]);

      card.append(thumbWrap, body);
      card.addEventListener('click', () => openDetailDialog(clip.id));
      C.dom.clipsGrid.append(card);
    }
  }

  function renderDetailChecklist(clip) {
    const items = clip.items || [];
    const done = items.filter((i) => i.done).length;
    C.dom.detailChecklistCount.textContent = `${done}/${items.length} done`;
    C.dom.detailChecklist.textContent = '';

    for (const item of items) {
      const li = C.el('li', { className: `checklist-item${item.done ? ' is-done' : ''}` });
      const checkbox = C.el('input', { type: 'checkbox' });
      checkbox.checked = Boolean(item.done);
      checkbox.addEventListener('change', async () => {
        item.done = checkbox.checked;
        clip.updatedAt = new Date().toISOString();
        await C.dbPutClip(clip);
        C.syncItemCheckToServer(clip, item);
        renderDetailChecklist(clip);
        renderLibrary();
      });

      const textWrap = C.el('span', {}, [
        C.el('span', { className: 'check-text', text: item.title }),
        item.details ? C.el('span', { className: 'check-details', text: item.details }) : null,
      ]);

      li.append(C.el('label', {}, [checkbox, textWrap]));
      C.dom.detailChecklist.append(li);
    }
  }

  function openDetailDialog(clipId) {
    const clip = C.state.clips.find((c) => c.id === clipId);
    if (!clip) return;
    C.state.activeClipId = clip.id;

    C.dom.detailPlatformBadge.textContent = C.platformLabel(clip.platform);
    if (clip.url && clip.url.startsWith('http')) {
      C.dom.detailOriginalLink.href = clip.url;
      C.dom.detailOriginalLink.hidden = false;
    } else {
      C.dom.detailOriginalLink.hidden = true;
    }

    const thumbSrc = C.resolveThumbSrc(clip.thumbnailUrl);
    if (thumbSrc) {
      C.dom.detailThumbImg.src = thumbSrc;
      C.dom.detailHeroWrap.hidden = false;
      C.dom.detailThumbImg.onerror = () => { C.dom.detailHeroWrap.hidden = true; };
    } else {
      C.dom.detailHeroWrap.hidden = true;
    }

    C.dom.detailTitle.textContent = clip.title || 'Saved Clip';
    C.dom.detailMeta.textContent = '';
    for (const part of [clip.creator, clip.category, clip.aiProvider].filter(Boolean)) {
      C.dom.detailMeta.append(C.el('span', { className: 'count-pill', text: part }));
    }

    C.dom.detailSummary.textContent = clip.summary || 'No summary extracted.';
    renderDetailChecklist(clip);

    C.dom.detailLinksList.textContent = '';
    const links = clip.links || [];
    C.dom.detailLinksSection.hidden = links.length === 0;
    for (const lnk of links) {
      if (!lnk.url || !/^https?:\/\//i.test(lnk.url)) continue;
      C.dom.detailLinksList.append(
        C.el('a', {
          className: 'link-pill',
          href: lnk.url,
          target: '_blank',
          rel: 'noopener noreferrer',
          text: `${lnk.label || lnk.url} \u2197`,
        })
      );
    }

    const rawText = [clip.userNotes ? `My Notes:\n${clip.userNotes}` : '', clip.rawCaption, clip.rawTranscript]
      .filter(Boolean)
      .join('\n\n---\n\n');
    C.dom.detailRawText.textContent = rawText || 'No raw caption saved.';
    C.dom.detailRawSection.open = false;

    if (!C.dom.detailDialog.open) C.dom.detailDialog.showModal();
  }

  function openSaveDialog(prefillUrl = '') {
    C.dom.saveUrlInput.value = prefillUrl;
    C.dom.saveNotesInput.value = '';
    C.dom.saveStatusBanner.hidden = true;
    C.dom.saveSubmitBtn.disabled = false;
    C.dom.saveSubmitBtn.textContent = 'Extract & Save';
    if (!C.dom.saveDialog.open) C.dom.saveDialog.showModal();
  }

  function renderChatMessages() {
    C.dom.chatMessages.textContent = '';
    for (const msg of C.state.chatMessages) {
      const bubble = C.el('div', { className: `msg ${msg.role === 'user' ? 'msg-user' : 'msg-assistant'}` });
      bubble.append(document.createTextNode(msg.text));
      if (msg.cited && msg.cited.length) {
        const sourcesRow = C.el('div', { className: 'msg-sources' });
        for (const clip of msg.cited) {
          const chip = C.el('button', {
            type: 'button',
            className: 'msg-source-chip',
            text: `Open: ${(clip.title || 'Clip').slice(0, 28)}`,
          });
          chip.addEventListener('click', () => {
            C.dom.chatDialog.close();
            openDetailDialog(clip.id);
          });
          sourcesRow.append(chip);
        }
        bubble.append(sourcesRow);
      }
      C.dom.chatMessages.append(bubble);
    }
    C.dom.chatMessages.scrollTop = C.dom.chatMessages.scrollHeight;
  }

  function openChatDialog(focusClipId = null) {
    C.state.chatFocusClipId = focusClipId;
    const count = focusClipId ? 1 : C.state.clips.length;
    const modeLabel = C.state.settings.geminiKey.trim() ? 'Gemini Flash' : 'Smart Search';
    C.dom.chatContextSub.textContent = focusClipId
      ? `Focused on 1 clip (${modeLabel})`
      : `Searching all ${count} saved clip${count === 1 ? '' : 's'} (${modeLabel})`;

    if (C.state.chatMessages.length === 0) {
      C.state.chatMessages.push({
        role: 'assistant',
        text: `Hi! I have context across all ${C.state.clips.length} of your saved clips. Ask me anything about links, tools, recipes, or steps you've saved.`,
        cited: [],
      });
    }
    renderChatMessages();
    if (!C.dom.chatDialog.open) C.dom.chatDialog.showModal();
  }

  Object.assign(C, {
    renderLibrary,
    renderDetailChecklist,
    openDetailDialog,
    openSaveDialog,
    renderChatMessages,
    openChatDialog,
  });
})();
