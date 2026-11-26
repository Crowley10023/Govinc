/*
 * governance-deviation-analysis.js - /governance/deviation-analysis: org unit picker, loading dialog,
 * "create task" for one gap and "make a project" for all gaps.
 * Endpoints: POST /governance/deviation-analysis/create-task and /create-all-tasks (JSON, CSRF via GX.fetch);
 * the org unit name is resolved through /assessmentdetails/orgunits.
 */
(function () {
  'use strict';

  function $(id) { return document.getElementById(id); }
  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  // Known English error strings of the JSON endpoints, translated on the client.
  function serverError(message) {
    if (message === 'A project is required') return t('govDeviation.error.projectRequired', 'A project is required.');
    if (message === 'No tasks provided') return t('govDeviation.error.noTasks', 'No tasks to create.');
    return message;
  }

  function readError(response) {
    return response.json().then(function (data) {
      return data && data.error ? serverError(String(data.error)) : '';
    }).catch(function () { return ''; });
  }

  /* ---------------------------------------------------------- Loading dialog */
  var form = $('deviationForm');
  var loading = $('analysisLoadingDialog');
  var submitting = false;
  form.addEventListener('submit', function () {
    submitting = true;
    if (loading && !loading.open) loading.showModal();
  });
  if (loading) {
    loading.addEventListener('cancel', function (event) { event.preventDefault(); });
    // Chromium closes a dialog on a repeated Escape even when "cancel" was prevented: keep the overlay while the analysis runs
    loading.addEventListener('close', function () {
      if (submitting) loading.showModal();
    });
  }
  // Returning with the browser's back button must not leave the dialog open.
  window.addEventListener('pageshow', function () {
    submitting = false;
    if (loading && loading.open) loading.close();
  });

  /* --------------------------------------------------------- Org unit picker */
  var orgIdInput = $('orgUnitId');
  var orgLabel = $('selectedOrgUnitName');
  var orgClear = $('clearOrgUnitPickerBtn');

  function showOrgUnit(name) {
    orgLabel.textContent = name;
    orgLabel.classList.remove('is-empty');
    orgClear.hidden = false;
  }

  if (window.createOrgUnitWizard) {
    window.createOrgUnitWizard({
      modalId: 'orgUnitPickerModal',
      openButtonId: 'openOrgUnitPickerBtn',
      closeOnSelect: true,
      emptyText: t('govDeviation.orgUnit.empty', 'No org units available.'),
      selectedId: function () { return orgIdInput.value || null; },
      onSelect: function (unit) {
        orgIdInput.value = unit.id;
        showOrgUnit(unit.name);
      }
    });
  }

  orgClear.addEventListener('click', function () {
    orgIdInput.value = '';
    orgLabel.textContent = orgLabel.getAttribute('data-empty') || '';
    orgLabel.classList.add('is-empty');
    orgClear.hidden = true;
  });

  // Page loaded with an org unit parameter but without a resolved name
  if (orgIdInput.value && orgLabel.classList.contains('is-empty')) {
    GX.fetch('/assessmentdetails/orgunits')
      .then(function (r) { return r.json(); })
      .then(function (units) {
        var found = units.find(function (u) { return String(u.id) === String(orgIdInput.value); });
        if (found) showOrgUnit(found.name);
      })
      .catch(function () { /* the id stays selected; only the label is missing */ });
  }

  /* ------------------------------------------------------------ Shared parts */
  function showNotice(message, projectId) {
    var box = $('deviationNotice');
    if (!box) return;
    box.textContent = message;
    if (projectId) {
      var link = document.createElement('a');
      link.className = 'gx-link';
      link.href = '/governance/projects/' + encodeURIComponent(projectId);
      link.textContent = t('govDeviation.all.viewProject', 'View the project');
      box.appendChild(document.createTextNode(' '));
      box.appendChild(link);
    }
    box.hidden = false;
    box.scrollIntoView({ block: 'nearest' });
  }

  function setError(boxId, message) {
    var box = $(boxId);
    box.textContent = message || '';
    box.hidden = !message;
  }

  // Wires an existing/new project mode switch; returns a function reading the project selection.
  function projectModeController(radioName, existingRowId, newRowId, selectId, nameId) {
    var radios = document.querySelectorAll('input[name="' + radioName + '"]');
    function mode() { return document.querySelector('input[name="' + radioName + '"]:checked').value; }
    function toggle() {
      $(existingRowId).hidden = mode() !== 'existing';
      $(newRowId).hidden = mode() !== 'new';
    }
    Array.prototype.forEach.call(radios, function (r) { r.addEventListener('change', toggle); });
    return {
      reset: function () {
        $(selectId).value = '';
        $(nameId).value = '';
        document.querySelector('input[name="' + radioName + '"][value="existing"]').checked = true;
        toggle();
      },
      read: function () {
        var existing = mode() === 'existing';
        return {
          projectId: existing ? $(selectId).value : null,
          newProjectName: existing ? null : $(nameId).value.trim(),
          existing: existing
        };
      }
    };
  }

  function projectError(sel) {
    if (sel.existing && !sel.projectId) return t('govDeviation.validation.project', 'Please select a project.');
    if (!sel.existing && !sel.newProjectName) return t('govDeviation.validation.projectName', 'Please enter a project name.');
    return '';
  }

  /* ------------------------------------------------------- Task from one gap */
  var gapDialog = $('gapTaskDialog');
  var gapProject = projectModeController('gapTaskProjectMode', 'gapTaskExistingProjectRow', 'gapTaskNewProjectRow', 'gapTaskProject', 'gapTaskNewProjectName');

  document.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-gx-gap-task]');
    if (!btn) return;
    var row = btn.closest('tr');
    $('gapTaskTitle').value = row.getAttribute('data-task-title') || '';
    $('gapTaskDescription').value = row.getAttribute('data-task-description') || '';
    $('gapTaskControlId').value = row.getAttribute('data-control-id') || '';
    $('gapTaskUser').value = '';
    gapProject.reset();
    setError('gapTaskError', '');
    gapDialog.showModal();
    $('gapTaskTitle').focus();
  });

  $('gapTaskForm').addEventListener('submit', function (event) {
    event.preventDefault();
    var title = $('gapTaskTitle').value.trim();
    if (!title) {
      setError('gapTaskError', t('govDeviation.validation.title', 'Title is required.'));
      $('gapTaskTitle').focus();
      return;
    }
    var sel = gapProject.read();
    var invalid = projectError(sel);
    if (invalid) { setError('gapTaskError', invalid); return; }

    var payload = {
      title: title,
      description: $('gapTaskDescription').value.trim() || null,
      assignedUserId: $('gapTaskUser').value || null,
      projectId: sel.projectId || null,
      newProjectName: sel.newProjectName || null,
      securityControlId: $('gapTaskControlId').value || null
    };
    var submit = $('gapTaskSubmitBtn');
    setError('gapTaskError', '');
    submit.disabled = true;
    GX.fetch('/governance/deviation-analysis/create-task', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    }).then(function (response) {
      if (response.ok) {
        gapDialog.close();
        GX.toast(t('govDeviation.task.created', 'The task has been created.'), 'success');
        return null;
      }
      return readError(response).then(function (message) {
        setError('gapTaskError', message || t('govDeviation.task.failed', 'Could not create the task.'));
      });
    }).catch(function () {
      setError('gapTaskError', t('govDeviation.task.failed', 'Could not create the task.'));
    }).then(function () { submit.disabled = false; });
  });

  /* ------------------------------------------------------ Make a project (all) */
  var allDialog = $('allTasksDialog');
  var makeBtn = $('makeProjectBtn');
  var allProject = projectModeController('allTasksProjectMode', 'allTasksExistingProjectRow', 'allTasksNewProjectRow', 'allTasksExistingProject', 'allTasksNewProjectName');

  if (makeBtn) {
    makeBtn.addEventListener('click', function () {
      var rows = document.querySelectorAll('tr[data-gx-gap]');
      $('allTasksIntro').textContent = t('govDeviation.all.intro',
        'All {0} proposed tasks will be created and assigned to the selected deviation project and user.', [rows.length]);
      $('allTasksUser').value = '';
      allProject.reset();
      setError('allTasksError', '');
      allDialog.showModal();
    });
  }

  $('allTasksForm').addEventListener('submit', function (event) {
    event.preventDefault();
    var sel = allProject.read();
    var invalid = projectError(sel);
    if (invalid) { setError('allTasksError', invalid); return; }

    var tasks = [];
    Array.prototype.forEach.call(document.querySelectorAll('tr[data-gx-gap]'), function (row) {
      var title = row.getAttribute('data-task-title');
      if (title) {
        tasks.push({
          title: title,
          description: row.getAttribute('data-task-description') || null,
          securityControlId: row.getAttribute('data-control-id') || null
        });
      }
    });
    if (!tasks.length) { setError('allTasksError', t('govDeviation.error.noTasks', 'No tasks to create.')); return; }

    var payload = {
      assignedUserId: $('allTasksUser').value || null,
      projectId: sel.projectId || null,
      newProjectName: sel.newProjectName || null,
      tasks: tasks
    };
    var submit = $('allTasksSubmitBtn');
    setError('allTasksError', '');
    submit.disabled = true;
    GX.fetch('/governance/deviation-analysis/create-all-tasks', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    }).then(function (response) {
      return response.json().catch(function () { return null; }).then(function (data) {
        if (response.ok && data && !data.error) {
          allDialog.close();
          showNotice(t('govDeviation.all.done', '{0} task(s) created in the deviation project.', [data.created]), data.projectId);
        } else {
          var message = data && data.error ? serverError(String(data.error)) : '';
          setError('allTasksError', message || t('govDeviation.all.failed', 'Could not create the tasks.'));
        }
      });
    }).catch(function () {
      setError('allTasksError', t('govDeviation.all.failed', 'Could not create the tasks.'));
    }).then(function () { submit.disabled = false; });
  });
})();
