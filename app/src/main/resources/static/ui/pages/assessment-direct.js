/*
 * assessment-direct.js - public (anonymous) assessment page reached through an unguessable link.
 * All data is fetched from the /assessment-direct/{token}/... endpoints; nothing is written with innerHTML.
 * Strings: GX.t('assessmentDirect.*') -> bundle keys js.assessmentDirect.*
 */
(function () {
  'use strict';

  var GX = window.GX || {};

  function t(key, fallback, params) {
    return typeof GX.t === 'function' ? GX.t(key, fallback, params) : (fallback || key);
  }

  function $(id) { return document.getElementById(id); }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function icon(name, small) {
    var ns = 'http://www.w3.org/2000/svg';
    var svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('class', 'gx-icon' + (small ? ' gx-icon--sm' : ''));
    svg.setAttribute('aria-hidden', 'true');
    var use = document.createElementNS(ns, 'use');
    use.setAttribute('href', '#gx-i-' + name);
    svg.appendChild(use);
    return svg;
  }

  function toast(message, type) {
    if (typeof GX.toast === 'function') GX.toast(message, type);
  }

  /* ------------------------------------------------------------ identity */
  function determineId() {
    var match = window.location.pathname.match(/\/assessment-direct\/([^/]+)/);
    if (match && match[1]) return match[1];
    var search = new URLSearchParams(window.location.search);
    if (search.has('id')) return encodeURIComponent(search.get('id'));
    return null;
  }

  var obfuscatedId = determineId();
  var base = '/assessment-direct/' + obfuscatedId;
  var expandAll = null;

  var state = {
    isOpen: false,
    notApplicable: {},
    controls: [],
    maturityAnswers: [],
    catalogId: 0,
    qualifiedFeedback: false
  };

  /* ----------------------------------------------- translated content (CR-008 point 5) */
  // The payload keeps the original texts (answers are exchanged by their stored text) and adds data.translation next to them.
  // A translated element carries lang, data-gx-original and data-gx-source-lang, so the shared "Show original" toggle
  // (content-translation.js) can swap it back; the badge says that the text is a machine translation.
  var translation = null;
  var contentLanguage = null;
  var sourceLanguage = null;

  function textOf(kind, id, field, original) {
    var entry = translation && translation[kind] && translation[kind][String(id)];
    if (entry && entry[field] != null && entry[field] !== '') {
      return { text: entry[field], translated: true, stale: !!entry.stale, machine: entry.machine === true, original: original };
    }
    return { text: original, translated: false };
  }

  function markText(node, info) {
    if (info.translated) {
      node.setAttribute('lang', contentLanguage || '');
      node.setAttribute('data-gx-original', info.original);
      if (sourceLanguage) node.setAttribute('data-gx-source-lang', sourceLanguage);
    } else if (sourceLanguage && contentLanguage && sourceLanguage !== contentLanguage) {
      node.setAttribute('lang', sourceLanguage);
    }
    return node;
  }

  function translationBadge(info) {
    var badge = el('span', 'gx-badge gx-badge--neutral gx-tr-badge', info.machine
      ? t('contentTranslation.badge', 'Machine translated') : t('contentTranslation.badge.translated', 'Translated'));
    badge.setAttribute('data-gx-tr-badge', '');
    if (info.stale) badge.title = t('contentTranslation.stale', 'The original text changed; the translation is being updated.');
    return badge;
  }

  function renderTranslationBanner() {
    var banner = $('directTranslation');
    if (!banner) return;
    banner.hidden = !translation;
    if (!translation) return;
    var any = translation.count > 0;
    $('directTranslationBadge').hidden = !any;
    $('directTranslationToggle').hidden = !any;
    $('directTranslationText').hidden = !any;
    $('directTranslationPending').hidden = any;
  }

  /* --------------------------------------------------------------- views */
  var views = ['directLoading', 'directError', 'passwordGatePage', 'mainContainer'];

  function showView(name) {
    views.forEach(function (id) { $(id).hidden = (id !== name); });
  }

  function showError(kind) {
    $('directErrorTitle').textContent = kind === 'notFound'
      ? t('assessmentDirect.error.notFound.title', 'Assessment not found')
      : t('assessmentDirect.error.loadFailed.title', 'Could not load the assessment');
    $('directErrorText').textContent = kind === 'notFound'
      ? t('assessmentDirect.error.notFound.text', 'The link may be invalid or expired.')
      : t('assessmentDirect.error.loadFailed.text', 'Please reload the page and try again.');
    showView('directError');
  }

  /* ------------------------------------------------------------- helpers */
  function formatDate(value) {
    if (value == null || value === '') return '-';
    var d = null;
    if (Array.isArray(value) && value.length >= 3) {
      d = new Date(value[0], value[1] - 1, value[2]);
    } else if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}/.test(value)) {
      var p = value.substring(0, 10).split('-');
      d = new Date(Number(p[0]), Number(p[1]) - 1, Number(p[2]));
    }
    if (!d || isNaN(d.getTime())) return String(value);
    try {
      return d.toLocaleDateString(document.documentElement.lang || undefined, { dateStyle: 'medium' });
    } catch (e) {
      return d.toLocaleDateString();
    }
  }

  var STATUS_VARIANT = { OPEN: 'info', REVIEW: 'warning', COMPLETED: 'success', CLOSED: 'neutral' };

  function statusLabel(status) {
    var key = 'status' + String(status).charAt(0).toUpperCase() + String(status).slice(1).toLowerCase();
    var labels = $('directLabels');
    return (labels && labels.dataset[key]) || String(status);
  }

  function isNotApplicable(map, controlId) {
    if (!map || controlId == null) return false;
    return !!(map[controlId] || map[String(controlId)]);
  }

  function isRowNotApplicable(row) {
    return !!row && row.getAttribute('data-not-applicable') === 'true';
  }

  function feedbackInfo(code) {
    switch (code) {
      case 'MORE_DETAIL_NEEDED': return { label: t('assessmentDirect.feedback.MORE_DETAIL_NEEDED', 'More detail needed'), variant: 'warning' };
      case 'REVISION_NEEDED': return { label: t('assessmentDirect.feedback.REVISION_NEEDED', 'Revision needed'), variant: 'danger' };
      case 'ACCEPTED': return { label: t('assessmentDirect.feedback.ACCEPTED', 'Accepted'), variant: 'success' };
      default: return { label: t('assessmentDirect.feedback.UNSET', 'Not rated'), variant: 'neutral' };
    }
  }

  /* Save feedback next to a control: kind = 'saved' | 'error' | '' */
  function setSaveState(control, statusEl, kind, errorText) {
    control.classList.toggle('is-saved', kind === 'saved');
    if (kind === 'error') control.setAttribute('aria-invalid', 'true'); else control.removeAttribute('aria-invalid');
    statusEl.textContent = '';
    statusEl.className = 'gx-direct-save' + (kind ? ' is-' + kind : '');
    if (kind === 'saved') {
      statusEl.appendChild(icon('check-circle', true));
      statusEl.appendChild(document.createTextNode(t('common.saved', 'Saved.')));
    } else if (kind === 'error') {
      statusEl.appendChild(icon('alert', true));
      statusEl.appendChild(document.createTextNode(errorText || t('assessmentDirect.saveFailed', 'Could not save. Please try again.')));
    }
  }

  function setRowNotApplicable(row, na) {
    if (!row) return;
    row.setAttribute('data-not-applicable', na ? 'true' : 'false');
    row.classList.toggle('gx-direct-na', !!na);
    var select = row.querySelector('[data-gx-answer]');
    var textarea = row.querySelector('[data-gx-comment]');
    var guideBtn = row.querySelector('[data-gx-guide]');
    var badge = row.querySelector('[data-gx-na-badge]');
    if (badge) badge.hidden = !na;
    if (select) {
      if (na) select.value = '';
      select.disabled = !!na || !state.isOpen;
    }
    if (textarea) textarea.disabled = !!na || !state.isOpen;
    if (guideBtn) guideBtn.disabled = !!na || !state.isOpen;
  }

  function markNotApplicable(controlId, row) {
    setRowNotApplicable(row, true);
    state.notApplicable[String(controlId)] = true;
  }

  /* ---------------------------------------------------- progress / checks */
  function updateCompletionBar(controls, controlAnswers, notApplicableMap) {
    var answered = 0;
    var total = 0;
    if (controls && controlAnswers) {
      controls.forEach(function (ctrl) {
        if (isNotApplicable(notApplicableMap, ctrl.id)) return;
        total++;
        if (controlAnswers[ctrl.id] || controlAnswers[String(ctrl.id)]) answered++;
      });
    }
    var percent = total > 0 ? Math.round((answered / total) * 100) : 0;
    $('completion-percentage').textContent = percent + '%';
    $('answered-count').textContent = answered;
    $('total-count').textContent = total;
    var bar = $('completion-bar-fill');
    bar.style.width = percent + '%';
    bar.classList.toggle('is-done', total > 0 && percent === 100);
    $('completion-track').setAttribute('aria-valuenow', String(percent));
  }

  function getUpdatedControlAnswers() {
    var answers = {};
    document.querySelectorAll('[data-gx-answer]').forEach(function (select) {
      if (isRowNotApplicable(select.closest('tr'))) return;
      answers[select.getAttribute('data-control-id')] = select.value || null;
    });
    return answers;
  }

  function checkDomainCompleteness() {
    document.querySelectorAll('[data-gx-domain-done]').forEach(function (badge) {
      var domainId = badge.getAttribute('data-gx-domain-done');
      var allAnswered = true;
      var applicable = 0;
      document.querySelectorAll('[data-gx-answer][data-domain-id="' + domainId + '"]').forEach(function (select) {
        if (isRowNotApplicable(select.closest('tr'))) return;
        applicable++;
        if (!select.value) allAnswered = false;
      });
      badge.hidden = !(allAnswered && applicable > 0);
    });
  }

  function refreshProgress() {
    checkDomainCompleteness();
    updateCompletionBar(state.controls, getUpdatedControlAnswers(), state.notApplicable);
  }

  function applyControlFilters() {
    var feedbackFilter = $('direct-feedback-filter');
    var feedbackValue = feedbackFilter ? feedbackFilter.value : '';
    var unansweredOnly = $('direct-unanswered-toggle').checked;

    document.querySelectorAll('#controls-container details').forEach(function (domain) {
      var visible = false;
      domain.querySelectorAll('tr[data-control-id]').forEach(function (row) {
        var select = row.querySelector('[data-gx-answer]');
        var matchesFeedback = !feedbackValue || row.getAttribute('data-feedback') === feedbackValue;
        var matchesAnswer = !unansweredOnly || (!isRowNotApplicable(row) && select && !select.value);
        row.hidden = !(matchesFeedback && matchesAnswer);
        if (!row.hidden) visible = true;
      });
      domain.hidden = !visible;
    });
    if (expandAll) expandAll.refresh();
  }

  /* ------------------------------------------------------------- rendering */
  function renderSummary(answerSummary) {
    var tbody = $('ad-summary-tbody');
    Array.prototype.slice.call(tbody.querySelectorAll('tr:not(#ad-summary-empty)')).forEach(function (row) {
      tbody.removeChild(row);
    });
    var entries = answerSummary ? Object.keys(answerSummary) : [];
    $('ad-summary-empty').hidden = entries.length > 0;
    entries.forEach(function (name) {
      var v = answerSummary[name] || {};
      var tr = el('tr');
      tr.appendChild(el('td', null, name));
      tr.appendChild(el('td', 'gx-table__num', v.count != null ? v.count : ''));
      tr.appendChild(el('td', 'gx-table__num', typeof v.percent === 'number' ? v.percent.toFixed(2) : (v.percent != null ? v.percent : '')));
      tbody.appendChild(tr);
    });
  }

  function buildGuideButton(ctrl) {
    var btn = el('button', 'gx-btn gx-btn--secondary gx-btn--sm');
    btn.type = 'button';
    btn.setAttribute('data-gx-guide', '');
    btn.appendChild(icon('sparkles', true));
    btn.appendChild(el('span', null, t('assessmentDirect.guide.button', 'Guide')));
    btn.addEventListener('click', function () { openGuide(ctrl); });
    return btn;
  }

  function buildRow(ctrl, domain, ctx) {
    var na = isNotApplicable(ctx.notApplicable, ctrl.id);
    var name = ctrl.name != null ? ctrl.name : '-';
    var nameInfo = textOf('controls', ctrl.id, 'name', name);
    var detailInfo = textOf('controls', ctrl.id, 'detail', ctrl.detail);
    var shownName = nameInfo.text;
    var disabled = !(ctx.isOpen && !na);
    var tr = el('tr', na ? 'gx-direct-na' : null);
    tr.setAttribute('data-feedback', ctx.qualifiedFeedback[ctrl.id] || 'UNSET');
    tr.setAttribute('data-control-id', ctrl.id);
    tr.setAttribute('data-not-applicable', na ? 'true' : 'false');

    var tdName = el('td', 'gx-direct-ctrl');
    var nameWrap = el('div', 'gx-direct-ctrl__name');
    nameWrap.appendChild(markText(el('span', 'gx-table__primary', shownName), nameInfo));
    if (nameInfo.translated || detailInfo.translated) nameWrap.appendChild(translationBadge(nameInfo.translated ? nameInfo : detailInfo));
    var naBadge = el('span', 'gx-badge gx-badge--neutral', t('assessmentDirect.notApplicable', 'Not applicable'));
    naBadge.setAttribute('data-gx-na-badge', '');
    naBadge.hidden = !na;
    nameWrap.appendChild(naBadge);
    tdName.appendChild(nameWrap);
    tdName.appendChild(markText(el('div', 'gx-direct-ctrl__detail',
      ctrl.detail && ctrl.detail !== '' ? detailInfo.text : t('assessmentDirect.noDetail', 'No detail')), ctrl.detail && ctrl.detail !== '' ? detailInfo : { translated: false }));
    tr.appendChild(tdName);

    var tdAnswer = el('td', 'gx-direct-answer');
    if (ctx.guideVisible && ctx.isOpen && !na) {
      var guideRow = el('div', 'gx-direct-answer__guide');
      guideRow.appendChild(buildGuideButton(ctrl));
      tdAnswer.appendChild(guideRow);
    }

    var row = el('div', 'gx-direct-answer__row');
    var select = el('select', 'gx-select');
    select.name = 'control_' + ctrl.id;
    select.id = 'select-control-' + ctrl.id;
    select.setAttribute('data-control-id', ctrl.id);
    select.setAttribute('data-domain-id', domain.id);
    select.setAttribute('data-gx-answer', '');
    select.setAttribute('aria-label', t('assessmentDirect.answer.label', 'Answer for {0}', [shownName]));
    select.disabled = disabled;
    var blank = el('option', null, t('assessmentDirect.answer.select', 'Select an answer'));
    blank.value = '';
    select.appendChild(blank);
    ctx.answers.forEach(function (ans) {
      var answerInfo = textOf('maturityAnswers', ans.id, 'answer', ans.answer);
      var option = markText(el('option', null, answerInfo.text), answerInfo);
      option.value = ans.id;
      if (ctx.controlAnswers[ctrl.id] && ans.answer === ctx.controlAnswers[ctrl.id]) option.selected = true;
      select.appendChild(option);
    });
    row.appendChild(select);
    if (ctx.qualifiedFeedbackEnabled) {
      var info = feedbackInfo(ctx.qualifiedFeedback[ctrl.id]);
      row.appendChild(el('span', 'gx-badge gx-badge--' + info.variant, info.label));
    }
    var answerStatus = el('span', 'gx-direct-save');
    answerStatus.setAttribute('role', 'status');
    answerStatus.setAttribute('aria-live', 'polite');
    answerStatus.setAttribute('data-gx-answer-status', '');
    row.appendChild(answerStatus);
    tdAnswer.appendChild(row);

    var commentWrap = el('div', 'gx-field');
    var textarea = el('textarea', 'gx-textarea gx-direct-comment');
    textarea.name = 'comment_' + ctrl.id;
    textarea.setAttribute('data-control-id', ctrl.id);
    textarea.setAttribute('data-gx-comment', '');
    textarea.placeholder = t('assessmentDirect.comment.placeholder', 'Add comment (optional)');
    textarea.setAttribute('aria-label', t('assessmentDirect.comment.label', 'Comment for {0}', [shownName]));
    textarea.disabled = disabled;
    textarea.value = ctx.comments[ctrl.id] ? ctx.comments[ctrl.id] : '';
    commentWrap.appendChild(textarea);
    var commentStatus = el('span', 'gx-direct-save');
    commentStatus.setAttribute('role', 'status');
    commentStatus.setAttribute('aria-live', 'polite');
    commentStatus.setAttribute('data-gx-comment-status', '');
    commentWrap.appendChild(commentStatus);
    tdAnswer.appendChild(commentWrap);
    tr.appendChild(tdAnswer);
    return tr;
  }

  function buildDomain(domain, ctx) {
    var details = el('details', 'gx-card gx-details');
    var summary = el('summary');
    var main = el('span', 'gx-details__main');
    var domainNameInfo = textOf('domains', domain.id, 'name', domain.name);
    var domainDescInfo = textOf('domains', domain.id, 'description', domain.description);
    main.appendChild(markText(el('span', 'gx-card__title', domain.name != null ? domainNameInfo.text : t('assessmentDirect.noDomain', 'No domain')),
      domain.name != null ? domainNameInfo : { translated: false }));
    if (domain.description) main.appendChild(markText(el('span', 'gx-details__desc', domainDescInfo.text), domainDescInfo));
    var side = el('span', 'gx-details__side');
    var done = el('span', 'gx-badge gx-badge--success', t('assessmentDirect.domain.complete', 'Complete'));
    done.setAttribute('data-gx-domain-done', domain.id);
    done.hidden = true;
    side.appendChild(done);
    var chevron = icon('chevron-down');
    chevron.setAttribute('class', 'gx-icon gx-details__chevron');
    side.appendChild(chevron);
    summary.appendChild(main);
    summary.appendChild(side);
    details.appendChild(summary);

    var table = el('table', 'gx-table gx-direct-controls');
    var head = el('tr');
    var th1 = el('th', null, t('assessmentDirect.controls.control', 'Control'));
    th1.scope = 'col';
    var th2 = el('th', null, t('assessmentDirect.controls.answer', 'Answer and comment'));
    th2.scope = 'col';
    head.appendChild(th1);
    head.appendChild(th2);
    var thead = el('thead');
    thead.appendChild(head);
    table.appendChild(thead);
    var tbody = el('tbody');
    ctx.controls.filter(function (ctrl) { return ctrl.domainId === domain.id; }).forEach(function (ctrl) {
      tbody.appendChild(buildRow(ctrl, domain, ctx));
    });
    table.appendChild(tbody);
    details.appendChild(table);
    return details;
  }

  /** CR-008 point 6: the note of the reviewer while the assessment is open again after a return for rework. */
  function renderReturnBanner(returned, isOpen) {
    var banner = $('directReturned');
    if (!banner) return;
    var show = !!(returned && returned.note && isOpen);
    banner.hidden = !show;
    if (!show) return;
    var date = formatDate(returned.at);
    $('directReturnedBy').textContent = returned.by
      ? t('assessmentDirect.returned.by', 'Returned by {0} on {1}', [returned.by, date])
      : t('assessmentDirect.returned.on', 'Returned on {0}', [date]);
    $('directReturnedNote').textContent = returned.note;
  }

  function render(data) {
    var a = data.assessment;
    $('ad-name').textContent = a.name || '-';
    $('ad-date').textContent = formatDate(a.creationDate);
    $('ad-created-by').textContent = a.createdBy || '-';
    $('ad-close-date').textContent = formatDate(a.closeDate);
    $('ad-orgunit').textContent = a.orgUnit || '-';
    $('ad-status').textContent = a.status ? statusLabel(a.status) : '-';
    var badge = $('directStatusBadge');
    if (a.status) {
      badge.textContent = statusLabel(a.status);
      badge.className = 'gx-badge gx-badge--' + (STATUS_VARIANT[a.status] || 'neutral');
      badge.hidden = false;
    }
    if (a.name) $('directSubtitle').textContent = a.name;
    renderSummary(data.answerSummary);

    var domains = Array.isArray(data.securityControlDomains) ? data.securityControlDomains : [];
    var controls = Array.isArray(data.controls) ? data.controls : [];
    var answers = Array.isArray(data.maturityAnswers) ? data.maturityAnswers : [];
    var controlAnswers = data.controlAnswers || {};
    var ctx = {
      controls: controls,
      answers: answers,
      controlAnswers: controlAnswers,
      comments: data.controlComments || {},
      notApplicable: data.notApplicable || {},
      qualifiedFeedback: data.qualifiedFeedback || {},
      qualifiedFeedbackEnabled: !!data.qualifiedFeedbackEnabled,
      isOpen: !!data.isOpen,
      guideVisible: data.guideVisibleInDirect === true
    };

    state.isOpen = ctx.isOpen;
    state.notApplicable = ctx.notApplicable;
    state.catalogId = data.securityCatalogId || 0;
    state.maturityAnswers = answers;
    state.controls = controls;
    state.qualifiedFeedback = ctx.qualifiedFeedbackEnabled;

    $('direct-feedback-filter-section').hidden = !ctx.qualifiedFeedbackEnabled;
    $('direct-feedback-filter').value = '';
    $('direct-unanswered-toggle').checked = false;
    $('finalize-button-sticky').hidden = !ctx.isOpen;
    $('directReadonly').hidden = ctx.isOpen;
    renderReturnBanner(data.returnNote, ctx.isOpen);
    // CR-008 point 5: texts in the content language of the request, next to the originals
    translation = data.translation || null;
    contentLanguage = data.contentLanguage || null;
    sourceLanguage = data.sourceLanguage || null;
    renderTranslationBanner();
    if (data.catalogHeadline && String(data.catalogHeadline).trim() !== '') {
      var headlineEl = $('catalog-headline-el');
      var headlineEntry = translation && translation.catalogHeadline;
      var headlineInfo = headlineEntry && headlineEntry.text
        ? { text: headlineEntry.text, translated: true, stale: !!headlineEntry.stale, machine: headlineEntry.machine === true, original: data.catalogHeadline }
        : { text: data.catalogHeadline, translated: false };
      headlineEl.textContent = headlineInfo.text;
      markText(headlineEl, headlineInfo);
    }

    var container = $('controls-container');
    container.textContent = '';
    domains.forEach(function (domain) { container.appendChild(buildDomain(domain, ctx)); });
    applyControlFilters();
    if (window.GX && GX.contentTranslation) GX.contentTranslation.setShowOriginal(false);
    $('direct-expand-all-btn').hidden = domains.length === 0;
    if (expandAll) expandAll.refresh();

    checkDomainCompleteness();
    updateCompletionBar(controls, controlAnswers, ctx.notApplicable);
    window.assessmentId = a.id;
    startEventSource();
  }

  /* ---------------------------------------------------------------- loading */
  function loadAssessmentData() {
    showView('directLoading');
    // the content language is the language of the page (the switcher / browser language), also for signed-in users with a stored preference
    var pageLanguage = document.documentElement.getAttribute('lang');
    fetch(base + '/alldata' + (pageLanguage ? '?lang=' + encodeURIComponent(pageLanguage) : ''))
      .then(function (response) {
        return response.json().then(function (data) { return { status: response.status, data: data }; });
      })
      .then(function (result) {
        var data = result.data;
        if (result.status === 401) { showGate(); return; }
        if (!data || data.error || !data.assessment) { showError('notFound'); return; }
        render(data);
        showView('mainContainer');
      })
      .catch(function (err) {
        console.error('Error loading assessment:', err);
        showError('loadFailed');
      });
  }

  /* ---------------------------------------------------------- password gate */
  function showGate() {
    showView('passwordGatePage');
    $('passwordGateInput').focus();
  }

  function showGateError(message) {
    var errorEl = $('passwordGateError');
    errorEl.textContent = message;
    errorEl.hidden = false;
    $('passwordGateInput').setAttribute('aria-invalid', 'true');
  }

  function toggleGatePasswordVisibility() {
    var input = $('passwordGateInput');
    var btn = $('toggleGatePasswordBtn');
    if (input.type === 'password') {
      input.type = 'text';
      btn.textContent = t('assessmentDirect.password.hide', 'Hide');
    } else {
      input.type = 'password';
      btn.textContent = t('assessmentDirect.password.show', 'Show');
    }
  }

  function submitPasswordGate() {
    var input = $('passwordGateInput');
    var submitBtn = $('passwordGateSubmit');
    var password = input.value;
    if (!password.trim()) {
      showGateError(t('assessmentDirect.password.empty', 'Please enter a password'));
      return;
    }
    submitBtn.disabled = true;
    fetch(base + '/validate-password', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ password: password })
    })
      .then(function (response) {
        if (response.ok) return response.json();
        if (response.status === 401) throw new Error('invalid');
        throw new Error('failed');
      })
      .then(function (data) {
        if (data.success) {
          input.value = '';
          input.type = 'password';
          $('toggleGatePasswordBtn').textContent = t('assessmentDirect.password.show', 'Show');
          $('passwordGateError').hidden = true;
          input.removeAttribute('aria-invalid');
          loadAssessmentData();
        } else {
          showGateError(t('assessmentDirect.password.invalid', 'Invalid password'));
        }
      })
      .catch(function (err) {
        showGateError(err && err.message === 'invalid'
          ? t('assessmentDirect.password.invalid', 'Invalid password')
          : t('assessmentDirect.password.failed', 'Could not validate the password. Please reload and try again.'));
      })
      .then(function () { submitBtn.disabled = false; });
  }

  // A session that already unlocked the link (reload, second tab) must not be asked again: loadAssessmentData()
  // shows the gate itself when the server answers 401.
  function checkPasswordRequirement() {
    fetch(base + '/password-required')
      .then(function (response) { return response.json(); })
      .then(function () { loadAssessmentData(); })
      .catch(function (err) {
        console.error('Error checking password requirement:', err);
        loadAssessmentData();
      });
  }

  /* ---------------------------------------------------------------- saving */
  function saveAnswer(select) {
    var controlId = select.getAttribute('data-control-id');
    var answerId = select.value;
    var statusEl = select.closest('td').querySelector('[data-gx-answer-status]');
    setSaveState(select, statusEl, '');
    if (!answerId) return;
    fetch(base + '/answer', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: 'controlId=' + controlId + '&answerId=' + answerId
    })
      .then(function (resp) {
        if (resp.status === 401) { showGate(); throw new Error('password_required'); }
        if (!resp.ok) {
          return resp.text().then(function (msg) { throw new Error(msg || 'save_failed'); });
        }
        setSaveState(select, statusEl, 'saved');
        setTimeout(function () { setSaveState(select, statusEl, ''); }, 1500);
      })
      .catch(function (err) {
        if (err && err.message === 'not_applicable') markNotApplicable(controlId, select.closest('tr'));
        setSaveState(select, statusEl, 'error');
      });
  }

  var commentTimers = {};

  function saveCommentLater(textarea) {
    var controlId = textarea.getAttribute('data-control-id');
    var statusEl = textarea.closest('.gx-field').querySelector('[data-gx-comment-status]');
    if (commentTimers[controlId]) clearTimeout(commentTimers[controlId]);
    commentTimers[controlId] = setTimeout(function () {
      fetch(base + '/control/' + controlId + '/comment', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ comment: textarea.value })
      })
        .then(function (resp) {
          if (resp.status === 401) { showGate(); throw new Error('password_required'); }
          if (!resp.ok) {
            return resp.text().then(function (msg) { throw new Error(msg || 'comment_save_failed'); });
          }
          setSaveState(textarea, statusEl, 'saved');
          setTimeout(function () { setSaveState(textarea, statusEl, ''); }, 1400);
        })
        .catch(function (err) {
          if (err && err.message === 'not_applicable') markNotApplicable(controlId, textarea.closest('tr'));
          setSaveState(textarea, statusEl, 'error');
        });
    }, 650);
  }

  /* ------------------------------------------------------------ finalize */
  function finalizeAssessment() {
    if (!obfuscatedId) {
      toast(t('assessmentDirect.finalize.noId', 'Could not determine the assessment link ID.'), 'danger');
      return;
    }
    var btn = $('finalize-btn');
    GX.confirm({
      title: t('assessmentDirect.finalize.title', 'Ready for review'),
      message: t('assessmentDirect.finalize.message',
        'You are about to submit this form. The issuer will be informed and will start the evaluation.'),
      hint: t('assessmentDirect.finalize.hint',
        'After submitting you can no longer edit the form, unless the issuer sends it back to you.'),
      confirmLabel: t('assessmentDirect.finalize.title', 'Ready for review')
    }).then(function (yes) {
      if (!yes) return;
      btn.disabled = true;
      fetch(base + '/finalize', { method: 'POST', headers: { 'Content-Type': 'application/json' } })
        .then(function (response) {
          return response.json().then(function (data) { return { ok: response.ok, data: data }; });
        })
        .then(function (result) {
          if (result.ok) {
            window.location.href = '/assessment-direct/' + obfuscatedId;
          } else {
            btn.disabled = false;
            toast(result.data && result.data.reason ? result.data.reason
              : t('assessmentDirect.finalize.failed', 'Unable to submit for review. Please try again.'), 'danger');
          }
        })
        .catch(function (error) {
          console.error('Error:', error);
          btn.disabled = false;
          toast(t('assessmentDirect.finalize.error', 'Error finalizing the assessment. Please try again.'), 'danger');
        });
    });
  }

  /* ----------------------------------------------------- answering guide */
  var guide = { controlId: null, controlName: null, catalogId: 0, questions: [], guideAnswers: [], maturityAnswers: [], proposedAnswer: null };

  function emptyGuide() {
    return { controlId: null, controlName: null, catalogId: 0, questions: [], guideAnswers: [], maturityAnswers: [], proposedAnswer: null };
  }

  function guideOverlay(label) {
    var overlay = $('direct-guide-overlay');
    if (label) {
      $('direct-guide-overlay-label').textContent = label;
      overlay.hidden = false;
    } else {
      overlay.hidden = true;
    }
  }

  function guideMessage(text) {
    var box = $('direct-guide-message');
    box.querySelector('[data-gx-message]').textContent = text || '';
    box.hidden = !text;
  }

  function populateGuideMaturity() {
    var list = $('direct-guide-maturity-list');
    list.textContent = '';
    (guide.maturityAnswers || []).forEach(function (a) {
      var card = el('button', 'gx-direct-maturity');
      card.type = 'button';
      card.setAttribute('data-gx-maturity', '');
      card.setAttribute('data-answer', a.answer || '');
      var cardInfo = textOf('maturityAnswers', a.id, 'answer', a.answer || '');
      card.appendChild(markText(el('span', null, cardInfo.text), cardInfo));
      var suggested = el('span', 'gx-badge gx-badge--success', t('assessmentDirect.guide.suggested', 'Suggested'));
      suggested.hidden = true;
      card.appendChild(suggested);
      card.addEventListener('click', function () { acceptGuideCard(card); });
      list.appendChild(card);
    });
  }

  function highlightGuideAnswer(proposedAnswer) {
    document.querySelectorAll('#direct-guide-maturity-list [data-gx-maturity]').forEach(function (card) {
      var match = card.getAttribute('data-answer') === proposedAnswer;
      card.classList.toggle('is-suggested', match);
      card.lastChild.hidden = !match;
    });
  }

  function renderGuideQuestions(questions) {
    var box = $('direct-guide-questions');
    box.textContent = '';
    questions.forEach(function (q, i) {
      var item = el('div', 'gx-direct-question');
      item.appendChild(el('div', 'gx-direct-question__text', (i + 1) + '. ' + q));
      var group = el('div', 'gx-segmented');
      group.setAttribute('role', 'group');
      group.setAttribute('aria-label', t('assessmentDirect.guide.question', 'Question {0}', [i + 1]));
      [['Yes', t('assessmentDirect.guide.yes', 'Yes')], ['No', t('assessmentDirect.guide.no', 'No')]].forEach(function (option) {
        var pill = el('button', 'gx-segmented__btn', option[1]);
        pill.type = 'button';
        pill.setAttribute('data-qi', i);
        pill.setAttribute('data-val', option[0]);
        pill.setAttribute('aria-pressed', 'false');
        pill.addEventListener('click', function () {
          group.querySelectorAll('[data-val]').forEach(function (p) { p.setAttribute('aria-pressed', 'false'); });
          pill.setAttribute('aria-pressed', 'true');
        });
        group.appendChild(pill);
      });
      item.appendChild(group);
      box.appendChild(item);
    });
    var submit = el('button', 'gx-btn gx-btn--primary', t('assessmentDirect.guide.submit', 'Submit answers'));
    submit.type = 'button';
    submit.addEventListener('click', submitGuideAnswers);
    box.appendChild(submit);
    box.hidden = false;
  }

  function openGuide(ctrl) {
    var controlName = ctrl.name || '';
    var controlDetail = ctrl.detail || '';
    guide = emptyGuide();
    guide.controlId = ctrl.id;
    guide.controlName = controlName;
    guide.catalogId = state.catalogId || 0;
    guide.maturityAnswers = state.maturityAnswers || [];

    var info = $('direct-guide-control-name');
    info.textContent = '';
    info.appendChild(markText(el('h3', 'gx-card__title', textOf('controls', ctrl.id, 'name', controlName).text), textOf('controls', ctrl.id, 'name', controlName)));
    info.appendChild(markText(el('p', null, textOf('controls', ctrl.id, 'detail', controlDetail).text), textOf('controls', ctrl.id, 'detail', controlDetail)));
    $('direct-guide-questions').textContent = '';
    $('direct-guide-questions').hidden = false;
    guideMessage('');
    var dialog = $('direct-guide-modal-bg');
    if (!dialog.open) dialog.showModal();
    guideOverlay(t('assessmentDirect.guide.generatingQuestions', 'Generating questions…'));
    populateGuideMaturity();

    fetch(base + '/guide/questions', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ controlId: ctrl.id, controlName: controlName, controlDetail: controlDetail, securityCatalogId: guide.catalogId })
    })
      .then(function (r) { return r.json(); })
      .then(function (resp) {
        guideOverlay('');
        if (resp && resp.questions && Array.isArray(resp.questions)) {
          guide.questions = resp.questions;
          renderGuideQuestions(resp.questions);
        } else {
          guideMessage((resp && resp.message) || t('assessmentDirect.guide.loadFailed', 'Could not load questions.'));
        }
      })
      .catch(function () {
        guideOverlay('');
        guideMessage(t('assessmentDirect.guide.questionsError', 'Error generating questions. Please try again.'));
      });
  }

  function submitGuideAnswers() {
    var answers = [];
    var box = $('direct-guide-questions');
    for (var i = 0; i < guide.questions.length; i++) {
      var sel = box.querySelector('[data-qi="' + i + '"][aria-pressed="true"]');
      if (!sel) {
        guideMessage(t('assessmentDirect.guide.answerAll', 'Please answer all questions before submitting.'));
        return;
      }
      answers.push(sel.getAttribute('data-val'));
    }
    guideMessage('');
    guide.guideAnswers = answers;
    // The guide needs ratings (lowest to highest) to map the yes-share onto a maturity level
    var maturityModelAnswers = (guide.maturityAnswers || []).map(function (a) {
      return { id: a.id, answer: a.answer, rating: a.rating, description: a.description || '' };
    }).sort(function (a, b) { return (a.rating || 0) - (b.rating || 0); });
    box.hidden = true;
    guideOverlay(t('assessmentDirect.guide.generatingAnswer', 'Generating answer…'));
    fetch(base + '/guide/answer', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        controlId: guide.controlId,
        securityCatalogId: guide.catalogId,
        questions: guide.questions,
        answers: answers,
        maturityModelAnswers: maturityModelAnswers
      })
    })
      .then(function (r) { return r.json(); })
      .then(function (resp) {
        guideOverlay('');
        box.hidden = false;
        if (resp && resp.proposedAnswer) {
          guide.proposedAnswer = resp.proposedAnswer;
          highlightGuideAnswer(resp.proposedAnswer);
        } else {
          guideMessage((resp && resp.message) || t('assessmentDirect.guide.answerError', 'Error generating answer. Please try again.'));
        }
      })
      .catch(function () {
        guideOverlay('');
        box.hidden = false;
        guideMessage(t('assessmentDirect.guide.answerError', 'Error generating answer. Please try again.'));
      });
  }

  function acceptGuideCard(card) {
    var answerText = card.getAttribute('data-answer') || '';
    var controlId = guide.controlId;
    if (!controlId) return;
    var select = document.querySelector('select[data-gx-answer][data-control-id="' + controlId + '"]');
    if (select) {
      for (var i = 0; i < select.options.length; i++) {
        // translated options keep the stored answer text in data-gx-original; the answer is chosen by that text
        if ((select.options[i].getAttribute('data-gx-original') || select.options[i].text).trim() === answerText.trim()) {
          select.value = select.options[i].value;
          select.dispatchEvent(new Event('change', { bubbles: true }));
          break;
        }
      }
    }
    var questions = (guide.questions || []).slice();
    var guideAnswers = (guide.guideAnswers || []).slice();
    var controlName = guide.controlName || '';
    var capturedControlId = controlId;
    closeGuide();
    fetch(base + '/guide/summary', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ controlName: controlName, questions: questions, answers: guideAnswers, proposedAnswer: answerText })
    })
      .then(function (r) { return r.json(); })
      .then(function (resp) {
        if (resp && resp.success && resp.summary) {
          var textarea = document.querySelector('textarea[data-gx-comment][data-control-id="' + capturedControlId + '"]');
          if (textarea && !textarea.disabled) {
            textarea.value = resp.summary;
            textarea.dispatchEvent(new Event('input', { bubbles: true }));
          }
        }
      })
      .catch(function () { /* the summary is optional */ });
  }

  function resetGuide() {
    guide = emptyGuide();
    guideOverlay('');
    guideMessage('');
    $('direct-guide-questions').textContent = '';
    $('direct-guide-questions').hidden = false;
    $('direct-guide-maturity-list').textContent = '';
  }

  function closeGuide() {
    var dialog = $('direct-guide-modal-bg');
    if (dialog.open) dialog.close();
    resetGuide();
  }

  /* --------------------------------------------------- live updates (SSE) */
  var es = null;
  var esRetryTimer = null;
  var esRetryDelay = 2000;

  function applyInlineUpdate(data) {
    var answers = data.controlAnswers || {};
    var comments = data.comments || {};
    var notApplicable = data.notApplicable || {};
    state.notApplicable = notApplicable;

    Object.keys(notApplicable).forEach(function (cid) {
      var row = document.querySelector('tr[data-control-id="' + cid + '"]');
      if (row) setRowNotApplicable(row, true);
    });
    document.querySelectorAll('tr[data-control-id]').forEach(function (row) {
      var cid = row.getAttribute('data-control-id');
      if (cid && !isNotApplicable(notApplicable, cid)) setRowNotApplicable(row, false);
    });
    // Skip the focused element so live editing is not disrupted
    document.querySelectorAll('select[data-gx-answer]').forEach(function (sel) {
      var cid = sel.getAttribute('data-control-id');
      if (isRowNotApplicable(sel.closest('tr'))) {
        if (sel.value !== '') sel.value = '';
        return;
      }
      if (!cid || document.activeElement === sel) return;
      var newVal = answers[cid] != null ? String(answers[cid]) : '';
      if (sel.value !== newVal) sel.value = newVal;
    });
    document.querySelectorAll('textarea[data-gx-comment]').forEach(function (ta) {
      var cid = ta.getAttribute('data-control-id');
      if (!cid || document.activeElement === ta) return;
      var newText = comments[cid] != null ? comments[cid] : '';
      if (ta.value !== newText) ta.value = newText;
    });
    refreshProgress();
    applyControlFilters();
  }

  function startEventSource() {
    if (es || !obfuscatedId) return;
    es = new EventSource(base + '/events');
    var source = es;
    source.onopen = function () { esRetryDelay = 2000; };
    source.addEventListener('update', function (e) {
      try { applyInlineUpdate(JSON.parse(e.data)); } catch (ex) { /* ignore malformed update */ }
    });
    source.onerror = function () {
      if (es !== source || source.readyState !== EventSource.CLOSED || esRetryTimer) return;
      es = null;
      esRetryTimer = setTimeout(function () {
        esRetryTimer = null;
        startEventSource();
      }, esRetryDelay);
      esRetryDelay = Math.min(esRetryDelay * 2, 30000);
    };
  }

  window.addEventListener('beforeunload', function () {
    if (esRetryTimer) { clearTimeout(esRetryTimer); esRetryTimer = null; }
    if (es) { es.close(); es = null; }
  });

  /* ------------------------------------------------------------------ init */
  function init() {
    $('directReloadBtn').addEventListener('click', function () { window.location.reload(); });
    $('passwordGateForm').addEventListener('submit', function (event) {
      event.preventDefault();
      submitPasswordGate();
    });
    $('toggleGatePasswordBtn').addEventListener('click', toggleGatePasswordVisibility);
    $('finalize-btn').addEventListener('click', finalizeAssessment);

    var container = $('controls-container');
    expandAll = typeof GX.bindExpandAll === 'function' ? GX.bindExpandAll({
      button: $('direct-expand-all-btn'),
      label: $('direct-expand-all-label'),
      root: container,
      itemSelector: 'details',
      expandText: function () { return t('assessmentDirect.expandAll', 'Expand all'); },
      collapseText: function () { return t('assessmentDirect.collapseAll', 'Collapse all'); }
    }) : null;
    container.addEventListener('change', function (event) {
      var select = event.target.closest && event.target.closest('[data-gx-answer]');
      if (!select || !state.isOpen) return;
      saveAnswer(select);
      refreshProgress();
      applyControlFilters();
    });
    container.addEventListener('input', function (event) {
      var textarea = event.target.closest && event.target.closest('[data-gx-comment]');
      if (!textarea || !state.isOpen) return;
      saveCommentLater(textarea);
    });

    $('direct-feedback-filter').addEventListener('change', function () {
      applyControlFilters();
    });
    $('direct-unanswered-toggle').addEventListener('change', applyControlFilters);

    var dialog = $('direct-guide-modal-bg');
    $('directGuideClose').addEventListener('click', closeGuide);
    $('directGuideCloseFoot').addEventListener('click', closeGuide);
    dialog.addEventListener('close', resetGuide);
    dialog.addEventListener('mousedown', function (event) { if (event.target === dialog) closeGuide(); });

    if (!obfuscatedId) {
      showError('notFound');
      return;
    }
    checkPasswordRequirement();
  }

  init();
})();
