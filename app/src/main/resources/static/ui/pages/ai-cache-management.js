/*
 * ai-cache-management.js - list, search, inspect and delete AI prompt cache entries of /config/ai-cache.
 * Endpoints (unchanged): GET /config/ai-cache/list, DELETE /config/ai-cache/{id}, POST /config/ai-cache/clear-all.
 * All values are written with textContent; CSRF is added by GX.fetch.
 */
(function () {
  'use strict';

  var BASE = '/config/ai-cache';
  var PREVIEW_LENGTH = 50;

  var entries = [];
  var selectedId = null;

  function $(id) { return document.getElementById(id); }

  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  function formatDate(value) {
    if (!value) return t('aiCache.value.na', 'N/A');
    var date = new Date(value);
    if (isNaN(date.getTime())) return String(value);
    return date.toLocaleString(document.documentElement.lang || undefined);
  }

  function sortValue(value) {
    var date = value ? new Date(value) : null;
    return date && !isNaN(date.getTime()) ? String(date.getTime()) : '';
  }

  function errorText(message) {
    return t('aiCache.error.generic', 'Error: {0}', [message || '']);
  }

  /** state: loading | error | empty | table */
  function setState(state, message) {
    $('cacheLoading').hidden = state !== 'loading';
    $('cacheError').hidden = state !== 'error';
    $('cacheEmpty').hidden = state !== 'empty';
    $('cacheTableWrap').hidden = state !== 'table';
    if (state !== 'table') $('cacheNoMatch').hidden = true;
    if (state === 'error') $('cacheErrorText').textContent = message || '';
  }

  function updateStats() {
    var hits = entries.reduce(function (sum, entry) { return sum + (entry.hitCount || 0); }, 0);
    $('totalCount').textContent = entries.length;
    $('totalHits').textContent = hits;
    $('cacheClearAllBtn').disabled = entries.length === 0;
  }

  function cell(row, text, className) {
    var td = row.insertCell();
    if (className) td.className = className;
    td.textContent = text;
    return td;
  }

  function actionButton(label, iconId, className, ariaLabel, handler) {
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'gx-btn gx-btn--sm ' + className;
    btn.setAttribute('aria-label', ariaLabel);
    btn.innerHTML = '<svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-' + iconId + '"/></svg>';
    var span = document.createElement('span');
    span.textContent = label;
    btn.appendChild(span);
    btn.addEventListener('click', handler);
    return btn;
  }

  function promptPreview(entry) {
    var prompt = entry.prompt || '';
    return prompt.length > PREVIEW_LENGTH ? prompt.substring(0, PREVIEW_LENGTH) + '…' : prompt;
  }

  function renderTable() {
    var body = $('cacheBody');
    body.textContent = '';
    if (!entries.length) {
      setState('empty');
      updateResultCount(0);
      return;
    }
    setState('table');

    entries.forEach(function (entry) {
      var row = body.insertRow();
      row.setAttribute('data-prompt', (entry.prompt || '').toLowerCase());

      var promptCell = row.insertCell();
      promptCell.className = 'gx-table__primary';
      var open = document.createElement('button');
      open.type = 'button';
      open.className = 'gx-link';
      open.title = entry.prompt || '';
      open.textContent = promptPreview(entry);
      open.addEventListener('click', function () { viewDetails(entry.id); });
      promptCell.appendChild(open);

      var providerCell = row.insertCell();
      var badge = document.createElement('span');
      badge.className = 'gx-badge gx-badge--info gx-badge--plain';
      badge.textContent = entry.providerName || '';
      providerCell.appendChild(badge);

      cell(row, String(entry.hitCount == null ? 0 : entry.hitCount), 'gx-table__num');
      var created = cell(row, formatDate(entry.createdAt));
      created.setAttribute('data-sort-value', sortValue(entry.createdAt));
      var used = cell(row, formatDate(entry.lastUsed));
      used.setAttribute('data-sort-value', sortValue(entry.lastUsed));

      var actions = row.insertCell();
      actions.className = 'gx-table__actions';
      var name = promptPreview(entry);
      actions.appendChild(actionButton(t('aiCache.action.view', 'View'), 'eye', 'gx-btn--ghost',
        t('aiCache.action.viewNamed', 'View cache entry "{0}"', [name]), function () { viewDetails(entry.id); }));
      actions.appendChild(actionButton(t('aiCache.action.delete', 'Delete'), 'trash', 'gx-btn--danger-ghost',
        t('aiCache.action.deleteNamed', 'Delete cache entry "{0}"', [name]), function () { deleteEntry(entry.id); }));
    });
    applyFilter();
  }

  function updateResultCount(visible) {
    $('cacheResultCount').textContent = entries.length
      ? t('aiCache.resultCount', '{0} of {1} entries', [visible, entries.length])
      : '';
  }

  function applyFilter() {
    var term = $('searchInput').value.trim().toLowerCase();
    var visible = 0;
    Array.prototype.forEach.call($('cacheBody').rows, function (row) {
      var match = !term || row.getAttribute('data-prompt').indexOf(term) !== -1;
      row.hidden = !match;
      if (match) visible++;
    });
    if (entries.length) {
      $('cacheTableWrap').hidden = visible === 0;
      $('cacheNoMatch').hidden = visible !== 0;
    }
    updateResultCount(visible);
  }

  function reloadCache() {
    setState('loading');
    GX.fetch(BASE + '/list')
      .then(function (response) { return response.json(); })
      .then(function (data) {
        if (!data.success) throw new Error(data.error || '');
        entries = data.entries || [];
        updateStats();
        renderTable();
      })
      .catch(function (err) {
        entries = [];
        updateStats();
        $('cacheResultCount').textContent = '';
        setState('error', t('aiCache.error.load', 'Error loading cache: {0}', [err.message]));
      });
  }

  function findEntry(id) {
    for (var i = 0; i < entries.length; i++) {
      if (entries[i].id === id) return entries[i];
    }
    return null;
  }

  function viewDetails(id) {
    var entry = findEntry(id);
    if (!entry) return;
    selectedId = id;
    $('detailPrompt').textContent = entry.prompt || '';
    $('detailResponse').textContent = entry.response || '';
    $('detailProvider').textContent = entry.providerName || '';
    $('detailHits').textContent = entry.hitCount == null ? '0' : entry.hitCount;
    $('detailCreated').textContent = formatDate(entry.createdAt);
    $('detailLastUsed').textContent = formatDate(entry.lastUsed);
    $('detailModal').showModal();
  }

  function deleteEntry(id) {
    GX.confirm({
      title: t('aiCache.delete.title', 'Delete cache entry?'),
      message: t('aiCache.delete.text', 'Do you really want to delete this cache entry? This action cannot be undone.'),
      confirmLabel: t('aiCache.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      return GX.fetch(BASE + '/' + encodeURIComponent(id), { method: 'DELETE' })
        .then(function (response) { return response.json(); })
        .then(function (data) {
          if (!data.success) throw new Error(data.error || '');
          GX.toast(t('aiCache.toast.deleted', 'Cache entry deleted successfully.'), 'success');
          reloadCache();
        });
    }).catch(function (err) {
      GX.toast(errorText(err.message), 'danger');
    });
  }

  function clearAll() {
    GX.confirm({
      title: t('aiCache.clear.title', 'Clear the entire cache?'),
      message: t('aiCache.clear.text', 'Are you sure you want to clear ALL cache entries? This action cannot be undone.'),
      confirmLabel: t('aiCache.clear.confirm', 'Clear all'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      return GX.fetch(BASE + '/clear-all', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: '{}'
      })
        .then(function (response) { return response.json(); })
        .then(function (data) {
          if (!data.success) throw new Error(data.error || '');
          GX.toast(t('aiCache.toast.cleared', 'All cache entries cleared successfully.'), 'success');
          reloadCache();
        });
    }).catch(function (err) {
      GX.toast(errorText(err.message), 'danger');
    });
  }

  $('cacheRefreshBtn').addEventListener('click', reloadCache);
  $('cacheClearAllBtn').addEventListener('click', clearAll);
  $('searchInput').addEventListener('input', applyFilter);

  $('detailDeleteBtn').addEventListener('click', function () {
    var id = selectedId;
    $('detailModal').close();
    if (id != null) deleteEntry(id);
  });

  $('detailModal').addEventListener('close', function () { selectedId = null; });

  reloadCache();
})();
