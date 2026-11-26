/*
 * security-capability-mapping.js - catalog filter, add/remove capability mappings for /security-capability/mapping.
 */
(function () {
  'use strict';

  var t = function (key, fallback, params) { return GX.t(key, fallback, params); };
  var rows = Array.prototype.slice.call(document.querySelectorAll('.domain-row'));
  var filter = document.getElementById('catalogFilter');
  var counter = document.getElementById('filter-count');

  function chipsOf(domainId) { return document.getElementById('chips-' + domainId); }

  function syncSelectOptions(domainId) {
    var chips = chipsOf(domainId);
    var select = document.getElementById('add-sel-' + domainId);
    if (!chips || !select) return;
    var mapped = {};
    Array.prototype.forEach.call(chips.querySelectorAll('.gx-sec-chip'), function (chip) {
      mapped[chip.getAttribute('data-cap-id')] = true;
    });
    Array.prototype.forEach.call(select.options, function (option) {
      if (option.value) option.disabled = !!mapped[option.value];
    });
  }

  function updateCount() {
    var total = rows.length;
    var visible = rows.filter(function (row) { return !row.hidden; }).length;
    counter.textContent = visible < total
      ? t('capabilityMapping.filter.count', 'Showing {0} of {1} domains', [visible, total])
      : '';
  }

  function applyFilter() {
    var selected = filter ? filter.value : '';
    rows.forEach(function (row) {
      var ids = (row.getAttribute('data-catalog-ids') || '').split(',').filter(Boolean);
      row.hidden = !!selected && ids.indexOf(selected) === -1;
    });
    updateCount();
  }

  function postMapping(url, capabilityId, domainId, onSuccess) {
    var body = 'capabilityId=' + encodeURIComponent(capabilityId) + '&domainId=' + encodeURIComponent(domainId);
    GX.fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: body
    }).then(function (response) { return response.json(); })
      .then(function (data) {
        if (data.success) {
          onSuccess();
        } else {
          GX.toast((data.title || t('capabilityMapping.error.title', 'Error')) + ': '
            + (data.message || t('capabilityMapping.error.failed', 'Operation failed.')), 'danger');
        }
      })
      .catch(function () {
        GX.toast(t('capabilityMapping.error.network', 'Network error. Please try again.'), 'danger');
      });
  }

  function emptyPlaceholder() {
    var span = document.createElement('span');
    span.className = 'gx-hint';
    span.setAttribute('data-gx-empty', '');
    span.textContent = t('capabilityMapping.chips.none', 'No capabilities mapped');
    return span;
  }

  function buildChip(capabilityId, domainId, name) {
    var chip = document.createElement('span');
    chip.className = 'gx-sec-chip';
    chip.setAttribute('data-cap-id', capabilityId);
    chip.setAttribute('data-domain-id', domainId);

    var label = document.createElement('span');
    label.className = 'gx-sec-chip__name';
    label.textContent = name;

    var removeLabel = t('capabilityMapping.chip.remove', 'Remove mapping {0}', [name]);
    var button = document.createElement('button');
    button.type = 'button';
    button.className = 'gx-sec-chip__remove';
    button.setAttribute('data-gx-remove', '');
    button.title = removeLabel;
    button.setAttribute('aria-label', removeLabel);
    button.innerHTML = '<svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-x"/></svg>';

    chip.appendChild(label);
    chip.appendChild(button);
    return chip;
  }

  function addMapping(select) {
    var domainId = select.getAttribute('data-domain-id');
    var capabilityId = select.value;
    if (!capabilityId) return;
    var name = select.options[select.selectedIndex].text;
    select.value = '';

    postMapping('/security-capability/mapping/add', capabilityId, domainId, function () {
      var chips = chipsOf(domainId);
      Array.prototype.forEach.call(chips.querySelectorAll('[data-gx-empty]'), function (el) { el.remove(); });
      chips.appendChild(buildChip(capabilityId, domainId, name));
      syncSelectOptions(domainId);
      GX.toast(t('capabilityMapping.added', 'Mapping added.'), 'success');
    });
  }

  function removeMapping(button) {
    var chip = button.closest('.gx-sec-chip');
    var capabilityId = chip.getAttribute('data-cap-id');
    var domainId = chip.getAttribute('data-domain-id');

    postMapping('/security-capability/mapping/remove', capabilityId, domainId, function () {
      var chips = chipsOf(domainId);
      chip.remove();
      if (!chips.querySelector('.gx-sec-chip')) chips.appendChild(emptyPlaceholder());
      syncSelectOptions(domainId);
      GX.toast(t('capabilityMapping.removed', 'Mapping removed.'), 'success');
    });
  }

  document.addEventListener('change', function (event) {
    var select = event.target.closest('[data-gx-add]');
    if (select) addMapping(select);
  });
  document.addEventListener('click', function (event) {
    var button = event.target.closest('[data-gx-remove]');
    if (button) removeMapping(button);
  });
  if (filter) filter.addEventListener('change', applyFilter);

  rows.forEach(function (row) { syncSelectOptions(row.getAttribute('data-domain-id')); });
  applyFilter();
})();
