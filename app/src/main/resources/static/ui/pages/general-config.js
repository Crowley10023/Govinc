/*
 * general-config.js - validation and save of the global settings on /config/general.
 * Endpoint (unchanged): POST /config/general with JSON {sessionTimeoutMinutes, assessmentUrlLifetimeDays, defaultLanguage}; CSRF via GX.fetch.
 */
(function () {
  'use strict';

  var form = document.getElementById('generalConfigForm');
  var timeoutInput = document.getElementById('sessionTimeoutMinutes');
  var lifetimeInput = document.getElementById('assessmentUrlLifetimeDays');
  var languageSelect = document.getElementById('defaultLanguage');
  var saveButton = document.getElementById('saveGeneralConfigBtn');

  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  function setError(input, errorId, message) {
    var box = document.getElementById(errorId);
    box.textContent = message || '';
    box.hidden = !message;
    if (message) input.setAttribute('aria-invalid', 'true'); else input.removeAttribute('aria-invalid');
  }

  function inRange(value, min, max) {
    return !isNaN(value) && value >= min && value <= max;
  }

  form.addEventListener('submit', function (event) {
    event.preventDefault();

    var minutes = parseInt(timeoutInput.value, 10);
    var lifetime = parseInt(lifetimeInput.value, 10);
    var timeoutOk = inRange(minutes, 1, 1440);
    var lifetimeOk = inRange(lifetime, 1, 3650);

    setError(timeoutInput, 'timeoutError', timeoutOk ? '' : t('generalConfig.error.timeoutRange', 'Please enter a value between 1 and 1440.'));
    setError(lifetimeInput, 'urlLifetimeError', lifetimeOk ? '' : t('generalConfig.error.lifetimeRange', 'Please enter a URL lifetime between 1 and 3650 days.'));
    if (!timeoutOk) { timeoutInput.focus(); return; }
    if (!lifetimeOk) { lifetimeInput.focus(); return; }

    saveButton.disabled = true;
    GX.fetch('/config/general', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ sessionTimeoutMinutes: minutes, assessmentUrlLifetimeDays: lifetime, defaultLanguage: languageSelect.value })
    })
      .then(function (response) { return response.json(); })
      .then(function (data) {
        if (!data.success) throw new Error(data.error || t('generalConfig.error.unknown', 'Unknown error'));
        if (data.defaultLanguage) languageSelect.value = data.defaultLanguage;
        document.getElementById('timeoutCurrent').textContent =
          t('generalConfig.timeout.current', 'Currently active: {0} minutes.', [data.sessionTimeoutMinutes]);
        GX.toast(t('generalConfig.toast.saved', 'Configuration saved. New timeout: {0} minutes.', [data.sessionTimeoutMinutes]), 'success');
      })
      .catch(function (err) {
        GX.toast(t('generalConfig.error.failed', 'Request failed: {0}', [err && err.message ? err.message : '']), 'danger');
      })
      .then(function () { saveButton.disabled = false; });
  });
})();
