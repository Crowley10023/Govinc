/*
 * governance-projects.js - create / edit / delete of governance projects on /governance/projects.
 * Endpoints: POST /governance/projects/create, PUT|DELETE /governance/projects/{id} (CSRF via GX.fetch).
 */
(function () {
  'use strict';

  var dialog = document.getElementById('projectDialog');
  if (!dialog) return;

  function $(id) { return document.getElementById(id); }
  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  var form = $('projectForm');
  var errorBox = $('projectFormError');
  var submitBtn = $('projectSubmitBtn');
  var trackRow = $('projectTrackChangesRow');
  var trackBox = $('projectTrackChanges');
  var mode = 'create';

  function typeRadios() { return form.querySelectorAll('input[name="projectType"]'); }

  function selectedType() {
    var checked = form.querySelector('input[name="projectType"]:checked');
    return checked ? checked.value : '';
  }

  function setType(value) {
    Array.prototype.forEach.call(typeRadios(), function (radio) { radio.checked = radio.value === value; });
    updateTrackRow();
  }

  function updateTrackRow() {
    var isChange = selectedType() === 'CHANGE_MANAGEMENT';
    trackRow.hidden = !isChange;
    if (!isChange) trackBox.checked = false;
  }

  function showError(message) {
    errorBox.textContent = message || '';
    errorBox.hidden = !message;
  }

  function openDialog(newMode) {
    mode = newMode;
    $('projectDialogTitle').textContent = dialog.getAttribute('data-title-' + newMode);
    submitBtn.textContent = dialog.getAttribute('data-submit-' + newMode);
    showError('');
    dialog.showModal();
    $('projectName').focus();
  }

  function openCreate() {
    $('projectId').value = '';
    $('projectName').value = '';
    $('projectDescription').value = '';
    $('projectOwner').value = '';
    trackBox.checked = false;
    setType('OTHER');
    openDialog('create');
  }

  function openEdit(btn) {
    $('projectId').value = btn.getAttribute('data-id');
    $('projectName').value = btn.getAttribute('data-name') || '';
    $('projectDescription').value = btn.getAttribute('data-description') || '';
    $('projectOwner').value = btn.getAttribute('data-owner-id') || '';
    trackBox.checked = btn.getAttribute('data-track-changes') === 'true';
    setType(btn.getAttribute('data-project-type') || 'OTHER');
    openDialog('edit');
  }

  Array.prototype.forEach.call(typeRadios(), function (radio) { radio.addEventListener('change', updateTrackRow); });

  ['createProjectBtn', 'createProjectEmptyBtn'].forEach(function (id) {
    var btn = $(id);
    if (btn) btn.addEventListener('click', openCreate);
  });

  document.addEventListener('click', function (event) {
    var edit = event.target.closest('[data-gx-edit]');
    if (edit) { openEdit(edit); return; }

    var del = event.target.closest('[data-gx-delete]');
    if (!del) return;
    var id = del.getAttribute('data-id');
    GX.confirm({
      title: t('govProjects.delete.title', 'Delete project?'),
      message: t('govProjects.delete.text', 'Delete project "{0}"? Tasks linked to it will be unlinked.', [del.getAttribute('data-name')]),
      confirmLabel: t('govProjects.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      GX.fetch('/governance/projects/' + encodeURIComponent(id), { method: 'DELETE' }).then(function (response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        window.location.reload();
      }).catch(function () {
        GX.toast(t('govProjects.delete.failed', 'Could not delete the project.'), 'danger');
      });
    });
  });

  form.addEventListener('submit', function (event) {
    event.preventDefault();
    var name = $('projectName').value.trim();
    var projectType = selectedType();
    if (!projectType) { showError(t('govProjects.validation.type', 'Please select a project type.')); return; }
    if (!name) {
      showError(t('govProjects.validation.name', 'Name is required.'));
      $('projectName').focus();
      return;
    }

    var payload = {
      name: name,
      description: $('projectDescription').value.trim() || null,
      ownerId: $('projectOwner').value || null,
      projectType: projectType,
      trackChanges: trackBox.checked
    };
    var isEdit = mode === 'edit';
    var url = isEdit ? '/governance/projects/' + encodeURIComponent($('projectId').value) : '/governance/projects/create';

    showError('');
    submitBtn.disabled = true;
    GX.fetch(url, {
      method: isEdit ? 'PUT' : 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    }).then(function (response) {
      if (!response.ok) throw new Error('HTTP ' + response.status);
      window.location.reload();
    }).catch(function () {
      submitBtn.disabled = false;
      showError(isEdit ? t('govProjects.update.failed', 'Could not update the project.')
                       : t('govProjects.create.failed', 'Could not create the project.'));
    });
  });
})();
