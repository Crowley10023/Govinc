/*
 * assessment-campaign.js - behaviour of /assessment/create-campaign: root org unit picker,
 * subtree checklist (one assessment per checked org unit) and client-side validation.
 * Org unit data comes from the JSON script block #gxCampaignOrgUnits (flat list: id, name, parentId).
 */
(function () {
  'use strict';

  var form = document.getElementById('campaignForm');
  if (!form) return;

  var t = (window.GX && window.GX.t) || function (key, fallback, params) {
    return (params || []).reduce(function (text, p, i) { return text.replace('{' + i + '}', p); }, fallback);
  };
  function $(id) { return document.getElementById(id); }

  var allOrgUnits = [];
  try { allOrgUnits = JSON.parse($('gxCampaignOrgUnits').textContent) || []; } catch (e) { allOrgUnits = []; }

  var collator = new Intl.Collator(document.documentElement.lang || undefined, { sensitivity: 'base' });
  var catalog = $('catalog');
  var list = $('orgUnitCheckboxList');
  var subtreeGroup = $('orgUnitSubtreeGroup');
  var countLabel = $('campaignCountLabel');
  var errors = { catalog: $('catalogError'), orgUnit: $('orgUnitError'), subtree: $('orgUnitsSelectError') };
  var selectedRootId = null;

  function buildChildrenMap(units) {
    var map = {};
    units.forEach(function (u) {
      var key = u.parentId != null ? String(u.parentId) : '';
      (map[key] = map[key] || []).push(u);
    });
    Object.keys(map).forEach(function (key) {
      map[key].sort(function (a, b) { return collator.compare(a.name || '', b.name || ''); });
    });
    return map;
  }

  // Depth-first walk so that children are listed directly below their parent.
  function collectSubtree(rootId, childrenMap) {
    var root = allOrgUnits.filter(function (u) { return String(u.id) === String(rootId); })[0];
    var result = [];
    var seen = {};
    (function walk(unit, depth) {
      if (!unit || seen[unit.id]) return;
      seen[unit.id] = true;
      result.push({ unit: unit, depth: depth });
      (childrenMap[String(unit.id)] || []).forEach(function (child) { walk(child, depth + 1); });
    }(root, 0));
    return result;
  }

  function checkboxes() {
    return Array.prototype.slice.call(list.querySelectorAll('input[type=checkbox]'));
  }

  function updateCountLabel() {
    var checked = checkboxes().filter(function (cb) { return cb.checked; }).length;
    if (checked > 0) errors.subtree.hidden = true;
    if (checked === 0) countLabel.textContent = '';
    else if (checked === 1) countLabel.textContent = t('assessmentCampaign.count.one', '1 assessment will be created', [checked]);
    else countLabel.textContent = t('assessmentCampaign.count.other', '{0} assessments will be created', [checked]);
  }

  function renderSubtree(rootId) {
    var entries = collectSubtree(rootId, buildChildrenMap(allOrgUnits));
    list.innerHTML = '';
    entries.forEach(function (entry) {
      var label = document.createElement('label');
      label.className = 'gx-check-row';
      label.style.setProperty('--gx-depth', entry.depth);
      var cb = document.createElement('input');
      cb.type = 'checkbox';
      cb.name = 'orgUnitIds';
      cb.value = entry.unit.id;
      cb.checked = true;
      cb.addEventListener('change', updateCountLabel);
      var text = document.createElement('span');
      text.textContent = entry.unit.name;
      label.appendChild(cb);
      label.appendChild(text);
      list.appendChild(label);
    });
    subtreeGroup.hidden = false;
    updateCountLabel();
  }

  function setAll(checked) {
    checkboxes().forEach(function (cb) { cb.checked = checked; });
    updateCountLabel();
  }

  $('selectAllUnits').addEventListener('click', function () { setAll(true); });
  $('deselectAllUnits').addEventListener('click', function () { setAll(false); });

  if (window.createOrgUnitWizard && $('rootOrgUnitModal')) {
    window.createOrgUnitWizard({
      modalId: 'rootOrgUnitModal',
      openButtonId: 'openRootOrgUnitModal',
      closeOnSelect: true,
      emptyText: t('assessmentCampaign.orgUnit.empty', 'No org units available.'),
      selectedId: function () { return selectedRootId ? String(selectedRootId) : ''; },
      onSelect: function (unit) {
        selectedRootId = unit.id;
        $('selectedRootOrgUnitName').textContent = unit.name;
        errors.orgUnit.hidden = true;
        renderSubtree(unit.id);
      }
    });
  }

  catalog.addEventListener('change', function () {
    errors.catalog.hidden = true;
    catalog.removeAttribute('aria-invalid');
  });

  form.addEventListener('submit', function (e) {
    var okCatalog = !!catalog.value;
    var okRoot = !!selectedRootId;
    var okSubtree = !okRoot || checkboxes().some(function (cb) { return cb.checked; });
    errors.catalog.hidden = okCatalog;
    errors.orgUnit.hidden = okRoot;
    errors.subtree.hidden = okSubtree;
    if (okCatalog) catalog.removeAttribute('aria-invalid'); else catalog.setAttribute('aria-invalid', 'true');
    if (okCatalog && okRoot && okSubtree) return;
    e.preventDefault();
    if (!okCatalog) catalog.focus();
    else if (!okRoot) $('openRootOrgUnitModal').focus();
    else $('selectAllUnits').focus();
  });
}());
