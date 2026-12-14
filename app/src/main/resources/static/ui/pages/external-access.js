/*
 * external-access.js - saves the external assessment URL for /config/external-access.
 */
(function () {
  'use strict';

  var form = document.getElementById('externalAccessForm');
  var input = document.getElementById('externalAccessUrl');
  var error = document.getElementById('externalAccessUrlError');
  var button = document.getElementById('externalAccessSave');
  if (!form || !input) return;

  function showError(message) {
    error.textContent = message || '';
    error.hidden = !message;
    if (message) input.setAttribute('aria-invalid', 'true'); else input.removeAttribute('aria-invalid');
  }

  input.addEventListener('input', function () { showError(''); });

  form.addEventListener('submit', function (event) {
    event.preventDefault();
    var url = input.value.trim();
    if (url && !/^https?:\/\//i.test(url)) {
      showError(GX.t('externalAccess.invalidUrl', 'The external access URL must start with http:// or https://.'));
      input.focus();
      return;
    }
    showError('');
    button.disabled = true;

    GX.fetch('/config/external-access', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ externalAccessUrl: url })
    }).then(function (response) {
      return response.json().catch(function () { return {}; });
    }).then(function (data) {
      if (data.success) {
        input.value = data.externalAccessUrl || '';
        GX.toast(GX.t('externalAccess.saved', 'External access URL saved.'), 'success');
      } else if (data.error) {
        GX.toast(GX.t('externalAccess.saveFailedDetail', 'The URL could not be saved: {0}', [data.error]), 'danger');
      } else {
        GX.toast(GX.t('externalAccess.saveFailed', 'The URL could not be saved.'), 'danger');
      }
    }).catch(function () {
      GX.toast(GX.t('externalAccess.requestFailed', 'The request failed. Please try again.'), 'danger');
    }).then(function () {
      button.disabled = false;
    });
  });
})();
