/*
 * users.js - tabs, delete dialog and Azure AD import for /users.
 * Server data: window.GX_USERS = { assigned: {userId: [{id, name}]}, createdBy: {userId: [{id, name}]} }.
 */
(function () {
  'use strict';

  function byId(id) { return document.getElementById(id); }
  function show(el, visible) { if (el) el.hidden = !visible; }

  var data = window.GX_USERS || {};
  var assignedMap = data.assigned || {};
  var createdByMap = data.createdBy || {};

  /* ------------------------------------------------------------- Tabs */
  function showTab(tab) {
    ['internal', 'external'].forEach(function (name) {
      var selected = name === tab;
      var button = byId(name + '-tab');
      show(byId(name + '-users'), selected);
      if (button) {
        button.setAttribute('aria-selected', selected ? 'true' : 'false');
        button.tabIndex = selected ? 0 : -1;
      }
    });
  }

  Array.prototype.forEach.call(document.querySelectorAll('[data-user-tab]'), function (button) {
    button.addEventListener('click', function () { showTab(button.getAttribute('data-user-tab')); });
    button.addEventListener('keydown', function (event) {
      if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
      var other = button.getAttribute('data-user-tab') === 'internal' ? 'external' : 'internal';
      showTab(other);
      byId(other + '-tab').focus();
    });
  });
  showTab(new URLSearchParams(window.location.search).get('tab') === 'external' ? 'external' : 'internal');

  /* ------------------------------------------------------ Delete user */
  var deleteDialog = byId('deleteUserDialog');
  var pendingDeleteUrl = null;

  function fillAssessmentList(list, assessments, emptyText) {
    list.textContent = '';
    if (!assessments || assessments.length === 0) {
      if (emptyText) {
        var empty = document.createElement('li');
        empty.textContent = emptyText;
        list.appendChild(empty);
      }
      return;
    }
    assessments.forEach(function (assessment) {
      var item = document.createElement('li');
      var link = document.createElement('a');
      link.className = 'gx-link';
      link.href = '/assessment/' + encodeURIComponent(assessment.id);
      link.textContent = assessment.name + ' (#' + assessment.id + ')';
      item.appendChild(link);
      list.appendChild(item);
    });
  }

  function openDeleteDialog(link) {
    var userId = link.getAttribute('data-user-id');
    var userName = link.getAttribute('data-user-name') || GX.t('users.delete.thisUser', 'this user');
    var createdBy = createdByMap[userId] || [];
    var blocked = createdBy.length > 0;

    pendingDeleteUrl = link.getAttribute('href');
    byId('deleteUserSummary').textContent = GX.t('users.delete.summary', 'You are about to delete {0}.', [userName]);
    fillAssessmentList(byId('userAssessmentList'), assignedMap[userId] || [],
      GX.t('users.delete.noAssessments', 'No linked assessments found.'));
    fillAssessmentList(byId('createdByAssessmentList'), createdBy, null);
    show(byId('createdByBlockNotice'), blocked);
    show(byId('confirmDeleteBtn'), !blocked);
    show(byId('deleteConfirmText'), !blocked);
    deleteDialog.showModal();
  }

  document.addEventListener('click', function (event) {
    var link = event.target.closest && event.target.closest('[data-gx-delete-user]');
    if (!link) return;
    event.preventDefault();
    openDeleteDialog(link);
  });

  byId('confirmDeleteBtn').addEventListener('click', function () {
    if (pendingDeleteUrl) window.location.href = pendingDeleteUrl;
  });

  deleteDialog.addEventListener('close', function () { pendingDeleteUrl = null; });

  /* -------------------------------------------------- Azure AD import */
  var azureDialog = byId('azureImportModal');
  var searchInput = byId('azureSearchQuery');
  var searchBtn = byId('azureSearchBtn');
  var searchStatus = byId('azureSearchStatus');
  var importBtn = byId('azureImportBtn');
  var importStatus = byId('azureImportStatus');
  var resultsTable = byId('azureResultsTable');
  var resultsBody = byId('azureResultsBody');
  var noResults = byId('azureNoResults');
  var selectAll = byId('azureSelectAll');
  var azureResults = [];

  function setStatus(el, text, tone) {
    el.textContent = text || '';
    el.classList.remove('gx-field-error');
    if (tone === 'error') el.classList.add('gx-field-error');
  }

  byId('azureImportOpen').addEventListener('click', function () {
    azureDialog.showModal();
    searchInput.focus();
  });

  function checkboxes() { return Array.prototype.slice.call(resultsBody.querySelectorAll('.azure-user-cb')); }

  function updateImportBtn() {
    importBtn.disabled = !checkboxes().some(function (cb) { return cb.checked; });
  }

  function cell(text) {
    var td = document.createElement('td');
    td.textContent = text || '';
    return td;
  }

  function renderResults(results) {
    resultsBody.textContent = '';
    selectAll.checked = false;

    if (!results || results.length === 0) {
      show(noResults, true);
      show(resultsTable, false);
      return;
    }
    show(noResults, false);
    show(resultsTable, true);

    results.forEach(function (user, index) {
      var row = document.createElement('tr');
      var checkCell = document.createElement('td');
      var checkbox = document.createElement('input');
      checkbox.type = 'checkbox';
      checkbox.className = 'azure-user-cb';
      checkbox.setAttribute('data-idx', String(index));
      checkbox.setAttribute('aria-label', user.displayName || user.mail || user.userPrincipalName || '');
      checkbox.addEventListener('change', updateImportBtn);
      checkCell.appendChild(checkbox);
      row.appendChild(checkCell);
      row.appendChild(cell(user.displayName));
      row.appendChild(cell(user.mail || user.userPrincipalName || '—'));
      row.appendChild(cell(user.givenName));
      row.appendChild(cell(user.surname));
      resultsBody.appendChild(row);
    });
  }

  function failureText(err) {
    return GX.t('users.azure.requestFailed', 'Request failed: {0}', [err && err.message ? err.message : String(err)]);
  }

  function searchUsers() {
    var query = searchInput.value.trim();
    if (!query) {
      setStatus(searchStatus, GX.t('users.azure.searchPrompt', 'Please enter a search term.'));
      return;
    }

    searchBtn.disabled = true;
    setStatus(searchStatus, GX.t('users.azure.searching', 'Searching…'));
    show(resultsTable, false);
    show(noResults, false);
    importBtn.disabled = true;
    setStatus(importStatus, '');

    GX.fetch('/users/azure/search', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ query: query })
    })
      .then(function (response) { return response.json(); })
      .then(function (result) {
        searchBtn.disabled = false;
        if (result.error) {
          setStatus(searchStatus, result.error, 'error');
          return;
        }
        azureResults = result.results || [];
        setStatus(searchStatus, GX.t('users.azure.found', '{0} result(s) found.', [azureResults.length]));
        renderResults(azureResults);
      })
      .catch(function (err) {
        searchBtn.disabled = false;
        setStatus(searchStatus, failureText(err), 'error');
      });
  }

  byId('azureSearchForm').addEventListener('submit', function (event) {
    event.preventDefault();
    searchUsers();
  });

  selectAll.addEventListener('change', function () {
    checkboxes().forEach(function (cb) { cb.checked = selectAll.checked; });
    updateImportBtn();
  });

  importBtn.addEventListener('click', function () {
    var selected = checkboxes().filter(function (cb) { return cb.checked; }).map(function (cb) {
      return azureResults[parseInt(cb.getAttribute('data-idx'), 10)];
    });
    if (selected.length === 0) return;

    importBtn.disabled = true;
    setStatus(importStatus, GX.t('users.azure.importing', 'Importing…'));

    GX.fetch('/users/azure/import', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(selected)
    })
      .then(function (response) { return response.json(); })
      .then(function (result) {
        if (result.error) {
          setStatus(importStatus, result.error, 'error');
          importBtn.disabled = false;
          return;
        }
        var message = result.skipped > 0
          ? GX.t('users.azure.importedSkipped', '{0} user(s) imported, {1} skipped (already exist).', [result.imported, result.skipped])
          : GX.t('users.azure.imported', '{0} user(s) imported.', [result.imported]);
        setStatus(importStatus, message);
        GX.toast(message, 'success');
        // Reload after a short delay so the user list refreshes
        setTimeout(function () { window.location.reload(); }, 1800);
      })
      .catch(function (err) {
        importBtn.disabled = false;
        setStatus(importStatus, failureText(err), 'error');
      });
  });
})();
