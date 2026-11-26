/*
 * security-control-domains.js - column filters and delete flow for /security-control-domain/list.
 * Sorting is handled by gx-ui.js (data-gx-sortable).
 */
(function () {
  'use strict';

  var t = function (key, fallback, params) { return GX.t(key, fallback, params); };
  var tbody = document.getElementById('domainsTbody');
  if (!tbody) return;

  /* ------------------------------------------------------------ filters */
  var rows = Array.prototype.slice.call(tbody.rows);
  var inputs = Array.prototype.slice.call(document.querySelectorAll('.col-filter'));
  var count = document.getElementById('gxResultCount');
  var noMatch = document.getElementById('gxNoMatch');
  var wrap = document.getElementById('domainsTableWrap');

  function cellText(row, name) {
    var cell = row.querySelector('[data-cell="' + name + '"]');
    return cell ? GX.normalize(cell.textContent) : '';
  }

  function applyFilters() {
    var visible = 0;
    rows.forEach(function (row) {
      var show = inputs.every(function (input) {
        var needle = GX.normalize(input.value);
        return !needle || cellText(row, input.getAttribute('data-col')).indexOf(needle) !== -1;
      });
      row.hidden = !show;
      if (show) visible++;
    });
    wrap.hidden = visible === 0;
    noMatch.hidden = visible !== 0;
    count.textContent = t('securityDomains.resultCount', '{0} of {1}', [visible, rows.length]);
  }

  var timer = null;
  inputs.forEach(function (input) {
    input.addEventListener('input', function () {
      clearTimeout(timer);
      timer = setTimeout(applyFilters, 120);
    });
  });
  document.getElementById('gxFilterReset').addEventListener('click', function () {
    inputs.forEach(function (input) { input.value = ''; });
    applyFilters();
  });
  applyFilters();

  /* ------------------------------------------------------------- delete */
  function failure(message) {
    GX.toast(message, 'danger');
  }

  function deleteDomain(id) {
    var numericId = Number(String(id).trim());
    if (isNaN(numericId) || numericId <= 0) {
      failure(t('securityDomains.delete.invalidId', 'Invalid domain ID. Please try again.'));
      return;
    }
    GX.fetch('/security-control-domain/delete', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: 'id=' + numericId
    }).then(function (response) {
      if (!response.ok) throw new Error('HTTP ' + response.status);
      return response.json();
    }).then(function (data) {
      if (data.success) {
        GX.toast(t('securityDomains.delete.done', 'The security control domain has been deleted successfully.'), 'success', 1500);
        window.setTimeout(function () { window.location.reload(); }, 1500);
      } else {
        var title = data.title || t('securityDomains.delete.failedTitle', 'Deletion failed');
        failure(title + ': ' + (data.message || t('securityDomains.delete.failedText', 'An error occurred while deleting the domain.')));
      }
    }).catch(function () {
      failure(t('securityDomains.delete.error', 'An error occurred while deleting the domain. Please try again.'));
    });
  }

  document.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-gx-delete]');
    if (!btn) return;
    var id = btn.getAttribute('data-id');
    GX.confirm({
      title: t('securityDomains.delete.title', 'Delete domain?'),
      message: t('securityDomains.delete.text', 'Are you sure you want to delete "{0}"? This action cannot be undone.', [btn.getAttribute('data-name')]),
      confirmLabel: t('securityDomains.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (yes) deleteDomain(id);
    });
  });
})();
