/*
 * api-key-management.js - create / revoke / delete API keys on /config/api-keys.
 * The raw key only lives in the readonly field of #newKeyPanel until the panel is dismissed; it is never logged.
 */
(function () {
  'use strict';

  var form = document.getElementById('apiKeyCreateForm');
  var nameInput = document.getElementById('keyName');
  var createBtn = document.getElementById('apiKeyCreateBtn');
  var panel = document.getElementById('newKeyPanel');
  var keyField = document.getElementById('newKeyValue');
  var copyBtn = document.getElementById('copyNewKeyBtn');
  var doneBtn = document.getElementById('newKeyDoneBtn');
  if (!form) return;

  function json(response) {
    return response.json().catch(function () { return {}; });
  }

  function requestFailed() {
    GX.toast(GX.t('apiKeys.requestFailed', 'The request failed. Please try again.'), 'danger');
  }

  form.addEventListener('submit', function (event) {
    event.preventDefault();
    createBtn.disabled = true;
    GX.fetch('/config/api-keys/create', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name: nameInput.value || '' })
    }).then(json).then(function (data) {
      if (data.success && data.apiKey) {
        keyField.value = data.apiKey;
        panel.hidden = false;
        nameInput.value = '';
        keyField.focus();
        keyField.select();
        GX.toast(GX.t('apiKeys.created', 'API key created successfully.'), 'success');
      } else {
        GX.toast(GX.t('apiKeys.createFailed', 'Failed to create the API key.'), 'danger');
      }
    }).catch(requestFailed).then(function () {
      createBtn.disabled = false;
    });
  });

  function fallbackCopy() {
    keyField.focus();
    keyField.select();
    try {
      return document.execCommand('copy');
    } catch (e) {
      return false;
    }
  }

  function copyDone() { GX.toast(GX.t('apiKeys.copied', 'API key copied to clipboard.'), 'success'); }
  function copyFailed() { GX.toast(GX.t('apiKeys.copyFailed', 'Copying failed. Please copy the key manually.'), 'danger'); }

  copyBtn.addEventListener('click', function () {
    var key = keyField.value;
    if (!key) return;
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(key).then(copyDone).catch(function () {
        if (fallbackCopy()) copyDone(); else copyFailed();
      });
    } else if (fallbackCopy()) {
      copyDone();
    } else {
      copyFailed();
    }
  });

  doneBtn.addEventListener('click', function () {
    keyField.value = '';
    window.location.reload();
  });

  function reloadSoon() { window.setTimeout(function () { window.location.reload(); }, 800); }

  function call(method, url, doneMessage, failMessage) {
    GX.fetch(url, { method: method }).then(json).then(function (data) {
      if (data.success) {
        GX.toast(doneMessage, 'success');
        reloadSoon();
      } else {
        GX.toast(failMessage, 'danger');
      }
    }).catch(requestFailed);
  }

  document.addEventListener('click', function (event) {
    var revoke = event.target.closest('[data-gx-key-revoke]');
    var del = event.target.closest('[data-gx-key-delete]');
    var btn = revoke || del;
    if (!btn) return;
    var id = encodeURIComponent(btn.getAttribute('data-id'));
    var name = btn.getAttribute('data-name') || '';

    if (revoke) {
      GX.confirm({
        title: GX.t('apiKeys.revoke.title', 'Revoke API key?'),
        message: GX.t('apiKeys.revoke.text', 'The key "{0}" will stop working immediately. External systems using it lose access.', [name]),
        confirmLabel: GX.t('apiKeys.revoke.confirm', 'Revoke'),
        danger: true
      }).then(function (yes) {
        if (yes) call('POST', '/config/api-keys/' + id + '/revoke',
          GX.t('apiKeys.revoked', 'API key revoked.'), GX.t('apiKeys.revokeFailed', 'Failed to revoke the API key.'));
      });
    } else {
      GX.confirm({
        title: GX.t('apiKeys.delete.title', 'Delete API key?'),
        message: GX.t('apiKeys.delete.text', 'Delete the key "{0}"? This cannot be undone.', [name]),
        confirmLabel: GX.t('apiKeys.delete.confirm', 'Delete'),
        danger: true
      }).then(function (yes) {
        if (yes) call('DELETE', '/config/api-keys/' + id,
          GX.t('apiKeys.deleted', 'API key deleted.'), GX.t('apiKeys.deleteFailed', 'Failed to delete the API key.'));
      });
    }
  });
})();
