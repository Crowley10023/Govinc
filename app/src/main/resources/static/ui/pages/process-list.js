/*
 * process-list.js - list, filter and create security processes on /security-process.
 * Endpoints: GET|POST /api/process-definitions, GET /api/process-lookups/meta|entities (CSRF via GX.fetch).
 */
(function () {
  'use strict';

  var rows = document.getElementById('processRows');
  if (!rows) return;

  function $(id) { return document.getElementById(id); }
  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  var processes = [];
  var dialog = $('processDialog');
  var form = $('processForm');

  function api(url, options) {
    return GX.fetch(url, options).then(function (response) {
      return response.json().catch(function () { return {}; }).then(function (body) {
        if (!response.ok) { var error = new Error(body.message || ('HTTP ' + response.status)); error.body = body; throw error; }
        return body;
      });
    });
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function badge(text, kind) { return el('span', 'gx-badge gx-badge--' + kind, text); }

  function stateBadge(state) {
    var kind = state === 'ACTIVE' ? 'success' : state === 'INACTIVE' ? 'neutral' : 'info';
    return badge(t('processUi.state.' + state, state), kind);
  }

  function runBadge(status) {
    var kind = status === 'SUCCEEDED' ? 'success' : status === 'FAILED' ? 'danger'
      : status === 'WAITING_APPROVAL' ? 'warning' : 'neutral';
    return badge(t('processUi.runStatus.' + status, status), kind);
  }

  function matches(p) {
    var q = $('processFilter').value.trim().toLowerCase();
    var state = $('processStateFilter').value;
    if (state && p.state !== state) return false;
    if (!q) return true;
    var catalogs = p.catalogs.map(function (c) { return c.name; }).join(' ');
    return (p.name + ' ' + (p.description || '') + ' ' + catalogs).toLowerCase().indexOf(q) >= 0;
  }

  function render() {
    var shown = processes.filter(matches);
    rows.textContent = '';
    shown.forEach(function (p) {
      var tr = document.createElement('tr');
      var nameCell = el('td', 'gx-table__primary');
      var link = el('a', 'gx-link gx-break', p.name);
      link.href = '/security-process/' + encodeURIComponent(p.id);
      nameCell.appendChild(link);
      tr.appendChild(nameCell);
      tr.appendChild(el('td', null, t('processUi.type.' + p.type, p.type)));
      tr.appendChild(el('td', 'gx-break', p.catalogs.map(function (c) { return c.name; }).join(', ') || '\u2014'));
      var state = el('td');
      state.setAttribute('data-sort-value', p.state);
      state.appendChild(stateBadge(p.state));
      if (p.hasDraft && p.state === 'ACTIVE') state.appendChild(badge(t('processUi.list.hasDraft', 'Draft'), 'info'));
      tr.appendChild(state);
      var version = el('td', 'gx-table__num', p.activeVersion != null ? String(p.activeVersion) : (p.latestVersion != null ? String(p.latestVersion) : '\u2014'));
      version.setAttribute('data-sort-value', String(p.activeVersion != null ? p.activeVersion : (p.latestVersion || 0)));
      tr.appendChild(version);
      var last = el('td');
      if (p.lastRun) {
        last.setAttribute('data-sort-value', p.lastRun.startedAt || '');
        last.appendChild(runBadge(p.lastRun.status));
        last.appendChild(document.createTextNode(' ' + new Date(p.lastRun.startedAt).toLocaleString()));
      } else {
        last.textContent = '\u2014';
      }
      tr.appendChild(last);
      var actions = el('td', 'gx-table__actions');
      var open = el('a', 'gx-btn gx-btn--ghost gx-btn--sm');
      open.href = link.href;
      open.setAttribute('aria-label', t('processUi.list.openNamed', 'Open {0}', [p.name]));
      open.appendChild(el('span', null, t('processUi.list.open', 'Open')));
      actions.appendChild(open);
      var del = el('button', 'gx-btn gx-btn--danger-ghost gx-btn--sm');
      del.type = 'button';
      del.setAttribute('aria-label', t('processUi.list.deleteNamed', 'Delete {0}', [p.name]));
      del.appendChild(el('span', null, t('processUi.list.delete', 'Delete')));
      del.addEventListener('click', function () { remove(p); });
      actions.appendChild(del);
      tr.appendChild(actions);
      rows.appendChild(tr);
    });
    $('processEmpty').hidden = processes.length > 0;
    $('processTable').hidden = processes.length === 0;
    $('processCount').textContent = t('processUi.list.count', '{0} of {1}', [shown.length, processes.length]);
  }

  function load() {
    return api('/api/process-definitions').then(function (list) { processes = list; render(); })
      .catch(function (error) { GX.toast(error.message, 'danger'); });
  }

  function remove(p) {
    GX.confirm({
      title: t('processUi.list.deleteTitle', 'Delete process?'),
      message: t('processUi.list.deleteText', 'Delete the process "{0}"? A process that has run cannot be deleted; deactivate it instead.', [p.name]),
      confirmLabel: t('processUi.list.delete', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      GX.fetch('/api/process-definitions/' + encodeURIComponent(p.id), { method: 'DELETE' }).then(function (response) {
        if (response.ok) { load(); return; }
        return response.json().then(function (body) { GX.toast(body.message || 'HTTP ' + response.status, 'danger'); });
      });
    });
  }

  function selectedType() { return form.querySelector('input[name="processType"]:checked').value; }

  function updateCatalogRow() { $('processCatalogsRow').hidden = selectedType() !== 'SECURITY_CATALOG'; }

  function showError(message) {
    var box = $('processFormError');
    box.textContent = message || '';
    box.hidden = !message;
  }

  function loadCatalogs() {
    var host = $('processCatalogs');
    if (host.childNodes.length) return;
    api('/api/process-lookups/entities?type=SECURITY_CATALOG&limit=50').then(function (options) {
      options.forEach(function (option) {
        var label = el('label', 'gx-check-row');
        var box = document.createElement('input');
        box.type = 'checkbox';
        box.value = option.ref.split(':')[1];
        label.appendChild(box);
        label.appendChild(el('span', null, option.label));
        host.appendChild(label);
      });
    });
  }

  $('processCreateBtn').addEventListener('click', function () {
    form.reset();
    showError('');
    Array.prototype.forEach.call($('processCatalogs').querySelectorAll('input'), function (box) { box.checked = false; });
    updateCatalogRow();
    loadCatalogs();
    dialog.showModal();
    $('processName').focus();
  });

  Array.prototype.forEach.call(form.querySelectorAll('input[name="processType"]'), function (radio) {
    radio.addEventListener('change', updateCatalogRow);
  });

  form.addEventListener('submit', function (event) {
    event.preventDefault();
    var name = $('processName').value.trim();
    if (!name) { showError(t('processUi.create.nameRequired', 'A process needs a name.')); $('processName').focus(); return; }
    var catalogIds = Array.prototype.filter.call($('processCatalogs').querySelectorAll('input'), function (box) { return box.checked; })
      .map(function (box) { return Number(box.value); });
    var type = selectedType();
    if (type === 'SECURITY_CATALOG' && !catalogIds.length) { showError(t('processUi.create.catalogRequired', 'Select at least one catalog.')); return; }
    showError('');
    $('processSubmit').disabled = true;
    api('/api/process-definitions', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name: name, description: $('processDescription').value.trim(), type: type, catalogIds: type === 'SECURITY_CATALOG' ? catalogIds : [] })
    }).then(function (created) {
      window.location.href = '/security-process/' + encodeURIComponent(created.id);
    }).catch(function (error) {
      $('processSubmit').disabled = false;
      showError(error.message);
    });
  });

  $('processFilter').addEventListener('input', render);
  $('processStateFilter').addEventListener('change', render);

  api('/api/process-lookups/meta').then(function (meta) { $('processKillBanner').hidden = !meta.killSwitch; }).catch(function () { });
  load();
})();
