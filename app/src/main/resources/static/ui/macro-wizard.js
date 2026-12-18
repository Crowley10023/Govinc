/*
 * macro-wizard.js - runs (or previews) a macro in a GX dialog, one question per page (CR-007 point 1, decision D8).
 *
 *   GX.macroWizard.open({ macroId: 3, preview: false, onDone: function (result) {} })
 *
 * Pages: one per question (fields with mode ASK or DEFAULT, in the order of the server), a summary of all values
 * (fixed ones included) and the result. Keys: Enter = next / confirm, Shift+Enter = back, Esc = cancel (asks when
 * something was entered). Inside a list box the first Enter confirms the selection, the second moves on; the pickers
 * (org unit, users) are separate dialogs: their Enter selects, then the focus goes to "Next". Every question is
 * validated by the server (POST .../preview) before the wizard moves on. The whole macro is one POST .../run.
 * The dialog is full screen on small screens (macro.css).
 */
(function () {
  'use strict';

  var GX = window.GX = window.GX || {};
  var uid = 0;
  var PLACEHOLDERS = ['{date}', '{year}', '{month}', '{orgUnit}', '{catalog}', '{user}'];

  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function icon(name) {
    var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('class', 'gx-icon');
    svg.setAttribute('aria-hidden', 'true');
    var use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
    use.setAttribute('href', '#gx-i-' + name);
    svg.appendChild(use);
    return svg;
  }

  function qkey(q) { return q.step + ':' + q.field; }

  function emptyValue(q) {
    if (q.kind === 'BOOLEAN') return false;
    if (q.kind === 'ENTITY_LIST') return [];
    if (q.kind === 'TEXT') return '';
    if (q.kind === 'RECIPIENTS') return { users: [], emails: [] };
    if (q.kind === 'EMAIL_CONTENT') return { source: 'AI', purpose: 'assessment' };
    if (q.kind === 'CHOICE') return q.options && q.options.length ? q.options[0].value : null;
    return null;
  }

  function initialValue(q) {
    if (q.kind === 'RECIPIENTS' || q.kind === 'EMAIL_CONTENT') return q.default != null ? q.default : emptyValue(q);
    if (q.kind === 'CHOICE') return q.default != null ? String(q.default) : emptyValue(q);
    if (q.mode !== 'DEFAULT' || q.default == null) return emptyValue(q);
    if (q.kind === 'BOOLEAN') return q.default === true;
    if (q.kind === 'ENTITY_LIST') return q.default.map(Number);
    if (q.kind === 'TEXT') return String(q.default);
    return Number(q.default);
  }

  function isEmpty(value) {
    return value == null || value === '' || (Array.isArray(value) && value.length === 0);
  }

  function displayText(value) {
    if (value === true) return t('macroUi.wizard.yes', 'Yes');
    if (value === false) return t('macroUi.wizard.no', 'No');
    if (Array.isArray(value)) return value.length ? value.join(', ') : '\u2014';
    if (value == null || value === '') return '\u2014';
    return String(value);
  }

  function formatDate(iso) {
    var parts = String(iso || '').split('-');
    if (parts.length !== 3) return String(iso || '');
    try {
      return new Intl.DateTimeFormat(document.documentElement.lang || undefined).format(new Date(+parts[0], +parts[1] - 1, +parts[2]));
    } catch (e) { return String(iso); }
  }

  function copyText(text, input) {
    function fallback() {
      input.focus();
      input.select();
      var ok = false;
      try { ok = document.execCommand('copy'); } catch (e) { ok = false; }
      if (ok) GX.toast(t('macroUi.result.copied', 'Link copied to the clipboard.'), 'success');
      else GX.toast(t('macroUi.result.copyFailed', 'Copying failed. Select the link and copy it manually.'), 'warning');
    }
    if (navigator.clipboard && window.isSecureContext) {
      navigator.clipboard.writeText(text).then(function () {
        GX.toast(t('macroUi.result.copied', 'Link copied to the clipboard.'), 'success');
      }, fallback);
    } else {
      fallback();
    }
  }

  function open(options) {
    var opts = options || {};
    var macroId = opts.macroId;
    var previewOnly = !!opts.preview;
    var base = '/api/macros/' + encodeURIComponent(macroId);
    var id = 'mw' + (++uid);

    var S = {
      wizard: null, values: {}, labels: {}, touched: {}, initial: '', pageIndex: 0, pages: [],
      phase: 'loading', busy: false, control: null, errors: {}, runError: null, runIssues: [], result: null, summary: null
    };

    /* ------------------------------------------------------------ dialog */
    var dialog = el('dialog', 'gx gx-modal gx-modal--lg gx-wizard');
    dialog.setAttribute('aria-labelledby', id + 'Title');
    var head = el('div', 'gx-modal__head');
    var headText = el('div');
    var title = el('h2', 'gx-modal__title');
    title.id = id + 'Title';
    var progress = el('p', 'gx-hint gx-wizard__progress');
    progress.id = id + 'Progress';
    progress.setAttribute('role', 'status');
    progress.setAttribute('aria-live', 'polite');
    progress.setAttribute('aria-atomic', 'true');
    headText.appendChild(title);
    headText.appendChild(progress);
    var closeButton = el('button', 'gx-iconbtn');
    closeButton.type = 'button';
    closeButton.setAttribute('aria-label', t('macroUi.wizard.cancel', 'Cancel'));
    closeButton.appendChild(icon('x'));
    head.appendChild(headText);
    head.appendChild(closeButton);
    var body = el('div', 'gx-modal__body gx-wizard__body');
    var foot = el('div', 'gx-modal__foot');
    var cancelButton = el('button', 'gx-btn gx-btn--secondary', t('macroUi.wizard.cancel', 'Cancel'));
    cancelButton.type = 'button';
    var backButton = el('button', 'gx-btn gx-btn--secondary', t('macroUi.wizard.back', 'Back'));
    backButton.type = 'button';
    var nextButton = el('button', 'gx-btn gx-btn--primary', t('macroUi.wizard.next', 'Next'));
    nextButton.type = 'button';
    foot.appendChild(cancelButton);
    foot.appendChild(backButton);
    foot.appendChild(nextButton);
    dialog.appendChild(head);
    dialog.appendChild(body);
    dialog.appendChild(foot);
    document.body.appendChild(dialog);

    dialog.addEventListener('close', function () {
      if (dialog.parentNode) dialog.parentNode.removeChild(dialog);
      if (S.phase === 'result' && typeof opts.onDone === 'function') opts.onDone(S.result);
    });
    dialog.addEventListener('cancel', function (event) { event.preventDefault(); requestClose(); });
    dialog.addEventListener('click', function (event) { if (event.target === dialog) requestClose(); });
    closeButton.addEventListener('click', requestClose);
    cancelButton.addEventListener('click', requestClose);
    backButton.addEventListener('click', back);
    nextButton.addEventListener('click', next);
    dialog.addEventListener('keydown', onKey);

    function isDirty() {
      return S.phase !== 'result' && S.phase !== 'error' && JSON.stringify(S.values) !== S.initial;
    }

    function requestClose() {
      if (S.busy) return;
      if (!isDirty()) { dialog.close(); return; }
      GX.confirm({
        title: t('macroUi.wizard.discard.title', 'Cancel the macro?'),
        message: t('macroUi.wizard.discard.text', 'Your answers will be discarded and nothing will be created.'),
        confirmLabel: t('macroUi.wizard.discard.confirm', 'Discard answers'),
        cancelLabel: t('macroUi.wizard.discard.keep', 'Keep editing'),
        danger: true
      }).then(function (yes) { if (yes) dialog.close(); });
    }

    function onKey(event) {
      if (event.defaultPrevented || event.isComposing) return;
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        requestClose();
        return;
      }
      // in a text area Enter is a line break; Ctrl+Enter continues
      if (event.target && event.target.tagName === 'TEXTAREA') {
        if (event.key === 'Enter' && (event.ctrlKey || event.metaKey) && !event.repeat) {
          event.preventDefault();
          next();
        }
        return;
      }
      if (event.key !== 'Enter' || event.ctrlKey || event.altKey || event.metaKey) return;
      var target = event.target;
      if (event.shiftKey) {
        event.preventDefault();
        if (!event.repeat) back();
        return;
      }
      if (event.repeat) { event.preventDefault(); return; }
      // buttons and links keep their own Enter behaviour
      if (target.closest && target.closest('button, a, summary')) return;
      if (target.tagName === 'SELECT' && target.multiple && !target.hasAttribute('data-confirmed')) {
        event.preventDefault();
        target.setAttribute('data-confirmed', '');
        announce(t('macroUi.wizard.selectionConfirmed', 'Selection confirmed ({0}). Press Enter to continue.', [
          Array.prototype.filter.call(target.options, function (o) { return o.selected; }).length]));
        return;
      }
      event.preventDefault();
      next();
    }

    function announce(text) {
      var live = body.querySelector('[data-mw-live]');
      if (live) live.textContent = text;
    }

    function setBusy(busy) {
      S.busy = busy;
      body.setAttribute('aria-busy', busy ? 'true' : 'false');
      [cancelButton, backButton, nextButton].forEach(function (b) { b.disabled = busy; });
    }

    /* ------------------------------------------------------------- start */
    GX.macroApi.request(base + '/wizard').then(function (wizard) {
      S.wizard = wizard;
      title.textContent = (previewOnly ? t('macroUi.wizard.previewTitle', 'Try: {0}', [wizard.macro.name]) : wizard.macro.name);
      wizard.questions.forEach(function (q) {
        S.values[qkey(q)] = initialValue(q);
        S.labels[qkey(q)] = q.defaultLabels || null;
      });
      S.initial = JSON.stringify(S.values);
      S.pages = wizard.questions.map(function (q) { return { type: 'question', q: q }; });
      S.pages.push({ type: 'summary' });
      S.phase = 'question';
      dialog.showModal();
      render();
    }, function (error) {
      S.phase = 'error';
      title.textContent = t('macroUi.wizard.errorTitle', 'The macro cannot be started');
      dialog.showModal();
      renderFatal(error);
    });

    function renderFatal(error) {
      body.textContent = '';
      progress.textContent = '';
      var alert = el('div', 'gx-alert gx-alert--danger');
      alert.setAttribute('role', 'alert');
      var text = el('div', 'gx-alert__body');
      text.appendChild(el('p', null, error.message));
      var issues = (error.body && error.body.issues) || [];
      if (issues.length) {
        var list = el('ul');
        issues.forEach(function (issue) { list.appendChild(el('li', null, issue.message)); });
        text.appendChild(list);
      }
      alert.appendChild(icon('alert'));
      alert.appendChild(text);
      body.appendChild(alert);
      cancelButton.hidden = true;
      backButton.hidden = true;
      nextButton.hidden = false;
      nextButton.disabled = false;
      nextButton.textContent = t('macroUi.wizard.close', 'Close');
      nextButton.focus();
    }

    /* ----------------------------------------------------------- answers */
    function buildAnswers() {
      var answers = {};
      S.wizard.questions.forEach(function (q) {
        var key = qkey(q);
        var value = S.values[key];
        if (q.kind === 'RECIPIENTS' || q.kind === 'EMAIL_CONTENT' || q.kind === 'CHOICE') {
          (answers[q.step] = answers[q.step] || {})[q.field] = value;
          return;
        }
        if (!S.touched[key] && JSON.stringify(value) === JSON.stringify(initialValue(q))) return;
        var send = value;
        if (q.kind === 'TEXT') send = String(value).trim();
        if (q.kind !== 'BOOLEAN' && isEmpty(send)) send = null;
        (answers[q.step] = answers[q.step] || {})[q.field] = send;
      });
      return { answers: answers };
    }

    function fieldValue(step, field) {
      var key = step + ':' + field;
      if (Object.prototype.hasOwnProperty.call(S.values, key)) return S.values[key];
      var fixed = S.wizard.fixed.filter(function (f) { return f.step === step && f.field === field; })[0];
      return fixed ? fixed.value : null;
    }

    function previewRequest() {
      return GX.macroApi.request(base + '/preview', { json: buildAnswers() });
    }

    /* ------------------------------------------------------------- pages */
    function page() { return S.pages[S.pageIndex]; }

    function render() {
      body.textContent = '';
      S.control = null;
      var live = el('p', 'gx-sr-only');
      live.setAttribute('role', 'status');
      live.setAttribute('aria-live', 'polite');
      live.setAttribute('data-mw-live', '');
      body.appendChild(live);
      cancelButton.hidden = false;
      backButton.hidden = S.pageIndex === 0;
      nextButton.hidden = false;
      nextButton.disabled = false;
      var current = page();
      if (current.type === 'question') renderQuestion(current.q);
      else renderSummary();
    }

    function setProgress(label) {
      var n = S.pages.length;
      progress.textContent = t('macroUi.wizard.progress', 'Step {0} of {1}', [S.pageIndex + 1, n]) + (label ? ': ' + label : '');
    }

    function renderQuestion(q) {
      var key = qkey(q);
      setProgress(q.label);
      nextButton.textContent = t('macroUi.wizard.next', 'Next');
      var stepInfo = S.wizard.steps.filter(function (s) { return s.position === q.step; })[0];
      var eyebrow = stepInfo ? stepInfo.typeLabel : '';
      if (S.wizard.steps.length > 1) eyebrow += ' \u00B7 ' + t('macroUi.wizard.macroStep', 'Macro step {0}', [q.step]);
      body.appendChild(el('p', 'gx-wizard__eyebrow', eyebrow));
      var heading = el('h3', 'gx-wizard__question');
      heading.id = id + 'Q';
      heading.appendChild(document.createTextNode(q.label));
      if (q.required) {
        var star = el('span', 'gx-required', '*');
        star.setAttribute('aria-hidden', 'true');
        heading.appendChild(star);
      }
      body.appendChild(heading);

      var control = GX.macroFields.create(q, {
        labelId: heading.id,
        switchText: t('macroUi.wizard.yes', 'Yes'),
        onPicked: function () { window.setTimeout(function () { nextButton.focus(); }, 60); },
        draft: q.kind === 'EMAIL_CONTENT' ? function (purpose) { return draftEmail(q, purpose); } : undefined,
        sampleName: q.kind === 'EMAIL_CONTENT' ? function () { return sampleRecipientName(q.step); } : undefined
      });
      S.control = control;
      var host = el('div', 'gx-field');
      if (q.lookup === 'orgUnits' || q.lookup === 'users' || q.kind === 'RECIPIENTS') {
        control.root.setAttribute('role', 'group');
        control.root.setAttribute('aria-labelledby', heading.id);
      }
      host.appendChild(control.root);

      var help = el('p', 'gx-hint');
      help.id = id + 'Help';
      help.textContent = helpText(q);
      var error = el('p', 'gx-field-error');
      error.id = id + 'Error';
      error.setAttribute('role', 'alert');
      error.hidden = true;
      host.appendChild(help);
      host.appendChild(error);
      body.appendChild(host);
      body.appendChild(el('p', 'gx-hint gx-wizard__keys', t('macroUi.wizard.keys', 'Enter: next \u00B7 Shift+Enter: back \u00B7 Esc: cancel')));
      control.describedBy(help.id + ' ' + error.id);
      if (q.required && control.focusEl.tagName !== 'BUTTON' && q.kind !== 'EMAIL_CONTENT') control.focusEl.setAttribute('aria-required', 'true');

      var dependencies = {};
      (q.dependsOn || []).forEach(function (field) { dependencies[field] = true; });
      var context = {
        catalogId: dependencies.catalog ? fieldValue(q.step, 'catalog') : null,
        orgUnitId: dependencies.orgUnit ? fieldValue(q.step, 'orgUnit') : null
      };
      control.setContext(context);
      if (q.field === 'recipients' && q.kind === 'RECIPIENTS' && !S.touched[key]) {
        var proposal = proposedRecipients(q.step);
        if (proposal) { S.values[key] = proposal.value; S.labels[key] = proposal.labels; }
      }
      control.set(S.values[key], S.labels[key]);
      control.onChange(function () {
        S.values[key] = control.get();
        S.labels[key] = Object.assign({}, S.labels[key] || {}, control.labels());
        S.touched[key] = true;
        showError(error, null);
        clearDependents(q);
        if (control.focusEl.hasAttribute('data-confirmed')) control.focusEl.removeAttribute('data-confirmed');
      });
      if (S.errors[key]) { showError(error, S.errors[key]); delete S.errors[key]; }
      if (q.kind === 'EMAIL_CONTENT') {
        // a fixed source stays; an AI text is drafted as soon as the page is shown
        if (q.mode === 'FIXED') control.lockSource(true);
        control.autoDraft();
      }
      control.focusEl.focus();
    }

    /* The AI draft of the e-mail text for the assessment the current answers would create. */
    function draftEmail(q, purpose) {
      return GX.macroApi.request(base + '/email-draft', { json: { step: q.step, purpose: purpose, answers: buildAnswers().answers } });
    }

    /* The interviewees given in the latest earlier "Create assessment" step (asked or fixed); null when there are none. */
    function proposedRecipients(step) {
      var source = null;
      S.wizard.steps.forEach(function (s) { if (s.position < step && s.type === 'CREATE_ASSESSMENT') source = s.position; });
      if (!source) return null;
      var key = source + ':interviewees';
      var fixed = S.wizard.fixed.filter(function (f) { return f.step === source && f.field === 'interviewees'; })[0];
      var value = Object.prototype.hasOwnProperty.call(S.values, key) ? S.values[key] : (fixed ? fixed.value : null);
      var labels = Object.prototype.hasOwnProperty.call(S.values, key) ? (S.labels[key] || {}) : (fixed && fixed.labels ? fixed.labels : {});
      if (!value || !((value.users && value.users.length) || (value.emails && value.emails.length)
          || (value.directoryUsers && value.directoryUsers.length))) return null;
      return { value: value, labels: labels };
    }

    /* The first recipient's name for the example under the e-mail text (when the wizard knows one). */
    function sampleRecipientName(step) {
      var key = step + ':recipients';
      var value = Object.prototype.hasOwnProperty.call(S.values, key) ? S.values[key] : null;
      var labels = S.labels[key] || {};
      if (!value || !((value.users && value.users.length) || (value.emails && value.emails.length)
          || (value.directoryUsers && value.directoryUsers.length))) {
        var proposal = proposedRecipients(step);
        value = proposal ? proposal.value : null;
        labels = proposal ? proposal.labels : {};
      }
      if (!value) return '';
      if (value.users && value.users.length && labels[value.users[0]]) return labels[value.users[0]];
      var directoryUser = (value.directoryUsers || [])[0];
      if (directoryUser) return directoryUser.displayName || [directoryUser.givenName, directoryUser.surname].filter(Boolean).join(' ') || directoryUser.email;
      var named = (value.emails || []).filter(function (p) { return p.name; })[0];
      return named ? named.name : '';
    }

    function helpText(q) {
      if (q.kind === 'RECIPIENTS' && q.field === 'interviewees') {
        return t('macroUi.wizard.help.interviewees', 'The people who answer this assessment. Registered users, or other people by e-mail address. A later automatic e-mail goes to them.');
      }
      if (q.kind === 'RECIPIENTS') {
        return t('macroUi.wizard.help.recipients', 'The people who get the e-mail. Registered users can get the internal or the external link, other people only the external link.');
      }
      if (q.kind === 'EMAIL_CONTENT') {
        return t('macroUi.wizard.help.content', 'Every recipient gets an own e-mail. Press Ctrl+Enter in the text to continue.');
      }
      if (q.kind === 'CHOICE') {
        return t('macroUi.wizard.help.link', 'The internal link needs a login. The external link works without a login (direct access).');
      }
      if (q.field === 'name') {
        // the server flags the fields that accept placeholders (q.placeholders === true); the tokens are fixed syntax
        var list = q.placeholders ? PLACEHOLDERS.join(' ') : '';
        return list ? t('macroUi.wizard.help.name', 'You can use these placeholders: {0}. They are replaced when the assessment is created.', [list])
          : t('macroUi.wizard.help.text', 'Enter a value.');
      }
      if (q.kind === 'ENTITY_LIST' && q.lookup === 'orgServices') {
        return t('macroUi.wizard.help.multi', 'Select with the arrow keys and Space. Press Enter to confirm the selection, then Enter again to continue.');
      }
      if (q.kind === 'ENTITY_LIST' || q.lookup === 'orgUnits') {
        return t('macroUi.wizard.help.picker', 'Press Enter to open the selection and Enter again to choose. After that Enter continues with the next step.');
      }
      if (!q.required) return t('macroUi.wizard.help.optional', 'This answer is optional.');
      return '';
    }

    function showError(node, messages) {
      var text = messages && messages.length ? messages.join(' ') : '';
      node.textContent = text;
      node.hidden = !text;
    }

    function clearDependents(source) {
      S.wizard.questions.forEach(function (q) {
        if (q.step !== source.step || (q.dependsOn || []).indexOf(source.field) === -1) return;
        // a text (the name) is only asked after the fields its placeholders use; selections depend on their parent
        if (q.kind !== 'ENTITY' && q.kind !== 'ENTITY_LIST') return;
        var key = qkey(q);
        if (!isEmpty(S.values[key])) S.values[key] = emptyValue(q);
        S.touched[key] = true;
        clearDependents(q);
      });
    }

    /* ----------------------------------------------------- next and back */
    function next() {
      if (S.busy) return;
      var current = page();
      if (S.phase === 'result' || S.phase === 'error') { dialog.close(); return; }
      if (current.type === 'summary') { finish(); return; }
      var q = current.q;
      var error = body.querySelector('#' + id + 'Error');
      if (q.kind === 'EMAIL_CONTENT' && S.control && !S.control.hasDraft()) {
        showError(error, [t('macroUi.wizard.draftMissing', 'The preview of the text is not ready yet. Wait for it or generate it, then continue.')]);
        S.control.focusEl.focus();
        return;
      }
      setBusy(true);
      previewRequest().then(function (preview) {
        setBusy(false);
        var mine = preview.issues.filter(function (issue) { return issue.step === q.step && issue.field === q.field; });
        if (mine.length) {
          showError(error, mine.map(function (issue) { return issue.message; }));
          S.control.focusEl.focus();
          return;
        }
        S.pageIndex++;
        render();
      }, function (e) {
        setBusy(false);
        if (e.status === 403 || e.status === 404 || e.status === 409) { fatal(e); return; }
        showError(error, [e.message]);
        S.control.focusEl.focus();
      });
    }

    function fatal(error) {
      S.phase = 'error';
      title.textContent = t('macroUi.wizard.errorTitle', 'The macro cannot be started');
      renderFatal(error);
    }

    function back() {
      if (S.busy || S.phase !== 'question' || S.pageIndex === 0) return;
      S.pageIndex--;
      S.runError = null;
      render();
    }

    /* ----------------------------------------------------------- summary */
    function renderSummary() {
      setProgress(t('macroUi.wizard.summary', 'Summary'));
      var heading = el('h3', 'gx-wizard__question', t('macroUi.wizard.summary.title', 'Check your entries'));
      heading.id = id + 'Q';
      heading.tabIndex = -1;
      body.appendChild(heading);
      nextButton.textContent = previewOnly ? t('macroUi.wizard.previewClose', 'Close preview') : t('macroUi.wizard.create', 'Create');
      var holder = el('div');
      body.appendChild(holder);
      holder.appendChild(el('p', 'gx-status-text', t('macroUi.wizard.checking', 'Checking your entries\u2026')));
      nextButton.disabled = true;
      previewRequest().then(function (preview) {
        S.summary = preview;
        nextButton.disabled = false;
        drawSummary(holder, preview);
      }, function (e) {
        if (e.status === 403 || e.status === 404 || e.status === 409) { fatal(e); return; }
        holder.textContent = '';
        holder.appendChild(alertBox('danger', e.message));
        nextButton.disabled = true;
        backButton.focus();
      });
    }

    function alertBox(kind, message, items) {
      var box = el('div', 'gx-alert gx-alert--' + kind);
      if (kind === 'danger') box.setAttribute('role', 'alert');
      box.appendChild(icon(kind === 'info' ? 'info' : 'alert'));
      var text = el('div', 'gx-alert__body');
      if (message) text.appendChild(el('p', null, message));
      if (items && items.length) {
        var list = el('ul');
        items.forEach(function (item) { list.appendChild(item); });
        text.appendChild(list);
      }
      box.appendChild(text);
      return box;
    }

    function questionIndex(issue) {
      for (var i = 0; i < S.pages.length; i++) {
        var p = S.pages[i];
        if (p.type === 'question' && p.q.step === issue.step && p.q.field === issue.field) return i;
      }
      return -1;
    }

    function issueItem(issue) {
      var li = el('li');
      li.appendChild(document.createTextNode(issue.message + ' '));
      var index = questionIndex(issue);
      if (index >= 0) {
        var go = el('button', 'gx-btn gx-btn--ghost gx-btn--sm', t('macroUi.wizard.goToQuestion', 'Go to this question'));
        go.type = 'button';
        go.addEventListener('click', function () { S.pageIndex = index; render(); });
        li.appendChild(go);
      }
      return li;
    }

    function drawSummary(holder, preview) {
      holder.textContent = '';
      if (previewOnly) holder.appendChild(alertBox('info', t('macroUi.wizard.previewNote', 'This is a preview: nothing is created.')));
      var problems = preview.issues.concat(S.runIssues.filter(function (issue) {
        return !preview.issues.some(function (known) { return known.key === issue.key && known.step === issue.step && known.field === issue.field; });
      }));
      if (S.runError) holder.appendChild(alertBox('danger', S.runError));
      if (problems.length) {
        holder.appendChild(alertBox('danger', t('macroUi.wizard.summary.invalid', 'Some entries are not valid:'), problems.map(issueItem)));
      }
      preview.steps.forEach(function (step) {
        var section = el('section', 'gx-wizard__step');
        var label = el('h4', 'gx-wizard__steptitle', t('macroUi.wizard.summary.step', 'Step {0}: {1}', [step.position, step.typeLabel]));
        section.appendChild(label);
        var list = el('dl', 'gx-dl');
        step.values.forEach(function (value) {
          list.appendChild(el('dt', null, value.label));
          var dd = el('dd', null, displayText(value.display));
          if (value.mode === 'FIXED') {
            dd.appendChild(document.createTextNode(' '));
            dd.appendChild(el('span', 'gx-badge gx-badge--neutral', t('macroUi.wizard.summary.fixed', 'Fixed')));
          }
          list.appendChild(dd);
        });
        section.appendChild(list);
        holder.appendChild(section);
      });
      nextButton.disabled = !preview.valid && !previewOnly;
      if (S.runError || problems.length) {
        var firstAlert = holder.querySelector('.gx-alert--danger');
        if (firstAlert) firstAlert.setAttribute('tabindex', '-1');
      }
      if (nextButton.disabled) body.querySelector('h3').focus(); else nextButton.focus();
    }

    /* --------------------------------------------------------------- run */
    function finish() {
      if (previewOnly) { dialog.close(); return; }
      setBusy(true);
      S.runError = null;
      S.runIssues = [];
      GX.macroApi.request(base + '/run', { json: buildAnswers() }).then(function (result) {
        setBusy(false);
        S.result = result;
        S.phase = 'result';
        renderResult(result);
      }, function (e) {
        setBusy(false);
        if (e.status === 422) {
          var issues = (e.body && e.body.issues) || [];
          var withQuestion = issues.filter(function (issue) { return questionIndex(issue) >= 0; })[0];
          if (withQuestion) {
            issues.forEach(function (issue) {
              if (questionIndex(issue) < 0) return;
              var page = S.pages[questionIndex(issue)];
              var key = qkey(page.q);
              (S.errors[key] = S.errors[key] || []).push(issue.message);
            });
            S.pageIndex = questionIndex(withQuestion);
            render();
            return;
          }
          S.runIssues = issues;
          S.runError = e.message;
        } else if (e.status === 403 || e.status === 404 || e.status === 409) {
          fatal(e);
          return;
        } else {
          S.runError = e.message;
        }
        render();
      });
    }

    function renderResult(result) {
      body.textContent = '';
      var live = el('p', 'gx-sr-only');
      live.setAttribute('role', 'status');
      live.setAttribute('aria-live', 'polite');
      live.setAttribute('data-mw-live', '');
      body.appendChild(live);
      progress.textContent = t('macroUi.wizard.finished', 'Finished');
      var heading = el('h3', 'gx-wizard__question', t('macroUi.result.title', 'The macro has finished'));
      heading.tabIndex = -1;
      body.appendChild(heading);
      var first = null;
      result.steps.forEach(function (step) {
        var section = el('section', 'gx-wizard__step');
        section.appendChild(el('h4', 'gx-wizard__steptitle', t('macroUi.wizard.summary.step', 'Step {0}: {1}', [step.position, step.typeLabel])));
        var data = step.data || {};
        if (step.type === 'CREATE_ASSESSMENT') {
          var line = el('p');
          line.appendChild(document.createTextNode(t('macroUi.result.assessment', 'Assessment created:') + ' '));
          var link = el('a', 'gx-link', data.name);
          link.href = data.url;
          line.appendChild(link);
          section.appendChild(line);
          if (!first) first = link;
        } else if (step.type === 'CREATE_DIRECT_URL') {
          var field = el('div', 'gx-field');
          var inputId = id + 'Url' + step.position;
          field.appendChild(el('label', 'gx-label', t('macroUi.result.directUrl', 'Direct link')));
          field.firstChild.setAttribute('for', inputId);
          var row = el('div', 'gx-toolbar__row');
          var input = el('input', 'gx-input');
          input.type = 'text';
          input.readOnly = true;
          input.id = inputId;
          input.value = data.externalUrl || data.directUrl || '';
          var copy = el('button', 'gx-btn gx-btn--secondary');
          copy.type = 'button';
          copy.appendChild(icon('copy'));
          copy.appendChild(el('span', null, t('macroUi.result.copy', 'Copy link')));
          copy.addEventListener('click', function () { copyText(input.value, input); });
          var openLink = el('a', 'gx-btn gx-btn--ghost');
          openLink.href = data.directUrl;
          openLink.appendChild(el('span', null, t('macroUi.result.open', 'Open')));
          row.appendChild(input);
          row.appendChild(copy);
          row.appendChild(openLink);
          field.appendChild(row);
          if (data.expirationDate) {
            field.appendChild(el('p', 'gx-hint', t('macroUi.result.validUntil', 'Valid until {0}', [formatDate(data.expirationDate)])));
          }
          section.appendChild(field);
          if (!first) first = copy;
        } else if (step.type === 'SEND_EMAIL') {
          var sent = Number(data.sent || 0);
          var total = Number(data.recipientCount || 0);
          var failed = data.failed || [];
          section.appendChild(el('p', null, t('macroUi.result.emailSent', '{0} of {1} e-mails were sent.', [sent, total])));
          if (failed.length) {
            var items = failed.map(function (entry) { return el('li', null, entry); });
            section.appendChild(alertBox('danger', t('macroUi.result.emailFailed', 'These e-mails could not be sent. The assessment was created anyway.'), items));
          }
        }
        body.appendChild(section);
      });
      cancelButton.hidden = true;
      backButton.hidden = true;
      nextButton.hidden = false;
      nextButton.disabled = false;
      nextButton.textContent = t('macroUi.wizard.close', 'Close');
      (first || heading).focus();
    }
  }

  GX.macroWizard = { open: open };
}());
