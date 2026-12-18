/*
 * macro-fields.js - API helper and value controls shared by the macro wizard and the macro editor (CR-007 point 1).
 *
 *   GX.macroApi.request(url, { method, json }) -> Promise<json | null>; rejects with Error { status, body } (body = macro error JSON)
 *   GX.macroApi.lookup(kind, { catalogId, orgUnitId, cache }) -> Promise<[{ id, label, parentId, detail }]>
 *   GX.macroFields.create(def, { labelId, switchText, onPicked, editor, draft, sampleName }) -> control
 *
 * def = { field, label, kind: TEXT | BOOLEAN | INTEGER | ENTITY | ENTITY_LIST | CHOICE | RECIPIENTS | EMAIL_CONTENT, lookup, required, options }.
 * control = { root, focusEl, get(), set(value, labels), isEmpty(), setContext({ catalogId, orgUnitId }), onChange(fn), setDisabled(bool) }.
 * RECIPIENTS: { users: [id], emails: [{ email, name }], directoryUsers?: [{ email, displayName, givenName, surname }] }.
 * EMAIL_CONTENT: { source: 'AI' | 'USER', purpose, subject, body };
 * options.editor = true shows only the source and the purpose of an AI text; options.draft(purpose) -> Promise<{ subject, body }>
 * is the AI preview of the wizard.
 * The pickers (org unit picker, user picker) are the shared dialogs of fragments/macro-pickers.html.
 */
