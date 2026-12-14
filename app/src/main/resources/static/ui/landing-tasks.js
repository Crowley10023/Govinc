/*
 * landing-tasks.js - status control of "My tasks" on the landing page (CR-008 point 8).
 * A menu button per task (the title stays a separate link); a change is shown at once and sent to
 * PUT /api/tasks/{id}/status, rolled back with a message on failure, and announced in a live region.
 * DONE removes the task from the open list with an "Undo" for a few seconds and updates the count badge.
 */
(function () {
  'use strict';

  var host = document.getElementById('gxMyTasks');
  var menu = document.getElementById('gxTaskStatusMenu');
  if (!host || !menu) return;

  var badge = document.getElementById('gxTasksCount');
  var live = document.getElementById('gxTasksLive');
  var empty = document.getElementById('gxTasksEmpty');
  var UNDO_MS = 8000;
  var BADGES = { IDENTIFIED: 'gx-badge--neutral', IN_PROGRESS: 'gx-badge--info', READY_FOR_APPROVAL: 'gx-badge--warning' };
  var BADGE_CLASSES = ['gx-badge--neutral', 'gx-badge--info', 'gx-badge--warning', 'gx-badge--success'];
  var LABELS = {};
  Array.prototype.forEach.call(menu.querySelectorAll('[role="menuitemradio"]'), function (item) {
    LABELS[item.getAttribute('data-status')] = item.textContent.trim();
  });

  var activeTrigger = null;

  function t(key, fallback, params) {
    return window.GX && typeof GX.t === 'function' ? GX.t(key, fallback, params) : fallback;
  }

  function rows() { return Array.prototype.slice.call(host.querySelectorAll('[data-gx-my-task]')); }
  function openRows() { return rows().filter(function (row) { return !row.classList.contains('is-done'); }); }
  function triggerOf(row) { return row.querySelector('[data-gx-status-trigger]'); }
  function titleOf(row) { return row.getAttribute('data-title') || ''; }
  function labelOf(status) { return LABELS[status] || status; }

  function announce(text) {
    if (!live) return;
    live.textContent = '';
    window.setTimeout(function () { live.textContent = text; }, 50);
  }

  function error(message) {
    if (window.GX && typeof GX.toast === 'function') GX.toast(message, 'danger');
  }

  function refresh() {
    if (badge) badge.textContent = String(openRows().length);
    if (empty) empty.hidden = rows().length > 0;
  }

  function setStatus(row, status) {
    row.setAttribute('data-status', status);
    var button = triggerOf(row);
    BADGE_CLASSES.forEach(function (c) { button.classList.remove(c); });
    button.classList.add(BADGES[status] || 'gx-badge--neutral');
    button.querySelector('.gx-statusmenu__label').textContent = labelOf(status);
    button.setAttribute('aria-label', t('landing.tasks.status.button', 'Status: {0}. Change the status of task "{1}".',
      [labelOf(status), titleOf(row)]));
  }

  /* ------------------------------------------------------------ request */
  function send(row, status) {
    var id = row.getAttribute('data-task-id');
    return GX.fetch('/api/tasks/' + encodeURIComponent(id) + '/status', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json', 'Accept': 'application/json' },
      body: JSON.stringify({ status: status })
    }).then(function (response) {
      return response.json().catch(function () { return {}; }).then(function (body) {
        return { ok: response.ok, code: response.status, status: body && body.status };
      });
    }).catch(function () { return { ok: false, code: 0 }; });
  }

  function failureMessage(result, row, status) {
    var title = titleOf(row);
    if (result.code === 403) {
      return t('landing.tasks.status.forbidden', 'You are not allowed to change the status of task "{0}". It is still "{1}".', [title, labelOf(status)]);
    }
    if (result.code === 404) {
      return t('landing.tasks.status.gone', 'Task "{0}" no longer exists. Reload the page.', [title]);
    }
    return t('landing.tasks.status.failed', 'The status of task "{0}" could not be changed. It is still "{1}".', [title, labelOf(status)]);
  }

  function known(status, fallback) {
    return Object.prototype.hasOwnProperty.call(LABELS, status) ? status : fallback;
  }

  function setBusy(row, busy) {
    var button = triggerOf(row);
    row._busy = busy;
    if (busy) {
      row.setAttribute('aria-busy', 'true');
      button.setAttribute('aria-disabled', 'true');
    } else {
      row.removeAttribute('aria-busy');
      button.removeAttribute('aria-disabled');
    }
  }

  /* --------------------------------------------------------- done + undo */
  function parkMenu() {
    if (menu.parentNode !== host) {
      menu.hidden = true;
      host.insertBefore(menu, host.firstChild);
    }
    if (activeTrigger) {
      activeTrigger.setAttribute('aria-expanded', 'false');
      activeTrigger = null;
    }
  }

  function armTimer(row) {
    window.clearTimeout(row._timer);
    row._timer = window.setTimeout(function () { expire(row); }, UNDO_MS);
  }

  function showDone(row, previous) {
    parkMenu();
    row._previous = previous;
    row._hidden = Array.prototype.slice.call(row.children);
    row._hidden.forEach(function (child) { child.hidden = true; });
    row.classList.add('is-done');

    var bar = document.createElement('div');
    bar.className = 'gx-task__undo';
    var text = document.createElement('span');
    text.className = 'gx-task__undo-text';
    text.innerHTML = '<svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-check-circle"/></svg><span></span>';
    text.lastChild.textContent = t('landing.tasks.done.text', 'Task "{0}" marked as done.', [titleOf(row)]);
    var undo = document.createElement('button');
    undo.type = 'button';
    undo.className = 'gx-btn gx-btn--sm gx-btn--secondary';
    undo.setAttribute('data-gx-task-undo', '');
    undo.textContent = t('landing.tasks.done.undo', 'Undo');
    bar.appendChild(text);
    bar.appendChild(undo);
    if (row._busy) undo.setAttribute('aria-disabled', 'true');
    row.appendChild(bar);
    row._bar = bar;

    // The countdown stops while the pointer or the keyboard focus is on the bar
    var pause = function () { window.clearTimeout(row._timer); };
    var resume = function () { if (row._confirmed && !row._busy) armTimer(row); };
    bar.addEventListener('mouseenter', pause);
    bar.addEventListener('focusin', pause);
    bar.addEventListener('mouseleave', resume);
    bar.addEventListener('focusout', function (event) {
      if (!bar.contains(event.relatedTarget)) resume();
    });

    refresh();
    undo.focus();
  }

  function restore(row, status, focusControl) {
    window.clearTimeout(row._timer);
    row._confirmed = false;
    if (row._bar && row._bar.parentNode) row._bar.parentNode.removeChild(row._bar);
    row._bar = null;
    (row._hidden || []).forEach(function (child) { child.hidden = false; });
    row.classList.remove('is-done');
    setStatus(row, status);
    refresh();
    if (focusControl) triggerOf(row).focus();
  }

  function expire(row) {
    if (!row.parentNode || !row.classList.contains('is-done')) return;
    var hadFocus = row.contains(document.activeElement);
    var all = openRows();
    var following = all.filter(function (other) { return row.compareDocumentPosition(other) & Node.DOCUMENT_POSITION_FOLLOWING; })[0];
    var neighbour = following || all[all.length - 1];
    parkMenu();
    row.parentNode.removeChild(row);
    refresh();
    if (hadFocus) {
      if (neighbour) triggerOf(neighbour).focus();
      else if (empty) empty.focus();
    }
  }

  /* ------------------------------------------------------------- change */
  function change(row, status) {
    var previous = row.getAttribute('data-status');
    setBusy(row, true);
    if (status === 'DONE') showDone(row, previous); else setStatus(row, status);

    send(row, status).then(function (result) {
      setBusy(row, false);
      var pendingUndo = row._bar && row._bar.querySelector('[data-gx-task-undo]');
      if (pendingUndo) pendingUndo.removeAttribute('aria-disabled');
      if (!result.ok) {
        // Roll back to the previous status and tell the user
        if (row.classList.contains('is-done')) restore(row, previous, true); else setStatus(row, previous);
        error(failureMessage(result, row, previous));
        return;
      }
      // The stored status is the truth: a stale view is corrected by it
      var stored = known(result.status, status);
      if (stored === 'DONE') {
        if (!row.classList.contains('is-done')) showDone(row, previous);
        row._confirmed = true;
        if (!row._bar.matches(':hover') && !row._bar.contains(document.activeElement)) armTimer(row);
        announce(t('landing.tasks.done.announce', 'Task "{0}" marked as done. {1} open.', [titleOf(row), openRows().length]));
      } else {
        if (row.classList.contains('is-done')) restore(row, stored, true); else setStatus(row, stored);
        announce(t('landing.tasks.status.changed', 'Status of task "{0}" changed to "{1}".', [titleOf(row), labelOf(stored)]));
      }
    });
  }

  function undo(row) {
    if (row._busy || !row._bar) return;
    var button = row._bar.querySelector('[data-gx-task-undo]');
    var target = row._previous;
    row._busy = true;
    button.setAttribute('aria-disabled', 'true');
    send(row, target).then(function (result) {
      row._busy = false;
      button.removeAttribute('aria-disabled');
      var stored = result.ok ? known(result.status, target) : null;
      if (stored && stored !== 'DONE') {
        restore(row, stored, true);
        announce(t('landing.tasks.undo.restored', 'Task "{0}" restored to "{1}".', [titleOf(row), labelOf(stored)]));
        return;
      }
      error(t('landing.tasks.undo.failed', 'Task "{0}" could not be restored. Reload the page to see its current status.', [titleOf(row)]));
      if (!row._bar.matches(':hover') && !row._bar.contains(document.activeElement)) armTimer(row);
    });
  }

  /* --------------------------------------------------------------- menu */
  function menuItems() { return Array.prototype.slice.call(menu.querySelectorAll('[role="menuitemradio"]')); }

  function closeMenu(returnFocus) {
    if (!activeTrigger) return;
    var trigger = activeTrigger;
    menu.hidden = true;
    trigger.setAttribute('aria-expanded', 'false');
    activeTrigger = null;
    if (returnFocus) trigger.focus();
  }

  function openMenu(trigger) {
    closeMenu(false);
    var row = trigger.closest('[data-gx-my-task]');
    var current = row.getAttribute('data-status');
    trigger.parentNode.appendChild(menu);
    menu.hidden = false;
    trigger.setAttribute('aria-expanded', 'true');
    activeTrigger = trigger;
    var items = menuItems();
    items.forEach(function (item) {
      item.setAttribute('aria-checked', String(item.getAttribute('data-status') === current));
    });
    var target = items.filter(function (item) { return item.getAttribute('data-status') === current; })[0] || items[0];
    if (target) target.focus();
  }

  host.addEventListener('keydown', function (event) {
    var trigger = event.target.closest && event.target.closest('[data-gx-status-trigger]');
    if (!trigger) return;
    if ((event.key === 'ArrowDown' || event.key === 'ArrowUp') && trigger.getAttribute('aria-disabled') !== 'true') {
      event.preventDefault();
      openMenu(trigger);
    } else if (event.key === 'Escape' && activeTrigger === trigger) {
      event.preventDefault();
      closeMenu(true);
    }
  });

  menu.addEventListener('keydown', function (event) {
    var items = menuItems();
    var index = items.indexOf(document.activeElement);
    if (event.key === 'ArrowDown') { items[(index + 1) % items.length].focus(); event.preventDefault(); }
    else if (event.key === 'ArrowUp') { items[(index - 1 + items.length) % items.length].focus(); event.preventDefault(); }
    else if (event.key === 'Home') { items[0].focus(); event.preventDefault(); }
    else if (event.key === 'End') { items[items.length - 1].focus(); event.preventDefault(); }
    else if (event.key === 'Escape') { closeMenu(true); event.preventDefault(); }
    else if (event.key === 'Tab') { closeMenu(false); }
  });

  document.addEventListener('click', function (event) {
    var trigger = event.target.closest('#gxMyTasks [data-gx-status-trigger]');
    if (trigger) {
      if (trigger.getAttribute('aria-disabled') === 'true') return;
      if (activeTrigger === trigger) closeMenu(false); else openMenu(trigger);
      return;
    }
    var item = event.target.closest('#gxTaskStatusMenu [role="menuitemradio"]');
    if (item && activeTrigger) {
      var row = activeTrigger.closest('[data-gx-my-task]');
      var status = item.getAttribute('data-status');
      closeMenu(true);
      if (!row._busy && status !== row.getAttribute('data-status')) change(row, status);
      return;
    }
    var undoButton = event.target.closest('#gxMyTasks [data-gx-task-undo]');
    if (undoButton) {
      if (undoButton.getAttribute('aria-disabled') !== 'true') undo(undoButton.closest('[data-gx-my-task]'));
      return;
    }
    closeMenu(false);
  });
}());
