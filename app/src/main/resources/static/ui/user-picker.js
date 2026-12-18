/*
 * user-picker.js - behaviour of the user picker dialog (templates/fragments/user-picker.html):
 * local users (filter) and corporate directory search (/users/azure/search, /users/azure/resolve).
 *
 * Single select (fragment "picker"): the user is chosen with a button, corporate directory users are resolved to local users.
 *   var picker = GX.userPicker(document.getElementById('leaderPicker'), { onPick: function (user) { user.id; user.name; } });
 *   picker.open();
 *
 * Multi select (fragment "multiPicker"): checkboxes, select all, confirm button with the number of selected entries.
 *   var picker = GX.userPicker(document.getElementById('emailPicker'), {
 *     requireEmail: true,                      // local entries without e-mail cannot be selected (corporate entries always need one)
 *     onConfirm: function (entries, picker) {  // return false to keep the dialog open (e.g. after picker.setFeedback(text, true))
 *       // entry: { source: 'local', id, name, email, group } or { source: 'corp', id: null, name, email, raw }
 *       // raw = the unmodified corporate directory result, no resolution to a local user takes place
 *     }
 *   });
 *   picker.setLocalEntries([{ id: '7', name: 'Ann', email: 'ann@x.org', group: 'Assigned users' }]);   // group is optional
 *   picker.open('local' | 'corp');
 */
