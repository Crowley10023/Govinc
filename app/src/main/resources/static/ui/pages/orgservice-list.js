/*
 * orgservice-list.js - delete flow for /orgservices/list (DELETE /orgservices/{id}, then reload).
 */
(function () {
  'use strict';

  document.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-gx-delete]');
    if (!btn) return;
    var id = btn.getAttribute('data-id');
    var name = btn.getAttribute('data-name');

    GX.confirm({
      title: GX.t('orgServices.delete.title', 'Delete org service?'),
      message: GX.t('orgServices.delete.text', 'Delete org service "{0}" and all its assessments?', [name]),
      confirmLabel: GX.t('orgServices.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      btn.disabled = true;
      GX.fetch('/orgservices/' + encodeURIComponent(id), { method: 'DELETE' })
        .then(function (response) {
          if (!response.ok) throw new Error('HTTP ' + response.status);
          window.location.reload();
        })
        .catch(function () {
          btn.disabled = false;
          GX.toast(GX.t('orgServices.delete.failed', 'Could not delete the org service.'), 'danger');
        });
    });
  });
})();
