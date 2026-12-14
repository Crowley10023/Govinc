/*
 * email-config.js - saves the SMTP settings of /config/email as JSON (POST /config/email).
 * The password field is only sent when filled in (the server keeps the stored value otherwise) and is cleared after saving.
 */
(function () {
  'use strict';

  var form = document.getElementById('emailConfigForm');
  var statusEl = document.getElementById('statusMessage');
  var saveBtn = document.getElementById('emailSaveBtn');
  if (!form) return;

  function showError(message) {
    while (statusEl.firstChild) statusEl.removeChild(statusEl.firstChild);
    var alert = document.createElement('div');
    alert.className = 'gx-alert gx-alert--danger';
    var body = document.createElement('div');
    body.className = 'gx-alert__body';
    body.textContent = message;
    alert.appendChild(body);
    statusEl.appendChild(alert);
  }

  function clearStatus() {
    while (statusEl.firstChild) statusEl.removeChild(statusEl.firstChild);
  }

  function value(id) { return document.getElementById(id).value; }

  form.addEventListener('submit', function (event) {
    event.preventDefault();
    clearStatus();
    var payload = {
      smtpHost: value('smtpHost'),
      smtpPort: parseInt(value('smtpPort'), 10) || 587,
      smtpUsername: value('smtpUsername'),
      smtpPassword: value('smtpPassword'),
      smtpTls: document.getElementById('smtpTls').checked,
      allowedDomain: value('allowedDomain')
    };

    saveBtn.disabled = true;
    GX.fetch('/config/email', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    }).then(function (res) { return res.json(); })
      .then(function (data) {
        if (data.success) {
          document.getElementById('smtpPassword').value = '';
          GX.toast(GX.t('emailConfig.saved', 'Configuration saved successfully.'), 'success');
        } else {
          showError(GX.t('emailConfig.error', 'Error: {0}', [data.error || GX.t('emailConfig.error.unknown', 'Unknown error')]));
        }
      })
      .catch(function (err) {
        showError(GX.t('emailConfig.requestFailed', 'Request failed: {0}', [err && err.message ? err.message : String(err)]));
      })
      .then(function () { saveBtn.disabled = false; });
  });
})();