(function () {
  'use strict';

  var GX = window.GX = window.GX || {};

  function t(key, fallback, params) {
    return typeof GX.t === 'function' ? GX.t(key, fallback, params) : (fallback || key);
  }

  function toast(message, type) {
    if (typeof GX.toast === 'function') GX.toast(message, type);
  }

  function hasMail(mail) {
    return !!mail && mail.indexOf('@') > 0;
  }

  GX.userPicker = function (dialog, options) {
    if (!dialog) return null;
    var opts = options || {};
    var multi = dialog.hasAttribute('data-up-multi');
    var pickLabel = dialog.getAttribute('data-pick-label') || '';
    var busyLabel = dialog.getAttribute('data-busy-label') || '';
    var confirmLabel = dialog.getAttribute('data-confirm-label') || '';

    function $(selector) { return dialog.querySelector(selector); }
    function $$(selector) { return Array.prototype.slice.call(dialog.querySelectorAll(selector)); }

    var tabs = $$('[data-up-tab]');
    var filter = $('[data-up-filter]');
    var query = $('[data-up-query]');
    var searchBtn = $('[data-up-search]');
    var status = $('[data-up-status]');
    var corpTable = $('[data-up-corp-table]');
    var corpBody = $('[data-up-corp-body]');
    var corpEmpty = $('[data-up-corp-empty]');
    var localBody = $('[data-up-local-body]');
    var localEmpty = $('[data-up-local-empty]');
    var localTable = localBody ? localBody.closest('table') : null;
    var confirmBtn = $('[data-up-confirm]');
    var feedback = $('[data-up-feedback]');
    var countLive = $('[data-up-count]');

    var localEntries = [];
    var registry = {};          // key -> entry of the rows currently or recently rendered (multi select)
    var selection = new Map();  // key -> entry, in selection order (multi select)
    var searchSeq = 0;

    function selectTab(name, focus) {
      tabs.forEach(function (tab) {
        var on = tab.getAttribute('data-up-tab') === name;
        tab.setAttribute('aria-selected', on ? 'true' : 'false');
        tab.tabIndex = on ? 0 : -1;
        if (on && focus) tab.focus();
      });
      $$('[data-up-panel]').forEach(function (panel) {
        panel.hidden = panel.getAttribute('data-up-panel') !== name;
      });
      var field = name === 'corp' ? query : filter;
      // Arrow-key navigation keeps the focus on the tab; opening or a click moves it to the search field
      if (field && !focus) window.setTimeout(function () { field.focus(); }, 30);
    }

    function setStatus(text, isError) {
      status.textContent = text || '';
      status.classList.toggle('gx-field-error', !!isError);
    }

    function setFeedback(text, isError) {
      if (!feedback) return;
      feedback.textContent = text || '';
      feedback.classList.toggle('gx-field-error', !!isError);
    }

    function pick(id, name) {
      if (typeof opts.onPick === 'function') opts.onPick({ id: String(id), name: name });
      dialog.close();
    }

    /* ------------------------------------------------------ multi select helpers */
    function newCell(text) {
      var cell = document.createElement('td');
      cell.textContent = text;
      return cell;
    }

    function checkCell(key, label, disabled, title) {
      var cell = document.createElement('td');
      cell.className = 'gx-table__check';
      var box = document.createElement('input');
      box.type = 'checkbox';
      box.setAttribute('data-up-check', key);
      box.setAttribute('aria-label', t('userPicker.selectRow', 'Select {0}', [label]));
      box.checked = selection.has(key);
      if (disabled) {
        box.disabled = true;
        box.title = title || '';
      }
      cell.appendChild(box);
      return cell;
    }

    function panelBoxes(panel) {
      var scope = panel === 'corp' ? corpBody : localBody;
      return Array.prototype.slice.call(scope.querySelectorAll('input[data-up-check]')).filter(function (box) {
        var row = box.closest('tr');
        return !box.disabled && !(row && row.hidden);
      });
    }

    function syncSelectAll(panel) {
      var master = $('[data-up-select-all="' + panel + '"]');
      if (!master) return;
      var boxes = panelBoxes(panel);
      var checked = boxes.filter(function (box) { return box.checked; }).length;
      master.checked = boxes.length > 0 && checked === boxes.length;
      master.indeterminate = checked > 0 && checked < boxes.length;
      master.disabled = boxes.length === 0;
    }

    function updateSelection() {
      var count = selection.size;
      if (confirmBtn) {
        confirmBtn.disabled = count === 0;
        confirmBtn.textContent = count ? t('userPicker.confirmCount', '{0} ({1})', [confirmLabel, count]) : confirmLabel;
      }
      if (countLive) countLive.textContent = count ? t('userPicker.selected', '{0} selected', [count]) : '';
      syncSelectAll('local');
      syncSelectAll('corp');
    }

    function toggleKey(key, on) {
      if (on && registry[key]) selection.set(key, registry[key]); else selection.delete(key);
    }

    function confirm() {
      if (!selection.size || typeof opts.onConfirm !== 'function') return;
      var entries = Array.from(selection.values());
      var result = opts.onConfirm(entries, api);
      if (result !== false) dialog.close();
    }

    /* ----------------------------------------------------------- local users */
    function renderLocalEntries() {
      localBody.textContent = '';
      var groups = [];
      localEntries.forEach(function (entry) {
        var name = entry.group || '';
        var group = groups.find(function (g) { return g.name === name; });
        if (!group) { group = { name: name, entries: [] }; groups.push(group); }
        group.entries.push(entry);
      });
      groups.forEach(function (group) {
        if (group.name) {
          var head = document.createElement('tr');
          head.className = 'gx-table__group';
          head.setAttribute('data-up-group-head', '');
          var th = document.createElement('th');
          th.scope = 'rowgroup';
          th.colSpan = 3;
          th.textContent = group.name;
          head.appendChild(th);
          localBody.appendChild(head);
        }
        group.entries.forEach(function (entry) {
          var key = 'l:' + (entry.id != null && entry.id !== '' ? entry.id : (entry.email || '').toLowerCase());
          var name = entry.name || t('userPicker.unknown', '(unknown)');
          var noMail = !entry.email;
          registry[key] = { source: 'local', id: entry.id != null ? String(entry.id) : null, name: entry.name || '', email: entry.email || '', group: entry.group || '' };
          var row = document.createElement('tr');
          row.setAttribute('data-name', entry.name || '');
          row.setAttribute('data-email', entry.email || '');
          row.appendChild(checkCell(key, name, noMail && !!opts.requireEmail, t('userPicker.noEmailHint', 'This user has no e-mail address.')));
          row.appendChild(newCell(name));
          row.appendChild(newCell(noMail ? t('userPicker.noEmail', '(no e-mail)') : entry.email));
          localBody.appendChild(row);
        });
      });
    }

    function applyFilter() {
      var q = GX.normalize ? GX.normalize(filter.value) : filter.value.toLowerCase().trim();
      var visible = 0;
      var head = null;
      var headVisible = 0;
      function closeHead() { if (head) head.hidden = headVisible === 0; }
      $$('[data-up-local-body] tr').forEach(function (row) {
        if (row.hasAttribute('data-up-group-head')) {
          closeHead();
          head = row;
          headVisible = 0;
          return;
        }
        var haystack = (row.getAttribute('data-name') || '') + ' ' + (row.getAttribute('data-email') || '');
        if (GX.normalize) haystack = GX.normalize(haystack); else haystack = haystack.toLowerCase();
        var show = !q || haystack.indexOf(q) !== -1;
        row.hidden = !show;
        if (show) { visible++; headVisible++; }
      });
      closeHead();
      localEmpty.hidden = visible !== 0;
      if (multi) {
        if (localTable) localTable.hidden = localEntries.length === 0;
        syncSelectAll('local');
      }
    }

    /* ------------------------------------------------------- corporate directory */
    function search() {
      var text = query.value.trim();
      if (!text) {
        setStatus(t('orgUnits.userPicker.enterTerm', 'Please enter a search term.'), true);
        return;
      }
      var seq = ++searchSeq;
      searchBtn.disabled = true;
      setStatus(t('orgUnits.userPicker.searching', 'Searching…'));
      corpTable.hidden = true;
      corpEmpty.hidden = true;
      GX.fetch('/users/azure/search', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ query: text })
      }).then(function (response) { return response.json(); })
        .then(function (data) {
          if (seq !== searchSeq) return;
          searchBtn.disabled = false;
          if (data.error) { setStatus(data.error, true); return; }
          var results = data.results || [];
          setStatus(t('orgUnits.userPicker.results', '{0} result(s) found.', [results.length]));
          renderResults(results);
        })
        .catch(function (error) {
          if (seq !== searchSeq) return;
          searchBtn.disabled = false;
          setStatus(t('orgUnits.userPicker.requestFailed', 'Request failed: {0}', [error]), true);
        });
    }

    function renderResults(results) {
      corpBody.textContent = '';
      if (!results.length) {
        corpEmpty.hidden = false;
        corpTable.hidden = true;
        if (multi) syncSelectAll('corp');
        return;
      }
      corpEmpty.hidden = true;
      corpTable.hidden = false;
      results.forEach(function (u) {
        var mail = (u.mail || u.userPrincipalName || '').trim();
        var displayName = u.displayName || ((u.givenName || '') + ' ' + (u.surname || '')).trim() || mail;
        var row = document.createElement('tr');
        if (multi) {
          var key = 'c:' + mail.toLowerCase();
          registry[key] = { source: 'corp', id: null, name: displayName, email: mail, raw: u };
          row.appendChild(checkCell(key, displayName, !hasMail(mail), t('userPicker.noMailHint', 'This entry has no valid e-mail address.')));
          row.appendChild(newCell(displayName));
          row.appendChild(newCell(mail || '\u2014'));
          corpBody.appendChild(row);
          return;
        }
        var nameCell = document.createElement('td');
        nameCell.textContent = displayName;
        var mailCell = document.createElement('td');
        mailCell.textContent = mail;
        var actionCell = document.createElement('td');
        actionCell.className = 'gx-table__actions';
        var button = document.createElement('button');
        button.type = 'button';
        button.className = 'gx-btn gx-btn--secondary gx-btn--sm';
        button.textContent = pickLabel;
        button.setAttribute('data-up-pick-corp', '');
        button.setAttribute('data-name', displayName);
        button.setAttribute('data-email', mail);
        button.setAttribute('aria-label', t('orgUnits.userPicker.pickNamed', '{0}: {1}', [pickLabel, displayName]));
        actionCell.appendChild(button);
        row.appendChild(nameCell);
        row.appendChild(mailCell);
        row.appendChild(actionCell);
        corpBody.appendChild(row);
      });
      if (multi) syncSelectAll('corp');
    }

    function pickCorp(button) {
      var name = button.getAttribute('data-name');
      var email = button.getAttribute('data-email');
      button.disabled = true;
      button.textContent = busyLabel;
      GX.fetch('/users/azure/resolve', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify([{ displayName: name, mail: email, givenName: '', surname: '' }])
      }).then(function (response) { return response.json(); })
        .then(function (data) {
          var resolved = data.resolved || [];
          if (resolved.length > 0) {
            pick(resolved[0].id, resolved[0].name || name);
          } else {
            toast(t('orgUnits.userPicker.resolveFailed', 'Could not resolve the user from the corporate directory.'), 'danger');
            button.disabled = false;
            button.textContent = pickLabel;
          }
        })
        .catch(function () {
          toast(t('orgUnits.userPicker.resolveError', 'Failed to resolve the user from the corporate directory.'), 'danger');
          button.disabled = false;
          button.textContent = pickLabel;
        });
    }

    /* ---------------------------------------------------------------- events */
    tabs.forEach(function (tab) {
      tab.addEventListener('click', function () { selectTab(tab.getAttribute('data-up-tab')); });
      tab.addEventListener('keydown', function (event) {
        var step = event.key === 'ArrowRight' ? 1 : (event.key === 'ArrowLeft' ? -1 : 0);
        if (!step) return;
        event.preventDefault();
        var visibleTabs = tabs.filter(function (item) { return !item.hidden; });
        if (visibleTabs.length < 2) return;
        var current = visibleTabs.indexOf(tab);
        var next = visibleTabs[(current + step + visibleTabs.length) % visibleTabs.length];
        selectTab(next.getAttribute('data-up-tab'), true);
      });
    });
    if (filter) filter.addEventListener('input', applyFilter);
    if (query) query.addEventListener('keydown', function (event) {
      if (event.key === 'Enter') { event.preventDefault(); search(); }
    });
    if (searchBtn) searchBtn.addEventListener('click', search);

    dialog.addEventListener('click', function (event) {
      if (event.target === dialog) { dialog.close(); return; }
      var target = event.target.closest('button');
      if (!target || !dialog.contains(target)) return;
      if (target.hasAttribute('data-up-close')) {
        dialog.close();
      } else if (target.hasAttribute('data-up-confirm')) {
        confirm();
      } else if (target.hasAttribute('data-up-pick-local')) {
        var row = target.closest('tr');
        pick(row.getAttribute('data-id'), row.getAttribute('data-name'));
      } else if (target.hasAttribute('data-up-pick-corp')) {
        pickCorp(target);
      }
    });

    if (multi) {
      dialog.addEventListener('change', function (event) {
        var box = event.target;
        if (!box || !box.matches) return;
        if (box.matches('input[data-up-check]')) {
          toggleKey(box.getAttribute('data-up-check'), box.checked);
          setFeedback('');
          updateSelection();
        } else if (box.matches('input[data-up-select-all]')) {
          panelBoxes(box.getAttribute('data-up-select-all')).forEach(function (item) {
            item.checked = box.checked;
            toggleKey(item.getAttribute('data-up-check'), box.checked);
          });
          setFeedback('');
          updateSelection();
        }
      });
    }

    var api = {
      open: function (tab) {
        if (filter) filter.value = '';
        if (query) query.value = '';
        setStatus('');
        searchSeq++;
        searchBtn.disabled = false;
        corpBody.textContent = '';
        corpTable.hidden = true;
        corpEmpty.hidden = true;
        if (multi) {
          selection.clear();
          registry = {};
          renderLocalEntries();
          setFeedback('');
        }
        if (filter) applyFilter();
        if (multi) updateSelection();
        dialog.showModal();
        selectTab(tab || 'local');
      },
      close: function () { dialog.close(); },
      setLocalEntries: function (entries) { localEntries = entries || []; },
      setFeedback: setFeedback
    };
    return api;
  };
})();
