/*
 * macro-list.js - list, filter, sort, try and delete macros on /macros (CR-007 point 1).
 * Endpoints: GET /api/macros, DELETE /api/macros/{id}. Sorting by column header is handled by gx-ui.js (data-gx-sortable);
 * the filter keeps its text in ?q= like the organization unit list (CR-003).
 */
(function () {
  'use strict';

  var rowsHost = document.getElementById('macroRows');
  if (!rowsHost || !window.GX || !GX.macroApi) return;

  function $(id) { return document.getElementById(id); }
  function t(key, fallback, params) { return GX.t(key, fallback, params); }
  var normalize = GX.normalize || function (v) { return String(v || '').toLowerCase(); };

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

  var macros = [];
  var table = $('macroTable');
  var filter = $('macroFilter');
  var stateFilter = $('macroStateFilter');
  var sorted = false;

  function stateOf(macro) {
    if (!macro.valid) return 'INVALID';
    return macro.active ? 'ACTIVE' : 'INACTIVE';
  }

  function haystack(macro) {
    var steps = macro.steps.map(function (s) { return s.typeLabel; }).join(' ');
    return normalize(macro.name + ' ' + (macro.description || '') + ' ' + steps);
  }

  function matches(macro) {
    var wanted = stateFilter.value;
    if (wanted === 'INVALID' && macro.valid) return false;
    if (wanted === 'ACTIVE' && !(macro.valid && macro.active)) return false;
    if (wanted === 'INACTIVE' && (macro.active || !macro.valid)) return false;
    var terms = normalize(filter.value).split(/\s+/).filter(Boolean);
    var text = haystack(macro);
    return terms.every(function (term) { return text.indexOf(term) !== -1; });
  }

  function badge(text, kind) { return el('span', 'gx-badge gx-badge--' + kind, text); }

  function render() {
    var shown = macros.filter(matches);
    rowsHost.textContent = '';
    shown.forEach(function (macro) {
      var tr = document.createElement('tr');
      tr.setAttribute('data-macro-id', String(macro.id));

      var nameCell = el('td', 'gx-table__primary');
      var link = el('a', 'gx-link gx-break', macro.name);
      link.href = '/macros/' + encodeURIComponent(macro.id);
      nameCell.appendChild(link);
      if (macro.description) {
        nameCell.appendChild(document.createElement('br'));
        nameCell.appendChild(el('span', 'gx-hint', macro.description));
      }
      tr.appendChild(nameCell);

      var steps = el('td', 'gx-table__num', String(macro.stepCount));
      steps.setAttribute('data-sort-value', String(macro.stepCount));
      steps.title = macro.steps.map(function (s) { return s.position + '. ' + s.typeLabel; }).join(' \u2192 ');
      tr.appendChild(steps);

      var state = el('td');
      state.setAttribute('data-sort-value', macro.active ? 'a' : 'b');
      state.appendChild(macro.active ? badge(t('macroUi.state.ACTIVE', 'Active'), 'success') : badge(t('macroUi.state.INACTIVE', 'Inactive'), 'neutral'));
      tr.appendChild(state);

      var validity = el('td');
      validity.setAttribute('data-sort-value', macro.valid ? 'a' : 'b');
      if (macro.valid) {
        validity.appendChild(badge(t('macroUi.validity.valid', 'Valid'), 'success'));
      } else {
        validity.appendChild(badge(t('macroUi.validity.invalid', 'Invalid'), 'danger'));
        if (macro.issues.length) {
          var reasons = el('ul', 'me-issues');
          macro.issues.forEach(function (issue) { reasons.appendChild(el('li', null, issue.message)); });
          validity.appendChild(reasons);
        }
      }
      tr.appendChild(validity);

      var actions = el('td', 'gx-table__actions');
      var edit = el('a', 'gx-btn gx-btn--ghost gx-btn--sm');
      edit.href = link.href;
      edit.setAttribute('aria-label', t('macroUi.list.editNamed', 'Edit {0}', [macro.name]));
      edit.appendChild(icon('edit'));
      edit.appendChild(el('span', null, t('macroUi.list.edit', 'Edit')));
      actions.appendChild(edit);
      var tryButton = el('button', 'gx-btn gx-btn--ghost gx-btn--sm');
      tryButton.type = 'button';
      tryButton.setAttribute('data-macro-try', '');
      tryButton.setAttribute('aria-label', t('macroUi.list.tryNamed', 'Try {0}', [macro.name]));
      tryButton.appendChild(icon('arrow-right'));
      tryButton.appendChild(el('span', null, t('macroUi.list.try', 'Try')));
      tryButton.addEventListener('click', function () { GX.macroWizard.open({ macroId: macro.id, preview: true }); });
      actions.appendChild(tryButton);
      var del = el('button', 'gx-btn gx-btn--danger-ghost gx-btn--sm');
      del.type = 'button';
      del.setAttribute('data-macro-delete', '');
      del.setAttribute('aria-label', t('macroUi.list.deleteNamed', 'Delete {0}', [macro.name]));
      del.appendChild(icon('trash'));
      del.appendChild(el('span', null, t('macroUi.list.delete', 'Delete')));
      del.addEventListener('click', function () { remove(macro); });
      actions.appendChild(del);
      tr.appendChild(actions);
      rowsHost.appendChild(tr);
    });

    var filtering = filter.value.trim() !== '' || stateFilter.value !== '';
    $('macroLoading').hidden = true;
    $('macroEmpty').hidden = macros.length > 0;
    $('macroNoMatch').hidden = macros.length === 0 || shown.length > 0;
    $('macroTableWrap').hidden = shown.length === 0;
    $('macroFilterClear').hidden = !filtering;
    $('macroCount').textContent = macros.length === 0 ? ''
      : (filtering ? t('macroUi.list.countFiltered', '{0} of {1} macros', [shown.length, macros.length])
        : t('macroUi.list.count', '{0} macros', [macros.length]));
    if (!sorted && table.tHead && GX.sortTable) {
      GX.sortTable(table, table.tHead.rows[0].querySelector('th[data-sort]'), 'ascending');
      sorted = true;
    } else if (table.tHead) {
      var active = table.tHead.rows[0].querySelector('th[aria-sort]');
      if (active && GX.sortTable) GX.sortTable(table, active, active.getAttribute('aria-sort'));
    }
  }

  function load() {
    return GX.macroApi.request('/api/macros').then(function (list) {
      macros = list;
      render();
    }).catch(function (error) {
      $('macroLoading').hidden = true;
      GX.toast(error.message, 'danger');
    });
  }

  function remove(macro) {
    GX.confirm({
      title: t('macroUi.list.deleteTitle', 'Delete macro?'),
      message: t('macroUi.list.deleteText', 'Delete the macro "{0}"? It is also removed from every personal selection on the landing page. Assessments that were created with it stay.', [macro.name]),
      confirmLabel: t('macroUi.list.delete', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      GX.macroApi.request('/api/macros/' + encodeURIComponent(macro.id), { method: 'DELETE' }).then(function () {
        GX.toast(t('macroUi.list.deleted', 'The macro was deleted.'), 'success');
        return load().then(function () { var first = rowsHost.querySelector('a'); (first || $('macroCreateBtn')).focus(); });
      }).catch(function (error) { GX.toast(error.message, 'danger'); });
    });
  }

  function syncUrl() {
    try {
      var url = new URL(window.location.href);
      var value = filter.value.trim();
      if (value) url.searchParams.set('q', value); else url.searchParams.delete('q');
      window.history.replaceState(window.history.state, '', url.pathname + url.search + url.hash);
    } catch (e) { /* ignore */ }
  }

  function reset() {
    filter.value = '';
    stateFilter.value = '';
    render();
    syncUrl();
    filter.focus();
  }

  var initial = new URLSearchParams(window.location.search).get('q');
  if (initial) filter.value = initial.slice(0, 100);
  filter.addEventListener('input', function () { render(); syncUrl(); });
  filter.addEventListener('keydown', function (event) {
    if (event.key === 'Escape' && filter.value) { event.stopPropagation(); reset(); }
  });
  stateFilter.addEventListener('change', render);
  $('macroFilterClear').addEventListener('click', reset);
  $('macroNoMatchReset').addEventListener('click', reset);
  load();
}());
