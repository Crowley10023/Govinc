/*
 * assessment-create.js - behaviour of /assessment/create: org unit picker, compliance checks,
 * predecessor picker and client-side validation.
 */
(function () {
  'use strict';

  var form = document.getElementById('createAssessmentForm');
  if (!form) return;

  var t = (window.GX && window.GX.t) || function (key, fallback, params) {
    return (params || []).reduce(function (text, p, i) { return text.replace('{' + i + '}', p); }, fallback);
  };
  function $(id) { return document.getElementById(id); }

  var nameInput = $('name');
  var catalog = $('catalog');
  var orgUnitId = $('orgUnitId');
  var orgUnitName = $('selectedOrgUnitName');
  var errors = { name: $('nameError'), catalog: $('catalogError'), orgUnit: $('orgUnitError') };

  var complianceGroup = $('complianceCheckGroup');
  var complianceSelect = $('complianceCheckId');
  var complianceNone = complianceSelect.options[0];

  var predecessorGroup = $('predecessorGroup');
  var predecessorBtn = $('openPredecessorModal');
  var clearBtn = $('clearPredecessorBtn');
  var predecessorModal = $('predecessorModal');
  var predecessorList = $('predecessorList');
  var predecessorLoading = $('predecessorLoading');
  var predecessorHidden = $('predecessorId');
  var predecessorName = $('selectedPredecessorName');

  var STATUS_LABELS = {
    OPEN: t('assessmentCreate.status.OPEN', 'Open'),
    REVIEW: t('assessmentCreate.status.REVIEW', 'In review'),
    COMPLETED: t('assessmentCreate.status.COMPLETED', 'Completed'),
    CLOSED: t('assessmentCreate.status.CLOSED', 'Closed')
  };

  function formatDate(iso) {
    var parts = String(iso || '').split('-');
    if (parts.length < 3) return iso || '';
    var date = new Date(+parts[0], +parts[1] - 1, +parts[2]);
    if (isNaN(date.getTime())) return iso;
    return date.toLocaleDateString(document.documentElement.lang || undefined, { year: 'numeric', month: 'short', day: 'numeric' });
  }

  function updatePredecessorButton() {
    var ready = !!(catalog.value && orgUnitId.value);
    predecessorGroup.hidden = !ready;
    predecessorBtn.disabled = !ready;
  }

  /* ---------------------------------------------------------- Org unit picker */
  if (window.createOrgUnitWizard && $('orgUnitModal')) {
    window.createOrgUnitWizard({
      modalId: 'orgUnitModal',
      openButtonId: 'openOrgUnitModal',
      emptyText: t('assessmentCreate.orgUnit.empty', 'No org units available.'),
      selectedId: function () { return orgUnitId.value || ''; },
      onSelect: function (unit) {
        orgUnitId.value = String(unit.id);
        orgUnitName.textContent = unit.name;
        errors.orgUnit.hidden = true;
        updatePredecessorButton();
      }
    });
  }

  /* ----------------------------------------------------------- Compliance checks */
  function loadComplianceChecks(catalogId) {
    complianceSelect.innerHTML = '';
    complianceSelect.appendChild(complianceNone);
    complianceGroup.hidden = true;
    if (!catalogId) return;
    fetch('/assessment/compliance-checks?catalogId=' + encodeURIComponent(catalogId), { credentials: 'same-origin' })
      .then(function (r) { return r.ok ? r.json() : []; })
      .then(function (checks) {
        if (!checks || checks.length === 0 || catalog.value !== catalogId) return;
        checks.forEach(function (cc) {
          var opt = document.createElement('option');
          opt.value = cc.id;
          opt.textContent = cc.name + (cc.description ? ' \u2013 ' + cc.description : '');
          complianceSelect.appendChild(opt);
        });
        complianceGroup.hidden = false;
      })
      .catch(function () { /* compliance checks are optional */ });
  }

  catalog.addEventListener('change', function () {
    errors.catalog.hidden = true;
    catalog.removeAttribute('aria-invalid');
    loadComplianceChecks(catalog.value);
    updatePredecessorButton();
    updateCiaBlock();
  });

  /* ------------------------------------------------------------------ CIA (CR-008 point 3) */
  var ciaGroup = $('ciaGroup');
  var ciaEditor = null;
  var ciaInputs = { confidentiality: $('ciaConfidentiality'), integrity: $('ciaIntegrity'), availability: $('ciaAvailability') };

  function syncCiaInputs(values) {
    Object.keys(ciaInputs).forEach(function (name) {
      var input = ciaInputs[name];
      input.value = values && values[name] ? values[name] : '';
      input.disabled = !(values && values[name]);
    });
  }

  /** The block appears after a catalog with CIA enabled is chosen; for other catalogs nothing is sent. */
  function updateCiaBlock() {
    if (!ciaGroup || !window.GX || !GX.cia) return;
    var option = catalog.options[catalog.selectedIndex];
    var enabled = !!option && option.getAttribute('data-cia') === 'true';
    ciaGroup.hidden = !enabled;
    if (!enabled) {
      syncCiaInputs(null);
      return;
    }
    if (!ciaEditor) {
      var cfg = JSON.parse(ciaGroup.getAttribute('data-cia'));
      ciaEditor = GX.cia.buildEditor($('ciaEditor'), cfg, {}, syncCiaInputs);
    }
    syncCiaInputs(ciaEditor.get());
  }

  /* ------------------------------------------------------------- Predecessors */
  function showPredecessorStatus(message) {
    predecessorLoading.textContent = message;
    predecessorLoading.hidden = !message;
  }

  function renderPredecessor(item) {
    var row = document.createElement('button');
    row.type = 'button';
    row.className = 'gx-row';

    var main = document.createElement('span');
    main.className = 'gx-row__main';
    var title = document.createElement('span');
    title.className = 'gx-row__title';
    title.textContent = item.name;
    var meta = document.createElement('span');
    meta.className = 'gx-row__meta';
    var when = document.createElement('span');
    when.textContent = formatDate(item.creationDate);
    meta.appendChild(when);
    main.appendChild(title);
    main.appendChild(meta);

    var side = document.createElement('span');
    side.className = 'gx-row__side';
    var badge = document.createElement('span');
    badge.className = 'gx-badge';
    badge.textContent = STATUS_LABELS[item.status] || item.status;
    side.appendChild(badge);

    row.appendChild(main);
    row.appendChild(side);
    row.addEventListener('click', function () {
      predecessorHidden.value = item.id;
      predecessorName.textContent = item.name;
      clearBtn.hidden = false;
      predecessorModal.close();
    });
    return row;
  }

  predecessorBtn.addEventListener('click', function () {
    if (!catalog.value || !orgUnitId.value) return;
    predecessorList.innerHTML = '';
    showPredecessorStatus(t('assessmentCreate.loading', 'Loading\u2026'));
    predecessorModal.showModal();
    fetch('/assessment/predecessors?catalogId=' + encodeURIComponent(catalog.value) + '&orgUnitId=' + encodeURIComponent(orgUnitId.value), { credentials: 'same-origin' })
      .then(function (r) { if (!r.ok) throw new Error(); return r.json(); })
      .then(function (items) {
        if (!items || items.length === 0) {
          showPredecessorStatus(t('assessmentCreate.predecessor.empty', 'No matching assessments found.'));
          return;
        }
        showPredecessorStatus('');
        items.forEach(function (item) { predecessorList.appendChild(renderPredecessor(item)); });
      })
      .catch(function () {
        showPredecessorStatus(t('assessmentCreate.predecessor.error', 'Could not load predecessors. Please try again.'));
      });
  });

  $('closePredecessorModal').addEventListener('click', function () { predecessorModal.close(); });
  predecessorModal.addEventListener('click', function (e) { if (e.target === predecessorModal) predecessorModal.close(); });

  clearBtn.addEventListener('click', function () {
    predecessorHidden.value = '';
    predecessorName.textContent = predecessorName.getAttribute('data-empty') || '';
    clearBtn.hidden = true;
    predecessorBtn.focus();
  });

  /* ---------------------------------------------------------------- Validation */
  function flag(input, error, invalid) {
    error.hidden = !invalid;
    if (input) {
      if (invalid) {
        input.setAttribute('aria-invalid', 'true');
        input.setAttribute('aria-describedby', error.id);
      } else {
        input.removeAttribute('aria-invalid');
        input.removeAttribute('aria-describedby');
      }
    }
  }

  form.addEventListener('submit', function (e) {
    var okName = !!nameInput.value.trim();
    var okCatalog = !!catalog.value;
    var okOrgUnit = !!orgUnitId.value.trim();
    flag(nameInput, errors.name, !okName);
    flag(catalog, errors.catalog, !okCatalog);
    flag(null, errors.orgUnit, !okOrgUnit);
    if (okName && okCatalog && okOrgUnit) return;
    e.preventDefault();
    if (!okName) nameInput.focus();
    else if (!okCatalog) catalog.focus();
    else $('openOrgUnitModal').focus();
  });

  nameInput.addEventListener('input', function () { if (nameInput.value.trim()) flag(nameInput, errors.name, false); });
}());
