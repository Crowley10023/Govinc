/*
 * security-controls.js - /security-control/list: client-side filters (persisted per tab), version history dialog
 * with word diff, delete flow (GX.confirm + API) and shared dialog close handling.
 * The CSV import wizard lives in security-controls-import.js.
 */
(function () {
  'use strict';

  var STORAGE_KEY = 'gx.securityControls.filters.v1';
  var PAGE_SIZE_KEY = 'gx.securityControls.pageSize.v1';
  var PAGE_SIZES = [50, 100, 500, 0]; // 0 = all
  var DEFAULT_PAGE_SIZE = 50;

  function t(key, fallback, params) {
    return window.GX && typeof GX.t === 'function' ? GX.t(key, fallback, params) : fallback;
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  /* ------------------------------------------------------------ dialogs */
  var BACKDROP_CLOSE = { historyDialog: true, deleteErrorDialog: true, matchDetailModal: true };

  document.addEventListener('click', function (event) {
    if (event.target.tagName === 'DIALOG' && BACKDROP_CLOSE[event.target.id]) event.target.close();
  });

  /* ------------------------------------------------------ flash message */
  var flash = document.getElementById('messageAlert');
  if (flash && flash.classList.contains('gx-alert--success')) {
    window.setTimeout(function () { flash.hidden = true; }, 5000);
  }

  // Result of the CSV import wizard (stored by security-controls-import.js before it reloads this page).
  try {
    var importResult = window.sessionStorage.getItem('gx.securityControls.importResult');
    if (importResult) {
      window.sessionStorage.removeItem('gx.securityControls.importResult');
      var parsed = JSON.parse(importResult);
      if (parsed && parsed.message && window.GX && typeof GX.toast === 'function') {
        GX.toast(parsed.message, parsed.type === 'danger' ? 'danger' : 'success', 10000);
      }
    }
  } catch (e) { /* storage unavailable or malformed */ }

  /* ------------------------------------------------- long detail texts */
  function addDetailToggles() {
    Array.prototype.forEach.call(document.querySelectorAll('.gx-sc-detail > span'), function (text) {
      if (text.scrollHeight <= text.clientHeight + 1) return;
      var button = el('button', 'gx-btn gx-btn--ghost gx-btn--sm gx-sc-detail__more', t('securityControls.detail.more', 'Show more'));
      button.type = 'button';
      button.setAttribute('aria-expanded', 'false');
      button.addEventListener('click', function () {
        var expanded = text.classList.toggle('is-expanded');
        button.setAttribute('aria-expanded', expanded ? 'true' : 'false');
        button.textContent = expanded ? t('securityControls.detail.less', 'Show less') : t('securityControls.detail.more', 'Show more');
      });
      text.parentNode.appendChild(button);
    });
  }
  addDetailToggles();

  /* -------------------------------------------------------------- filters */
  var tbody = document.getElementById('controlsTableBody');
  var el$ = {
    title: document.getElementById('filterTitle'),
    description: document.getElementById('filterDescription'),
    tag: document.getElementById('filterTag'),
    catalog: document.getElementById('filterCatalog'),
    domain: document.getElementById('filterDomain'),
    count: document.getElementById('gxResultCount'),
    noMatch: document.getElementById('gxNoMatch'),
    wrap: document.getElementById('controlsTableWrap'),
    pageSize: document.getElementById('gxPageSize'),
    pageSelect: document.getElementById('gxPageSelect'),
    pageTotal: document.getElementById('gxPageTotal'),
    prev: document.getElementById('gxPagePrev'),
    next: document.getElementById('gxPageNext')
  };
  var savedFilters = {};
  var pageSize = DEFAULT_PAGE_SIZE;
  var page = 1;
  var matched = [];

  function readPageSize() {
    try {
      var stored = parseInt(window.localStorage.getItem(PAGE_SIZE_KEY), 10);
      if (PAGE_SIZES.indexOf(stored) !== -1) pageSize = stored;
    } catch (e) { /* storage unavailable */ }
  }

  function savePageSize() {
    try { window.localStorage.setItem(PAGE_SIZE_KEY, String(pageSize)); } catch (e) { /* storage unavailable */ }
  }

  function allRows() {
    return tbody ? Array.prototype.slice.call(tbody.rows) : [];
  }

  function readSaved() {
    try { savedFilters = JSON.parse(window.sessionStorage.getItem(STORAGE_KEY) || '{}') || {}; } catch (e) { savedFilters = {}; }
  }

  function saveFilters() {
    var state = {
      title: el$.title.value, description: el$.description.value, tag: el$.tag.value,
      catalog: el$.catalog.value, domain: el$.domain.value
    };
    try { window.sessionStorage.setItem(STORAGE_KEY, JSON.stringify(state)); } catch (e) { /* storage unavailable */ }
  }

  /** Shows the rows of the current page among the rows matching the filters (in the current sort order). */
  function renderPage() {
    var rows = allRows();
    matched = rows.filter(function (row) { return row.getAttribute('data-match') === 'true'; });
    var pages = pageSize > 0 ? Math.max(1, Math.ceil(matched.length / pageSize)) : 1;
    if (page > pages) page = pages;
    if (page < 1) page = 1;
    var from = pageSize > 0 ? (page - 1) * pageSize : 0;
    var to = pageSize > 0 ? from + pageSize : matched.length;
    var position = 0;

    rows.forEach(function (row) {
      var visible = false;
      if (row.getAttribute('data-match') === 'true') {
        visible = position >= from && position < to;
        position++;
      }
      row.hidden = !visible;
    });

    if (el$.pageSelect) {
      if (el$.pageSelect.options.length !== pages) {
        while (el$.pageSelect.options.length) el$.pageSelect.remove(0);
        for (var i = 1; i <= pages; i++) {
          var option = document.createElement('option');
          option.value = String(i);
          option.textContent = String(i);
          el$.pageSelect.appendChild(option);
        }
      }
      el$.pageSelect.value = String(page);
      el$.pageSelect.disabled = pages === 1;
      el$.pageTotal.textContent = t('securityControls.pager.of', 'of {0}', [pages]);
      el$.prev.disabled = page <= 1;
      el$.next.disabled = page >= pages;
    }
    if (el$.pageSize) el$.pageSize.value = String(pageSize);
  }

  function goToPage(target, scroll) {
    page = target;
    renderPage();
    if (scroll && el$.wrap && el$.wrap.getBoundingClientRect().top < 0) el$.wrap.scrollIntoView({ block: 'start' });
  }

  function applyFilters(persist) {
    var title = el$.title.value.toLowerCase();
    var description = el$.description.value.toLowerCase();
    var tag = el$.tag.value.toLowerCase();
    var catalog = el$.catalog.value;
    var domain = el$.domain.value;
    var rows = allRows();
    var visible = 0;

    rows.forEach(function (row) {
      var catalogs = (row.getAttribute('data-catalogs') || '').split(',').map(function (id) { return id.trim(); });
      var match = (row.getAttribute('data-title') || '').toLowerCase().indexOf(title) !== -1
        && (row.getAttribute('data-description') || '').toLowerCase().indexOf(description) !== -1
        && (row.getAttribute('data-tag') || '').toLowerCase().indexOf(tag) !== -1
        && (catalog === '' || catalogs.indexOf(catalog) !== -1)
        && (domain === '' || (row.getAttribute('data-domain') || '') === domain);
      row.setAttribute('data-match', match ? 'true' : 'false');
      if (match) visible++;
    });

    renderPage();
    if (el$.wrap) el$.wrap.hidden = visible === 0;
    if (el$.noMatch) el$.noMatch.hidden = visible !== 0 || rows.length === 0;
    if (el$.count) el$.count.textContent = t('securityControls.resultCount', '{0} of {1}', [visible, rows.length]);
    if (persist) saveFilters();
  }

  /** A changed filter always starts again on the first page. */
  function filtersChanged() {
    page = 1;
    applyFilters(true);
  }

  function populateDomainFilter() {
    var current = el$.domain.value;
    var domains = {};
    allRows().forEach(function (row) {
      var name = (row.getAttribute('data-domain') || '').trim();
      if (name) domains[name] = true;
    });
    while (el$.domain.options.length > 1) el$.domain.remove(1);
    Object.keys(domains).sort(function (a, b) { return a.localeCompare(b); }).forEach(function (name) {
      var option = document.createElement('option');
      option.value = name;
      option.textContent = name;
      el$.domain.appendChild(option);
    });
    el$.domain.value = current;
  }

  function loadCatalogsForFilter() {
    GX.fetch('/api/security-catalogs', { headers: { 'Accept': 'application/json' } })
      .then(function (response) { return response.ok ? response.json() : []; })
      .then(function (catalogs) {
        (catalogs || []).forEach(function (catalog) {
          var option = document.createElement('option');
          option.value = catalog.id;
          option.textContent = catalog.name + (catalog.revision ? ' (' + catalog.revision + ')' : '');
          el$.catalog.appendChild(option);
        });
        if (savedFilters.catalog) el$.catalog.value = savedFilters.catalog;
        applyFilters(false);
      })
      .catch(function () { /* the catalog filter stays at "all" */ });
  }

  function resetFilters() {
    el$.title.value = '';
    el$.description.value = '';
    el$.tag.value = '';
    el$.catalog.value = '';
    el$.domain.value = '';
    filtersChanged();
  }

  if (tbody && el$.title) {
    readSaved();
    readPageSize();
    populateDomainFilter();
    el$.title.value = savedFilters.title || '';
    el$.description.value = savedFilters.description || '';
    el$.tag.value = savedFilters.tag || '';
    if (savedFilters.domain) el$.domain.value = savedFilters.domain;

    ['title', 'description', 'tag'].forEach(function (name) {
      el$[name].addEventListener('input', filtersChanged);
    });
    el$.catalog.addEventListener('change', filtersChanged);
    el$.domain.addEventListener('change', filtersChanged);
    el$.pageSize.addEventListener('change', function () {
      pageSize = parseInt(el$.pageSize.value, 10);
      savePageSize();
      goToPage(1, true);
    });
    el$.pageSelect.addEventListener('change', function () { goToPage(parseInt(el$.pageSelect.value, 10), true); });
    el$.prev.addEventListener('click', function () { goToPage(page - 1, true); });
    el$.next.addEventListener('click', function () { goToPage(page + 1, true); });
    // Sorting (GX.sortTable) reorders all rows: show the right rows of the new order
    if (window.MutationObserver) new MutationObserver(renderPage).observe(tbody, { childList: true });
    var reset = document.getElementById('gxFilterReset');
    if (reset) reset.addEventListener('click', resetFilters);
    Array.prototype.forEach.call(document.querySelectorAll('[data-gx-filter-reset]'), function (button) {
      button.addEventListener('click', resetFilters);
    });
    applyFilters(false);
    // gx-ui.js (GX.fetch) is loaded with defer and therefore available from DOMContentLoaded on
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', loadCatalogsForFilter);
    else loadCatalogsForFilter();
  } else if (el$.count) {
    el$.count.textContent = t('securityControls.resultCount', '{0} of {1}', [0, 0]);
  }

  /* ------------------------------------------------------ version history */
  function wordLcs(a, b) {
    var m = a.length, n = b.length, dp = [], i, j;
    for (i = 0; i <= m; i++) { dp[i] = []; for (j = 0; j <= n; j++) dp[i][j] = 0; }
    for (i = 1; i <= m; i++) {
      for (j = 1; j <= n; j++) {
        dp[i][j] = a[i - 1] === b[j - 1] ? dp[i - 1][j - 1] + 1 : Math.max(dp[i - 1][j], dp[i][j - 1]);
      }
    }
    var result = [];
    i = m; j = n;
    while (i > 0 && j > 0) {
      if (a[i - 1] === b[j - 1]) { result.unshift(a[i - 1]); i--; j--; }
      else if (dp[i - 1][j] >= dp[i][j - 1]) i--;
      else j--;
    }
    return result;
  }

  /** Appends the word diff between oldText and newText to parent (text nodes + marked spans). */
  function appendWordDiff(parent, oldText, newText) {
    var oldValue = (oldText || '').trim();
    var newValue = (newText || '').trim();
    if (oldValue === newValue) { parent.appendChild(document.createTextNode(newValue)); return; }
    var oldWords = oldValue ? oldValue.split(/\s+/) : [];
    var newWords = newValue ? newValue.split(/\s+/) : [];
    var common = wordLcs(oldWords, newWords);
    var nodes = [];
    var oi = 0, ni = 0;

    function mark(cls, word) { nodes.push(el('span', cls, word)); }

    common.forEach(function (target) {
      while (oi < oldWords.length && oldWords[oi] !== target) mark('gx-sc-diff-removed', oldWords[oi++]);
      while (ni < newWords.length && newWords[ni] !== target) mark('gx-sc-diff-added', newWords[ni++]);
      nodes.push(document.createTextNode(target));
      oi++; ni++;
    });
    while (oi < oldWords.length) mark('gx-sc-diff-removed', oldWords[oi++]);
    while (ni < newWords.length) mark('gx-sc-diff-added', newWords[ni++]);

    nodes.forEach(function (node, index) {
      if (index > 0) parent.appendChild(document.createTextNode(' '));
      parent.appendChild(node);
    });
  }

  function appendDiffOrText(parent, oldText, newText) {
    if (!oldText) parent.appendChild(document.createTextNode(newText || ''));
    else appendWordDiff(parent, oldText, newText);
  }

  function truncate(text) {
    return text.length > 300 ? text.substring(0, 300) + '...' : text;
  }

  function detailRow(label, oldValue, newValue) {
    var row = el('div');
    row.appendChild(el('strong', null, label + ':'));
    row.appendChild(document.createTextNode(' '));
    appendDiffOrText(row, oldValue, newValue);
    return row;
  }

  function renderHistory(container, data) {
    var tree = el('div', 'gx-sc-history');
    data.forEach(function (version, index) {
      var prev = data[index + 1] || null; // the array is newest first, so the next entry is the older version
      var node = el('div', 'gx-sc-vnode' + (version.isCurrent ? ' is-current' : ''));

      var head = el('div', 'gx-sc-vhead');
      head.appendChild(el('span', 'gx-badge gx-badge--info', version.version || '?'));
      if (version.isCurrent) head.appendChild(el('span', 'gx-badge gx-badge--success', t('securityControls.history.current', 'Current')));
      var name = el('strong');
      appendDiffOrText(name, prev ? prev.name : null, version.name);
      head.appendChild(name);
      if (version.changedAt) head.appendChild(el('span', 'gx-sc-vmeta', version.changedAt.substring(0, 19).replace('T', ' ')));
      if (version.changedBy) head.appendChild(el('span', 'gx-sc-vmeta', t('securityControls.history.by', 'by {0}', [version.changedBy])));
      node.appendChild(head);

      var detail = el('div', 'gx-sc-vdetail');
      if (version.reference || (prev && prev.reference)) {
        detail.appendChild(detailRow(t('securityControls.history.reference', 'Reference'), prev ? prev.reference : null, version.reference));
      }
      if (version.domain || (prev && prev.domain)) {
        detail.appendChild(detailRow(t('securityControls.history.domain', 'Domain'), prev ? prev.domain : null, version.domain));
      }
      if (version.tag || (prev && prev.tag)) {
        detail.appendChild(detailRow(t('securityControls.history.tags', 'Tags'), prev ? prev.tag : null, version.tag));
      }
      if (version.detail || (prev && prev.detail)) {
        var text = el('div');
        var newDetail = truncate(version.detail || '');
        if (prev) appendWordDiff(text, truncate(prev.detail || ''), newDetail);
        else text.textContent = newDetail;
        detail.appendChild(text);
      }
      node.appendChild(detail);
      tree.appendChild(node);
      if (index < data.length - 1) tree.appendChild(el('div', 'gx-sc-vconnector'));
    });
    container.textContent = '';
    container.appendChild(tree);
  }

  function showHistory(button) {
    var dialog = document.getElementById('historyDialog');
    var content = document.getElementById('historyContent');
    document.getElementById('historyDialogTitle').textContent =
      t('securityControls.history.titleNamed', 'Version history: {0}', [button.getAttribute('data-name')]);
    content.textContent = t('securityControls.loading', 'Loading…');
    if (!dialog.open) dialog.showModal();

    GX.fetch('/security-control/history?id=' + encodeURIComponent(button.getAttribute('data-id')))
      .then(function (response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        return response.json();
      })
      .then(function (data) {
        if (!data || data.length === 0) {
          content.textContent = t('securityControls.history.empty', 'No version history available.');
          return;
        }
        renderHistory(content, data);
      })
      .catch(function () {
        content.textContent = t('securityControls.history.failed', 'Failed to load history.');
      });
  }

  /* --------------------------------------------------------------- delete */
  function showDeleteError(title, message, tip) {
    document.getElementById('deleteErrorTitle').textContent = title;
    document.getElementById('deleteErrorMessage').textContent = message;
    var tipEl = document.getElementById('deleteErrorTip');
    tipEl.hidden = !tip;
    tipEl.textContent = tip ? t('securityControls.delete.tip', 'Tip: {0}', [tip]) : '';
    document.getElementById('deleteErrorDialog').showModal();
  }

  function tipFor(errorType) {
    if (errorType === 'IN_USE') {
      return t('securityControls.delete.tip.inUse', 'Remove this control from all assessments before attempting to delete.');
    }
    if (errorType === 'CONSTRAINT_VIOLATION') {
      return t('securityControls.delete.tip.constraint', 'Unlink this control from all catalogs, then try deleting again.');
    }
    if (errorType === 'GENERAL_ERROR') {
      return t('securityControls.delete.tip.general', 'Please try again or contact your system administrator if the issue persists.');
    }
    return '';
  }

  function removeRow(button) {
    var row = button.closest('tr');
    if (row && row.parentNode) row.parentNode.removeChild(row);
    if (!allRows().length) { window.location.reload(); return; }
    populateDomainFilter();
    applyFilters(true);
  }

  function deleteControl(button) {
    var id = button.getAttribute('data-id');
    var name = button.getAttribute('data-name');
    GX.confirm({
      title: t('securityControls.delete.title', 'Delete security control?'),
      message: t('securityControls.delete.text', 'Are you sure you want to delete "{0}"? This action cannot be undone.', [name]),
      confirmLabel: t('securityControls.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      button.disabled = true;
      GX.fetch('/security-control/delete/api?id=' + encodeURIComponent(id), { method: 'POST' })
        .then(function (response) { return response.json(); })
        .then(function (data) {
          if (data && data.success) {
            removeRow(button);
            GX.toast(t('securityControls.delete.done', 'The security control has been deleted.'), 'success');
            return;
          }
          button.disabled = false;
          showDeleteError(t('securityControls.delete.error.title', 'Cannot delete this security control'),
            (data && data.message) || '', tipFor(data && data.errorType));
        })
        .catch(function () {
          button.disabled = false;
          showDeleteError(t('securityControls.delete.unexpected.title', 'Unexpected error'),
            t('securityControls.delete.unexpected.text', 'An unexpected error occurred while deleting the security control. Please try again.'),
            t('securityControls.delete.tip.unexpected', 'If the problem persists, please contact your system administrator.'));
        });
    });
  }

  document.addEventListener('click', function (event) {
    var history = event.target.closest && event.target.closest('[data-gx-history]');
    if (history) { showHistory(history); return; }
    var del = event.target.closest && event.target.closest('[data-gx-delete]');
    if (del) deleteControl(del);
  });
})();
