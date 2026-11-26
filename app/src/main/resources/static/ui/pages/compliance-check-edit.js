/*
 * compliance-check-edit.js - add/remove threshold rows of /compliance/create and /compliance/edit/{id}.
 * The controller reads thresholds[0..n-1] without gaps, so the rows are renumbered on every change.
 */
(function () {
  'use strict';

  var form = document.getElementById('complianceCheckForm');
  var list = document.getElementById('thresholds-list');
  var template = document.getElementById('thresholdTemplate');
  var addBtn = document.getElementById('addThresholdBtn');
  var emptyHint = document.getElementById('thresholdsEmpty');
  if (!form || !list || !template || !addBtn) return;

  function rows() {
    return list.querySelectorAll('[data-gx-threshold]');
  }

  function renumber() {
    var items = rows();
    Array.prototype.forEach.call(items, function (row, index) {
      Array.prototype.forEach.call(row.querySelectorAll('[data-gx-field]'), function (field) {
        field.name = 'thresholds[' + index + '].' + field.getAttribute('data-gx-field');
      });
    });
    if (emptyHint) emptyHint.hidden = items.length > 0;
  }

  addBtn.addEventListener('click', function () {
    var fragment = template.content.cloneNode(true);
    var row = fragment.querySelector('[data-gx-threshold]');
    list.appendChild(fragment);
    renumber();
    var first = row && row.querySelector('select, input');
    if (first) first.focus();
  });

  list.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-gx-remove-threshold]');
    if (!btn) return;
    var row = btn.closest('[data-gx-threshold]');
    if (row) row.parentNode.removeChild(row);
    renumber();
    addBtn.focus();
  });

  form.addEventListener('submit', renumber);
  renumber();
})();
