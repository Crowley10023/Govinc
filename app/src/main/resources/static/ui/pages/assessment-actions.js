/*
 * assessment-actions.js - page actions of /assessment/{id} that are not part of the control table:
 * tabs, reports menu, rename, stereotypes, interviewees, governance task for a control, AI management summary,
 * "guide in direct view" switch, re-open, live updates (SSE) and the presence strip.
 *
 * Dialog markup: fragments/assessment/dialogs.html. Needs assessment-details.js (GX.assessmentUi) for dialogs and refresh helpers.
 * Texts: GX.t('<key>', 'English fallback') -> bundle keys js.assessmentDetails.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var ui = GX.assessmentUi = GX.assessmentUi || {};

    function byId(id) { return document.getElementById(id); }

    function showError(el, message) {
        if (!el) return;
        el.textContent = message;
        el.hidden = false;
    }

    function jsonHeaders() { return { 'Content-Type': 'application/json' }; }

    /* ------------------------------------------------------------------ tabs */
    function initTabs() {
        var tabs = Array.prototype.slice.call(document.querySelectorAll('[data-gx-tab]'));
        if (!tabs.length) return;

        function select(name, focus, persist) {
            tabs.forEach(function (tab) {
                var on = tab.getAttribute('data-gx-tab') === name;
                tab.setAttribute('aria-selected', on ? 'true' : 'false');
                tab.tabIndex = on ? 0 : -1;
                var panel = byId(tab.getAttribute('aria-controls'));
                if (panel) panel.hidden = !on;
                if (on && focus) tab.focus();
            });
            if (persist && window.history && history.replaceState) history.replaceState(null, '', '#' + name);
            if (name === 'results' && typeof ui.resizeCharts === 'function') ui.resizeCharts();
        }

        tabs.forEach(function (tab, index) {
            tab.addEventListener('click', function () { select(tab.getAttribute('data-gx-tab'), false, true); });
            tab.addEventListener('keydown', function (e) {
                var next = null;
                if (e.key === 'ArrowRight') next = tabs[(index + 1) % tabs.length];
                else if (e.key === 'ArrowLeft') next = tabs[(index - 1 + tabs.length) % tabs.length];
                else if (e.key === 'Home') next = tabs[0];
                else if (e.key === 'End') next = tabs[tabs.length - 1];
                if (next) {
                    e.preventDefault();
                    select(next.getAttribute('data-gx-tab'), true, true);
                }
            });
        });

        var wanted = (window.location.hash || '').replace('#', '');
        if (wanted && tabs.some(function (t) { return t.getAttribute('data-gx-tab') === wanted; })) select(wanted, false, false);
    }

    /* --------------------------------------------------------- reports menu */
    function initReportsMenu() {
        var btn = byId('reporting-btn');
        var panel = byId('reporting-popup');
        if (!btn || !panel) return;

        function setOpen(open) {
            panel.hidden = !open;
            btn.setAttribute('aria-expanded', open ? 'true' : 'false');
        }
        btn.addEventListener('click', function () { setOpen(panel.hidden); });
        document.addEventListener('click', function (e) {
            if (!panel.hidden && !panel.contains(e.target) && !btn.contains(e.target)) setOpen(false);
        });
        document.addEventListener('keydown', function (e) {
            if (e.key === 'Escape' && !panel.hidden) {
                setOpen(false);
                btn.focus();
            }
        });
        panel.addEventListener('click', function () { setOpen(false); });
    }

    /* --------------------------------------------------------------- rename */
    function initRename() {
        var openBtn = byId('assessment-rename-btn');
        var form = byId('rename-form');
        if (!openBtn || !form) return;
        var input = byId('rename-input');
        var errorEl = byId('rename-error');

        openBtn.addEventListener('click', function () {
            input.value = byId('assessment-name-display').textContent.trim();
            errorEl.hidden = true;
            ui.openDialog('rename-dialog');
            setTimeout(function () { input.focus(); input.select(); }, 50);
        });

        form.addEventListener('submit', function (e) {
            e.preventDefault();
            var newName = input.value.trim();
            if (!newName) {
                showError(errorEl, GX.t('assessmentDetails.rename.empty', 'Name must not be empty.'));
                return;
            }
            GX.fetch('/assessment/' + window.assessmentId + '/rename', {
                method: 'POST',
                headers: jsonHeaders(),
                body: JSON.stringify({ name: newName })
            }).then(function (r) {
                if (!r.ok) throw new Error('rename failed');
                return r.json();
            }).then(function (data) {
                byId('assessment-name-display').textContent = data.name;
                var title = byId('assessment-title');
                if (title) title.textContent = data.name;
                var crumb = document.querySelector('.gx-breadcrumb [aria-current="page"]');
                if (crumb) crumb.textContent = data.name;
                ui.closeDialog('rename-dialog');
            }).catch(function () {
                showError(errorEl, GX.t('assessmentDetails.rename.failed', 'Could not rename the assessment.'));
            });
        });
    }

    /* ---------------------------------------------------------- stereotypes */
    function initStereotypes() {
        var openBtn = byId('choose-stereotypes-btn');
        if (!openBtn) return;
        var assigned = new Set(window.assignedStereotypeIds || []);

        openBtn.addEventListener('click', function () {
            var list = byId('stereotype-check-list');
            list.innerHTML = '';
            var available = window.availableStereotypes || [];
            if (!available.length) {
                var empty = document.createElement('p');
                empty.className = 'gx-hint';
                empty.textContent = GX.t('assessmentDetails.stereotypes.none', 'No stereotypes available for this catalog.');
                list.appendChild(empty);
            } else {
                available.forEach(function (st) {
                    var label = document.createElement('label');
                    label.className = 'gx-check-row';
                    var cb = document.createElement('input');
                    cb.type = 'checkbox';
                    cb.className = 'stereotype-cb';
                    cb.value = st.id;
                    cb.checked = assigned.has(st.id);
                    var span = document.createElement('span');
                    span.textContent = st.name + (st.description ? ' — ' + st.description : '');
                    label.appendChild(cb);
                    label.appendChild(span);
                    list.appendChild(label);
                });
            }
            ui.openDialog('stereotype-dialog');
        });

        byId('stereotype-save-btn').addEventListener('click', function () {
            var ids = Array.prototype.map.call(document.querySelectorAll('.stereotype-cb:checked'), function (cb) { return parseInt(cb.value, 10); });
            GX.fetch('/assessment/' + window.assessmentId + '/stereotypes', {
                method: 'PUT', headers: jsonHeaders(), body: JSON.stringify(ids)
            }).then(function (r) {
                if (r.ok) window.location.reload();
                else GX.toast(GX.t('assessmentDetails.stereotypes.saveFailed', 'Failed to save the stereotypes.'), 'danger');
            });
        });
    }

    /* ---------------------------------------------------------- interviewees */
    function initInterviewees() {
        var openBtn = byId('choose-interviewees-btn');
        if (!openBtn) return;
        openBtn.addEventListener('click', function () { ui.openDialog('interviewee-dialog'); });
        byId('interviewee-save-btn').addEventListener('click', function () {
            var ids = Array.prototype.map.call(document.querySelectorAll('.interviewee-cb:checked'), function (cb) { return parseInt(cb.value, 10); });
            GX.fetch('/assessment/' + window.assessmentId + '/interviewees', {
                method: 'PUT', headers: jsonHeaders(), body: JSON.stringify(ids)
            }).then(function (r) {
                if (r.ok) window.location.reload();
                else GX.toast(GX.t('assessmentDetails.interviewees.saveFailed', 'Failed to save the interviewees.'), 'danger');
            });
        });
    }

    /* ---------------------------------------------------- governance task */
    function initControlTask() {
        var form = byId('ctrl-task-form');
        if (!form) return;
        var errorEl = byId('ctrlTaskError');

        document.addEventListener('click', function (e) {
            var btn = e.target.closest && e.target.closest('[data-gx-ctrl-task]');
            if (!btn) return;
            var controlName = btn.getAttribute('data-control-name') || '';
            byId('ctrlTaskControlId').value = btn.getAttribute('data-control-id');
            byId('ctrlTaskControlName').textContent = controlName;
            byId('ctrlTaskTitle').value = GX.t('assessmentDetails.task.defaultTitle', 'Check {0}', [controlName]);
            byId('ctrlTaskDescription').value = '';
            byId('ctrlTaskProject').value = '';
            byId('ctrlTaskUser').value = '';
            byId('ctrlTaskDueDate').value = '';
            errorEl.hidden = true;
            ui.openDialog('ctrl-task-dialog');
            byId('ctrlTaskTitle').focus();
        });

        // Preselect the project owner as assignee
        byId('ctrlTaskProject').addEventListener('change', function () {
            var sel = this;
            var opt = sel.options[sel.selectedIndex];
            var ownerId = opt ? opt.getAttribute('data-owner-id') : '';
            if (ownerId) byId('ctrlTaskUser').value = ownerId;
        });

        form.addEventListener('submit', function (e) {
            e.preventDefault();
            var title = byId('ctrlTaskTitle').value.trim();
            var projectId = byId('ctrlTaskProject').value;
            if (!title) { showError(errorEl, GX.t('assessmentDetails.task.titleRequired', 'Task title is required.')); return; }
            if (!projectId) { showError(errorEl, GX.t('assessmentDetails.task.projectRequired', 'A project must be selected.')); return; }
            errorEl.hidden = true;
            GX.fetch('/governance/tasks/create', {
                method: 'POST',
                headers: jsonHeaders(),
                body: JSON.stringify({
                    title: title,
                    description: byId('ctrlTaskDescription').value.trim() || null,
                    projectId: projectId,
                    assignedUserId: byId('ctrlTaskUser').value || null,
                    securityControlId: byId('ctrlTaskControlId').value || null,
                    dueDate: byId('ctrlTaskDueDate').value || null
                })
            }).then(function (r) {
                if (r.ok) {
                    ui.closeDialog('ctrl-task-dialog');
                    GX.toast(GX.t('assessmentDetails.task.created', 'Task created.'), 'success');
                } else {
                    showError(errorEl, GX.t('assessmentDetails.task.createFailed', 'Failed to create the task.'));
                }
            }).catch(function () {
                showError(errorEl, GX.t('assessmentDetails.task.createFailed', 'Failed to create the task.'));
            });
        });
    }

    /* ----------------------------------------------- AI management summary */
    function initManagementSummary() {
        var btn = byId('update-management-summary-btn');
        if (!btn) return;
        var statusEl = byId('management-summary-status');
        var textEl = byId('management-summary-text');

        function clearLater() { setTimeout(function () { statusEl.textContent = ''; }, 4000); }

        btn.addEventListener('click', function () {
            btn.disabled = true;
            statusEl.textContent = GX.t('assessmentDetails.mgmt.generating', 'Generating summary…');
            GX.fetch('/assessment/' + window.assessmentId + '/management-summary', {
                method: 'POST', headers: jsonHeaders()
            }).then(function (r) { return r.json(); })
              .then(function (data) {
                  btn.disabled = false;
                  if (data.summary) {
                      textEl.innerHTML = data.summary;
                      statusEl.textContent = GX.t('assessmentDetails.mgmt.updated', 'Summary updated.');
                  } else {
                      statusEl.textContent = GX.t('assessmentDetails.mgmt.error', 'Error: {0}',
                          [data.error || GX.t('assessmentDetails.mgmt.unknownError', 'Unknown error')]);
                  }
                  clearLater();
              })
              .catch(function () {
                  btn.disabled = false;
                  statusEl.textContent = GX.t('assessmentDetails.mgmt.requestFailed', 'Request failed.');
              });
        });
    }

    /* --------------------------------------------------- guide in direct view */
    function initGuideVisible() {
        var toggle = byId('guide-visible-toggle');
        if (!toggle) return;
        var statusEl = byId('guide-visible-status');
        toggle.addEventListener('change', function () {
            GX.fetch('/assessment/' + window.assessmentId + '/guide-visible', {
                method: 'POST',
                headers: jsonHeaders(),
                body: JSON.stringify({ guideVisibleInDirect: toggle.checked })
            }).then(function (r) { return r.json(); })
              .then(function () {
                  statusEl.textContent = GX.t('assessmentDetails.guideVisible.saved', 'Saved');
                  setTimeout(function () { statusEl.textContent = ''; }, 2000);
              })
              .catch(function () {
                  statusEl.textContent = GX.t('assessmentDetails.guideVisible.error', 'Error saving');
                  toggle.checked = !toggle.checked;
              });
        });
    }

    /* ---------------------------------------------------------------- re-open */
    function initReopen() {
        var btn = byId('reopen-assessment-btn');
        if (!btn) return;
        btn.addEventListener('click', function () {
            GX.confirm({
                title: GX.t('assessmentDetails.reopen.title', 'Re-open assessment'),
                message: GX.t('assessmentDetails.reopen.message', 'Are you sure you want to re-open this assessment? It returns to the open status and can be edited again.'),
                confirmLabel: GX.t('assessmentDetails.reopen.confirm', 'Re-open assessment')
            }).then(function (yes) {
                if (!yes) return;
                btn.disabled = true;
                function failed() {
                    GX.toast(GX.t('assessmentDetails.reopen.error', 'Error re-opening the assessment. Please try again.'), 'danger');
                    btn.disabled = false;
                }
                GX.fetch('/assessment/' + window.assessmentId + '/reopen', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/x-www-form-urlencoded' }
                }).then(function (response) {
                    if (response.ok) window.location.href = '/assessment/' + window.assessmentId;
                    else failed();
                }).catch(failed);
            });
        });
    }

    /* ------------------------------------------- live updates and presence */
    function initLive() {
        var source = null;
        var retryTimer = null;
        var retryDelay = 2000;

        function flash(el) {
            el.classList.remove('gx-flash');
            void el.offsetWidth; // restart the animation when it is already running
            el.classList.add('gx-flash');
            el.addEventListener('animationend', function () { el.classList.remove('gx-flash'); }, { once: true });
        }

        function applyInlineUpdate(data) {
            var answers = data.controlAnswers || {};
            var comments = data.comments || {};
            var notApplicable = data.notApplicable || {};
            var changed = false;

            Object.keys(notApplicable).forEach(function (cid) {
                var row = document.querySelector('tr[data-control-id="' + cid + '"]');
                if (row && ui.setRowNotApplicableState) ui.setRowNotApplicableState(row, !!notApplicable[cid]);
            });
            // Skip focused and disabled (org service inherited) answers
            document.querySelectorAll('select.answer-select').forEach(function (sel) {
                var cid = sel.getAttribute('data-control-id');
                if (!cid || document.activeElement === sel || sel.disabled) return;
                var newVal = answers[cid] != null ? String(answers[cid]) : '';
                if (sel.value !== newVal) {
                    sel.value = newVal;
                    changed = true;
                    flash(sel);
                }
            });
            // Skip focused, disabled or mid-save comments
            document.querySelectorAll('textarea.comment-textarea').forEach(function (ta) {
                var cid = ta.getAttribute('data-control-id');
                if (!cid || document.activeElement === ta || ta.disabled) return;
                if (window._commentSaveTimers && window._commentSaveTimers[cid]) return;
                var newText = comments[cid] != null ? comments[cid] : '';
                if (ta.value !== newText) {
                    ta.value = newText;
                    flash(ta);
                }
            });
            if (ui.updateAnsweredCount) ui.updateAnsweredCount();
            if (changed) {
                if (ui.checkDomainCompleteness) ui.checkDomainCompleteness();
                if (ui.debouncedUpdateMaturityChart) ui.debouncedUpdateMaturityChart();
                if (ui.debouncedUpdatePieChart) ui.debouncedUpdatePieChart();
                if (ui.applyFilters) ui.applyFilters();
            }
        }

        function avatar(name, isSelf, label) {
            var av = document.createElement('span');
            av.className = 'gx-presence__avatar' + (isSelf ? ' gx-presence__avatar--self' : '');
            av.setAttribute('role', 'img');
            av.setAttribute('aria-label', label);
            av.title = label;
            av.textContent = name ? name.charAt(0).toUpperCase() : '?';
            return av;
        }

        function renderPresence(users) {
            var strip = byId('presence-strip');
            if (!strip) return;
            strip.innerHTML = '';
            var myName = window.currentUserDisplayName || '';
            // The current user comes first (green = you, live updates are connected)
            strip.appendChild(avatar(myName, true, myName
                ? GX.t('assessmentDetails.presence.you', '{0} (you)', [myName])
                : GX.t('assessmentDetails.presence.youShort', 'You')));
            (users || []).forEach(function (name) {
                if (myName && name === myName) return;
                strip.appendChild(avatar(name, false, name));
            });
        }

        function start() {
            var id = window.assessmentId;
            if (!id) return;
            if (source) { source.close(); source = null; }
            source = new EventSource('/assessment/' + id + '/events', { withCredentials: true });
            var current = source;
            current.onopen = function () { retryDelay = 2000; };
            current.addEventListener('update', function (e) {
                try { applyInlineUpdate(JSON.parse(e.data)); } catch (ex) { /* ignore malformed event */ }
            });
            current.addEventListener('presence', function (e) {
                try { renderPresence(JSON.parse(e.data)); } catch (ex) { /* ignore malformed event */ }
            });
            current.onerror = function () {
                if (source !== current || current.readyState !== EventSource.CLOSED || retryTimer) return;
                retryTimer = setTimeout(function () {
                    retryTimer = null;
                    start();
                }, retryDelay);
                retryDelay = Math.min(retryDelay * 2, 30000);
            };
        }

        renderPresence([]);
        setTimeout(start, 500);
        window.addEventListener('beforeunload', function () {
            if (retryTimer) { clearTimeout(retryTimer); retryTimer = null; }
            if (source) { source.close(); source = null; }
        });
    }

    document.addEventListener('DOMContentLoaded', function () {
        initTabs();
        initReportsMenu();
        initRename();
        initStereotypes();
        initInterviewees();
        initControlTask();
        initManagementSummary();
        initGuideVisible();
        initReopen();
        initLive();
    });
})();
