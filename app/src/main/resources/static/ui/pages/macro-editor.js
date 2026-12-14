/*
 * macro-editor.js - create and edit a macro on /macros/new and /macros/{id} (CR-007 point 1).
 * Endpoints: GET /api/macros/meta, GET|POST|PUT|DELETE /api/macros[/{id}]. The value controls are shared with the wizard
 * (macro-fields.js): the same pickers as the create assessment form. "Try" runs the wizard in preview mode.
 */
(function () {
  'use strict';

  var main = document.getElementById('gx-main');
  var form = document.getElementById('macroForm');
  if (!main || !form || !window.GX || !GX.macroApi || !GX.macroFields) return;

  function $(id) { return document.getElementById(id); }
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

  var MODES = ['FIXED', 'DEFAULT', 'ASK'];

  /* An optional field can also be set to "Empty": not asked, no value (stored as FIXED without a value). */
  function modesOf(def) {
    var modes = (def.modes && def.modes.length ? def.modes : MODES).slice();
    if (!def.required && def.kind !== 'BOOLEAN' && modes.indexOf('FIXED') !== -1) modes.push('EMPTY');
    return modes;
  }

  /* The recipients of an e-mail step are the interviewees of the create step (no value of their own); other recipient lists carry a value. */
  function recipientsAuto(def) {
    return def.kind === 'RECIPIENTS' && (!def.modes || def.modes.indexOf('DEFAULT') === -1);
  }

  function modeLabel(def, mode) {
    return t('macroUi.mode.' + (recipientsAuto(def) ? 'recipients.' : '') + mode, mode);
  }

  function hasValue(mode) { return mode === 'FIXED' || mode === 'DEFAULT'; }
  var macroId = main.getAttribute('data-macro-id') || '';
  var meta = null;
  var steps = [];
  var dirty = false;
  var counter = 0;

  var el_ = {
    name: $('macroName'), description: $('macroDescription'), icon: $('macroIcon'), active: $('macroActive'),
    list: $('macroSteps'), addType: $('macroAddType'), addBtn: $('macroAddBtn'), save: $('macroSaveBtn'),
    tryBtn: $('macroTryBtn'), tryHint: $('macroTryHint'), del: $('macroDeleteBtn'), live: $('macroLive')
  };

  function typeMeta(type) {
    return meta.stepTypes.filter(function (s) { return s.type === type; })[0];
  }

  function announce(text) { el_.live.textContent = text; }

  function markDirty() {
    dirty = true;
    refreshRecipientsModes();
    updateTry();
  }

  /* Automatic recipients need interviewees from the create step: asked, or fixed/default with a value. */
  function refreshRecipientsModes() {
    steps.forEach(function (step, index) {
      var f = step.fields.recipients;
      if (step.type !== 'SEND_EMAIL' || !f || !recipientsAuto(f.def)) return;
      var source = null;
      for (var i = index - 1; i >= 0 && !source; i--) {
        if (steps[i].type === 'CREATE_ASSESSMENT') source = steps[i].fields.interviewees;
      }
      var usable = !!source && (source.mode === 'ASK' || (hasValue(source.mode) && !source.control.isEmpty()));
      Array.prototype.forEach.call(f.select.options, function (option) {
        if (option.value === 'FIXED') option.disabled = !usable;
      });
      if (!usable && f.mode === 'FIXED') setMode(step, f, 'ASK', false);
    });
  }

  function updateTry() {
    var enabled = !!macroId && !dirty;
    el_.tryBtn.disabled = !enabled;
    el_.tryHint.hidden = enabled;
  }

  /* ------------------------------------------------------ step ordering */
  function orderValid(types) {
    var seen = {};
    for (var i = 0; i < types.length; i++) {
      var requires = (typeMeta(types[i]) || {}).requires || [];
      for (var j = 0; j < requires.length; j++) if (!seen[requires[j]]) return false;
      seen[types[i]] = true;
    }
    return true;
  }

  function typesWith(list) { return list.map(function (s) { return s.type; }); }

  function refreshSteps() {
    steps.forEach(function (step, index) {
      var label = step.typeMeta.label;
      step.title.textContent = t('macroUi.editor.stepTitle', 'Step {0}: {1}', [index + 1, label]);
      step.up.setAttribute('aria-label', t('macroUi.editor.moveUp', 'Move step {0} ({1}) up', [index + 1, label]));
      step.down.setAttribute('aria-label', t('macroUi.editor.moveDown', 'Move step {0} ({1}) down', [index + 1, label]));
      step.remove.setAttribute('aria-label', t('macroUi.editor.remove', 'Remove step {0} ({1})', [index + 1, label]));
      var swappedUp = steps.slice();
      var swappedDown = steps.slice();
      if (index > 0) { swappedUp[index - 1] = step; swappedUp[index] = steps[index - 1]; }
      if (index < steps.length - 1) { swappedDown[index + 1] = step; swappedDown[index] = steps[index + 1]; }
      step.up.disabled = index === 0 || !orderValid(typesWith(swappedUp));
      step.down.disabled = index === steps.length - 1 || !orderValid(typesWith(swappedDown));
      var rest = steps.slice(); rest.splice(index, 1);
      step.remove.disabled = !orderValid(typesWith(rest));
      step.remove.title = step.remove.disabled ? t('macroUi.editor.removeBlocked', 'Remove the steps that need this step first.') : '';
    });
    $('macroNoSteps').hidden = steps.length > 0;
    refreshRecipientsModes();
    $('macroStepCount').textContent = t('macroUi.editor.stepCount', '{0} of {1} steps', [steps.length, meta.limits.maxSteps]);
    refreshAddControls();
  }

  function refreshAddControls() {
    var types = typesWith(steps);
    var full = steps.length >= meta.limits.maxSteps;
    var firstEnabled = null;
    Array.prototype.forEach.call(el_.addType.options, function (option) {
      var tm = typeMeta(option.value);
      var requires = tm.requires || [];
      var ok = tm.permitted && !full && requires.every(function (r) { return types.indexOf(r) !== -1; });
      option.disabled = !ok;
      if (ok && !firstEnabled) firstEnabled = option;
    });
    if (el_.addType.selectedOptions.length === 0 || el_.addType.selectedOptions[0].disabled) {
      if (firstEnabled) el_.addType.value = firstEnabled.value;
    }
    el_.addType.disabled = !firstEnabled;
    el_.addBtn.disabled = !firstEnabled;
  }

  /* ----------------------------------------------------------- fields */
  function valueOf(step, field) {
    var f = step.fields[field];
    return f && hasValue(f.mode) ? f.control.get() : null;
  }

  function setMode(step, f, mode, silent) {
    f.mode = mode;
    f.select.value = mode;
    f.valueBox.hidden = !hasValue(mode) || recipientsAuto(f.def);
    if (!silent) {
      announce(t('macroUi.editor.modeChanged', 'The mode of "{0}" was changed to "{1}".', [f.def.label, f.select.options[f.select.selectedIndex].textContent]));
    }
  }

  function refreshDependencies(step, silent) {
    step.typeMeta.fields.forEach(function (def) {
      var dependsOn = def.dependsOn || [];
      if (!dependsOn.length) return;
      var f = step.fields[def.field];
      var bearing = dependsOn.every(function (d) { return step.fields[d] && hasValue(step.fields[d].mode); });
      var fixed = dependsOn.every(function (d) { return step.fields[d] && step.fields[d].mode === 'FIXED'; });
      Array.prototype.forEach.call(f.select.options, function (option) {
        if (option.value === 'FIXED') option.disabled = !fixed;
        if (option.value === 'DEFAULT') option.disabled = !bearing;
      });
      if (f.mode === 'FIXED' && !fixed) setMode(step, f, bearing ? 'DEFAULT' : 'ASK', silent);
      else if (f.mode === 'DEFAULT' && !bearing) setMode(step, f, 'ASK', silent);
      f.control.setContext({
        catalogId: dependsOn.indexOf('catalog') !== -1 ? valueOf(step, 'catalog') : null,
        orgUnitId: dependsOn.indexOf('orgUnit') !== -1 ? valueOf(step, 'orgUnit') : null
      });
    });
  }

  /* A field without a value control (the recipients of an e-mail: automatic = the interviewees of the macro) */
  function noValueControl(focusEl) {
    return {
      root: el('div'), focusEl: focusEl, get: function () { return null; }, set: function () { }, isEmpty: function () { return true; },
      onChange: function () { }, describedBy: function () { }, setContext: function () { }, labels: function () { return {}; }
    };
  }

  function buildField(step, def, preset, labels) {
    var labelId = 'me' + step.uid + '-' + def.field;
    var row = el('div', 'me-field');
    row.setAttribute('data-field', def.field);
    var label = el('span', 'me-field__label', def.label);
    label.id = labelId + '-label';
    if (def.required) {
      var star = el('span', 'gx-required', '*');
      star.setAttribute('aria-hidden', 'true');
      label.appendChild(star);
    }
    var select = el('select', 'gx-select');
    select.id = labelId + '-mode';
    select.setAttribute('aria-label', t('macroUi.editor.modeFor', 'Mode of {0}', [def.label]));
    modesOf(def).forEach(function (mode) {
      var option = el('option', null, modeLabel(def, mode));
      option.value = mode;
      select.appendChild(option);
    });
    var valueBox = el('div', 'me-field__value');
    var control = recipientsAuto(def) ? noValueControl(select)
      : GX.macroFields.create(def, { labelId: labelId + '-label', switchText: t('macroUi.editor.valueYes', 'Yes'), editor: true });
    if (def.lookup === 'orgUnits' || def.lookup === 'users') {
      control.root.setAttribute('role', 'group');
      control.root.setAttribute('aria-labelledby', labelId + '-label');
    }
    valueBox.appendChild(control.root);
    var note = el('p', 'gx-hint me-field__note');
    note.id = labelId + '-note';
    var noteText = [];
    if (def.field === 'name' && def.placeholders && meta.placeholders && meta.placeholders.length) {
      noteText.push(t('macroUi.editor.namePlaceholders', 'Placeholders: {0}', [meta.placeholders.join(' ')]));
    }
    if (recipientsAuto(def)) {
      noteText.push(t('macroUi.editor.recipientsNote', 'Automatic: the e-mail goes to the interviewees defined in the step "Create assessment" (not asked again). Possible when that field is not empty. Ask the user: the wizard asks for the recipients and proposes those interviewees.'));
    }
    if (def.kind === 'EMAIL_CONTENT' && meta.emailPlaceholders && meta.emailPlaceholders.length) {
      noteText.push(t('macroUi.editor.contentNote', 'Placeholders in the text: {0}', [meta.emailPlaceholders.join(' ')]));
    }
    if (def.dependsOn && def.dependsOn.length) {
      var names = def.dependsOn.map(function (d) {
        var other = step.typeMeta.fields.filter(function (x) { return x.field === d; })[0];
        return other ? other.label : d;
      }).join(', ');
      noteText.push(t('macroUi.editor.dependsOn', 'Depends on: {0}. A fixed value is only possible when these fields are fixed too.', [names]));
    }
    note.textContent = noteText.join(' ');
    note.hidden = noteText.length === 0;
    var error = el('p', 'gx-field-error me-field__error');
    error.id = labelId + '-error';
    error.setAttribute('role', 'alert');
    error.hidden = true;
    control.describedBy(note.id + ' ' + error.id);
    row.appendChild(label);
    row.appendChild(select);
    row.appendChild(valueBox);
    row.appendChild(note);
    row.appendChild(error);

    var f = { def: def, mode: 'ASK', select: select, valueBox: valueBox, control: control, error: error };
    step.fields[def.field] = f;
    var mode = preset && MODES.indexOf(preset.mode) !== -1 ? preset.mode : (preset ? 'ASK' : (def.absentMode || 'ASK'));
    if (mode === 'FIXED' && (!preset || preset.value === undefined) && modesOf(def).indexOf('EMPTY') !== -1) mode = 'EMPTY';
    if (hasValue(mode) && preset && preset.value !== undefined) control.set(preset.value, labels || null);
    else control.set(def.kind === 'ENTITY_LIST' ? [] : null);
    setMode(step, f, mode, true);
    select.addEventListener('change', function () {
      setMode(step, f, select.value, true);
      refreshDependencies(step, false);
      markDirty();
    });
    control.onChange(function () {
      refreshDependencies(step, false);
      markDirty();
    });
    return row;
  }

  function buildStep(type, presets, labels) {
    var tm = typeMeta(type);
    var step = { uid: ++counter, type: type, typeMeta: tm, fields: {} };
    var li = el('li', 'me-step');
    step.el = li;
    var head = el('div', 'me-step__head');
    step.title = el('h3', 'me-step__title');
    var actions = el('div', 'me-step__actions');
    step.up = el('button', 'gx-iconbtn');
    step.up.type = 'button';
    step.up.appendChild(icon('chevron-down'));
    step.up.firstChild.style.transform = 'rotate(180deg)';
    step.down = el('button', 'gx-iconbtn');
    step.down.type = 'button';
    step.down.appendChild(icon('chevron-down'));
    step.remove = el('button', 'gx-iconbtn');
    step.remove.type = 'button';
    step.remove.appendChild(icon('trash'));
    actions.appendChild(step.up);
    actions.appendChild(step.down);
    actions.appendChild(step.remove);
    head.appendChild(step.title);
    head.appendChild(actions);
    var body = el('div', 'me-step__body');
    step.error = el('p', 'gx-field-error');
    step.error.setAttribute('role', 'alert');
    step.error.hidden = true;
    body.appendChild(step.error);
    var fields = (presets && presets.fields) || {};
    tm.fields.forEach(function (def) {
      body.appendChild(buildField(step, def, fields[def.field], labels ? labels[def.field] : null));
    });
    li.appendChild(head);
    li.appendChild(body);
    refreshDependencies(step, true);

    step.up.addEventListener('click', function () { move(step, -1); });
    step.down.addEventListener('click', function () { move(step, 1); });
    step.remove.addEventListener('click', function () { removeStep(step); });
    return step;
  }

  function move(step, delta) {
    var index = steps.indexOf(step);
    var target = index + delta;
    if (target < 0 || target >= steps.length) return;
    steps.splice(index, 1);
    steps.splice(target, 0, step);
    if (delta < 0) el_.list.insertBefore(step.el, step.el.previousElementSibling);
    else el_.list.insertBefore(step.el.nextElementSibling, step.el);
    refreshSteps();
    var button = delta < 0 ? step.up : step.down;
    (button.disabled ? (delta < 0 ? step.down : step.up) : button).focus();
    announce(t('macroUi.editor.moved', 'Step moved to position {0} of {1}.', [target + 1, steps.length]));
    markDirty();
  }

  function removeStep(step) {
    var index = steps.indexOf(step);
    steps.splice(index, 1);
    step.el.parentNode.removeChild(step.el);
    refreshSteps();
    announce(t('macroUi.editor.removed', 'Step removed. {0} steps left.', [steps.length]));
    var next = steps[Math.min(index, steps.length - 1)];
    var target = next ? next.el.querySelector('select') : el_.addType;
    (target || el_.addType).focus();
    markDirty();
  }

  function addStep(type, presets, labels, silent) {
    var step = buildStep(type, presets, labels);
    steps.push(step);
    el_.list.appendChild(step.el);
    refreshSteps();
    if (!silent) {
      announce(t('macroUi.editor.added', 'Step {0} added.', [steps.length]));
      var first = step.el.querySelector('select');
      if (first) first.focus();
      markDirty();
    }
  }

  /* -------------------------------------------------------- the draft */
  function buildDraft() {
    return {
      name: el_.name.value.trim(),
      description: el_.description.value.trim() || null,
      icon: el_.icon.value || null,
      active: el_.active.checked,
      steps: steps.map(function (step) {
        var fields = {};
        step.typeMeta.fields.forEach(function (def) {
          var f = step.fields[def.field];
          var preset = { mode: f.mode === 'EMPTY' ? 'FIXED' : f.mode };
          if (hasValue(f.mode) && !recipientsAuto(def)) {
            var value = f.control.get();
            var empty = value == null || value === '' || (Array.isArray(value) && value.length === 0)
              || (def.kind === 'RECIPIENTS' && f.control.isEmpty());
            if (def.kind === 'TEXT' && typeof value === 'string') value = value.trim();
            if (!empty && !(def.kind === 'TEXT' && value === '')) preset.value = value;
          }
          fields[def.field] = preset;
        });
        return { type: step.type, presets: { schemaVersion: meta.presetSchemaVersion, fields: fields } };
      })
    };
  }

  function showFieldError(node, message) {
    node.textContent = message || '';
    node.hidden = !message;
  }

  function clearIssues() {
    $('macroIssues').hidden = true;
    $('macroIssuesList').textContent = '';
    ['macroNameError', 'macroDescriptionError', 'macroIconError'].forEach(function (id) { showFieldError($(id), ''); });
    el_.name.removeAttribute('aria-invalid');
    steps.forEach(function (step) {
      showFieldError(step.error, '');
      Object.keys(step.fields).forEach(function (name) { showFieldError(step.fields[name].error, ''); });
    });
  }

  function showIssues(issues, headline) {
    var list = $('macroIssuesList');
    list.textContent = '';
    var firstInvalid = null;
    issues.forEach(function (issue) {
      var text = issue.message;
      var step = issue.step ? steps[issue.step - 1] : null;
      var field = step && issue.field ? step.fields[issue.field] : null;
      if (step && field) {
        text = t('macroUi.editor.issueAtField', 'Step {0}, {1}: {2}', [issue.step, field.def.label, issue.message]);
        showFieldError(field.error, issue.message);
        field.control.focusEl.setAttribute('aria-invalid', 'true');
        if (!firstInvalid) firstInvalid = field.control.focusEl;
      } else if (step) {
        text = t('macroUi.editor.issueAtStep', 'Step {0}: {1}', [issue.step, issue.message]);
        showFieldError(step.error, issue.message);
      } else if (/^macro\.validation\.name/.test(issue.key || '')) {
        showFieldError($('macroNameError'), issue.message);
        el_.name.setAttribute('aria-invalid', 'true');
        if (!firstInvalid) firstInvalid = el_.name;
      } else if (/^macro\.validation\.description/.test(issue.key || '')) {
        showFieldError($('macroDescriptionError'), issue.message);
      } else if (/^macro\.validation\.icon/.test(issue.key || '')) {
        showFieldError($('macroIconError'), issue.message);
      }
      list.appendChild(el('li', null, text));
    });
    $('macroIssuesTitle').textContent = headline || t('macroUi.editor.notSaved', 'The macro was not saved.');
    $('macroIssues').hidden = false;
    $('macroIssues').focus();
    return firstInvalid;
  }

  function renderValidity(detail) {
    var box = $('macroValidity');
    var list = $('macroValidityList');
    list.textContent = '';
    if (!detail || detail.valid) { box.hidden = true; return; }
    detail.issues.forEach(function (issue) { list.appendChild(el('li', null, issue.message)); });
    box.hidden = false;
  }

  /* -------------------------------------------------------------- save */
  function applyIdentity(detail) {
    macroId = String(detail.id);
    main.setAttribute('data-macro-id', macroId);
    $('macroEditorTitle').textContent = t('macroUi.editor.titleEdit', 'Edit macro');
    document.title = t('macroUi.editor.titleEdit', 'Edit macro');
    el_.del.hidden = false;
    if (window.location.pathname !== '/macros/' + macroId) {
      window.history.replaceState(window.history.state, '', '/macros/' + macroId);
    }
  }

  form.addEventListener('submit', function (event) {
    event.preventDefault();
    clearIssues();
    el_.save.disabled = true;
    var request = macroId
      ? GX.macroApi.request('/api/macros/' + encodeURIComponent(macroId), { method: 'PUT', json: buildDraft() })
      : GX.macroApi.request('/api/macros', { method: 'POST', json: buildDraft() });
    request.then(function (detail) {
      applyIdentity(detail);
      renderValidity(detail);
      dirty = false;
      updateTry();
      GX.toast(t('macroUi.editor.saved', 'The macro was saved.'), 'success');
    }).catch(function (error) {
      if (error.status === 422 && error.body && error.body.issues && error.body.issues.length) {
        var target = showIssues(error.body.issues, error.body.message);
        if (target) target.scrollIntoView({ block: 'center' });
      } else {
        GX.toast(error.message, 'danger');
      }
    }).then(function () { el_.save.disabled = false; });
  });

  el_.tryBtn.addEventListener('click', function () {
    if (macroId) GX.macroWizard.open({ macroId: macroId, preview: true });
  });

  el_.del.addEventListener('click', function () {
    GX.confirm({
      title: t('macroUi.list.deleteTitle', 'Delete macro?'),
      message: t('macroUi.list.deleteText', 'Delete the macro "{0}"? It is also removed from every personal selection on the landing page. Assessments that were created with it stay.', [el_.name.value.trim()]),
      confirmLabel: t('macroUi.list.delete', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      GX.macroApi.request('/api/macros/' + encodeURIComponent(macroId), { method: 'DELETE' })
        .then(function () { window.location.href = '/macros'; })
        .catch(function (error) { GX.toast(error.message, 'danger'); });
    });
  });

  el_.addBtn.addEventListener('click', function () {
    if (el_.addType.value) addStep(el_.addType.value);
  });
  el_.icon.addEventListener('change', function () {
    $('macroIconPreview').firstElementChild.setAttribute('href', '#gx-i-' + (el_.icon.value || 'sparkles'));
  });
  [el_.name, el_.description, el_.icon, el_.active].forEach(function (control) {
    control.addEventListener('input', markDirty);
    control.addEventListener('change', markDirty);
  });

  /* -------------------------------------------------------------- init */
  function fillIcons() {
    var none = el('option', null, t('macroUi.editor.iconNone', 'No icon'));
    none.value = '';
    el_.icon.appendChild(none);
    meta.icons.forEach(function (name) {
      var option = el('option', null, name);
      option.value = name;
      el_.icon.appendChild(option);
    });
  }

  function fillTypes() {
    meta.stepTypes.forEach(function (tm) {
      var option = el('option', null, tm.label);
      option.value = tm.type;
      el_.addType.appendChild(option);
    });
  }

  function failed(error) {
    $('macroEditorLoading').hidden = true;
    var box = el('div', 'gx-alert gx-alert--danger');
    box.setAttribute('role', 'alert');
    box.appendChild(icon('alert'));
    box.appendChild(el('div', 'gx-alert__body', error.message));
    form.parentNode.insertBefore(box, form);
  }

  var loads = [GX.macroApi.request('/api/macros/meta')];
  if (macroId) loads.push(GX.macroApi.request('/api/macros/' + encodeURIComponent(macroId)));
  Promise.all(loads).then(function (results) {
    meta = results[0];
    var detail = results[1] || null;
    fillIcons();
    fillTypes();
    if (detail) {
      el_.name.value = detail.name;
      el_.description.value = detail.description || '';
      el_.icon.value = detail.icon || '';
      el_.icon.dispatchEvent(new Event('change'));
      el_.active.checked = detail.active;
      detail.steps.forEach(function (step) { addStep(step.type, step.presets, step.labels, true); });
      renderValidity(detail);
      el_.del.hidden = false;
    } else {
      refreshSteps();
    }
    dirty = false;
    updateTry();
    $('macroEditorLoading').hidden = true;
    form.hidden = false;
    el_.name.focus();
  }).catch(failed);
}());
