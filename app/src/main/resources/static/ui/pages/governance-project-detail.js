/*
 * governance-project-detail.js - security control change history and linked assessments of /governance/projects/{id}.
 * Task dialog and status menu: governance-task-common.js.
 */
(function () {
  'use strict';

  function t(key, fallback, params) { return GX.t(key, fallback, params); }
  function byId(id) { return document.getElementById(id); }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function message(container, text) {
    container.textContent = '';
    container.appendChild(el('p', 'gx-hint', text));
  }

  function jsonOrThrow(response) {
    if (!response.ok) throw new Error('HTTP ' + response.status);
    return response.json();
  }

  /* -------------------------------------------------------- change history */
  var changesDialog = byId('changesDialog');
  var changesBtn = byId('openChangesBtn');

  if (changesDialog && changesBtn) {
    var changesContent = byId('changesContent');
    var changesTools = byId('changesTools');

    var dataColumn = function (heading, data) {
      var col = el('div', 'gx-change__col');
      col.appendChild(el('h4', null, heading));
      var dl = el('dl', 'gx-dl');
      var rows = [
        [t('govProject.changes.field.name', 'Name'), data.name || ''],
        [t('govProject.changes.field.reference', 'Reference'), data.reference || '-'],
        [t('govProject.changes.field.domain', 'Domain'), data.domain || '-'],
        [t('govProject.changes.field.tags', 'Tags'), data.tag || '-'],
        [t('govProject.changes.field.detail', 'Detail'), (data.detail || '').substring(0, 300)]
      ];
      rows.forEach(function (row) {
        dl.appendChild(el('dt', null, row[0]));
        dl.appendChild(el('dd', null, row[1]));
      });
      col.appendChild(dl);
      return col;
    };

    var renderChanges = function (data) {
      changesContent.textContent = '';
      if (!data || data.length === 0) {
        changesTools.hidden = true;
        message(changesContent, t('govProject.changes.empty', 'No changes tracked yet.'));
        return;
      }
      changesTools.hidden = false;
      data.forEach(function (c) {
        var item = el('details', 'gx-change');
        var summary = el('summary', 'gx-change__summary');
        summary.appendChild(el('strong', null, c.controlName));
        summary.appendChild(el('span', 'gx-badge gx-badge--neutral gx-badge--plain', c.fromVersion));
        summary.insertAdjacentHTML('beforeend', '<svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-arrow-right"/></svg>');
        summary.appendChild(el('span', 'gx-badge gx-badge--info gx-badge--plain', c.toVersion));
        if (c.changedAt) summary.appendChild(el('span', 'gx-change__meta', c.changedAt.substring(0, 19).replace('T', ' ')));
        if (c.changedBy) summary.appendChild(el('span', 'gx-change__meta', t('govProject.changes.by', 'by {0}', [c.changedBy])));
        item.appendChild(summary);
        if (c.previousData) {
          var body = el('div', 'gx-change__body');
          body.appendChild(dataColumn(t('govProject.changes.previous', 'Previous (v{0})', [c.fromVersion]), c.previousData));
          body.appendChild(dataColumn(t('govProject.changes.current', 'Current (v{0})', [c.toVersion]), c.currentData || {}));
          item.appendChild(body);
        }
        changesContent.appendChild(item);
      });
    };

    changesBtn.addEventListener('click', function () {
      message(changesContent, t('govProject.loading', 'Loading…'));
      changesTools.hidden = true;
      changesDialog.showModal();
      fetch(changesDialog.getAttribute('data-url'), { credentials: 'same-origin' })
        .then(jsonOrThrow)
        .then(renderChanges)
        .catch(function () { message(changesContent, t('govProject.changes.error', 'Failed to load changes.')); });
    });

    changesDialog.addEventListener('click', function (event) {
      var toggle = event.target.closest('[data-gx-changes-toggle]');
      if (!toggle) return;
      var expand = toggle.getAttribute('data-gx-changes-toggle') === 'expand';
      Array.prototype.forEach.call(changesContent.querySelectorAll('details'), function (d) { d.open = expand; });
    });
  }

  /* ----------------------------------------------------- linked assessments */
  var linkedDialog = byId('linkedDialog');
  var linkedBtn = byId('openLinkedBtn');

  if (linkedDialog && linkedBtn) {
    var projectId = linkedDialog.getAttribute('data-project-id');
    var base = '/governance/projects/' + encodeURIComponent(projectId);
    var linkedContent = byId('linkedContent');
    var linkedCount = byId('linkedCount');
    var orgUnitInput = byId('linkOrgUnitId');
    var orgUnitName = byId('linkSelectedOrgUnitName');
    var catalogSelect = byId('linkCatalogId');
    var linkError = byId('linkError');
    var linkSubmit = byId('linkSubmit');
    var wizardModal = byId('linkOrgUnitWizardModal');

    var showLinkError = function (text) {
      linkError.textContent = text || '';
      linkError.hidden = !text;
    };

    var statusLabel = function (status) {
      return t('govProject.linked.status.' + status, status);
    };

    var linkedHeader = function (labels) {
      var thead = el('thead');
      var tr = el('tr');
      labels.forEach(function (label) {
        var th = el('th', null, label);
        th.scope = 'col';
        tr.appendChild(th);
      });
      thead.appendChild(tr);
      return thead;
    };

    var renderLinked = function (data) {
      if (linkedCount) linkedCount.textContent = data ? data.length : 0;
      if (!data || data.length === 0) {
        message(linkedContent, t('govProject.linked.empty', 'No assessments linked yet.'));
        return;
      }
      var wrap = el('div', 'gx-table-wrap');
      var table = el('table', 'gx-table gx-table--compact');
      table.appendChild(el('caption', 'gx-sr-only', t('govProject.linked.title', 'Linked assessments')));
      table.appendChild(linkedHeader([
        t('govProject.linked.col.name', 'Name'),
        t('govProject.linked.col.orgUnit', 'Org unit'),
        t('govProject.linked.col.catalog', 'Catalog'),
        t('govProject.linked.col.status', 'Status'),
        t('govProject.linked.col.created', 'Created'),
        t('govProject.linked.col.action', 'Action')
      ]));
      var tbody = el('tbody');
      data.forEach(function (a) {
        var tr = el('tr');
        tr.appendChild(el('td', 'gx-table__primary', a.name));
        tr.appendChild(el('td', null, a.orgUnit));
        tr.appendChild(el('td', null, a.catalog));
        tr.appendChild(el('td', null, statusLabel(a.status)));
        tr.appendChild(el('td', null, a.creationDate));
        var actions = el('td', 'gx-table__actions');
        var remove = el('button', 'gx-btn gx-btn--danger-ghost gx-btn--sm', t('govProject.linked.remove', 'Remove'));
        remove.type = 'button';
        remove.setAttribute('data-assessment-id', a.id);
        remove.setAttribute('aria-label', t('govProject.linked.removeNamed', 'Remove assessment {0}', [a.name]));
        actions.appendChild(remove);
        tr.appendChild(actions);
        tbody.appendChild(tr);
      });
      table.appendChild(tbody);
      wrap.appendChild(table);
      linkedContent.textContent = '';
      linkedContent.appendChild(wrap);
    };

    var loadLinked = function () {
      message(linkedContent, t('govProject.loading', 'Loading…'));
      return fetch(base + '/linked-assessments', { credentials: 'same-origin' })
        .then(jsonOrThrow)
        .then(renderLinked)
        .catch(function () { message(linkedContent, t('govProject.linked.error.load', 'Failed to load linked assessments.')); });
    };

    linkedBtn.addEventListener('click', function () {
      showLinkError('');
      linkedDialog.showModal();
      loadLinked();
    });

    linkedDialog.addEventListener('click', function (event) {
      var remove = event.target.closest('[data-assessment-id]');
      if (!remove) return;
      remove.disabled = true;
      GX.fetch(base + '/unlink-assessment', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ assessmentId: Number(remove.getAttribute('data-assessment-id')) })
      }).then(function (response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        GX.toast(t('govProject.linked.removed', 'Assessment removed.'), 'success', 2500);
        loadLinked();
      }).catch(function () {
        remove.disabled = false;
        GX.toast(t('govProject.linked.error.remove', 'Failed to remove the assessment.'), 'danger');
      });
    });

    linkSubmit.addEventListener('click', function () {
      showLinkError('');
      if (!orgUnitInput.value) { showLinkError(t('govProject.linked.error.orgUnit', 'Please select an org unit.')); return; }
      if (!catalogSelect.value) { showLinkError(t('govProject.linked.error.catalog', 'Please select a catalog.')); catalogSelect.focus(); return; }
      linkSubmit.disabled = true;
      GX.fetch(base + '/link-assessments', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ orgUnitId: orgUnitInput.value, catalogId: catalogSelect.value })
      }).then(function (response) { return response.json(); })
        .then(function (data) {
          if (data.error) { showLinkError(data.error); return; }
          GX.toast(t('govProject.linked.done', 'Assessments linked: {0}', [data.linked != null ? data.linked : 0]), 'success', 3000);
          return loadLinked();
        })
        .catch(function () { showLinkError(t('govProject.linked.error.link', 'Failed to link assessments.')); })
        .then(function () { linkSubmit.disabled = false; });
    });

    if (wizardModal && window.createOrgUnitWizard) {
      window.createOrgUnitWizard({
        modalId: 'linkOrgUnitWizardModal',
        openButtonId: 'openLinkOrgUnitModal',
        closeOnSelect: true,
        emptyText: t('govProject.linked.wizard.empty', 'No org units available.'),
        selectedId: function () { return orgUnitInput.value || ''; },
        onSelect: function (unit) {
          orgUnitInput.value = String(unit.id);
          orgUnitName.textContent = unit.name;
          showLinkError('');
        }
      });
    }
  }
})();
