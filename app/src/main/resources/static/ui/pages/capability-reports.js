/*
 * capability-reports.js - delete flow for /capability-report/list (confirm dialog, POST, toast).
 */
(function () {
  'use strict';

  document.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-gx-delete]');
    if (!btn) return;
    var id = btn.getAttribute('data-id');
    var name = btn.getAttribute('data-name');

    GX.confirm({
      title: GX.t('capabilityReports.delete.title', 'Delete capability report?'),
      message: GX.t('capabilityReports.delete.text', 'Are you sure you want to delete "{0}"? This action cannot be undone.', [name]),
      confirmLabel: GX.t('capabilityReports.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      GX.fetch('/capability-report/delete', {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body: 'id=' + encodeURIComponent(id)
      }).then(function (response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        return response.json();
      }).then(function (data) {
        if (!data || !data.success) throw new Error('rejected');
        var row = btn.closest('tr');
        if (row) row.parentNode.removeChild(row);
        GX.toast(GX.t('capabilityReports.delete.done', 'The capability report has been deleted.'), 'success');
        var body = document.querySelector('#reportsTable tbody');
        if (body && !body.rows.length) window.location.reload();
      }).catch(function () {
        GX.toast(GX.t('capabilityReports.delete.failed', 'The capability report could not be deleted. It may still be in use.'), 'danger');
      });
    });
  });
})();
