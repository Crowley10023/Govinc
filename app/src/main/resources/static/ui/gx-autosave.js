/*
 * gx-autosave.js - debounced autosave of the assessment comment fields (textarea.comment-textarea[data-control-id]).
 * Saves with PUT /assessment/{window.assessmentId}/control/{controlId}/comment. The shared window._commentSaveTimers map
 * holds a timer handle while a change is pending and 'saving' while the request is in flight, so that background
 * refreshes (assessment-actions.js) and the answering wizard do not overwrite a field that is being saved.
 * Loaded by assessment-details.html only.
 */
(function () {
  'use strict';

  var DELAY_MS = 650;
  var FLASH_MS = 1400;
  var timers = window._commentSaveTimers = window._commentSaveTimers || {};

  function save(textarea, controlId) {
    timers[controlId] = 'saving';
    GX.fetch('/assessment/' + window.assessmentId + '/control/' + controlId + '/comment', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ comment: textarea.value })
    }).then(function (response) {
      if (!response.ok) throw new Error('HTTP ' + response.status);
      textarea.classList.add('is-saved');
      window.setTimeout(function () { textarea.classList.remove('is-saved'); }, FLASH_MS);
    }).catch(function () {
      textarea.classList.add('is-error');
      GX.toast(GX.t('autosave.error', 'Error saving'), 'danger');
    }).then(function () {
      if (timers[controlId] === 'saving') delete timers[controlId];
    });
  }

  document.addEventListener('input', function (event) {
    var textarea = event.target;
    if (!textarea.classList || !textarea.classList.contains('comment-textarea') || textarea.disabled) return;
    var controlId = textarea.dataset.controlId;
    if (!controlId) return;

    textarea.classList.remove('is-saved', 'is-error');
    if (timers[controlId] && timers[controlId] !== 'saving') window.clearTimeout(timers[controlId]);
    timers[controlId] = window.setTimeout(function () { save(textarea, controlId); }, DELAY_MS);
  });
})();