(function () {
  'use strict';

  var GX = window.GX = window.GX || {};

  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function icon(name) {
    var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('class', 'gx-icon gx-icon--sm');
    svg.setAttribute('aria-hidden', 'true');
    var use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
    use.setAttribute('href', '#gx-i-' + name);
    svg.appendChild(use);
    return svg;
  }

  /* ------------------------------------------------------------------ API */
  function request(url, options) {
    var opts = Object.assign({}, options || {});
    opts.headers = Object.assign({ Accept: 'application/json' }, opts.headers || {});
    if (opts.json !== undefined) {
      opts.method = opts.method || 'POST';
      opts.headers['Content-Type'] = 'application/json';
      opts.body = JSON.stringify(opts.json);
      delete opts.json;
    }
    return GX.fetch(url, opts).then(function (response) {
      if (response.status === 204) return null;
      return response.json().catch(function () { return {}; }).then(function (body) {
        if (!response.ok) {
          var error = new Error((body && body.message) || ('HTTP ' + response.status));
          error.status = response.status;
          error.body = body || {};
          throw error;
        }
        return body;
      });
    });
  }

  var lookupCache = {};

  function lookup(kind, params) {
    var p = params || {};
    var url = '/api/macros/lookups/' + kind + '?limit=500';
    if (p.catalogId != null) url += '&catalogId=' + encodeURIComponent(p.catalogId);
    if (p.orgUnitId != null) url += '&orgUnitId=' + encodeURIComponent(p.orgUnitId);
    if (p.cache && lookupCache[url]) return lookupCache[url];
    var promise = request(url);
    if (p.cache) {
      lookupCache[url] = promise;
      promise.catch(function () { delete lookupCache[url]; });
    }
    return promise;
  }

  GX.macroApi = { request: request, lookup: lookup };

  /* -------------------------------------------------------------- pickers */
  var orgPicker = null;
  var orgState = { selectedId: null, onSelect: null };
  var userPicker = null;
  var userState = { onConfirm: null };

  function openOrgPicker(selectedId, onSelect) {
    if (!orgPicker && typeof window.createOrgUnitWizard === 'function') {
      orgPicker = window.createOrgUnitWizard({
        modalId: 'macroOrgUnitModal',
        openButtonId: 'macroOrgUnitOpen',
        selectedId: function () { return orgState.selectedId; },
        onSelect: function (unit) { if (orgState.onSelect) orgState.onSelect(unit); }
      });
    }
    if (!orgPicker) return false;
    orgState.selectedId = selectedId;
    orgState.onSelect = onSelect;
    orgPicker.open();
    return true;
  }

  function openUserPicker(entries, onConfirm, corporateOnly) {
    var dialog = document.getElementById('macroUserPicker');
    if (!userPicker && dialog && typeof GX.userPicker === 'function') {
      userPicker = GX.userPicker(dialog, {
        onConfirm: function (selected, picker) {
          return userState.onConfirm ? userState.onConfirm(selected, picker) : undefined;
        }
      });
    }
    if (!userPicker) return false;
    var localTab = dialog.querySelector('[data-up-tab="local"]');
    var corpTab = dialog.querySelector('[data-up-tab="corp"]');
    if (localTab) localTab.hidden = !!corporateOnly;
    if (corpTab) corpTab.hidden = !corporateOnly;
    userState.onConfirm = onConfirm;
    userPicker.setLocalEntries(entries);
    userPicker.open(corporateOnly ? 'corp' : 'local');
    return true;
  }

  /* ------------------------------------------------------------ dialogs */
  var dialogCounter = 0;

  /*
   * A small form dialog: fields = [{ name, label, type, required, maxLength }], onSubmit(values) returns nothing / true to
   * close, a string (an error shown in the dialog) or a Promise of one of these. build(body) may add own controls.
   */
  function formDialog(opts) {
    var uid = 'mfd' + (++dialogCounter);
    var dialog = el('dialog', 'gx gx-modal');
    dialog.setAttribute('aria-labelledby', uid + 'Title');
    var form = el('form');
    form.noValidate = true;
    var head = el('div', 'gx-modal__head');
    var title = el('h2', 'gx-modal__title', opts.title);
    title.id = uid + 'Title';
    var closeButton = el('button', 'gx-iconbtn');
    closeButton.type = 'button';
    closeButton.setAttribute('aria-label', t('macroUi.dialog.cancel', 'Cancel'));
    closeButton.appendChild(icon('x'));
    head.appendChild(title);
    head.appendChild(closeButton);
    var body = el('div', 'gx-modal__body');
    if (opts.hint) body.appendChild(el('p', 'gx-hint', opts.hint));
    var inputs = {};
    (opts.fields || []).forEach(function (field) {
      var row = el('div', 'gx-field');
      var label = el('label', 'gx-label', field.label);
      label.setAttribute('for', uid + field.name);
      if (field.required) {
        var star = el('span', 'gx-required', '*');
        star.setAttribute('aria-hidden', 'true');
        label.appendChild(star);
      }
      var input;
      if (field.type === 'select') {
        input = el('select', 'gx-select');
        (field.options || []).forEach(function (option) {
          var item = el('option', null, option.label);
          item.value = option.value;
          input.appendChild(item);
        });
      } else {
        input = el('input', 'gx-input');
        input.type = field.type || 'text';
        input.maxLength = field.maxLength || 255;
        input.autocomplete = 'off';
      }
      input.id = uid + field.name;
      if (field.required) input.setAttribute('aria-required', 'true');
      inputs[field.name] = input;
      row.appendChild(label);
      row.appendChild(input);
      body.appendChild(row);
    });
    var error = el('p', 'gx-field-error');
    error.setAttribute('role', 'alert');
    error.hidden = true;
    body.appendChild(error);
    var foot = el('div', 'gx-modal__foot');
    var cancel = el('button', 'gx-btn gx-btn--secondary', t('macroUi.dialog.cancel', 'Cancel'));
    cancel.type = 'button';
    var submit = el('button', 'gx-btn gx-btn--primary', opts.submitText);
    submit.type = 'submit';
    foot.appendChild(cancel);
    foot.appendChild(submit);
    form.appendChild(head);
    form.appendChild(body);
    form.appendChild(foot);
    dialog.appendChild(form);
    document.body.appendChild(dialog);

    function close() {
      if (dialog.open) dialog.close();
    }
    function fail(message) {
      error.textContent = message;
      error.hidden = !message;
      submit.disabled = false;
    }
    closeButton.addEventListener('click', close);
    cancel.addEventListener('click', close);
    dialog.addEventListener('close', function () {
      if (dialog.parentNode) dialog.parentNode.removeChild(dialog);
      if (opts.returnFocus) opts.returnFocus.focus();
    });
    // the wizard behind this dialog reacts to Enter and Escape: keep the keys inside
    dialog.addEventListener('keydown', function (event) { event.stopPropagation(); });
    form.addEventListener('submit', function (event) {
      event.preventDefault();
      var values = {};
      Object.keys(inputs).forEach(function (name) { values[name] = inputs[name].value.trim(); });
      submit.disabled = true;
      Promise.resolve(opts.onSubmit(values)).then(function (result) {
        if (typeof result === 'string' && result) { fail(result); return; }
        close();
      }, function (e) { fail(e && e.message ? e.message : String(e)); });
    });
    dialog.showModal();
    var first = Object.keys(inputs)[0];
    if (first) inputs[first].focus();
    return { dialog: dialog, inputs: inputs };
  }

  var capabilityPromise = null;

  /* What the pickers may offer to the current user, e.g. { createOrgUnit: true }; nothing when it cannot be read. */
  function capabilities() {
    if (!capabilityPromise) {
      capabilityPromise = request('/api/macros/capabilities').catch(function () { return {}; });
    }
    return capabilityPromise;
  }

  /* ------------------------------------------------------------- controls */
  var counter = 0;

  function create(def, options) {
    var opts = options || {};
    var id = 'mf' + (++counter);
    var handlers = [];
    var ctl = { def: def, id: id, root: el('div', 'mf-control'), focusEl: null };

    function changed() { handlers.forEach(function (fn) { fn(ctl); }); }
    ctl.onChange = function (fn) { handlers.push(fn); };
    ctl.setContext = function () { };
    ctl.labels = function () { return {}; };
    ctl.setDisabled = function (disabled) { ctl.focusEl.disabled = !!disabled; };
    ctl.describedBy = function (ids) {
      if (ids) ctl.focusEl.setAttribute('aria-describedby', ids); else ctl.focusEl.removeAttribute('aria-describedby');
    };

    function name(attribute) {
      if (opts.labelId) ctl.focusEl.setAttribute(attribute, opts.labelId);
    }

    if (def.kind === 'TEXT') {
      var text = el('input', 'gx-input');
      text.type = 'text';
      text.id = id;
      text.maxLength = 255;
      text.autocomplete = 'off';
      ctl.focusEl = text;
      name('aria-labelledby');
      text.addEventListener('input', changed);
      ctl.get = function () { return text.value; };
      ctl.set = function (value) { text.value = value == null ? '' : String(value); };
      ctl.isEmpty = function () { return text.value.trim() === ''; };
      ctl.root.appendChild(text);
    } else if (def.kind === 'INTEGER') {
      var number = el('input', 'gx-input');
      number.type = 'number';
      number.id = id;
      number.step = '1';
      if (def.field === 'expiryDays') { number.min = '1'; number.max = '365'; }
      ctl.focusEl = number;
      name('aria-labelledby');
      number.addEventListener('input', changed);
      ctl.get = function () { return number.value === '' ? null : Math.trunc(Number(number.value)); };
      ctl.set = function (value) { number.value = value == null ? '' : String(value); };
      ctl.isEmpty = function () { return number.value === ''; };
      ctl.root.appendChild(number);
    } else if (def.kind === 'BOOLEAN') {
      var label = el('label', 'gx-switch');
      var box = el('input');
      box.type = 'checkbox';
      box.id = id;
      label.appendChild(box);
      label.appendChild(el('span', 'gx-switch__track'));
      label.lastChild.setAttribute('aria-hidden', 'true');
      label.appendChild(el('span', null, opts.switchText || def.label));
      ctl.focusEl = box;
      if (opts.labelId) name('aria-labelledby');
      box.addEventListener('change', changed);
      ctl.get = function () { return box.checked; };
      ctl.set = function (value) { box.checked = value === true; };
      ctl.isEmpty = function () { return false; };
      ctl.root.appendChild(label);
    } else if (def.kind === 'CHOICE') {
      buildChoice();
    } else if (def.kind === 'RECIPIENTS') {
      buildRecipients();
    } else if (def.kind === 'EMAIL_CONTENT') {
      buildContent();
    } else if (def.kind === 'ENTITY' && def.lookup === 'orgUnits') {
      buildOrgUnit();
    } else if (def.kind === 'ENTITY') {
      buildSelect();
    } else if (def.lookup === 'users') {
      buildUsers();
    } else {
      buildMultiSelect();
    }
    return ctl;

    /* One of a few options (the link type of an e-mail) */
    function buildChoice() {
      var select = el('select', 'gx-select');
      select.id = id;
      ctl.focusEl = select;
      name('aria-labelledby');
      (def.options || []).forEach(function (option) {
        var item = el('option', null, option.label);
        item.value = option.value;
        select.appendChild(item);
      });
      select.addEventListener('change', changed);
      ctl.get = function () { return select.value || null; };
      ctl.set = function (value) {
        select.value = value == null ? ((def.options && def.options[0]) ? def.options[0].value : '') : String(value);
      };
      ctl.isEmpty = function () { return !select.value; };
      ctl.root.appendChild(select);
    }

    /* Recipients: registered users, corporate-directory users, and external people. */
    function buildRecipients() {
      var users = create({ field: def.field + 'Users', kind: 'ENTITY_LIST', lookup: 'users' }, { labelId: opts.labelId });
      var people = [];
      var directoryUsers = [];
      var canAssignDirectory = def.field === 'interviewees';
      var list = el('ul', 'mf-chips');
      list.id = id + 'People';
      var addButton = el('button', 'gx-btn gx-btn--secondary');
      addButton.type = 'button';
      addButton.id = id + 'AddPerson';
      addButton.appendChild(icon('plus'));
      addButton.appendChild(el('span', null, t('macroUi.field.person.add', 'Create external user')));
      var directoryButton = canAssignDirectory ? el('button', 'gx-btn gx-btn--secondary') : null;
      var directoryList = el('ul', 'mf-chips');
      var directoryStatus = el('p', 'gx-hint');
      directoryStatus.setAttribute('aria-live', 'polite');
      if (directoryButton) {
        directoryButton.type = 'button';
        directoryButton.appendChild(icon('plus'));
        directoryButton.appendChild(el('span', null, t('macroUi.field.directoryUser.add', 'Assign Corporate Directory User')));
      }
      var status = el('p', 'gx-hint');
      status.id = id + 'PeopleStatus';
      status.setAttribute('aria-live', 'polite');
      var box = el('div', 'mf-recipients');
      box.appendChild(users.root);
      box.appendChild(addButton);
      if (directoryButton) box.appendChild(directoryButton);
      box.appendChild(status);
      box.appendChild(list);
      box.appendChild(directoryStatus);
      box.appendChild(directoryList);
      ctl.root.appendChild(box);
      ctl.focusEl = users.focusEl;
      ctl.describedBy = function (ids) { users.describedBy(ids); };
      ctl.setDisabled = function (disabled) {
        users.setDisabled(disabled);
        addButton.disabled = !!disabled;
        if (directoryButton) directoryButton.disabled = !!disabled;
      };
      users.onChange(changed);

      function personText(person) { return person.name ? person.name + ' <' + person.email + '>' : person.email; }

      function renderPeople(focusIndex) {
        list.textContent = '';
        people.forEach(function (person, index) {
          var item = el('li', 'mf-chip');
          item.appendChild(el('span', 'mf-chip__text', personText(person)));
          var remove = el('button', 'gx-iconbtn');
          remove.type = 'button';
          remove.setAttribute('aria-label', t('macroUi.field.removeNamed', 'Remove {0}', [personText(person)]));
          remove.appendChild(icon('x'));
          remove.addEventListener('click', function () {
            people.splice(index, 1);
            renderPeople(Math.min(index, people.length - 1));
            changed();
          });
          item.appendChild(remove);
          list.appendChild(item);
        });
        list.hidden = people.length === 0;
        status.textContent = people.length === 0 ? t('macroUi.field.person.none', 'No external users')
          : t('macroUi.field.users.count', '{0} selected', [people.length]);
        if (focusIndex != null) {
          var target = focusIndex >= 0 ? list.querySelectorAll('button')[focusIndex] : addButton;
          (target || addButton).focus();
        }
      }

      function directoryUserText(user) {
        var name = user.displayName || [user.givenName, user.surname].filter(Boolean).join(' ');
        return name ? name + ' <' + user.email + '>' : user.email;
      }

      function renderDirectoryUsers(focusIndex) {
        directoryList.textContent = '';
        directoryUsers.forEach(function (user, index) {
          var label = directoryUserText(user);
          var item = el('li', 'mf-chip');
          item.appendChild(el('span', 'mf-chip__text', label));
          var remove = el('button', 'gx-iconbtn');
          remove.type = 'button';
          remove.setAttribute('aria-label', t('macroUi.field.removeNamed', 'Remove {0}', [label]));
          remove.appendChild(icon('x'));
          remove.addEventListener('click', function () {
            directoryUsers.splice(index, 1);
            renderDirectoryUsers(Math.min(index, directoryUsers.length - 1));
            changed();
          });
          item.appendChild(remove);
          directoryList.appendChild(item);
        });
        directoryList.hidden = directoryUsers.length === 0;
        directoryStatus.textContent = directoryUsers.length === 0
          ? t('macroUi.field.directoryUser.none', 'No corporate directory users selected')
          : t('macroUi.field.users.count', '{0} selected', [directoryUsers.length]);
        if (focusIndex != null) {
          var target = focusIndex >= 0 ? directoryList.querySelectorAll('button')[focusIndex] : (directoryButton || users.focusEl);
          (target || directoryButton || users.focusEl).focus();
        }
      }

      addButton.addEventListener('click', function () {
        formDialog({
          title: t('macroUi.person.title', 'Create external user'),
          hint: t('macroUi.person.hint', 'External users have no account. They get the external link and are recorded as external interviewees of the assessment.'),
          fields: [
            { name: 'surname', label: t('macroUi.person.surname', 'Surname'), required: true, maxLength: 45 },
            { name: 'givenName', label: t('macroUi.person.givenName', 'Given name'), required: true, maxLength: 45 },
            { name: 'email', label: t('macroUi.person.email', 'E-mail address'), type: 'email', required: true, maxLength: 254 }
          ],
          submitText: t('macroUi.dialog.add', 'Add'),
          returnFocus: addButton,
          onSubmit: function (values) {
            if (!values.surname || !values.givenName || !/^[^@\s,;<>"()\[\]\\]+@[^@\s,;<>"()\[\]\\]+\.[^@\s,;<>"()\[\]\\]+$/.test(values.email)) {
              return t('macroUi.person.invalid', 'Please enter surname, given name and a valid e-mail address.');
            }
            var email = values.email.toLowerCase();
            var known = people.filter(function (p) { return p.email.toLowerCase() === email; })[0];
            if (!known) people.push({ email: values.email, name: values.givenName + ' ' + values.surname });
            renderPeople();
            changed();
            return null;
          }
        });
      });

      if (directoryButton) {
        directoryButton.addEventListener('click', function () {
          var opened = openUserPicker([], function (selected, picker) {
            var additions = [];
            for (var i = 0; i < selected.length; i++) {
              var entry = selected[i];
              if (entry.source !== 'corp') continue;
              var raw = entry.raw || {};
              var email = String(entry.email || raw.mail || raw.userPrincipalName || '').trim();
              if (!/^[^@\s,;<>"()\[\]\\]+@[^@\s,;<>"()\[\]\\]+\.[^@\s,;<>"()\[\]\\]+$/.test(email)) {
                picker.setFeedback(t('macroUi.field.directoryUser.invalidEmail', 'A selected directory user has no valid e-mail address.'), true);
                return false;
              }
              var user = {
                email: email,
                displayName: String(raw.displayName || entry.name || ''),
                givenName: String(raw.givenName || ''),
                surname: String(raw.surname || '')
              };
              var known = directoryUsers.concat(additions).some(function (item) { return item.email.toLowerCase() === email.toLowerCase(); });
              if (!known) additions.push(user);
            }
            directoryUsers = directoryUsers.concat(additions);
            renderDirectoryUsers();
            changed();
            return true;
          }, true);
          if (!opened) GX.toast(t('macroUi.field.pickerMissing', 'The selection dialog is not available.'), 'danger');
        });
      }

      ctl.get = function () {
        var result = { users: users.get(), emails: people.map(function (p) { return { email: p.email, name: p.name }; }) };
        if (directoryUsers.length) {
          result.directoryUsers = directoryUsers.map(function (user) {
            return { email: user.email, displayName: user.displayName, givenName: user.givenName, surname: user.surname };
          });
        }
        return result;
      };
      ctl.set = function (value, labels) {
        var v = value || {};
        users.set(v.users || [], labels);
        people = (v.emails || []).map(function (p) { return p.name ? { email: p.email, name: p.name } : { email: p.email }; });
        directoryUsers = (v.directoryUsers || []).map(function (user) {
          return { email: user.email, displayName: user.displayName || '', givenName: user.givenName || '', surname: user.surname || '' };
        });
        renderPeople();
        renderDirectoryUsers();
      };
      ctl.isEmpty = function () { return users.isEmpty() && people.length === 0 && directoryUsers.length === 0; };
      ctl.labels = function () { return users.labels(); };
      renderPeople();
      renderDirectoryUsers();
    }

    /* E-mail content: written by the AI (the wizard shows an editable preview) or by a person */
    function buildContent() {
      var editor = !!opts.editor;
      var source = 'AI';
      var radioName = id + 'Source';
      var box = el('div', 'mf-mail');
      box.setAttribute('role', 'group');
      if (opts.labelId) box.setAttribute('aria-labelledby', opts.labelId);

      function radio(value, text) {
        var label = el('label', 'gx-check-row');
        var input = el('input');
        input.type = 'radio';
        input.name = radioName;
        input.value = value;
        label.appendChild(input);
        label.appendChild(el('span', null, text));
        input.addEventListener('change', function () {
          if (!input.checked) return;
          source = value;
          render();
          changed();
        });
        box.appendChild(label);
        return input;
      }

      var aiRadio = radio('AI', editor ? t('macroUi.field.content.ai.editor', 'Let the AI write the text when the macro runs (the user sees a preview)')
        : t('macroUi.field.content.ai', 'Let the AI write the text (with preview)'));
      var userRadio = radio('USER', t('macroUi.field.content.user', 'Write the text myself'));
      ctl.focusEl = aiRadio;

      var purposeRow = el('div', 'gx-field');
      var purposeLabel = el('label', 'gx-label', t('macroUi.field.content.purpose', 'Kind of e-mail'));
      var purpose = el('select', 'gx-select');
      purpose.id = id + 'Purpose';
      purposeLabel.setAttribute('for', purpose.id);
      [['assessment', t('macroUi.field.content.purpose.assessment', 'Interviewee assessment')],
        ['checking', t('macroUi.field.content.purpose.checking', 'Security review')]].forEach(function (pair) {
        var item = el('option', null, pair[1]);
        item.value = pair[0];
        purpose.appendChild(item);
      });
      purposeRow.appendChild(purposeLabel);
      purposeRow.appendChild(purpose);
      box.appendChild(purposeRow);

      var status = el('p', 'gx-hint');
      status.setAttribute('role', 'status');
      status.setAttribute('aria-live', 'polite');
      var generate = el('button', 'gx-btn gx-btn--secondary');
      generate.type = 'button';
      generate.appendChild(icon('sparkles'));
      var generateText = el('span', null, t('macroUi.field.content.generate', 'Generate preview'));
      generate.appendChild(generateText);
      var textBox = el('div', 'gx-field');
      var subjectLabel = el('label', 'gx-label', t('macroUi.field.content.subject', 'Subject'));
      var subject = el('input', 'gx-input');
      subject.type = 'text';
      subject.id = id + 'Subject';
      subject.maxLength = 200;
      subject.autocomplete = 'off';
      subjectLabel.setAttribute('for', subject.id);
      var bodyLabel = el('label', 'gx-label', t('macroUi.field.content.body', 'Text'));
      var body = el('textarea', 'gx-textarea mf-mail__body');
      body.id = id + 'Body';
      body.rows = 9;
      body.maxLength = 8000;
      bodyLabel.setAttribute('for', body.id);
      var hint = el('p', 'gx-hint', t('macroUi.field.content.placeholders',
        'Placeholders: {0}. The recipient placeholder is replaced for every recipient by the name of that person, the link placeholder by the link to the assessment.',
        ['{recipientName} {assessmentName} {assessmentLink} {senderName}']));
      var example = el('div', 'mf-mail__example');
      example.hidden = true;
      var exampleTitle = el('p', 'gx-label', t('macroUi.field.content.example', 'Example for one recipient'));
      var exampleText = el('div', 'mf-mail__examplebody');
      example.appendChild(exampleTitle);
      example.appendChild(exampleText);
      textBox.appendChild(subjectLabel);
      textBox.appendChild(subject);
      textBox.appendChild(bodyLabel);
      textBox.appendChild(body);
      textBox.appendChild(hint);
      textBox.appendChild(example);
      box.appendChild(generate);
      box.appendChild(status);
      box.appendChild(textBox);
      ctl.root.appendChild(box);

      var drafted = false;
      var sequence = 0;

      function showExample() {
        var sample = (typeof opts.sampleName === 'function' && opts.sampleName()) || '\u2026';
        var text = body.value.replace(/\{recipientName\}/g, sample)
          .replace(/\{assessmentLink\}/g, t('macroUi.field.content.exampleLink', '[link to the assessment]'));
        exampleText.textContent = text;
        example.hidden = text.trim() === '' || source !== 'AI' || editor;
      }

      function render() {
        var ai = source === 'AI';
        aiRadio.checked = ai;
        userRadio.checked = !ai;
        purposeRow.hidden = !ai;
        generate.hidden = !(ai && !editor && typeof opts.draft === 'function');
        status.hidden = generate.hidden;
        textBox.hidden = ai && editor;
        generateText.textContent = drafted ? t('macroUi.field.content.regenerate', 'Regenerate') : t('macroUi.field.content.generate', 'Generate preview');
        showExample();
      }

      function runDraft() {
        if (typeof opts.draft !== 'function') return Promise.resolve();
        var mine = ++sequence;
        generate.disabled = true;
        status.textContent = t('macroUi.field.content.generating', 'The AI is writing the text\u2026');
        return Promise.resolve(opts.draft(purpose.value)).then(function (draft) {
          if (mine !== sequence) return;
          subject.value = draft.subject || '';
          body.value = draft.body || '';
          drafted = true;
          status.textContent = t('macroUi.field.content.generated', 'Preview ready. You can edit the text before the e-mails are sent.');
          render();
          changed();
        }).catch(function (error) {
          if (mine !== sequence) return;
          status.textContent = error.message || t('macroUi.field.content.failed', 'The AI could not write the text.');
        }).then(function () { if (mine === sequence) generate.disabled = false; });
      }

      generate.addEventListener('click', function () { runDraft(); });
      purpose.addEventListener('change', function () {
        drafted = false;
        subject.value = '';
        body.value = '';
        render();
        changed();
      });
      subject.addEventListener('input', changed);
      body.addEventListener('input', function () { showExample(); changed(); });

      ctl.draft = runDraft;
      ctl.hasDraft = function () { return source !== 'AI' || subject.value.trim() !== '' && body.value.trim() !== ''; };
      ctl.lockSource = function (locked) {
        aiRadio.disabled = !!locked;
        userRadio.disabled = !!locked;
        purpose.disabled = !!locked;
      };
      ctl.refreshExample = showExample;
      ctl.autoDraft = function () {
        if (source === 'AI' && !editor && !drafted && typeof opts.draft === 'function') return runDraft();
        return Promise.resolve();
      };
      ctl.setDisabled = function (disabled) {
        [aiRadio, userRadio, purpose, subject, body, generate].forEach(function (node) { node.disabled = !!disabled; });
      };
      ctl.get = function () {
        var value = { source: source };
        if (source === 'AI') {
          value.purpose = purpose.value;
          if (!editor && subject.value.trim() !== '' && body.value.trim() !== '') {
            value.subject = subject.value.trim();
            value.body = body.value.trim();
          }
        } else {
          value.subject = subject.value.trim();
          value.body = body.value.trim();
        }
        return value;
      };
      ctl.set = function (value) {
        var v = value || { source: 'AI', purpose: 'assessment' };
        source = v.source === 'USER' ? 'USER' : 'AI';
        purpose.value = v.purpose === 'checking' ? 'checking' : 'assessment';
        subject.value = v.subject || '';
        body.value = v.body || '';
        drafted = source === 'AI' && subject.value !== '' && body.value !== '';
        render();
      };
      ctl.isEmpty = function () { return false; };
      ctl.describedBy = function (ids) {
        if (ids) box.setAttribute('aria-describedby', ids); else box.removeAttribute('aria-describedby');
      };
      render();
    }

    /* One select filled from a lookup; compliance checks and predecessors depend on earlier answers. */
    function buildSelect() {
      var select = el('select', 'gx-select');
      select.id = id;
      ctl.focusEl = select;
      name('aria-labelledby');
      var value = null;
      var knownLabels = {};
      var context = { catalogId: null, orgUnitId: null };
      var contextKey;
      var needsCatalog = def.lookup === 'complianceChecks' || def.lookup === 'predecessors';
      var needsUnit = def.lookup === 'predecessors';
      var sequence = 0;

      function ready() {
        return (!needsCatalog || context.catalogId != null) && (!needsUnit || context.orgUnitId != null);
      }

      function blankText() {
        if (!ready()) {
          return needsUnit ? t('macroUi.field.needsCatalogUnit', 'Choose the catalog and the organizational unit first')
            : t('macroUi.field.needsCatalog', 'Choose the security catalog first');
        }
        return def.required ? t('macroUi.field.choose', 'Select…') : t('macroUi.field.none', 'None');
      }

      var current = [];

      function fill(options) {
        current = options;
        select.textContent = '';
        var blank = el('option', null, blankText());
        blank.value = '';
        select.appendChild(blank);
        var present = false;
        options.forEach(function (option) {
          var item = el('option', null, option.detail ? option.label + ' (' + option.detail + ')' : option.label);
          item.value = String(option.id);
          knownLabels[option.id] = option.label;
          if (value != null && Number(option.id) === value) present = true;
          select.appendChild(item);
        });
        if (value != null && !present) {
          var missing = el('option', null, knownLabels[value] != null ? knownLabels[value]
            : t('macroUi.field.missingEntity', 'Not available any more (#{0})', [value]));
          missing.value = String(value);
          select.appendChild(missing);
        }
        select.value = value == null ? '' : String(value);
        select.disabled = !ready() && value == null;
      }

      function load() {
        var mine = ++sequence;
        if (!ready()) { fill([]); return Promise.resolve(); }
        var wanted = { catalogId: context.catalogId, orgUnitId: context.orgUnitId, cache: def.lookup === 'catalogs' };
        return lookup(def.lookup, wanted).then(function (options) {
          if (mine === sequence) fill(options);
        }).catch(function (error) {
          if (mine === sequence) { fill([]); GX.toast(error.message, 'danger'); }
        });
      }

      select.addEventListener('change', function () {
        value = select.value === '' ? null : Number(select.value);
        changed();
      });
      ctl.setContext = function (next) {
        context = { catalogId: next.catalogId == null ? null : next.catalogId, orgUnitId: next.orgUnitId == null ? null : next.orgUnitId };
        var key = String(context.catalogId) + (needsUnit ? '|' + context.orgUnitId : '');
        if (contextKey === key) return ctl.ready;
        var hadContext = contextKey !== undefined;
        contextKey = key;
        if (hadContext && value != null) { value = null; changed(); }
        ctl.ready = load();
        return ctl.ready;
      };
      ctl.get = function () { return value; };
      ctl.set = function (next, labels) {
        value = next == null ? null : Number(next);
        if (labels) Object.keys(labels).forEach(function (key) { if (labels[key] != null) knownLabels[key] = labels[key]; });
        fill(current);
      };
      ctl.isEmpty = function () { return value == null; };
      ctl.root.appendChild(select);
      fill([]);
      ctl.ready = needsCatalog ? Promise.resolve() : load();
    }

    /* Org unit picker (the dialog of the create assessment form) */
    function buildOrgUnit() {
      var value = null;
      var unitName = null;
      var row = el('div', 'gx-toolbar__row');
      var button = el('button', 'gx-btn gx-btn--secondary');
      button.type = 'button';
      button.id = id;
      button.appendChild(icon('building'));
      button.appendChild(el('span', null, t('macroUi.field.orgUnit.select', 'Select org unit')));
      var status = el('span', 'gx-hint');
      status.id = id + 'Status';
      status.setAttribute('aria-live', 'polite');
      var clear = el('button', 'gx-btn gx-btn--ghost gx-btn--sm');
      clear.type = 'button';
      clear.appendChild(icon('x'));
      clear.appendChild(el('span', null, t('macroUi.field.clear', 'Clear')));
      var createButton = el('button', 'gx-btn gx-btn--ghost');
      createButton.type = 'button';
      createButton.hidden = true;
      createButton.appendChild(icon('plus'));
      createButton.appendChild(el('span', null, t('macroUi.field.orgUnit.create', 'Create new org unit')));
      row.appendChild(button);
      row.appendChild(createButton);
      row.appendChild(status);
      row.appendChild(clear);
      ctl.root.appendChild(row);
      ctl.focusEl = button;
      button.setAttribute('aria-describedby', status.id);
      ctl.describedBy = function (ids) { button.setAttribute('aria-describedby', status.id + (ids ? ' ' + ids : '')); };
      ctl.setDisabled = function (disabled) { button.disabled = !!disabled; clear.disabled = !!disabled; createButton.disabled = !!disabled; };
      capabilities().then(function (caps) { createButton.hidden = !caps.createOrgUnit; });

      createButton.addEventListener('click', function () {
        lookup('orgUnits').then(function (units) {
          var byId = {};
          units.forEach(function (unit) { byId[unit.id] = unit; });
          function depth(unit) {
            var n = 0;
            for (var cursor = unit; cursor && cursor.parentId != null && byId[cursor.parentId] && n < 20; cursor = byId[cursor.parentId]) n++;
            return n;
          }
          var options = [{ value: '', label: t('macroUi.orgUnitCreate.parentNone', 'None (top level)') }].concat(units.map(function (unit) {
            return { value: String(unit.id), label: '\u00A0\u00A0'.repeat(depth(unit)) + unit.label };
          }));
          formDialog({
            title: t('macroUi.orgUnitCreate.title', 'Create organizational unit'),
            fields: [
              { name: 'name', label: t('macroUi.orgUnitCreate.name', 'Name'), required: true },
              { name: 'parentId', label: t('macroUi.orgUnitCreate.parent', 'Parent org unit'), type: 'select', options: options }
            ],
            submitText: t('macroUi.dialog.create', 'Create'),
            returnFocus: createButton,
            onSubmit: function (values) {
              if (!values.name) return t('macroUi.orgUnitCreate.nameRequired', 'Please enter a name.');
              return request('/api/macros/orgunits', {
                json: { name: values.name, parentId: values.parentId === '' ? null : Number(values.parentId) }
              }).then(function (created) {
                if (orgPicker && typeof orgPicker.refresh === 'function') orgPicker.refresh();
                value = Number(created.id);
                unitName = created.label;
                render();
                changed();
                GX.toast(t('macroUi.orgUnitCreate.created', 'Org unit "{0}" was created.', [created.label]), 'success');
                if (opts.onPicked) opts.onPicked(ctl);
                return null;
              });
            }
          });
        }).catch(function (error) { GX.toast(error.message, 'danger'); });
      });

      function render() {
        if (value == null) status.textContent = t('macroUi.field.orgUnit.none', 'No org unit selected');
        else status.textContent = t('macroUi.field.selected', 'Selected: {0}', [unitName || ('#' + value)]);
        clear.hidden = value == null || !!def.required;
      }

      button.addEventListener('click', function () {
        var opened = openOrgPicker(value, function (unit) {
          value = Number(unit.id);
          unitName = unit.name;
          render();
          changed();
          if (opts.onPicked) opts.onPicked(ctl);
        });
        if (!opened) GX.toast(t('macroUi.field.pickerMissing', 'The selection dialog is not available.'), 'danger');
      });
      clear.addEventListener('click', function () {
        value = null;
        unitName = null;
        render();
        changed();
        button.focus();
      });
      ctl.get = function () { return value; };
      ctl.labels = function () {
        var labels = {};
        if (value != null && unitName) labels[value] = unitName;
        return labels;
      };
      ctl.set = function (next, labels) {
        value = next == null ? null : Number(next);
        unitName = value != null && labels ? labels[value] || null : null;
        render();
      };
      ctl.isEmpty = function () { return value == null; };
      render();
    }

    /* Several users: chips with a remove button and the multi select user picker */
    function buildUsers() {
      var ids = [];
      var names = {};
      var list = el('ul', 'mf-chips');
      list.id = id + 'List';
      var button = el('button', 'gx-btn gx-btn--secondary');
      button.type = 'button';
      button.id = id;
      button.appendChild(icon('users'));
      button.appendChild(el('span', null, t('macroUi.field.users.add', 'Add users')));
      var status = el('p', 'gx-hint');
      status.id = id + 'Status';
      status.setAttribute('aria-live', 'polite');
      ctl.root.appendChild(button);
      ctl.root.appendChild(status);
      ctl.root.appendChild(list);
      ctl.focusEl = button;
      ctl.describedBy = function (extra) { button.setAttribute('aria-describedby', status.id + (extra ? ' ' + extra : '')); };
      button.setAttribute('aria-describedby', status.id);
      ctl.setDisabled = function (disabled) { button.disabled = !!disabled; };

      function render(focusIndex) {
        list.textContent = '';
        ids.forEach(function (userId, index) {
          var label = names[userId] || ('#' + userId);
          var item = el('li', 'mf-chip');
          item.appendChild(el('span', 'mf-chip__text', label));
          var remove = el('button', 'gx-iconbtn');
          remove.type = 'button';
          remove.setAttribute('aria-label', t('macroUi.field.removeNamed', 'Remove {0}', [label]));
          remove.appendChild(icon('x'));
          remove.addEventListener('click', function () {
            ids.splice(index, 1);
            render(Math.min(index, ids.length - 1));
            changed();
          });
          item.appendChild(remove);
          list.appendChild(item);
        });
        list.hidden = ids.length === 0;
        status.textContent = ids.length === 0 ? t('macroUi.field.users.none', 'No users selected')
          : t('macroUi.field.users.count', '{0} selected', [ids.length]);
        if (focusIndex != null) {
          var target = focusIndex >= 0 ? list.querySelectorAll('button')[focusIndex] : button;
          (target || button).focus();
        }
      }

      button.addEventListener('click', function () {
        lookup('users', { cache: true }).then(function (users) {
          var entries = users.map(function (user) {
            names[user.id] = user.label;
            return { id: String(user.id), name: user.label, email: user.detail || '' };
          });
          var opened = openUserPicker(entries, function (selected) {
            selected.forEach(function (entry) {
              var userId = Number(entry.id);
              if (entry.source === 'local' && ids.indexOf(userId) === -1) ids.push(userId);
              names[userId] = entry.name;
            });
            render();
            changed();
            if (opts.onPicked) opts.onPicked(ctl);
          });
          if (!opened) GX.toast(t('macroUi.field.pickerMissing', 'The selection dialog is not available.'), 'danger');
        }).catch(function (error) { GX.toast(error.message, 'danger'); });
      });
      ctl.get = function () { return ids.slice(); };
      ctl.set = function (next, labels) {
        ids = (next || []).map(Number);
        if (labels) Object.keys(labels).forEach(function (key) { if (labels[key] != null) names[key] = labels[key]; });
        render();
      };
      ctl.isEmpty = function () { return ids.length === 0; };
      ctl.labels = function () {
        var labels = {};
        ids.forEach(function (userId) { if (names[userId]) labels[userId] = names[userId]; });
        return labels;
      };
      render();
    }

    /* Several entities in a list box (organizational services) */
    function buildMultiSelect() {
      var select = el('select', 'gx-select');
      select.id = id;
      select.multiple = true;
      select.size = 6;
      ctl.focusEl = select;
      name('aria-labelledby');
      var value = [];
      var knownLabels = {};

      function fill(options) {
        select.textContent = '';
        var seen = {};
        options.forEach(function (option) {
          knownLabels[option.id] = option.label;
          var item = el('option', null, option.label);
          item.value = String(option.id);
          item.selected = value.indexOf(Number(option.id)) !== -1;
          seen[option.id] = true;
          select.appendChild(item);
        });
        value.forEach(function (selectedId) {
          if (seen[selectedId]) return;
          var item = el('option', null, knownLabels[selectedId] != null ? knownLabels[selectedId]
            : t('macroUi.field.missingEntity', 'Not available any more (#{0})', [selectedId]));
          item.value = String(selectedId);
          item.selected = true;
          select.appendChild(item);
        });
      }

      select.addEventListener('change', function () {
        value = Array.prototype.filter.call(select.options, function (o) { return o.selected; }).map(function (o) { return Number(o.value); });
        changed();
      });
      ctl.get = function () { return value.slice(); };
      ctl.set = function (next, labels) {
        value = (next || []).map(Number);
        if (labels) Object.keys(labels).forEach(function (key) { if (labels[key] != null) knownLabels[key] = labels[key]; });
        Array.prototype.forEach.call(select.options, function (o) { o.selected = value.indexOf(Number(o.value)) !== -1; });
      };
      ctl.isEmpty = function () { return value.length === 0; };
      ctl.root.appendChild(select);
      ctl.ready = lookup(def.lookup, { cache: true }).then(fill).catch(function (error) { GX.toast(error.message, 'danger'); });
    }
  }

  GX.macroFields = { create: create };
}());
