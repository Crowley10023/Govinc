/*
 * assessment-urls.js - catalog filter, copy-to-clipboard and password management dialog
 * for the direct assessment URL list. Sorting and delete/prolong confirmation come from gx-ui.js.
 */
(function () {
  'use strict';

  var table = document.getElementById('urlsTable');
  var t = (window.GX && window.GX.t) || function (key, fallback, params) {
    return (params || []).reduce(function (text, p, i) { return text.replace('{' + i + '}', p); }, fallback);
  };
  var collator = new Intl.Collator(document.documentElement.lang || undefined, { sensitivity: 'base' });
  function $(id) { return document.getElementById(id); }
  function toast(message, type) { if (window.GX && window.GX.toast) window.GX.toast(message, type); }

  /* ------------------------------------------------------------ Catalog filter */
  if (table) {
    var tbody = table.tBodies[0];
    var rows = Array.prototype.slice.call(tbody.rows);
    var select = $('catalogFilter');
    var tableWrap = table.parentNode;
    var noMatch = $('gxNoMatch');
    var count = $('gxResultCount');
    var STORAGE_KEY = 'gx.assessmentUrls.catalog.v1';

    var catalogs = {};
    rows.forEach(function (row) {
      var id = row.getAttribute('data-catalog-id') || '';
      if (id && !catalogs[id]) catalogs[id] = row.getAttribute('data-catalog-name') || t('assessmentUrls.catalog.unknown', '(unknown)');
    });
    Object.keys(catalogs).sort(function (a, b) { return collator.compare(catalogs[a], catalogs[b]); }).forEach(function (id) {
      var option = document.createElement('option');
      option.value = id;
      option.textContent = catalogs[id];
      select.appendChild(option);
    });

    var applyFilter = function (persist) {
      var selected = select.value;
      var visible = 0;
      rows.forEach(function (row) {
        var show = !selected || row.getAttribute('data-catalog-id') === selected;
        row.hidden = !show;
        if (show) visible++;
      });
      tableWrap.hidden = visible === 0;
      noMatch.hidden = visible !== 0;
      count.textContent = t('assessmentUrls.resultCount', '{0} of {1}', [visible, rows.length]);
      if (persist) { try { localStorage.setItem(STORAGE_KEY, selected); } catch (e) { /* storage unavailable */ } }
    };

    try {
      select.value = localStorage.getItem(STORAGE_KEY) || '';
      if (select.value !== (localStorage.getItem(STORAGE_KEY) || '')) select.value = '';
    } catch (e) { select.value = ''; }
    select.addEventListener('change', function () { applyFilter(true); });
    var resetAll = function () { select.value = ''; applyFilter(true); };
    $('gxFilterReset').addEventListener('click', resetAll);
    Array.prototype.forEach.call(document.querySelectorAll('[data-gx-filter-reset]'), function (b) { b.addEventListener('click', resetAll); });
    applyFilter(false);
  }

  /* ------------------------------------------------------------------ Clipboard */
  function copyText(text) {
    function fallback() {
      return new Promise(function (resolve) {
        var area = document.createElement('textarea');
        area.value = text;
        area.setAttribute('readonly', '');
        area.className = 'gx-sr-only';
        document.body.appendChild(area);
        area.select();
        var ok = false;
        try { ok = document.execCommand('copy'); } catch (e) { ok = false; }
        document.body.removeChild(area);
        resolve(ok);
      });
    }
    if (navigator.clipboard && window.isSecureContext) {
      return navigator.clipboard.writeText(text).then(function () { return true; }, fallback);
    }
    return fallback();
  }

  document.addEventListener('click', function (event) {
    var button = event.target.closest && event.target.closest('[data-gx-action="copy-url"]');
    if (!button) return;
    var url = button.getAttribute('data-copy-url');
    if (!url) return;
    var copyUrl = new URL(url, window.location.href).href;
    copyText(copyUrl).then(function (ok) {
      if (ok) toast(t('assessmentUrls.copied', 'URL copied to the clipboard.'), 'success');
      else toast(t('assessmentUrls.copyFailed', 'Could not copy the URL automatically. Please copy it manually: {0}', [copyUrl]), 'danger');
    });
  });

  /* ------------------------------------------------------------ Password dialog */
  var dialog = $('passwordModal');
  if (!dialog) return;

  var input = $('passwordInput');
  var toggleBtn = $('togglePasswordBtn');
  var toggleText = $('togglePasswordText');
  var statusEl = $('passwordStatus');
  var strengthBox = $('passwordStrength');
  var strengthBar = $('strengthBar');
  var strengthText = $('strengthText');
  var clearBtn = $('clearPasswordBtn');
  var currentUrlId = null;
  var currentHasPassword = false;

  function setVisible(visible) {
    input.type = visible ? 'text' : 'password';
    toggleBtn.setAttribute('aria-pressed', String(visible));
    toggleText.textContent = visible ? t('assessmentUrls.password.hide', 'Hide') : t('assessmentUrls.password.show', 'Show');
  }

  function updateStrength() {
    var password = input.value;
    strengthBox.hidden = !password;
    if (!password) return;
    var score = 0;
    if (password.length >= 8) score += 20;
    if (password.length >= 12) score += 20;
    if (password.length >= 16) score += 20;
    if (/[a-z]/.test(password)) score += 10;
    if (/[A-Z]/.test(password)) score += 10;
    if (/[0-9]/.test(password)) score += 5;
    if (/[!@#$%^&*]/.test(password)) score += 15;
    strengthBar.style.width = Math.min(score, 100) + '%';
    strengthBar.classList.toggle('is-low', score < 60);
    strengthBar.classList.toggle('is-done', score >= 85);
    if (score < 30) strengthText.textContent = t('assessmentUrls.password.strength.weak', 'Weak');
    else if (score < 60) strengthText.textContent = t('assessmentUrls.password.strength.fair', 'Fair');
    else if (score < 85) strengthText.textContent = t('assessmentUrls.password.strength.good', 'Good');
    else strengthText.textContent = t('assessmentUrls.password.strength.strong', 'Strong');
  }

  function retrieveExistingPassword() {
    var urlId = currentUrlId;
    if (!urlId) return Promise.resolve('');
    return GX.fetch('/assessment-direct/urls/' + encodeURIComponent(urlId) + '/get-password?_t=' + Date.now(), { cache: 'no-store' })
      .then(function (response) {
        if (!response.ok) throw new Error('load');
        return response.json();
      })
      .then(function (data) {
        if (data.password && currentUrlId === urlId) {
          input.value = data.password;
          setVisible(true);
          updateStrength();
        }
        return data.password || '';
      })
      .catch(function () {
        toast(t('assessmentUrls.password.loadFailed', 'Could not retrieve the password.'), 'danger');
        return '';
      });
  }

  function openDialog(button) {
    currentUrlId = button.getAttribute('data-id');
    currentHasPassword = button.getAttribute('data-has-password') === 'true';
    input.value = '';
    setVisible(false);
    statusEl.textContent = currentHasPassword
      ? t('assessmentUrls.password.status.set', 'A password is currently set.')
      : t('assessmentUrls.password.status.none', 'This link is not password protected.');
    clearBtn.hidden = !currentHasPassword;
    strengthBox.hidden = true;
    dialog.showModal();
    input.focus();
    if (currentHasPassword) retrieveExistingPassword();
  }

  function postJson(url, body) {
    var opts = { method: 'POST' };
    if (body) {
      opts.headers = { 'Content-Type': 'application/json' };
      opts.body = JSON.stringify(body);
    }
    return GX.fetch(url, opts).then(function (response) {
      if (!response.ok) throw new Error('http');
      return response.json();
    });
  }

  document.addEventListener('click', function (event) {
    var button = event.target.closest && event.target.closest('[data-gx-action="password"]');
    if (button) openDialog(button);
  });

  dialog.addEventListener('click', function (event) { if (event.target === dialog) dialog.close(); });
  dialog.addEventListener('close', function () { currentUrlId = null; currentHasPassword = false; input.value = ''; });
  $('cancelPasswordBtn').addEventListener('click', function () { dialog.close(); });
  toggleBtn.addEventListener('click', function () { setVisible(input.type === 'password'); });
  input.addEventListener('input', updateStrength);

  $('generatePasswordBtn').addEventListener('click', function () {
    var charset = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#$%^&*';
    var values = new Uint32Array(16);
    (window.crypto || window.msCrypto).getRandomValues(values);
    var password = '';
    for (var i = 0; i < values.length; i++) password += charset.charAt(values[i] % charset.length);
    input.value = password;
    setVisible(true);
    updateStrength();
  });

  $('copyPasswordBtn').addEventListener('click', function () {
    var loaded = input.value ? Promise.resolve(input.value) : (currentHasPassword ? retrieveExistingPassword() : Promise.resolve(''));
    loaded.then(function (password) {
      if (!password) return null;
      return copyText(password).then(function (ok) {
        if (ok) toast(t('assessmentUrls.password.copied', 'Password copied to the clipboard.'), 'success');
        else toast(t('assessmentUrls.password.copyFailed', 'Could not copy the password.'), 'danger');
      });
    });
  });

  $('savePasswordBtn').addEventListener('click', function () {
    if (!currentUrlId) return;
    // An empty field would silently remove the protection on the server: that is what "Remove password" is for
    if (!input.value.trim()) {
      toast(t('assessmentUrls.password.empty', 'Please enter a password, or use "Remove password" to remove the protection.'), 'warning');
      input.focus();
      return;
    }
    postJson('/assessment-direct/urls/' + encodeURIComponent(currentUrlId) + '/set-password', { password: input.value })
      .then(function (data) {
        if (data.status === 'success') window.location.reload();
        else throw new Error('save');
      })
      .catch(function () { toast(t('assessmentUrls.password.saveFailed', 'Could not save the password. Please try again.'), 'danger'); });
  });

  clearBtn.addEventListener('click', function () {
    var urlId = currentUrlId;
    if (!urlId) return;
    GX.confirm({
      title: t('assessmentUrls.password.removeConfirm.title', 'Remove password protection?'),
      message: t('assessmentUrls.password.removeConfirm.message', 'Anyone with the link will be able to open this assessment without a password.'),
      confirmLabel: t('assessmentUrls.password.remove', 'Remove password'),
      danger: true
    }).then(function (yes) {
      if (!yes) return null;
      return postJson('/assessment-direct/urls/' + encodeURIComponent(urlId) + '/clear-password')
        .then(function (data) {
          if (data.status === 'success') window.location.reload();
          else throw new Error('clear');
        })
        .catch(function () { toast(t('assessmentUrls.password.clearFailed', 'Could not remove the password. Please try again.'), 'danger'); });
    });
  });
}());
