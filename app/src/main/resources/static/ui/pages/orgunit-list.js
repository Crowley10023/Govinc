/*
 * orgunit-list.js - quick filter (name and team leader) and default sort by name for /orgunits.
 * Sorting by column header is handled by gx-ui.js (data-gx-sortable); the filter keeps its text in ?q=.
 */
(function () {
  'use strict';

  var table = document.getElementById('orgUnitsTable');
  var input = document.getElementById('orgUnitFilter');
  if (!table || !table.tBodies[0]) return;

  var t = (window.GX && window.GX.t) || function (key, fallback) { return fallback; };
  var normalize = (window.GX && window.GX.normalize) || function (v) { return String(v || '').toLowerCase(); };

  var rows = Array.prototype.slice.call(table.tBodies[0].rows).map(function (row) {
    var leader = row.cells[2] ? row.cells[2].textContent : '';
    return { row: row, haystack: normalize(row.cells[0].textContent + ' ' + (leader === '—' ? '' : leader)) };
  });
  var el = {
    count: document.getElementById('orgUnitCount'),
    wrap: document.getElementById('orgUnitTableWrap'),
    noMatch: document.getElementById('orgUnitNoMatch'),
    clear: document.getElementById('orgUnitFilterClear'),
    reset: document.getElementById('orgUnitNoMatchReset')
  };
  var totalText = el.count ? el.count.textContent : '';

  // Default order: by name ascending (page-language collation, case-insensitive, natural number order)
  var nameHeader = table.tHead && table.tHead.rows[0].querySelector('th[data-sort]');
  if (nameHeader && window.GX && GX.sortTable) GX.sortTable(table, nameHeader, 'ascending');

  function apply() {
    var terms = normalize(input ? input.value : '').split(/\s+/).filter(Boolean);
    var visible = 0;
    rows.forEach(function (entry) {
      var match = terms.every(function (term) { return entry.haystack.indexOf(term) !== -1; });
      entry.row.hidden = !match;
      if (match) visible++;
    });
    var filtering = terms.length > 0;
    if (el.wrap) el.wrap.hidden = visible === 0;
    if (el.noMatch) el.noMatch.hidden = visible !== 0;
    if (el.clear) el.clear.hidden = !input || input.value === '';
    if (el.count) {
      el.count.textContent = filtering
        ? t('orgUnits.filter.count', '{0} of {1} organization units', [visible, rows.length])
        : totalText;
    }
    return filtering;
  }

  function syncUrl() {
    try {
      var url = new URL(window.location.href);
      var value = input ? input.value.trim() : '';
      if (value) url.searchParams.set('q', value); else url.searchParams.delete('q');
      window.history.replaceState(window.history.state, '', url.pathname + url.search + url.hash);
    } catch (e) { /* ignore */ }
  }

  function reset() {
    if (!input) return;
    input.value = '';
    apply();
    syncUrl();
    input.focus();
  }

  if (input) {
    var initial = new URLSearchParams(window.location.search).get('q');
    if (initial) input.value = initial.slice(0, 100);
    input.addEventListener('input', function () { apply(); syncUrl(); });
    input.addEventListener('keydown', function (event) {
      if (event.key === 'Escape' && input.value) { event.stopPropagation(); reset(); }
    });
  }
  if (el.clear) el.clear.addEventListener('click', reset);
  if (el.reset) el.reset.addEventListener('click', reset);

  apply();
}());
