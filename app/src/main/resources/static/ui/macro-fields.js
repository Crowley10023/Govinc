/*
 * macro-fields.js - API helper and value controls shared by the macro wizard and the macro editor (CR-007 point 1).
 *
 *   GX.macroApi.request(url, { method, json }) -> Promise<json | null>; rejects with Error { status, body } (body = macro error JSON)
 *   GX.macroApi.lookup(kind, { catalogId, orgUnitId, cache }) -> Promise<[{ id, label, parentId, detail }]>
 *   GX.macroFields.create(def, { labelId, switchText, onPicked }) -> control
 *
 * def = { field, label, kind: TEXT | BOOLEAN | INTEGER | ENTITY | ENTITY_LIST, lookup, required }.
 * control = { root, focusEl, get(), set(value, labels), isEmpty(), setContext({ catalogId, orgUnitId }), onChange(fn), setDisabled(bool) }.
 * The pickers (org unit picker, user picker) are the shared dialogs of fragments/macro-pickers.html; the user picker is
 * limited to local users because a macro can only refer to users of the application.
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

  function openUserPicker(entries, onConfirm) {
    var dialog = document.getElementById('macroUserPicker');
    if (!userPicker && dialog && typeof GX.userPicker === 'function') {
      userPicker = GX.userPicker(dialog, {
        onConfirm: function (selected) { if (userState.onConfirm) userState.onConfirm(selected); }
      });
      // macros can only refer to local users: the corporate directory tab is not offered
      var corpTab = dialog.querySelector('[data-up-tab="corp"]');
      if (corpTab && corpTab.parentNode) corpTab.parentNode.hidden = true;
    }
    if (!userPicker) return false;
    userState.onConfirm = onConfirm;
    userPicker.setLocalEntries(entries);
    userPicker.open('local');
    return true;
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
      row.appendChild(button);
      row.appendChild(status);
      row.appendChild(clear);
      ctl.root.appendChild(row);
      ctl.focusEl = button;
      button.setAttribute('aria-describedby', status.id);
      ctl.describedBy = function (ids) { button.setAttribute('aria-describedby', status.id + (ids ? ' ' + ids : '')); };
      ctl.setDisabled = function (disabled) { button.disabled = !!disabled; clear.disabled = !!disabled; };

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
