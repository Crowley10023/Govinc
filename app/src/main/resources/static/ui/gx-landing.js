/*
 * gx-landing.js - client-side filtering, sorting and KPI shortcuts for the landing page.
 * Filter state is remembered per browser in localStorage.
 */
(function () {
  'use strict';

  var list = document.getElementById('gxAssessmentList');
  var card = document.getElementById('gxAssessments');
  if (!list || !card) return;

  var STORAGE_KEY = 'gx.landing.filters.v1';
  var t = (window.GX && window.GX.t) || function (key, fallback) { return fallback; };
  var normalize = (window.GX && window.GX.normalize) || function (v) { return String(v || '').toLowerCase(); };
  var collator = new Intl.Collator(document.documentElement.lang || undefined, { sensitivity: 'base' });

  var rows = Array.prototype.slice.call(list.querySelectorAll('.gx-row'));
  rows.forEach(function (row, index) {
    row._gx = {
      index: index,
      date: parseDate(row.getAttribute('data-creation-date')),
      status: row.getAttribute('data-status') || '',
      catalog: row.getAttribute('data-catalog') || '',
      users: (row.getAttribute('data-users') || '').split('|').filter(Boolean),
      name: row.getAttribute('data-name') || '',
      progress: parseInt(row.getAttribute('data-progress'), 10) || 0,
      search: normalize(row.getAttribute('data-search'))
    };
  });

  var el = {
    query: document.getElementById('gxFilterQuery'),
    range: document.getElementById('gxFilterRange'),
    user: document.getElementById('gxFilterUser'),
    catalog: document.getElementById('gxFilterCatalog'),
    sort: document.getElementById('gxSort'),
    mine: document.getElementById('gxFilterMine'),
    reset: document.getElementById('gxFilterReset'),
    count: document.getElementById('gxResultCount'),
    noMatch: document.getElementById('gxNoMatch'),
    statusButtons: Array.prototype.slice.call(card.querySelectorAll('.gx-segmented__btn')),
    kpis: Array.prototype.slice.call(document.querySelectorAll('[data-gx-kpi-status]'))
  };
  var currentUser = card.getAttribute('data-current-user') || '';
  var STATUS_GROUPS = { ACTIVE: ['OPEN', 'REVIEW'], DONE: ['COMPLETED', 'CLOSED'] };
  var DEFAULTS = { q: '', status: '', range: '', user: '', catalog: '', sort: 'newest' };

  var state = load();

  function parseDate(value) {
    var parts = String(value || '').split('-');
    if (parts.length < 3) return null;
    var date = new Date(+parts[0], +parts[1] - 1, +parts[2]);
    return isNaN(date.getTime()) ? null : date;
  }

  function load() {
    var saved = {};
    try { saved = JSON.parse(localStorage.getItem(STORAGE_KEY) || '{}') || {}; } catch (e) { saved = {}; }
    var result = {};
    Object.keys(DEFAULTS).forEach(function (key) {
      result[key] = typeof saved[key] === 'string' ? saved[key] : DEFAULTS[key];
    });
    return result;
  }

  function save() {
    try { localStorage.setItem(STORAGE_KEY, JSON.stringify(state)); } catch (e) { /* storage unavailable */ }
  }

  function setSelect(select, value) {
    if (!select) return '';
    select.value = value;
    if (select.value !== value) select.value = '';
    return select.value;
  }

  function syncControls() {
    if (el.query) el.query.value = state.q;
    state.range = setSelect(el.range, state.range);
    state.user = setSelect(el.user, state.user);
    state.catalog = setSelect(el.catalog, state.catalog);
    if (el.sort) { el.sort.value = state.sort; if (!el.sort.value) { el.sort.value = 'newest'; state.sort = 'newest'; } }
    el.statusButtons.forEach(function (b) { b.setAttribute('aria-pressed', String(b.getAttribute('data-status') === state.status)); });
    el.kpis.forEach(function (k) { k.setAttribute('aria-pressed', String(state.status !== '' && k.getAttribute('data-gx-kpi-status') === state.status)); });
    if (el.mine) el.mine.setAttribute('aria-pressed', String(!!currentUser && state.user === currentUser));
  }

  function matches(row) {
    var d = row._gx;
    if (state.status) {
      var allowed = STATUS_GROUPS[state.status] || [state.status];
      if (allowed.indexOf(d.status) === -1) return false;
    }
    if (state.range) {
      var threshold = new Date();
      threshold.setHours(0, 0, 0, 0);
      threshold.setMonth(threshold.getMonth() - parseInt(state.range, 10));
      if (d.date && d.date < threshold) return false;
    }
    if (state.user && d.users.indexOf(state.user) === -1) return false;
    if (state.catalog && d.catalog !== state.catalog) return false;
    if (state.q) {
      var terms = normalize(state.q).split(/\s+/).filter(Boolean);
      for (var i = 0; i < terms.length; i++) if (d.search.indexOf(terms[i]) === -1) return false;
    }
    return true;
  }

  function compare(a, b) {
    var x = a._gx, y = b._gx;
    switch (state.sort) {
      case 'oldest': return (x.date ? x.date.getTime() : Infinity) - (y.date ? y.date.getTime() : Infinity) || y.index - x.index;
      case 'name': return collator.compare(x.name, y.name) || x.index - y.index;
      case 'progressAsc': return x.progress - y.progress || x.index - y.index;
      case 'progressDesc': return y.progress - x.progress || x.index - y.index;
      default: return x.index - y.index;
    }
  }

  function render(persist) {
    syncControls();
    var visible = 0;
    rows.slice().sort(compare).forEach(function (row) {
      var show = matches(row);
      row.hidden = !show;
      if (show) visible++;
      list.appendChild(row);
    });
    list.hidden = visible === 0;
    if (el.noMatch) el.noMatch.hidden = visible !== 0;
    if (el.count) el.count.textContent = t('landing.resultCount', '{0} of {1}', [visible, rows.length]);
    if (persist) save();
  }

  function update(key, value) {
    state[key] = value;
    render(true);
  }

  function resetAll() {
    state = Object.assign({}, DEFAULTS);
    render(true);
  }

  var queryTimer = null;
  if (el.query) {
    el.query.addEventListener('input', function () {
      clearTimeout(queryTimer);
      queryTimer = setTimeout(function () { update('q', el.query.value); }, 120);
    });
  }
  if (el.range) el.range.addEventListener('change', function () { update('range', el.range.value); });
  if (el.user) el.user.addEventListener('change', function () { update('user', el.user.value); });
  if (el.catalog) el.catalog.addEventListener('change', function () { update('catalog', el.catalog.value); });
  if (el.sort) el.sort.addEventListener('change', function () { update('sort', el.sort.value); });
  if (el.mine) el.mine.addEventListener('click', function () { update('user', state.user === currentUser ? '' : currentUser); });
  if (el.reset) el.reset.addEventListener('click', resetAll);
  Array.prototype.forEach.call(document.querySelectorAll('[data-gx-filter-reset]'), function (b) { b.addEventListener('click', resetAll); });

  el.statusButtons.forEach(function (button) {
    button.addEventListener('click', function () { update('status', button.getAttribute('data-status')); });
  });
  el.kpis.forEach(function (kpi) {
    kpi.addEventListener('click', function () {
      var status = kpi.getAttribute('data-gx-kpi-status');
      update('status', state.status === status ? '' : status);
      var calm = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      card.scrollIntoView({ behavior: calm ? 'auto' : 'smooth', block: 'start' });
    });
  });

  render(false);
}());
