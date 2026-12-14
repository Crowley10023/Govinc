/*
 * governance-task-common.js - create/edit/delete dialog, quick status menu and flash toast for governance tasks.
 * Shared by /governance/tasks and /governance/projects/{id} (markup: fragments/governance-tasks.html).
 */
(function () {
  'use strict';

  var FLASH_KEY = 'gx.gov.flash.v1';
  var BADGES = {
    IDENTIFIED: 'gx-badge--neutral',
    IN_PROGRESS: 'gx-badge--info',
    READY_FOR_APPROVAL: 'gx-badge--warning',
    DONE: 'gx-badge--success'
  };
  var BADGE_CLASSES = Object.keys(BADGES).map(function (k) { return BADGES[k]; });

  function t(key, fallback, params) { return GX.t(key, fallback, params); }
  function byId(id) { return document.getElementById(id); }

  function flashAndReload(message) {
    try { window.sessionStorage.setItem(FLASH_KEY, message); } catch (e) { /* storage unavailable */ }
    window.location.reload();
  }

  try {
    var pending = window.sessionStorage.getItem(FLASH_KEY);
    if (pending) {
      window.sessionStorage.removeItem(FLASH_KEY);
      GX.toast(pending, 'success');
    }
  } catch (e) { /* storage unavailable */ }

  function send(url, method, payload) {
    var options = { method: method, headers: {} };
    if (payload !== undefined) {
      options.headers['Content-Type'] = 'application/json';
      options.body = JSON.stringify(payload);
    }
    return GX.fetch(url, options);
  }

  /* ------------------------------------------------------------ task dialog */
  var dialog = byId('taskDialog');
  var form = byId('taskForm');

  if (dialog && form) {
    var withProject = dialog.getAttribute('data-with-project') === 'true';
    var fixedProjectId = dialog.getAttribute('data-project-id') || '';
    var el = {
      id: byId('taskId'),
      title: byId('taskTitle'),
      titleError: byId('taskTitleError'),
      description: byId('taskDescription'),
      statusField: byId('taskStatusField'),
      status: byId('taskStatus'),
      user: byId('taskUser'),
      dueDate: byId('taskDueDate'),
      project: byId('taskProject'),
      projectError: byId('taskProjectError'),
      projectRequired: byId('taskProjectRequired'),
      control: byId('taskControl'),
      catalog: byId('taskCatalog'),
      assessment: byId('taskAssessment'),
      error: byId('taskFormError'),
      heading: byId('taskDialogTitle'),
      submit: byId('taskSubmit')
    };
    var linkButtons = Array.prototype.slice.call(dialog.querySelectorAll('[data-link-type]'));
    var linkPanels = Array.prototype.slice.call(dialog.querySelectorAll('[data-link-panel]'));
    var statusButtons = Array.prototype.slice.call(dialog.querySelectorAll('#taskStatusGroup [data-status]'));
    var busy = false;

    var setLinkType = function (type) {
      linkButtons.forEach(function (b) {
        b.setAttribute('aria-pressed', b.getAttribute('data-link-type') === type ? 'true' : 'false');
      });
      linkPanels.forEach(function (p) { p.hidden = p.getAttribute('data-link-panel') !== type; });
    };
    var activeLinkType = function () {
      var active = linkButtons.filter(function (b) { return b.getAttribute('aria-pressed') === 'true'; })[0];
      return active ? active.getAttribute('data-link-type') : 'none';
    };
    var setStatus = function (status) {
      el.status.value = status || '';
      statusButtons.forEach(function (b) {
        b.setAttribute('aria-pressed', b.getAttribute('data-status') === status ? 'true' : 'false');
      });
    };
    var clearErrors = function () {
      el.titleError.hidden = true;
      el.title.removeAttribute('aria-invalid');
      if (el.projectError) {
        el.projectError.hidden = true;
        el.project.removeAttribute('aria-invalid');
      }
      el.error.hidden = true;
      el.error.textContent = '';
    };
    var showError = function (message) {
      el.error.textContent = message;
      el.error.hidden = false;
    };
    var setMode = function (mode) {
      var edit = mode === 'edit';
      el.heading.textContent = dialog.getAttribute(edit ? 'data-title-edit' : 'data-title-create');
      el.submit.textContent = dialog.getAttribute(edit ? 'data-submit-edit' : 'data-submit-create');
      el.statusField.hidden = !edit;
      if (el.projectRequired) el.projectRequired.hidden = edit;
      if (el.project) {
        el.project.options[0].textContent = dialog.getAttribute(edit ? 'data-project-none-edit' : 'data-project-none-create');
      }
    };

    var openCreate = function () {
      form.reset();
      clearErrors();
      el.id.value = '';
      setMode('create');
      setStatus('');
      setLinkType('none');
      dialog.showModal();
      el.title.focus();
    };

    var openEdit = function (item) {
      form.reset();
      clearErrors();
      el.id.value = item.getAttribute('data-task-id');
      el.title.value = item.getAttribute('data-title') || '';
      el.description.value = item.getAttribute('data-description') || '';
      setMode('edit');
      setStatus(item.getAttribute('data-status') || '');
      el.user.value = item.getAttribute('data-user-id') || '';
      if (el.project) el.project.value = item.getAttribute('data-project-id') || '';
      el.dueDate.value = item.getAttribute('data-due-date') || '';
      var controlId = item.getAttribute('data-control-id') || '';
      var catalogId = item.getAttribute('data-catalog-id') || '';
      var assessmentId = item.getAttribute('data-assessment-id') || '';
      setLinkType(assessmentId ? 'assessment' : (controlId ? 'control' : (catalogId ? 'catalog' : 'none')));
      if (controlId) el.control.value = controlId;
      if (catalogId) el.catalog.value = catalogId;
      if (assessmentId) el.assessment.value = assessmentId;
      dialog.showModal();
      el.title.focus();
    };

    var buildPayload = function (editing, title, projectId) {
      var linkType = activeLinkType();
      var payload = {
        title: title,
        description: el.description.value.trim() || null,
        assignedUserId: el.user.value || null,
        projectId: projectId || null,
        securityControlId: linkType === 'control' ? (el.control.value || null) : null,
        securityCatalogId: linkType === 'catalog' ? (el.catalog.value || null) : null,
        assessmentId: linkType === 'assessment' ? (el.assessment.value || null) : null,
        dueDate: el.dueDate.value || null
      };
      if (editing) payload.status = el.status.value;
      return payload;
    };

    form.addEventListener('submit', function (event) {
      event.preventDefault();
      if (busy) return;
      clearErrors();
      var taskId = el.id.value;
      var editing = !!taskId;
      var title = el.title.value.trim();
      if (!title) {
        el.titleError.hidden = false;
        el.title.setAttribute('aria-invalid', 'true');
        el.title.focus();
        return;
      }
      var projectId = withProject ? el.project.value : fixedProjectId;
      if (withProject && !editing && !projectId) {
        el.projectError.hidden = false;
        el.project.setAttribute('aria-invalid', 'true');
        el.project.focus();
        return;
      }
      var payload = buildPayload(editing, title, projectId);
      busy = true;
      el.submit.disabled = true;
      var request = editing ? send('/governance/tasks/' + encodeURIComponent(taskId), 'PUT', payload)
        : send('/governance/tasks/create', 'POST', payload);
      request.then(function (response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        flashAndReload(editing ? t('govTasks.saved', 'Task saved.') : t('govTasks.created', 'Task created.'));
      }).catch(function () {
        busy = false;
        el.submit.disabled = false;
        showError(editing ? t('govTasks.error.save', 'Failed to save the task.')
          : t('govTasks.error.create', 'Failed to create the task.'));
      });
    });

    linkButtons.forEach(function (b) {
      b.addEventListener('click', function () { setLinkType(b.getAttribute('data-link-type')); });
    });
    statusButtons.forEach(function (b) {
      b.addEventListener('click', function () { setStatus(b.getAttribute('data-status')); });
    });
    document.addEventListener('click', function (event) {
      var create = event.target.closest('[data-gx-task-create]');
      if (create) { openCreate(); return; }
      var edit = event.target.closest('[data-gx-task-edit]');
      if (edit) { openEdit(edit.closest('[data-gx-task]')); return; }
      var item = event.target.closest('[data-gx-task]');
      if (item && !event.target.closest('a, button, input, select, textarea, label, ul')) openEdit(item);
    });
  }

  /* ----------------------------------------------------------------- delete */
  document.addEventListener('click', function (event) {
    var btn = event.target.closest('[data-gx-task-delete]');
    if (!btn) return;
    var item = btn.closest('[data-gx-task]');
    GX.confirm({
      title: t('govTasks.delete.title', 'Delete task?'),
      message: t('govTasks.delete.text', 'Are you sure you want to delete the task "{0}"? This action cannot be undone.',
        [item.getAttribute('data-title') || '']),
      confirmLabel: t('govTasks.delete.confirm', 'Delete'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      send('/governance/tasks/' + encodeURIComponent(item.getAttribute('data-task-id')), 'DELETE')
        .then(function (response) {
          if (!response.ok) throw new Error('HTTP ' + response.status);
          flashAndReload(t('govTasks.deleted', 'Task deleted.'));
        })
        .catch(function () { GX.toast(t('govTasks.error.delete', 'Failed to delete the task.'), 'danger'); });
    });
  });

  /* ------------------------------------------------------------ status menu */
  var menu = byId('govStatusMenu');
  var activeTrigger = null;

  function closeMenu(returnFocus) {
    if (!menu || !activeTrigger) return;
    menu.hidden = true;
    activeTrigger.setAttribute('aria-expanded', 'false');
    if (returnFocus) activeTrigger.focus();
    activeTrigger = null;
  }

  function menuItems() { return Array.prototype.slice.call(menu.querySelectorAll('[role="menuitem"]')); }

  function openMenu(trigger) {
    closeMenu(false);
    var current = trigger.closest('[data-gx-task]').getAttribute('data-status');
    trigger.parentNode.appendChild(menu);
    menu.hidden = false;
    trigger.setAttribute('aria-expanded', 'true');
    activeTrigger = trigger;
    var items = menuItems();
    items.forEach(function (i) {
      if (i.getAttribute('data-status') === current) i.setAttribute('aria-current', 'true');
      else i.removeAttribute('aria-current');
    });
    var focusTarget = items.filter(function (i) { return i.getAttribute('data-status') === current; })[0] || items[0];
    if (focusTarget) focusTarget.focus();
  }

  function applyStatus(itemButton) {
    var trigger = activeTrigger;
    var status = itemButton.getAttribute('data-status');
    var label = itemButton.textContent;
    var task = trigger.closest('[data-gx-task]');
    var taskId = task.getAttribute('data-task-id');
    closeMenu(true);
    if (task.getAttribute('data-status') === status) return;
    send('/governance/tasks/' + encodeURIComponent(taskId) + '/status', 'PUT', { status: status })
      .then(function (response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        trigger.classList.add('is-updating');
        window.setTimeout(function () {
          BADGE_CLASSES.forEach(function (c) { trigger.classList.remove(c); });
          trigger.classList.add(BADGES[status] || 'gx-badge--neutral');
          trigger.querySelector('.gx-statusmenu__label').textContent = label;
          task.setAttribute('data-status', status);
          trigger.classList.remove('is-updating');
          document.dispatchEvent(new CustomEvent('gx:task-status-changed'));
        }, 260);
        GX.toast(t('govTasks.status.updated', 'Status updated.'), 'success', 2500);
      })
      .catch(function () { GX.toast(t('govTasks.error.status', 'Failed to update the status.'), 'danger'); });
  }

  if (menu) {
    document.addEventListener('click', function (event) {
      var trigger = event.target.closest('[data-gx-status-trigger]');
      if (trigger) {
        if (activeTrigger === trigger) closeMenu(false); else openMenu(trigger);
        return;
      }
      var itemButton = event.target.closest('#govStatusMenu [role="menuitem"]');
      if (itemButton) { applyStatus(itemButton); return; }
      closeMenu(false);
    });
    menu.addEventListener('keydown', function (event) {
      var items = menuItems();
      var index = items.indexOf(document.activeElement);
      if (event.key === 'ArrowDown') { items[(index + 1) % items.length].focus(); event.preventDefault(); }
      else if (event.key === 'ArrowUp') { items[(index - 1 + items.length) % items.length].focus(); event.preventDefault(); }
      else if (event.key === 'Escape') { closeMenu(true); event.preventDefault(); }
      else if (event.key === 'Tab') { closeMenu(false); }
    });
  }
})();
