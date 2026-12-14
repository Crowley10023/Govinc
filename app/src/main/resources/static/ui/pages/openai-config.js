/*
 * openai-config.js - provider management, general settings and connection test of /config/openai.
 * Endpoints (unchanged): GET/PUT/DELETE /config/openai/provider/{id}, POST /config/openai/provider/create,
 * POST /config/openai/provider/{id}/activate, POST /config/openai (JSON). CSRF is added by GX.fetch.
 * Secrets (API keys) only live in password inputs; they are never logged or written into the DOM as text.
 * The server never returns stored keys (GET provider -> apiKeySet / secretSettingsSet); a blank key means "unchanged".
 */
(function () {
  'use strict';

  var BASE = '/config/openai';
  var KNOWN_KEYS = ['apiKey', 'model', 'baseUrl', 'supportsWebSearch'];
  var SECRET_NAME = /key|secret|token|password/i;

  // Provider families and the id suffixes of their fields inside a dialog (prefix 'create' / 'edit').
  // web / webRow: the "Supports web search" checkbox (CR-008); only the types in WEB_SEARCH_TYPES have a web search adapter.
  var FAMILIES = {
    openai: { section: 'OpenAISettings', key: 'OpenAIKey', model: 'OpenAIModel', url: 'OpenAIUrl', web: 'OpenAIWebSearch', webRow: 'OpenAIWebSearchRow', label: 'OpenAI' },
    ollama: { section: 'OllamaSettings', model: 'OllamaModel', url: 'OllamaUrl', label: 'Ollama' },
    anthropic: { section: 'AnthropicSettings', key: 'AnthropicKey', model: 'AnthropicModel', web: 'AnthropicWebSearch', label: 'Anthropic' }
  };
  var WEB_SEARCH_TYPES = ['openai', 'anthropic'];

  var editProviderId = null;
  var editProviderActive = false;
  var editSecretsSet = [];

  function $(id) { return document.getElementById(id); }

  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  function familyOf(type) {
    if (type === 'openai' || type === 'openai-custom') return 'openai';
    if (type === 'ollama' || type === 'anthropic') return type;
    return null;
  }

  function reloadSoon() {
    window.setTimeout(function () { window.location.href = BASE; }, 1200);
  }

  /** JSON request; resolves with the response body when success=true, rejects with an Error carrying the server message. */
  function request(method, url, body, failKey, failFallback) {
    var options = { method: method, headers: { 'Content-Type': 'application/json' } };
    if (body !== undefined) options.body = JSON.stringify(body);
    return GX.fetch(url, options).then(function (response) {
      return response.json().catch(function () { return {}; }).then(function (data) {
        if (!response.ok || !data.success) {
          throw new Error(data && data.error ? data.error : t(failKey, failFallback));
        }
        return data;
      });
    });
  }

  function errorText(err) {
    return t('openaiConfig.error.generic', 'Error: {0}', [err && err.message ? err.message : '']);
  }

  /* ------------------------------------------------------------ dialogs */
  function showError(prefix, message) {
    var box = $(prefix + 'Error');
    $(prefix + 'ErrorText').textContent = message;
    box.hidden = false;
    box.scrollIntoView({ block: 'nearest' });
  }

  function clearError(prefix) {
    $(prefix + 'Error').hidden = true;
    $(prefix + 'ErrorText').textContent = '';
  }

  function showSections(prefix, family) {
    Object.keys(FAMILIES).forEach(function (name) {
      $(prefix + FAMILIES[name].section).hidden = name !== family;
    });
  }

  /** The OpenAI section is shared with OpenAI-compatible endpoints, which have no web search tool: the checkbox is only for type "openai". */
  function showWebSearchRow(prefix, type) {
    var row = $(prefix + FAMILIES.openai.webRow);
    row.hidden = type !== 'openai';
    $(prefix + FAMILIES.openai.web).disabled = type !== 'openai';
  }

  function value(prefix, suffix) { return $(prefix + suffix).value.trim(); }

  /** Collects and validates the provider specific settings of a dialog; throws an Error with a readable message.
   *  keepSecrets lists secret settings that already have a stored value: a blank input then means "unchanged". */
  function collectSettings(prefix, type, keepSecrets) {
    var name = familyOf(type);
    var settings = {};
    if (!name) return settings;
    var f = FAMILIES[name];
    if (f.key) {
      var apiKey = value(prefix, f.key);
      if (apiKey) {
        settings.apiKey = apiKey;
      } else if (!keepSecrets || keepSecrets.indexOf('apiKey') === -1) {
        throw new Error(t('openaiConfig.error.apiKeyRequired', '{0} API key is required', [f.label]));
      }
    }
    var model = value(prefix, f.model);
    if (!model) throw new Error(t('openaiConfig.error.modelRequired', '{0} model is required', [f.label]));
    settings.model = model;
    if (f.url) {
      var baseUrl = value(prefix, f.url);
      if (baseUrl) settings.baseUrl = baseUrl;
    }
    // "Supports web search" (default off): written explicitly so that switching it off sticks
    if (f.web && WEB_SEARCH_TYPES.indexOf(type) !== -1) {
      settings.supportsWebSearch = $(prefix + f.web).checked ? 'true' : 'false';
    }
    return settings;
  }

  function setBusy(button, busy) {
    button.disabled = busy;
    if (busy) button.setAttribute('aria-busy', 'true'); else button.removeAttribute('aria-busy');
  }

  /* -------------------------------------------------------------- create */
  var createDialog = $('createProviderModal');
  var createForm = $('createProviderForm');

  function openCreate() {
    createForm.reset();
    clearError('create');
    showSections('create', null);
    showWebSearchRow('create', null);
    createDialog.showModal();
    $('providerName').focus();
  }

  $('providerName').addEventListener('change', function () {
    showSections('create', familyOf(this.value));
    showWebSearchRow('create', this.value);
  });

  createForm.addEventListener('submit', function (event) {
    event.preventDefault();
    clearError('create');
    var name = $('providerName').value.trim();
    var displayName = $('providerDisplayName').value.trim();
    var provider;
    if (!name || !displayName) {
      showError('create', t('openaiConfig.error.typeAndNameRequired', 'Provider type and display name are required'));
      return;
    }
    try {
      provider = {
        name: name,
        displayName: displayName,
        description: $('providerDescription').value.trim(),
        active: false,
        settings: collectSettings('create', name)
      };
    } catch (err) {
      showError('create', err.message);
      return;
    }
    var button = $('createSubmitBtn');
    setBusy(button, true);
    request('POST', BASE + '/provider/create', provider, 'openaiConfig.error.createFailed', 'Failed to create provider')
      .then(function () {
        createDialog.close();
        createForm.reset();
        GX.toast(t('openaiConfig.toast.created', 'Provider created successfully.'), 'success');
        reloadSoon();
      })
      .catch(function (err) {
        setBusy(button, false);
        showError('create', errorText(err));
      });
  });

  /* ---------------------------------------------------------------- edit */
  var editDialog = $('editProviderModal');
  var editForm = $('editProviderForm');
  var settingsContainer = $('editSettingsContainer');

  function addSettingRow(key, val, secretSet) {
    var row = document.createElement('div');
    row.className = 'gx-toolbar__row';
    row.setAttribute('data-setting-row', '');

    var keyField = document.createElement('div');
    keyField.className = 'gx-field';
    var keyInput = document.createElement('input');
    keyInput.type = 'text';
    keyInput.className = 'gx-input';
    keyInput.autocomplete = 'off';
    keyInput.setAttribute('data-setting-key', '');
    keyInput.setAttribute('aria-label', t('openaiConfig.custom.key', 'Setting key'));
    keyInput.placeholder = t('openaiConfig.custom.key.placeholder', 'Key (e.g., apiKey, model)');
    keyInput.value = key || '';
    keyField.appendChild(keyInput);

    var valField = document.createElement('div');
    valField.className = 'gx-field';
    var valInput = document.createElement('input');
    valInput.type = SECRET_NAME.test(key || '') ? 'password' : 'text';
    valInput.className = 'gx-input';
    valInput.autocomplete = 'off';
    valInput.setAttribute('data-setting-value', '');
    valInput.setAttribute('aria-label', t('openaiConfig.custom.value', 'Setting value'));
    valInput.placeholder = t('openaiConfig.custom.value.placeholder', 'Value');
    valInput.value = val == null ? '' : val;
    if (secretSet) valInput.placeholder = t('secrets.unchanged', '•••••• (unchanged)');
    valField.appendChild(valInput);

    var remove = document.createElement('button');
    remove.type = 'button';
    remove.className = 'gx-btn gx-btn--danger-ghost gx-btn--sm';
    remove.textContent = t('openaiConfig.custom.remove', 'Remove');
    remove.addEventListener('click', function () {
      row.parentNode.removeChild(row);
      $('addSettingBtn').focus();
    });

    row.appendChild(keyField);
    row.appendChild(valField);
    row.appendChild(remove);
    settingsContainer.appendChild(row);
    return keyInput;
  }

  function fillEdit(provider) {
    var settings = provider.settings || {};
    var name = provider.name || '';
    var family = familyOf(name);

    $('editProviderDisplayName').value = provider.displayName || '';
    $('editProviderDescription').value = provider.description || '';
    $('editProviderType').value = name;
    showSections('edit', family);
    showWebSearchRow('edit', name);
    settingsContainer.textContent = '';

    // Reset all typed fields first so values of another provider never linger.
    Object.keys(FAMILIES).forEach(function (n) {
      ['key', 'model', 'url'].forEach(function (part) {
        if (FAMILIES[n][part]) $('edit' + FAMILIES[n][part]).value = '';
      });
      if (FAMILIES[n].key) resetKeyField($('edit' + FAMILIES[n].key));
      if (FAMILIES[n].web) $('edit' + FAMILIES[n].web).checked = false;
    });
    editSecretsSet = Array.isArray(provider.secretSettingsSet) ? provider.secretSettingsSet.slice() : [];
    if (family) {
      var f = FAMILIES[family];
      if (f.key && editSecretsSet.indexOf('apiKey') !== -1) {
        // The server never returns the key: show a placeholder, only a newly typed key is sent.
        var keyInput = $('edit' + f.key);
        keyInput.placeholder = t('secrets.unchanged', '•••••• (unchanged)');
        keyInput.required = false;
        keyInput.setAttribute('aria-required', 'false');
      }
      $('edit' + f.model).value = settings.model || '';
      if (f.url) $('edit' + f.url).value = settings.baseUrl || '';
      if (f.web) $('edit' + f.web).checked = String(settings.supportsWebSearch).toLowerCase() === 'true';
    }
    Object.keys(settings).forEach(function (key) {
      if (KNOWN_KEYS.indexOf(key) === -1) addSettingRow(key, settings[key]);
    });
    editSecretsSet.forEach(function (key) {
      if (KNOWN_KEYS.indexOf(key) === -1) addSettingRow(key, '', true);
    });
  }

  /** Restores the template placeholder of an API key input (changed while a stored key exists). */
  function resetKeyField(input) {
    if (!input.hasAttribute('data-placeholder')) input.setAttribute('data-placeholder', input.placeholder);
    input.placeholder = input.getAttribute('data-placeholder');
    input.setAttribute('aria-required', 'true');
  }

  function openEdit(id) {
    request('GET', BASE + '/provider/' + encodeURIComponent(id), undefined, 'openaiConfig.error.loadFailed', 'Failed to load provider')
      .then(function (data) {
        editProviderId = id;
        editProviderActive = !!data.provider.active;
        clearError('edit');
        fillEdit(data.provider);
        editDialog.showModal();
        $('editProviderDisplayName').focus();
      })
      .catch(function (err) {
        GX.toast(t('openaiConfig.error.loading', 'Error loading provider: {0}', [err.message]), 'danger');
      });
  }

  $('addSettingBtn').addEventListener('click', function () {
    addSettingRow('', '').focus();
  });

  editForm.addEventListener('submit', function (event) {
    event.preventDefault();
    if (!editProviderId) return;
    clearError('edit');
    var displayName = $('editProviderDisplayName').value.trim();
    var provider;
    if (!displayName) {
      showError('edit', t('openaiConfig.error.nameRequired', 'Display name is required'));
      return;
    }
    try {
      var settings = collectSettings('edit', $('editProviderType').value, editSecretsSet);
      Array.prototype.forEach.call(settingsContainer.querySelectorAll('[data-setting-row]'), function (row) {
        var key = row.querySelector('[data-setting-key]').value.trim();
        var val = row.querySelector('[data-setting-value]').value.trim();
        // Blank secret values mean "unchanged" and are not sent.
        if (key && !(val === '' && SECRET_NAME.test(key) && editSecretsSet.indexOf(key) !== -1)) settings[key] = val;
      });
      provider = {
        displayName: displayName,
        description: $('editProviderDescription').value.trim(),
        active: editProviderActive,
        settings: settings
      };
    } catch (err) {
      showError('edit', err.message);
      return;
    }
    var button = $('editSubmitBtn');
    setBusy(button, true);
    request('PUT', BASE + '/provider/' + encodeURIComponent(editProviderId), provider, 'openaiConfig.error.updateFailed', 'Failed to update provider')
      .then(function () {
        editDialog.close();
        GX.toast(t('openaiConfig.toast.updated', 'Provider updated successfully.'), 'success');
        reloadSoon();
      })
      .catch(function (err) {
        setBusy(button, false);
        showError('edit', errorText(err));
      });
  });

  editDialog.addEventListener('close', function () {
    editProviderId = null;
    editProviderActive = false;
    editSecretsSet = [];
    settingsContainer.textContent = '';
    // Do not keep secrets in hidden inputs once the dialog is closed.
    Object.keys(FAMILIES).forEach(function (n) {
      if (FAMILIES[n].key) {
        $('edit' + FAMILIES[n].key).value = '';
        resetKeyField($('edit' + FAMILIES[n].key));
      }
    });
    setBusy($('editSubmitBtn'), false);
  });

  createDialog.addEventListener('close', function () {
    setBusy($('createSubmitBtn'), false);
  });

  /* -------------------------------------------------- delete / activate */
  function deleteProvider(id, name) {
    request('GET', BASE + '/provider/' + encodeURIComponent(id), undefined, 'openaiConfig.error.loadFailed', 'Failed to load provider')
      .then(function (data) {
        if (data.provider.active) {
          GX.toast(t('openaiConfig.error.deleteActive',
            'An active provider cannot be deleted. Select another provider as active first.'), 'danger');
          return null;
        }
        return GX.confirm({
          title: t('openaiConfig.delete.title', 'Delete provider?'),
          message: t('openaiConfig.delete.text', 'Are you sure you want to delete the provider "{0}"? This action cannot be undone.', [name]),
          confirmLabel: t('openaiConfig.delete.confirm', 'Delete'),
          danger: true
        }).then(function (yes) {
          if (!yes) return null;
          return request('DELETE', BASE + '/provider/' + encodeURIComponent(id), undefined, 'openaiConfig.error.deleteFailed', 'Failed to delete provider')
            .then(function () {
              GX.toast(t('openaiConfig.toast.deleted', 'Provider deleted successfully.'), 'success');
              reloadSoon();
            });
        });
      })
      .catch(function (err) { GX.toast(errorText(err), 'danger'); });
  }

  function activateProvider(id) {
    request('POST', BASE + '/provider/' + encodeURIComponent(id) + '/activate', undefined, 'openaiConfig.error.activateFailed', 'Failed to activate provider')
      .then(function () {
        GX.toast(t('openaiConfig.toast.activated', 'Provider activated successfully.'), 'success');
        reloadSoon();
      })
      .catch(function (err) { GX.toast(errorText(err), 'danger'); });
  }

  /* ------------------------------------------------------------ wiring */
  document.addEventListener('click', function (event) {
    var target = event.target.closest ? event.target.closest('button') : null;
    if (!target) return;
    if (target.hasAttribute('data-gx-create-provider')) { openCreate(); return; }
    var id = target.getAttribute('data-provider-id');
    if (!id) return;
    if (target.hasAttribute('data-gx-edit')) openEdit(id);
    else if (target.hasAttribute('data-gx-activate')) activateProvider(id);
    else if (target.hasAttribute('data-gx-delete')) deleteProvider(id, target.getAttribute('data-provider-name') || '');
  });

  $('generalSettingsForm').addEventListener('submit', function (event) {
    event.preventDefault();
    var button = $('saveGeneralBtn');
    setBusy(button, true);
    request('POST', BASE, {
      activeProviderId: $('activeProviderSelect').value
    }, 'openaiConfig.error.saveFailed', 'Failed to save settings')
      .then(function () {
        GX.toast(t('openaiConfig.toast.generalSaved', 'General settings saved successfully.'), 'success');
        reloadSoon();
      })
      .catch(function (err) {
        setBusy(button, false);
        GX.toast(errorText(err), 'danger');
      });
  });

  $('testForm').addEventListener('submit', function () {
    var button = $('testSubmitBtn');
    // Disable after the browser collected the form data so the request is sent only once.
    window.setTimeout(function () {
      setBusy(button, true);
      button.querySelector('span').textContent = t('openaiConfig.test.sending', 'Sending…');
    }, 0);
  });

  var result = $('testResult');
  if (result) result.scrollIntoView({ block: 'nearest' });
})();
