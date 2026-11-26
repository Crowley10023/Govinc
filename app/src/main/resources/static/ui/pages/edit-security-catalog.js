/*
 * edit-security-catalog.js - filters, bulk selection and selection counter for the control
 * checklist of /security-catalog/edit. Only the filters are remembered (gx.catalog.edit.v1);
 * the posted field (securityControls) is untouched.
 */
(function () {
  'use strict';

  var STORAGE_KEY = 'gx.catalog.edit.v1';
  var input = document.getElementById('controlFilter');
  var list = document.getElementById('controlList');
  if (!input || !list) return;

  var domainSelect = document.getElementById('domainFilter');
  var modeGroup = document.getElementById('assignmentFilter');
  var rows = Array.prototype.slice.call(list.querySelectorAll('.gx-sec-control'));
  var groups = Array.prototype.slice.call(list.querySelectorAll('.gx-sec-group'));
  var noResults = document.getElementById('noResults');
  var counter = document.getElementById('controlCount');
  var mode = 'all';

  function checkbox(row) { return row.querySelector('input'); }

  function updateCounter() {
    var selected = rows.filter(function (row) { return checkbox(row).checked; }).length;
    counter.textContent = GX.t('securityCatalogEdit.controls.selected', '{0} of {1} selected', [selected, rows.length]);
  }

  function setMode(value) {
    mode = value;
    Array.prototype.forEach.call(modeGroup.querySelectorAll('[data-mode]'), function (btn) {
      btn.setAttribute('aria-pressed', btn.getAttribute('data-mode') === value ? 'true' : 'false');
    });
  }

  function save() {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify({ q: input.value, domain: domainSelect.value, mode: mode }));
    } catch (e) { /* storage may be unavailable */ }
  }

  function load() {
    try {
      var saved = JSON.parse(localStorage.getItem(STORAGE_KEY) || 'null');
      if (!saved) return;
      input.value = saved.q || '';
      if (saved.domain && domainSelect.querySelector('option[value="' + saved.domain + '"]')) domainSelect.value = saved.domain;
      if (['all', 'selected', 'unselected'].indexOf(saved.mode) !== -1) setMode(saved.mode);
    } catch (e) { /* ignore corrupt state */ }
  }

  function matches(row, needle) {
    if (!needle) return true;
    return ['name', 'detail', 'reference', 'tag'].some(function (attr) {
      return GX.normalize(row.getAttribute('data-' + attr)).indexOf(needle) !== -1;
    });
  }

  function applyFilter() {
    var needle = GX.normalize(input.value);
    var domain = domainSelect.value;
    var visible = 0;
    groups.forEach(function (group) {
      var inDomain = !domain || group.getAttribute('data-domain') === domain;
      var any = false;
      Array.prototype.forEach.call(group.querySelectorAll('.gx-sec-control'), function (row) {
        var checked = checkbox(row).checked;
        var show = inDomain && matches(row, needle)
          && (mode === 'all' || (mode === 'selected' ? checked : !checked));
        row.hidden = !show;
        if (show) { any = true; visible++; }
      });
      group.hidden = !any;
    });
    noResults.hidden = visible !== 0;
    save();
  }

  function setVisible(checked) {
    rows.forEach(function (row) { if (!row.hidden) checkbox(row).checked = checked; });
    updateCounter();
    applyFilter();
  }

  input.addEventListener('input', applyFilter);
  domainSelect.addEventListener('change', applyFilter);
  modeGroup.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-mode]');
    if (!btn) return;
    setMode(btn.getAttribute('data-mode'));
    applyFilter();
  });
  document.getElementById('selectVisible').addEventListener('click', function () { setVisible(true); });
  document.getElementById('clearVisible').addEventListener('click', function () { setVisible(false); });
  document.getElementById('resetFilters').addEventListener('click', function () {
    input.value = '';
    domainSelect.value = '';
    setMode('all');
    applyFilter();
    input.focus();
  });
  // Toggling a row only updates the counter; the 'assigned' filter is re-applied on the next filter change
  // so the row does not vanish under the cursor.
  list.addEventListener('change', updateCounter);

  load();
  applyFilter();
  updateCounter();
})();
