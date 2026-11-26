/*
 * assessment-list.js - column filters, org unit filter (shared org unit picker) for /assessment/list.
 * Sorting, clickable rows and delete confirmation are handled by gx-ui.js (data-gx-sortable, data-href, data-gx-confirm).
 */
(function () {
  'use strict';

  var tbody = document.getElementById('assessmentTbody');
  if (!tbody) return;

  var STORAGE_KEY = 'gx.assessmentList.filters.v1';
  var t = (window.GX && window.GX.t) || function (key, fallback) { return fallback; };
  var normalize = (window.GX && window.GX.normalize) || function (v) { return String(v || '').toLowerCase(); };
  var collator = new Intl.Collator(document.documentElement.lang || undefined, { sensitivity: 'base' });

  var rows = Array.prototype.slice.call(tbody.rows);
  var inputs = Array.prototype.slice.call(document.querySelectorAll('.col-filter'));
  var el = {
    count: document.getElementById('gxResultCount'),
    noMatch: document.getElementById('gxNoMatch'),
    tableWrap: document.querySelector('#assessmentTable').parentNode,
    orgBtn: document.getElementById('orgUnitFilterBtn'),
    orgTag: document.getElementById('activeOrgUnitFilter'),
    orgName: document.getElementById('orgUnitFilterName'),
    orgClear: document.getElementById('clearOrgUnitFilter'),
    reset: document.getElementById('gxFilterReset')
  };
  var selectedOrgUnit = null;

  function cellText(row, name) {
    var cell = row.querySelector('[data-cell="' + name + '"]');
    return cell ? normalize(cell.textContent) : '';
  }

  function fillSelect(id, entries) {
    var select = document.getElementById(id);
    if (!select) return;
    entries.sort(function (a, b) { return a.order - b.order || collator.compare(a.label, b.label); });
    entries.forEach(function (entry) {
      var option = document.createElement('option');
      option.value = entry.value;
      option.textContent = entry.label;
      select.appendChild(option);
    });
  }

  function distinct(attr, labelOf) {
    var seen = {};
    var entries = [];
    rows.forEach(function (row) {
      var value = row.getAttribute(attr) || '';
      if (!value || seen[value]) return;
      seen[value] = true;
      entries.push(labelOf(row, value));
    });
    return entries;
  }

  var STATUS_ORDER = { OPEN: 1, REVIEW: 2, COMPLETED: 3, CLOSED: 4 };
  fillSelect('filterAssCreator', distinct('data-creator', function (row, v) { return { value: v, label: v, order: 0 }; }));
  fillSelect('filterAssStatus', distinct('data-status', function (row, v) {
    var badge = row.querySelector('[data-cell="status"]');
    return { value: v, label: badge ? badge.textContent.trim() : v, order: STATUS_ORDER[v] || 9 };
  }));
  fillSelect('filterAssCatalog', distinct('data-catalog', function (row, v) { return { value: v, label: v, order: 0 }; }));

  function value(name) {
    var input = document.querySelector('.col-filter[data-col="' + name + '"]');
    return input ? input.value : '';
  }

  function matches(row) {
    if (selectedOrgUnit && parseInt(row.getAttribute('data-orgunitid'), 10) !== selectedOrgUnit.id) return false;
    var name = normalize(value('name'));
    var date = normalize(value('date'));
    var creator = value('creator');
    var status = value('status');
    var catalog = value('catalog');
    if (name && cellText(row, 'name').indexOf(name) === -1) return false;
    if (date && cellText(row, 'date').indexOf(date) === -1) return false;
    if (creator && row.getAttribute('data-creator') !== creator) return false;
    if (status && row.getAttribute('data-status') !== status) return false;
    if (catalog && row.getAttribute('data-catalog') !== catalog) return false;
    return true;
  }

  function save() {
    var state = {};
    inputs.forEach(function (input) { state[input.getAttribute('data-col')] = input.value; });
    try { localStorage.setItem(STORAGE_KEY, JSON.stringify(state)); } catch (e) { /* storage unavailable */ }
  }

  function restore() {
    var saved = {};
    try { saved = JSON.parse(localStorage.getItem(STORAGE_KEY) || '{}') || {}; } catch (e) { saved = {}; }
    inputs.forEach(function (input) {
      var v = saved[input.getAttribute('data-col')];
      if (typeof v !== 'string') return;
      input.value = v;
      if (input.value !== v) input.value = '';
    });
  }

  function apply(persist) {
    var visible = 0;
    rows.forEach(function (row) {
      var show = matches(row);
      row.hidden = !show;
      if (show) visible++;
    });
    el.tableWrap.hidden = visible === 0;
    if (el.noMatch) el.noMatch.hidden = visible !== 0;
    if (el.count) el.count.textContent = t('assessmentList.resultCount', '{0} of {1}', [visible, rows.length]);
    if (el.orgTag) {
      el.orgTag.hidden = !selectedOrgUnit;
      el.orgName.textContent = selectedOrgUnit ? selectedOrgUnit.name : '';
    }
    if (persist) save();
  }

  function resetAll() {
    inputs.forEach(function (input) { input.value = ''; });
    selectedOrgUnit = null;
    apply(true);
  }

  var timer = null;
  inputs.forEach(function (input) {
    input.addEventListener('input', function () {
      clearTimeout(timer);
      timer = setTimeout(function () { apply(true); }, 120);
    });
    input.addEventListener('change', function () { apply(true); });
  });
  if (el.reset) el.reset.addEventListener('click', resetAll);
  Array.prototype.forEach.call(document.querySelectorAll('[data-gx-filter-reset]'), function (b) { b.addEventListener('click', resetAll); });
  if (el.orgClear) el.orgClear.addEventListener('click', function () { selectedOrgUnit = null; apply(false); });

  restore();
  // "Show all" from the navigation search: ?q= prefills the name filter
  var queryParam = new URLSearchParams(window.location.search).get('q');
  var nameInput = document.querySelector('.col-filter[data-col="name"]');
  if (queryParam && nameInput) nameInput.value = queryParam.slice(0, 100);
  apply(false);

  // Org unit filter: the button appears only when the user may see org units.
  if (el.orgBtn && window.createOrgUnitWizard) {
    window.createOrgUnitWizard({
      modalId: 'orgUnitModal',
      openButtonId: 'orgUnitFilterBtn',
      closeOnSelect: true,
      emptyText: t('assessmentList.orgUnit.empty', 'No org units available.'),
      selectedId: function () { return selectedOrgUnit ? String(selectedOrgUnit.id) : ''; },
      onSelect: function (unit) {
        selectedOrgUnit = unit;
        apply(false);
      }
    });

    fetch('/assessmentdetails/orgunits', { credentials: 'same-origin' })
      .then(function (res) { return res.ok ? res.json() : []; })
      .then(function (units) {
        if (!Array.isArray(units) || units.length === 0) return;
        el.orgBtn.hidden = false;
        var param = new URLSearchParams(window.location.search).get('orgUnit');
        if (!param) return;
        var match = units.filter(function (u) { return String(u.id) === String(param); })[0];
        if (match) {
          selectedOrgUnit = match;
          apply(false);
        }
      })
      .catch(function () { /* filter button stays hidden */ });
  }
}());
