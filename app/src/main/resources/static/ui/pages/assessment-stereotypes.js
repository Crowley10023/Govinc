/*
 * assessment-stereotypes.js - catalog filter auto-submit and delete flow for /assessment-stereotype/list.
 */
(function () {
  'use strict';

  var filter = document.querySelector('[data-gx-autosubmit]');
  if (filter) {
    filter.addEventListener('change', function () { filter.form.submit(); });
  }

  document.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-gx-delete]');
    if (!btn) return;
    var id = btn.getAttribute('data-id');
    var name = btn.getAttribute('data-name');

    GX.confirm({
      title: GX.t('stereotypes.delete.title', 'Delete stereotype?'),
      message: GX.t('stereotypes.delete.text', 'Are you sure you want to delete "{0}"? This action cannot be undone.', [name]),
      confirmLabel: GX.t('stereotypes.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      GX.fetch('/assessment-stereotype/delete', {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body: 'id=' + encodeURIComponent(id)
      }).then(function (response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        var row = btn.closest('tr');
        if (row) row.parentNode.removeChild(row);
        GX.toast(GX.t('stereotypes.delete.done', 'The stereotype has been deleted.'), 'success');
        var body = document.querySelector('#stereotypesTable tbody');
        if (body && !body.rows.length) window.location.reload();
      }).catch(function () {
        GX.toast(GX.t('stereotypes.delete.failed', 'Could not delete the stereotype.'), 'danger');
      });
    });
  });
})();
