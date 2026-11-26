/*
 * security-control-edit.js - tag suggestions of the security control form: a click toggles the tag
 * in the comma separated #tag input; the buttons mirror the input via aria-pressed.
 */
(function () {
  'use strict';

  var input = document.getElementById('tag');
  var container = document.getElementById('tag-selection');
  if (!input || !container) return;

  var buttons = Array.prototype.slice.call(container.querySelectorAll('[data-gx-tag]'));

  function selectedTags() {
    return input.value.split(',').map(function (tag) { return tag.trim(); }).filter(function (tag) { return tag.length > 0; });
  }

  function sync() {
    var selected = selectedTags();
    buttons.forEach(function (button) {
      button.setAttribute('aria-pressed', selected.indexOf(button.getAttribute('data-tag')) > -1 ? 'true' : 'false');
    });
  }

  buttons.forEach(function (button) {
    button.addEventListener('click', function () {
      var tag = button.getAttribute('data-tag');
      var selected = selectedTags();
      var index = selected.indexOf(tag);
      if (index > -1) selected.splice(index, 1); else selected.push(tag);
      input.value = selected.join(', ');
      sync();
    });
  });
  input.addEventListener('input', sync);
  sync();
})();
