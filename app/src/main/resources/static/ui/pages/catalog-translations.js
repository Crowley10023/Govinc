/*
 * catalog-translations.js - catalog management page "Translations" (CR-008 point 5).
 * Coverage per language, "Add language" with an estimate, progress and cancel of a job, texts of one language (edit, regenerate,
 * confirm), source language (with AI detection), glossary and deleting a language. All texts are rendered with textContent only.
 * Endpoints: /security-catalog/{id}/translations/{overview,items,source-language,detect-source,glossary,estimate,jobs,languages,text};
 * CSRF via GX.fetch.
 */
(function () {
  'use strict';

  var main = document.getElementById('gx-main');
  if (!main) return;
  var catalogId = main.getAttribute('data-catalog-id');
  var base = '/security-catalog/' + catalogId + '/translations';
  var JSON_HEADERS = { 'Content-Type': 'application/json' };

  function $(id) { return document.getElementById(id); }
  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  var state = {
    sourceLanguage: main.getAttribute('data-source-language') || '',
    coverage: [],
    language: null,
    page: 0,
    jobId: null,
    pollTimer: null,
    editing: null
  };
  var languageNames = {};
  Array.prototype.forEach.call($('trAddSelect').options, function (option) { languageNames[option.value] = option.textContent; });

  function languageName(code) { return languageNames[code] || code; }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function call(method, path, body) {
    var options = { method: method };
    if (body !== undefined) { options.headers = JSON_HEADERS; options.body = JSON.stringify(body); }
    return GX.fetch(base + path, options).then(function (response) {
      return response.text().then(function (text) {
        var data = null;
        try { data = text ? JSON.parse(text) : {}; } catch (e) { data = {}; }
        return { ok: response.ok, status: response.status, data: data };
      });
    });
  }

  function failure(result) {
    return (result.data && result.data.message) || t('translations.error.generic', 'The request failed. Please try again.');
  }

  /* ------------------------------------------------------------- overview */
  function loadOverview() {
    return call('GET', '/overview').then(function (result) {
      if (!result.ok) { GX.toast(failure(result), 'danger'); return; }
      var data = result.data;
      state.sourceLanguage = data.sourceLanguage || '';
      state.coverage = data.coverage || [];
      $('trSourceSelect').value = state.sourceLanguage;
      renderCoverage();
      var running = (data.jobs || []).filter(function (job) { return !job.finished; })[0];
      if (running && !state.jobId) followJob(running.id);
    });
  }

  function renderCoverage() {
    var body = $('trCoverageBody');
    body.textContent = '';
    $('trNoLanguages').hidden = state.coverage.length > 0;
    $('trCoverageWrap').hidden = state.coverage.length === 0;
    state.coverage.forEach(function (row) {
      var tr = el('tr');
      var head = el('th', 'gx-table__primary');
      head.scope = 'row';
      var name = el('span', null, languageName(row.language));
      name.lang = row.language;
      head.appendChild(name);
      if (row.enabled) head.appendChild(el('span', 'gx-badge gx-badge--info gx-badge--plain', t('translations.badge.enabled', 'Enabled for all catalogs')));
      tr.appendChild(head);
      ['translated', 'stale', 'failed', 'reviewed', 'manual', 'missing'].forEach(function (key) {
        tr.appendChild(el('td', 'gx-table__num', String(row[key])));
      });
      var coverage = el('td');
      var bar = el('div', 'gx-tr-bar');
      var progress = el('div', 'gx-progress');
      var track = el('div', 'gx-progress__track');
      track.setAttribute('role', 'progressbar');
      track.setAttribute('aria-valuemin', '0');
      track.setAttribute('aria-valuemax', '100');
      track.setAttribute('aria-valuenow', String(row.percent));
      track.setAttribute('aria-label', t('translations.coverage.label', 'Coverage {0}', [languageName(row.language)]));
      var fill = el('span', 'gx-progress__bar');
      fill.style.width = row.percent + '%';
      track.appendChild(fill);
      progress.appendChild(track);
      bar.appendChild(progress);
      bar.appendChild(el('span', 'gx-progress__value', row.percent + '%'));
      coverage.appendChild(bar);
      tr.appendChild(coverage);

      var actions = el('td', 'gx-table__actions');
      var wrap = el('div', 'gx-tr-actions');
      wrap.appendChild(actionButton(t('translations.action.open', 'Open texts'), 'gx-btn gx-btn--ghost gx-btn--sm',
        t('translations.action.openNamed', 'Open the texts in {0}', [languageName(row.language)]), function () { openTexts(row.language); }));
      wrap.appendChild(actionButton(t('translations.action.regenerateAll', 'Regenerate all'), 'gx-btn gx-btn--ghost gx-btn--sm',
        t('translations.action.regenerateAllNamed', 'Regenerate all texts in {0}', [languageName(row.language)]), function () { regenerateAll(row.language); }));
      wrap.appendChild(actionButton(t('translations.action.deleteLanguage', 'Delete language'), 'gx-btn gx-btn--danger-ghost gx-btn--sm',
        t('translations.action.deleteLanguageNamed', 'Delete the language {0}', [languageName(row.language)]), function () { deleteLanguage(row.language); }));
      actions.appendChild(wrap);
      tr.appendChild(actions);
      body.appendChild(tr);
    });
  }

  function actionButton(label, className, ariaLabel, handler) {
    var button = el('button', className, label);
    button.type = 'button';
    button.setAttribute('aria-label', ariaLabel);
    button.addEventListener('click', handler);
    return button;
  }

  /* ---------------------------------------------------------- source language */
  $('trSourceSave').addEventListener('click', function () {
    var button = $('trSourceSave');
    button.disabled = true;
    call('PUT', '/source-language', { language: $('trSourceSelect').value }).then(function (result) {
      button.disabled = false;
      if (!result.ok) { GX.toast(failure(result), 'danger'); return; }
      state.sourceLanguage = result.data.sourceLanguage || '';
      $('trSourceStatus').textContent = t('translations.source.saved', 'Source language saved.');
      loadOverview();
    });
  });

  $('trDetect').addEventListener('click', function () {
    var button = $('trDetect');
    button.disabled = true;
    $('trSourceStatus').textContent = t('translations.source.detecting', 'Detecting the language…');
    call('POST', '/detect-source').then(function (result) {
      button.disabled = false;
      if (!result.ok) { $('trSourceStatus').textContent = failure(result); return; }
      if (!result.data.language) {
        $('trSourceStatus').textContent = t('translations.source.unsupported', 'The detected language ({0}) is not one of the supported languages. Choose it by hand.', [result.data.name || result.data.detected]);
        return;
      }
      $('trSourceSelect').value = result.data.language;
      $('trSourceStatus').textContent = t('translations.source.detected', 'Detected: {0} ({1}% sure). Confirm with Save.',
        [languageName(result.data.language), Math.round((result.data.confidence || 0) * 100)]);
      $('trSourceSelect').focus();
    });
  });

  /* ------------------------------------------------------------- glossary */
  $('trGlossarySave').addEventListener('click', function () {
    var button = $('trGlossarySave');
    button.disabled = true;
    call('PUT', '/glossary', { glossary: $('trGlossary').value }).then(function (result) {
      button.disabled = false;
      if (!result.ok) { GX.toast(failure(result), 'danger'); return; }
      GX.toast(t('translations.glossary.saved', 'Glossary saved.'), 'success');
    });
  });

  /* ------------------------------------------------------------ add language */
  var addDialog = $('trAddDialog');
  var addMode = 'ADD';
  var addEstimate = null;

  function showAddError(message) {
    $('trAddErrorText').textContent = message || '';
    $('trAddError').hidden = !message;
  }

  function describeEstimate(estimate) {
    if (estimate.texts === 0) return t('translations.add.nothing', 'Nothing to translate: every text of this language is up to date.');
    return t('translations.add.estimate', '{0} texts with about {1} characters will be sent to the AI provider in {2} requests. Texts that are already translated or edited by hand are skipped ({3}).',
      [estimate.texts, estimate.characters, estimate.batches, estimate.skipped]);
  }

  function refreshEstimate() {
    var language = $('trAddSelect').value;
    addEstimate = null;
    $('trAddStart').disabled = true;
    showAddError('');
    if (!language) { $('trAddEstimate').textContent = ''; return; }
    $('trAddEstimate').textContent = t('translations.add.estimating', 'Calculating the estimate…');
    call('POST', '/estimate', { language: language, mode: addMode }).then(function (result) {
      if (language !== $('trAddSelect').value) return;
      if (!result.ok) { $('trAddEstimate').textContent = ''; showAddError(failure(result)); return; }
      addEstimate = result.data;
      $('trAddEstimate').textContent = describeEstimate(result.data);
      $('trAddStart').disabled = result.data.texts === 0 || result.data.tooMany;
      if (result.data.tooMany) showAddError(t('translations.error.TOO_MANY', 'This catalog has too many texts for one run.'));
    });
  }

  $('trAddLanguage').addEventListener('click', function () {
    addMode = 'ADD';
    var used = state.coverage.map(function (row) { return row.language; });
    var select = $('trAddSelect');
    var available = 0;
    Array.prototype.forEach.call(select.options, function (option) {
      var hide = option.value === state.sourceLanguage || used.indexOf(option.value) !== -1;
      option.hidden = hide;
      option.disabled = hide;
      if (!hide) { if (!available) select.value = option.value; available++; }
    });
    if (!state.sourceLanguage) {
      GX.toast(t('translations.error.SOURCE_LANGUAGE_MISSING', 'Set the source language of the catalog first.'), 'warning');
      $('trSourceSelect').focus();
      return;
    }
    if (!available) {
      GX.toast(t('translations.add.none', 'Every supported language has been added already.'), 'info');
      return;
    }
    showAddError('');
    addDialog.showModal();
    refreshEstimate();
  });
  $('trAddSelect').addEventListener('change', refreshEstimate);
  $('trAddCancel').addEventListener('click', function () { addDialog.close(); });
  addDialog.addEventListener('click', function (event) { if (event.target === addDialog) addDialog.close(); });

  $('trAddStart').addEventListener('click', function () {
    var button = $('trAddStart');
    button.disabled = true;
    call('POST', '/jobs', { language: $('trAddSelect').value, mode: addMode }).then(function (result) {
      if (!result.ok) { button.disabled = false; showAddError(failure(result)); return; }
      addDialog.close();
      followJob(result.data.id);
      loadOverview();
    });
  });

  function regenerateAll(language) {
    call('POST', '/estimate', { language: language, mode: 'REGENERATE' }).then(function (result) {
      if (!result.ok) { GX.toast(failure(result), 'danger'); return; }
      if (result.data.texts === 0) { GX.toast(t('translations.add.nothing', 'Nothing to translate: every text of this language is up to date.'), 'info'); return; }
      GX.confirm({
        title: t('translations.regenerate.title', 'Regenerate all translations?'),
        message: t('translations.regenerate.text', 'All machine translated texts in {0} are translated again. Texts edited by hand or confirmed as reviewed stay as they are.', [languageName(language)]),
        hint: describeEstimate(result.data) + ' ' + t('translations.regenerate.privacy', 'Only catalog content is sent.'),
        confirmLabel: t('translations.regenerate.confirm', 'Regenerate')
      }).then(function (yes) {
        if (!yes) return;
        call('POST', '/jobs', { language: language, mode: 'REGENERATE' }).then(function (started) {
          if (!started.ok) { GX.toast(failure(started), 'danger'); return; }
          followJob(started.data.id);
        });
      });
    });
  }

  function deleteLanguage(language) {
    GX.confirm({
      title: t('translations.delete.title', 'Delete language?'),
      message: t('translations.delete.text', 'All translations in {0} of this catalog are deleted, including texts edited by hand.', [languageName(language)]),
      hint: t('translations.delete.hint', 'If the language is enabled for all catalogs in the general configuration, the texts are translated again when they are needed.'),
      confirmLabel: t('translations.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      GX.fetch(base + '/languages/' + encodeURIComponent(language), { method: 'DELETE' }).then(function (response) {
        if (!response.ok) { GX.toast(t('translations.error.generic', 'The request failed. Please try again.'), 'danger'); return; }
        if (state.language === language) { state.language = null; $('trTexts').hidden = true; }
        GX.toast(t('translations.delete.done', 'Language deleted.'), 'success');
        loadOverview();
      });
    });
  }

  /* ----------------------------------------------------------------- jobs */
  function followJob(id) {
    state.jobId = id;
    $('trJob').hidden = false;
    pollJob();
  }

  function pollJob() {
    window.clearTimeout(state.pollTimer);
    if (!state.jobId) return;
    call('GET', '/jobs/' + encodeURIComponent(state.jobId)).then(function (result) {
      if (!result.ok) { state.jobId = null; $('trJob').hidden = true; return; }
      var job = result.data;
      $('trJobBar').style.width = job.percent + '%';
      $('trJobTrack').setAttribute('aria-valuenow', String(job.percent));
      $('trJobPercent').textContent = job.percent + '%';
      $('trJobText').textContent = t('translations.job.progress', '{0}: {1} of {2} texts handled, {3} translated, {4} failed.',
        [languageName(job.language), job.done, job.total, job.translated, job.failed]);
      $('trJobCancel').hidden = job.finished;
      if (job.finished) {
        var message = job.state === 'DONE' ? t('translations.job.done', 'Translation to {0} finished.', [languageName(job.language)])
          : job.state === 'CANCELLED' ? t('translations.job.cancelled', 'Translation to {0} was cancelled.', [languageName(job.language)])
          : (job.message || t('translations.error.generic', 'The request failed. Please try again.'));
        $('trJobText').textContent = message;
        GX.toast(message, job.state === 'DONE' ? 'success' : job.state === 'CANCELLED' ? 'info' : 'danger');
        state.jobId = null;
        window.setTimeout(function () { $('trJob').hidden = true; }, 4000);
        loadOverview();
        if (state.language) loadItems();
        return;
      }
      state.pollTimer = window.setTimeout(pollJob, 1500);
    });
  }

  $('trJobCancel').addEventListener('click', function () {
    if (!state.jobId) return;
    $('trJobCancel').disabled = true;
    call('POST', '/jobs/' + encodeURIComponent(state.jobId) + '/cancel').then(function () { $('trJobCancel').disabled = false; });
  });

  /* ---------------------------------------------------------------- texts */
  function openTexts(language) {
    state.language = language;
    state.page = 0;
    $('trTexts').hidden = false;
    $('trTextsTitle').textContent = t('translations.texts.titleFor', 'Texts in {0}', [languageName(language)]);
    $('trTextsTitle').lang = '';
    loadItems(true);
  }

  function statusBadge(item) {
    var variant = { MACHINE: 'neutral', REVIEWED: 'success', MANUAL: 'info', STALE: 'warning', FAILED: 'danger', MISSING: 'neutral' }[item.status] || 'neutral';
    var badge = el('span', 'gx-badge gx-badge--' + variant, t('translations.status.' + item.status, item.status));
    var wrap = el('span');
    wrap.appendChild(badge);
    if (item.outdated && item.status === 'MANUAL') wrap.appendChild(el('span', 'gx-tr-meta', ' ' + t('translations.status.outdatedManual', 'The original changed since.')));
    if (item.status === 'FAILED' && item.reason) wrap.appendChild(el('span', 'gx-tr-meta', ' ' + t('translations.reason.' + item.reason, item.reason)));
    return wrap;
  }

  function loadItems(focusFirst) {
    if (!state.language) return;
    var query = '?language=' + encodeURIComponent(state.language) + '&status=' + encodeURIComponent($('trFilterStatus').value)
      + '&q=' + encodeURIComponent($('trFilterText').value) + '&page=' + state.page;
    call('GET', '/items' + query).then(function (result) {
      if (!result.ok) { GX.toast(failure(result), 'danger'); return; }
      renderItems(result.data);
      if (focusFirst) $('trTextsTitle').scrollIntoView({ block: 'nearest' });
    });
  }

  function renderItems(data) {
    var body = $('trTextsBody');
    body.textContent = '';
    data.items.forEach(function (item) {
      var tr = el('tr');
      var label = el('td');
      label.appendChild(el('span', 'gx-table__primary', t('translations.type.' + item.type, item.type)));
      label.appendChild(el('div', 'gx-tr-meta', t('translations.field.' + item.field, item.field)));
      tr.appendChild(label);
      var original = el('td', 'gx-tr-text', item.source);
      if (state.sourceLanguage) original.lang = state.sourceLanguage;
      tr.appendChild(original);
      var translated = el('td', 'gx-tr-text', item.translation);
      translated.lang = state.language;
      tr.appendChild(translated);
      var status = el('td');
      status.appendChild(statusBadge(item));
      tr.appendChild(status);

      var actions = el('td', 'gx-table__actions');
      var wrap = el('div', 'gx-tr-actions');
      wrap.appendChild(actionButton(t('translations.action.edit', 'Edit'), 'gx-btn gx-btn--ghost gx-btn--sm',
        t('translations.action.editText', 'Edit the translation of "{0}"', [shorten(item.source)]), function () { openEdit(item); }));
      if (item.status !== 'MANUAL') {
        wrap.appendChild(actionButton(t('translations.action.regenerate', 'Regenerate'), 'gx-btn gx-btn--ghost gx-btn--sm',
          t('translations.action.regenerateText', 'Regenerate the translation of "{0}"', [shorten(item.source)]), function (event) { regenerate(item, event.currentTarget); }));
      }
      if (item.status === 'MACHINE') {
        wrap.appendChild(actionButton(t('translations.action.review', 'Mark as reviewed'), 'gx-btn gx-btn--ghost gx-btn--sm',
          t('translations.action.reviewText', 'Mark the translation of "{0}" as reviewed', [shorten(item.source)]), function () { review(item); }));
      }
      actions.appendChild(wrap);
      tr.appendChild(actions);
      body.appendChild(tr);
    });
    var pages = Math.max(1, Math.ceil(data.total / data.pageSize));
    $('trPageInfo').textContent = data.total === 0
      ? t('translations.texts.none', 'No texts match.')
      : t('translations.texts.page', 'Page {0} of {1} ({2} texts)', [data.page + 1, pages, data.total]);
    $('trPrev').disabled = data.page <= 0;
    $('trNext').disabled = data.page + 1 >= pages;
  }

  function shorten(text) {
    return text.length > 40 ? text.substring(0, 40) + '…' : text;
  }

  $('trPrev').addEventListener('click', function () { if (state.page > 0) { state.page--; loadItems(); } });
  $('trNext').addEventListener('click', function () { state.page++; loadItems(); });
  var filterTimer = null;
  $('trFilterStatus').addEventListener('change', function () { state.page = 0; loadItems(); });
  $('trFilterText').addEventListener('input', function () {
    window.clearTimeout(filterTimer);
    filterTimer = window.setTimeout(function () { state.page = 0; loadItems(); }, 250);
  });

  function target(item) {
    return { type: item.type, id: item.id, field: item.field, language: state.language };
  }

  function regenerate(item, button) {
    button.disabled = true;
    call('POST', '/text/regenerate', target(item)).then(function (result) {
      button.disabled = false;
      if (!result.ok) { GX.toast(failure(result), 'danger'); loadItems(); return; }
      GX.toast(t('translations.text.regenerated', 'Translation regenerated.'), 'success');
      loadItems();
      loadOverview();
    });
  }

  function review(item) {
    call('POST', '/text/review', target(item)).then(function (result) {
      if (!result.ok) { GX.toast(failure(result), 'danger'); return; }
      GX.toast(t('translations.text.reviewed', 'Marked as reviewed.'), 'success');
      loadItems();
      loadOverview();
    });
  }

  /* ----------------------------------------------------------------- edit */
  var editDialog = $('trEditDialog');

  function openEdit(item) {
    state.editing = item;
    $('trEditOriginal').textContent = item.source;
    $('trEditOriginal').lang = state.sourceLanguage || '';
    var area = $('trEditText');
    area.value = item.translation;
    area.lang = state.language;
    area.maxLength = item.maxLength;
    $('trEditError').hidden = true;
    editDialog.showModal();
    area.focus();
  }

  $('trEditCancel').addEventListener('click', function () { editDialog.close(); });
  editDialog.addEventListener('click', function (event) { if (event.target === editDialog) editDialog.close(); });
  $('trEditSave').addEventListener('click', function () {
    var item = state.editing;
    var text = $('trEditText').value;
    if (!text.trim()) {
      $('trEditErrorText').textContent = t('translations.error.EMPTY', 'The translation must not be empty.');
      $('trEditError').hidden = false;
      return;
    }
    var button = $('trEditSave');
    button.disabled = true;
    var body = target(item);
    body.text = text;
    call('PUT', '/text', body).then(function (result) {
      button.disabled = false;
      if (!result.ok) {
        $('trEditErrorText').textContent = failure(result);
        $('trEditError').hidden = false;
        return;
      }
      editDialog.close();
      GX.toast(t('translations.text.saved', 'Translation saved. It is kept as it is from now on.'), 'success');
      loadItems();
      loadOverview();
    });
  });

  loadOverview();
})();
