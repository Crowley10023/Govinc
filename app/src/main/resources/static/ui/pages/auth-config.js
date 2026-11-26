/*
 * auth-config.js - provider status, health checks, configure/remove flow for /admin/auth-config.
 * Endpoints: GET /admin/auth-config/status, POST /admin/auth-config/{keycloak|azure},
 * DELETE /admin/auth-config/provider/{id}, POST /admin/auth-config/health-check.
 * Secrets are only ever sent from the password inputs; they are never read back, logged or rendered.
 */
(function () {
  'use strict';

  var REFRESH_MS = 30000;
  var messageArea = document.getElementById('message-area');
  var messageTimer = null;
  var refreshTimer = null;
  var healthRunning = false;

  /* Server texts (messages, health details) are always rendered with textContent. */
  function showMessage(message, type, permanent) {
    if (messageTimer) { clearTimeout(messageTimer); messageTimer = null; }
    messageArea.textContent = '';
    var alert = document.createElement('div');
    alert.className = 'gx-alert gx-alert--' + type;
    var body = document.createElement('div');
    body.className = 'gx-alert__body';
    body.textContent = message;
    alert.appendChild(body);
    messageArea.appendChild(alert);
    if (!permanent) {
      messageTimer = setTimeout(clearMessage, 8000);
    }
  }

  function clearMessage() {
    messageArea.textContent = '';
  }

  function errorText(key, fallback, providerName, error) {
    return GX.t(key, fallback, [providerName, error && error.message ? error.message : String(error)]);
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function json(response) { return response.json(); }

  /* --------------------------------------------------------------- Status */
  function refreshStatus() {
    GX.fetch('/admin/auth-config/status')
      .then(json)
      .then(updateStatusDisplay)
      .catch(function (error) {
        showMessage(GX.t('authConfig.status.refreshFailed', 'Failed to refresh status: {0}', [error.message]), 'danger');
      });
  }

  function updateStatusDisplay(data) {
    var providers = data.providers || {};

    Object.keys(providers).forEach(function (providerId) {
      var info = providers[providerId];
      var statusElement = document.getElementById(providerId + '-status');
      if (statusElement) {
        var tone = 'neutral';
        var text = GX.t('authConfig.status.notConfigured', 'Not configured');
        if (info.configured && info.healthy) {
          tone = 'success';
          text = GX.t('authConfig.status.healthy', 'Healthy');
        } else if (info.configured) {
          tone = 'danger';
          text = GX.t('authConfig.status.unhealthy', 'Unhealthy');
        }
        statusElement.className = 'gx-badge gx-badge--' + tone;
        statusElement.textContent = text;
        updateHealthDetails(providerId, info);
      }
      fillProviderForm(providerId, info);
    });

    renderOverview(data, providers);
  }

  function renderOverview(data, providers) {
    var overview = document.getElementById('status-overview');
    var all = Object.keys(providers).map(function (id) { return providers[id]; });
    var configured = all.filter(function (p) { return p.configured; }).length;
    var healthy = all.filter(function (p) { return p.configured && p.healthy; }).length;

    var tone = 'success';
    var message = GX.t('authConfig.overview.ok', 'All systems operational');
    if (healthy < configured) {
      tone = 'warning';
      message = GX.t('authConfig.overview.issues', 'Some providers have issues');
    }
    if (configured === 0) {
      tone = 'info';
      message = GX.t('authConfig.overview.formOnly', 'Only form authentication available');
    }

    overview.textContent = '';
    var alert = el('div', 'gx-alert gx-alert--' + tone);
    var body = el('div', 'gx-alert__body');
    body.appendChild(el('strong', null, GX.t('authConfig.overview.systemStatus', 'System status:')));
    body.appendChild(document.createTextNode(' ' + message));
    alert.appendChild(body);
    overview.appendChild(alert);

    var list = el('dl', 'gx-dl');
    [
      [GX.t('authConfig.overview.total', 'Total providers'), all.length],
      [GX.t('authConfig.overview.configured', 'Configured'), configured],
      [GX.t('authConfig.overview.healthy', 'Healthy'), healthy],
      [GX.t('authConfig.overview.oauth2', 'OAuth2 available'), data.hasOAuth2 ? GX.t('authConfig.yes', 'Yes') : GX.t('authConfig.no', 'No')]
    ].forEach(function (row) {
      list.appendChild(el('dt', null, row[0]));
      list.appendChild(el('dd', null, String(row[1])));
    });
    overview.appendChild(list);
  }

  function updateHealthDetails(providerId, info) {
    var details = document.getElementById(providerId + '-health-details');
    if (!details) return;

    details.textContent = '';
    var body = el('div', 'gx-alert__body');

    if (info.healthCheck) {
      details.className = 'gx-alert gx-alert--' + (info.healthy ? 'success' : 'danger');
      body.appendChild(el('strong', null, GX.t('authConfig.health.title', 'Health check details')));
      var list = el('dl', 'gx-dl');
      var rows = [
        [GX.t('authConfig.health.status', 'Status'), info.healthCheck.errorCode],
        [GX.t('authConfig.health.message', 'Message'), info.healthCheck.message],
        [GX.t('authConfig.health.details', 'Details'), info.healthCheck.details],
        [GX.t('authConfig.health.lastCheck', 'Last check'), info.healthCheck.timestamp],
        [GX.t('authConfig.field.clientId', 'Client ID'), info.clientId],
        [GX.t('authConfig.field.redirectUriShort', 'Redirect URI'), info.redirectUri],
        [GX.t('authConfig.field.issuerUri', 'Issuer URI'), info.issuerUri],
        [GX.t('authConfig.field.tenantId', 'Tenant ID'), info.tenantId]
      ];
      rows.forEach(function (row) {
        if (row[1] == null || row[1] === '') return;
        list.appendChild(el('dt', null, row[0]));
        list.appendChild(el('dd', null, String(row[1])));
      });
      body.appendChild(list);
    } else {
      details.className = 'gx-alert';
      body.appendChild(el('span', null, GX.t('authConfig.health.none', 'No health check data available')));
    }
    details.appendChild(body);
  }

  /* Pre-fill the non-secret values; fields the user is editing are left alone.
     Client ID (masked by the server) and client secret are never pre-filled: a placeholder shows that a value is
     stored and a blank submission keeps it. */
  function fillProviderForm(providerId, info) {
    var fields = {
      keycloak: { issuerUri: 'keycloak-issuer-uri', redirectUri: 'keycloak-redirect-uri' },
      azure: { tenantId: 'azure-tenant-id', redirectUri: 'azure-redirect-uri' }
    }[providerId];
    if (!fields) return;
    if (info.configured) {
      Object.keys(fields).forEach(function (name) {
        var input = document.getElementById(fields[name]);
        if (input && info[name] && !input.hasAttribute('data-dirty')) input.value = info[name];
      });
    }
    markStoredSecret(providerId + '-client-id', info.configured,
      GX.t('secrets.unchangedValue', '{0} (unchanged)', [info.clientId || '******']));
    markStoredSecret(providerId + '-client-secret', info.configured, GX.t('secrets.unchanged', '•••••• (unchanged)'));
  }

  function markStoredSecret(inputId, stored, placeholder) {
    var input = document.getElementById(inputId);
    if (!input) return;
    if (!input.hasAttribute('data-placeholder')) input.setAttribute('data-placeholder', input.placeholder);
    input.placeholder = stored ? placeholder : input.getAttribute('data-placeholder');
    input.required = !stored;
  }

  Array.prototype.forEach.call(document.querySelectorAll('.gx-form input'), function (input) {
    input.addEventListener('input', function () { input.setAttribute('data-dirty', ''); });
  });

  /* ------------------------------------------------------ Configure form */
  function configure(form) {
    var providerId = form.getAttribute('data-provider');
    var providerName = form.getAttribute('data-provider-name') || providerId;
    var submitBtn = form.querySelector('button[type="submit"]');
    var originalText = submitBtn.textContent;
    submitBtn.textContent = GX.t('authConfig.configure.busy', 'Configuring…');
    submitBtn.disabled = true;

    GX.fetch('/admin/auth-config/' + providerId, {
      method: 'POST',
      body: new FormData(form)
    })
      .then(json)
      .then(function (data) {
        if (data.status === 'success') {
          showMessage(data.message, 'success');
          setTimeout(refreshStatus, 1000);
        } else {
          showMessage(data.message, 'danger');
        }
      })
      .catch(function (error) {
        showMessage(errorText('authConfig.configure.failed', 'Failed to configure {0}: {1}', providerName, error), 'danger');
      })
      .then(function () {
        submitBtn.textContent = originalText;
        submitBtn.disabled = false;
      });
  }

  Array.prototype.forEach.call(document.querySelectorAll('form[data-provider]'), function (form) {
    form.addEventListener('submit', function (event) {
      event.preventDefault();
      configure(form);
    });
  });

  /* ------------------------------------------------------------- Remove */
  function removeProvider(providerId, providerName) {
    GX.confirm({
      title: GX.t('authConfig.remove.title', 'Remove provider?'),
      message: GX.t('authConfig.remove.text', 'Are you sure you want to remove the {0} provider?', [providerName]),
      confirmLabel: GX.t('authConfig.remove.confirm', 'Remove'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      GX.fetch('/admin/auth-config/provider/' + encodeURIComponent(providerId), { method: 'DELETE' })
        .then(json)
        .then(function (data) {
          if (data.status === 'success') {
            showMessage(data.message, 'success');
            refreshStatus();
          } else {
            showMessage(data.message, 'danger');
          }
        })
        .catch(function (error) {
          showMessage(GX.t('authConfig.remove.failed', 'Failed to remove provider: {0}', [error.message]), 'danger');
        });
    });
  }

  document.addEventListener('click', function (event) {
    var remove = event.target.closest && event.target.closest('[data-remove-provider]');
    if (remove) {
      var providerId = remove.getAttribute('data-remove-provider');
      var form = document.getElementById(providerId + '-form');
      removeProvider(providerId, form ? form.getAttribute('data-provider-name') : providerId);
      return;
    }

    var toggle = event.target.closest && event.target.closest('[data-health-toggle]');
    if (toggle) {
      var details = document.getElementById(toggle.getAttribute('data-health-toggle') + '-health-details');
      details.hidden = !details.hidden;
      toggle.setAttribute('aria-expanded', details.hidden ? 'false' : 'true');
      return;
    }

    if (event.target.closest && event.target.closest('[data-health-check]')) performHealthCheck();
  });

  document.getElementById('refreshStatusBtn').addEventListener('click', refreshStatus);

  /* -------------------------------------------------------- Health check */
  function setHealthButtons(running) {
    Array.prototype.forEach.call(document.querySelectorAll('[data-health-check]'), function (btn) {
      var label = btn.querySelector('[data-health-label]');
      var isAll = btn.getAttribute('data-health-check') === 'all';
      btn.disabled = running;
      if (!label) return;
      if (running) {
        label.textContent = isAll ? GX.t('authConfig.health.checkingAll', 'Checking all…') : GX.t('authConfig.health.checking', 'Checking…');
      } else {
        label.textContent = isAll ? GX.t('authConfig.action.testAll', 'Test all connections') : GX.t('authConfig.action.testConnection', 'Test connection');
      }
    });
  }

  // The server only supports a full health check, so a single-provider test runs the same check.
  function performHealthCheck() {
    if (healthRunning) return;
    healthRunning = true;
    showMessage(GX.t('authConfig.health.running', 'Performing comprehensive health check…'), 'info', true);
    setHealthButtons(true);

    GX.fetch('/admin/auth-config/health-check', { method: 'POST' })
      .then(json)
      .then(function (data) {
        if (data.status === 'success') {
          var results = data.results || {};
          var total = Object.keys(results).length;
          var healthy = Object.keys(results).filter(function (id) { return results[id].healthy; }).length;
          showMessage(GX.t('authConfig.health.completed', 'Health check completed. {0}/{1} providers healthy.', [healthy, total]),
            healthy === total ? 'success' : 'warning');
          refreshStatus();
        } else {
          showMessage(GX.t('authConfig.health.failed', 'Health check failed: {0}', [data.message]), 'danger');
        }
      })
      .catch(function (error) {
        showMessage(GX.t('authConfig.health.requestFailed', 'Failed to perform health check: {0}', [error.message]), 'danger');
      })
      .then(function () {
        healthRunning = false;
        setHealthButtons(false);
      });
  }

  /* --------------------------------------------------------- Auto refresh */
  function startAutoRefresh() {
    stopAutoRefresh();
    refreshTimer = setInterval(refreshStatus, REFRESH_MS);
  }

  function stopAutoRefresh() {
    if (refreshTimer) { clearInterval(refreshTimer); refreshTimer = null; }
  }

  document.addEventListener('visibilitychange', function () {
    if (document.hidden) {
      stopAutoRefresh();
    } else {
      refreshStatus();
      startAutoRefresh();
    }
  });

  refreshStatus();
  startAutoRefresh();
})();
