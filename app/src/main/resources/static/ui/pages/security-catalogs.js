/*
 * security-catalogs.js - filters, show-more control lists and delete flow for /security-catalog/list.
 * Sorting is handled by gx-ui.js (data-gx-sortable).
 */
(function () {
  'use strict';

  var tbody = document.getElementById('catalogsTbody');
  var dialog = document.getElementById('deleteDialog');
  var t = function (key, fallback, params) { return GX.t(key, fallback, params); };

  /* ------------------------------------------------------------ filters */
  if (tbody) {
    var rows = Array.prototype.slice.call(tbody.rows);
    var inputs = Array.prototype.slice.call(document.querySelectorAll('.col-filter'));
    var count = document.getElementById('gxResultCount');
    var noMatch = document.getElementById('gxNoMatch');
    var wrap = document.getElementById('catalogsTableWrap');

    var cellText = function (row, name) {
      var cell = row.querySelector('[data-cell="' + name + '"]');
      return cell ? GX.normalize(cell.textContent) : '';
    };

    var applyFilters = function () {
      var visible = 0;
      rows.forEach(function (row) {
        var show = inputs.every(function (input) {
          var needle = GX.normalize(input.value);
          return !needle || cellText(row, input.getAttribute('data-col')).indexOf(needle) !== -1;
        });
        row.hidden = !show;
        if (show) visible++;
      });
      wrap.hidden = visible === 0;
      noMatch.hidden = visible !== 0;
      count.textContent = t('securityCatalogs.resultCount', '{0} of {1}', [visible, rows.length]);
    };

    var timer = null;
    inputs.forEach(function (input) {
      input.addEventListener('input', function () {
        clearTimeout(timer);
        timer = setTimeout(applyFilters, 120);
      });
    });
    var reset = document.getElementById('gxFilterReset');
    if (reset) {
      reset.addEventListener('click', function () {
        inputs.forEach(function (input) { input.value = ''; });
        applyFilters();
      });
    }
    applyFilters();
  }

  /* ------------------------------------------------------- show more/less */
  document.addEventListener('click', function (event) {
    var button = event.target.closest('[data-gx-expand]');
    if (!button) return;
    var expanded = button.getAttribute('aria-expanded') === 'true';
    var items = button.parentNode.querySelectorAll('li');
    Array.prototype.forEach.call(items, function (li, index) {
      if (index >= 3) li.classList.toggle('gx-hidden', expanded);
    });
    button.setAttribute('aria-expanded', expanded ? 'false' : 'true');
    button.textContent = button.getAttribute(expanded ? 'data-label-more' : 'data-label-less');
  });

  /* ------------------------------------------------------------- delete */
  if (!dialog) return;
  var el = {
    text: document.getElementById('deleteDialogText'),
    controlsRow: document.getElementById('deleteControlsRow'),
    controlsBox: document.getElementById('deleteControlsCheckbox'),
    message: document.getElementById('deleteDialogMessage'),
    messageText: document.getElementById('deleteDialogMessageText'),
    hint: document.getElementById('deleteDialogHint'),
    cancel: document.getElementById('deleteDialogCancel'),
    confirm: document.getElementById('deleteDialogConfirm')
  };
  var pendingId = null;

  function hideMessage() {
    el.message.hidden = true;
    el.message.className = 'gx-alert gx-alert--danger';
  }

  function showMessage(text, kind) {
    el.messageText.textContent = text;
    el.message.className = 'gx-alert gx-alert--' + kind;
    el.message.setAttribute('role', kind === 'success' ? 'status' : 'alert');
    el.message.hidden = false;
  }

  function showError(raw) {
    var message = raw || t('securityCatalogs.delete.error.unexpected', 'An unexpected error occurred');
    var lower = message.toLowerCase();
    if (lower.indexOf('constraint') !== -1 || lower.indexOf('foreign key') !== -1) {
      message = t('securityCatalogs.delete.error.referenced',
        'Cannot delete catalog: It is still referenced by other entities (assessments, controls, etc.). Please remove these references first.');
      lower = message.toLowerCase();
    }
    var constraint = lower.indexOf('constraint') !== -1 || lower.indexOf('foreign key') !== -1
      || lower.indexOf('referenced by') !== -1 || lower.indexOf('assessment') !== -1;
    showMessage(message, constraint ? 'warning' : 'danger');
  }

  function statusMessage(status, text) {
    if (status === 409) {
      return t('securityCatalogs.delete.error.conflict',
        'Cannot delete catalog: It has dependencies that must be removed first (assessments, referenced controls, etc.)');
    }
    if (status === 500) {
      return t('securityCatalogs.delete.error.server',
        'Server error: Database constraints prevent deletion. The catalog may be referenced by other entities.');
    }
    if (status >= 400 && status < 500) {
      return t('securityCatalogs.delete.error.client', 'Cannot delete catalog: {0}',
        [text || t('securityCatalogs.delete.error.clientDefault', 'Client error occurred')]);
    }
    return t('securityCatalogs.delete.error.status', 'Server error occurred while deleting catalog (Status: {0})', [status]);
  }

  function resetDialog(name, hasControls) {
    el.text.textContent = t('securityCatalogs.delete.text', 'Are you sure you want to delete the security catalog "{0}"?', [name]);
    el.controlsRow.hidden = !hasControls;
    el.controlsBox.checked = false;
    hideMessage();
    el.hint.hidden = false;
    el.confirm.disabled = false;
    el.confirm.hidden = false;
    el.confirm.textContent = t('securityCatalogs.delete.confirm', 'Yes, delete');
    el.cancel.textContent = t('common.cancel', 'Cancel');
  }

  document.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-gx-delete]');
    if (!btn) return;
    pendingId = btn.getAttribute('data-id');
    resetDialog(btn.getAttribute('data-name'), btn.getAttribute('data-has-controls') === 'true');
    dialog.showModal();
    el.cancel.focus();
  });

  el.cancel.addEventListener('click', function () { dialog.close(); });
  dialog.addEventListener('click', function (e) { if (e.target === dialog) dialog.close(); });

  el.confirm.addEventListener('click', function () {
    hideMessage();
    el.confirm.disabled = true;
    el.confirm.textContent = t('securityCatalogs.delete.deleting', 'Deleting...');

    var body = new FormData();
    body.append('id', pendingId);
    if (el.controlsBox.checked && !el.controlsRow.hidden) body.append('deleteControls', 'true');

    GX.fetch('/security-catalog/delete', { method: 'POST', body: body })
      .then(function (response) {
        return response.text().then(function (text) {
          var data = null;
          try { data = JSON.parse(text); } catch (e) { data = null; }
          if (!response.ok) {
            var detail = data && (data.detailedMessage || data.message);
            throw new Error(detail || statusMessage(response.status, data ? '' : text));
          }
          if (!data) throw new Error('');
          return data;
        });
      })
      .then(function (data) {
        if (!data || data.status !== 'success') {
          throw new Error((data && (data.detailedMessage || data.message)) || t('securityCatalogs.delete.error.failed', 'Failed to delete catalog'));
        }
        if (data.controlsSkipped && data.controlsSkipped.length > 0) {
          showMessage(data.detailedMessage || data.message, 'success');
          el.hint.hidden = true;
          el.confirm.hidden = true;
          el.cancel.textContent = t('common.close', 'Close');
          window.setTimeout(function () { window.location.reload(); }, 3000);
        } else {
          window.location.reload();
        }
      })
      .catch(function (error) {
        el.confirm.disabled = false;
        el.confirm.textContent = t('securityCatalogs.delete.confirm', 'Yes, delete');
        showError(error && error.message);
      });
  });
})();
