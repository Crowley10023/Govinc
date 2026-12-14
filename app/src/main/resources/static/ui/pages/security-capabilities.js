/*
 * security-capabilities.js - delete flow for /security-capability/list.
 * Sorting is handled by gx-ui.js (data-gx-sortable).
 */
(function () {
  'use strict';

  var t = function (key, fallback, params) { return GX.t(key, fallback, params); };

  function deleteCapability(id) {
    GX.fetch('/security-capability/delete', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: 'id=' + encodeURIComponent(id)
    }).then(function (response) { return response.json(); })
      .then(function (data) {
        if (data.success) {
          GX.toast(t('securityCapabilities.delete.done', 'The security capability has been deleted.'), 'success', 1500);
          window.setTimeout(function () { window.location.reload(); }, 1500);
        } else {
          var title = data.title || t('securityCapabilities.delete.failedTitle', 'Error');
          GX.toast(title + ': ' + (data.message || t('securityCapabilities.delete.failedText', 'Delete failed.')), 'danger');
        }
      })
      .catch(function () {
        GX.toast(t('securityCapabilities.delete.error', 'An unexpected error occurred.'), 'danger');
      });
  }

  document.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-gx-delete]');
    if (!btn) return;
    var id = btn.getAttribute('data-id');
    GX.confirm({
      title: t('securityCapabilities.delete.title', 'Delete capability?'),
      message: t('securityCapabilities.delete.text', 'Are you sure you want to delete "{0}"? This action cannot be undone.', [btn.getAttribute('data-name')]),
      confirmLabel: t('securityCapabilities.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (yes && id) deleteCapability(id);
    });
  });
})();
