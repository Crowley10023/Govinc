/*
 * database-config.js - /config/database: migrations, backups (create / download / restore / import) and the
 * "extract single assessment" wizard. Every destructive operation (migrate, restore, import) is confirmed with
 * GX.confirm; progress and results are announced in the role="status" region #dbStatusRegion.
 * Endpoints and request formats are unchanged; CSRF headers are added by GX.fetch.
 */
(function () {
  'use strict';

  var PAGE_URL = '/config/database';

  var opBusy = false;          // migration / restore / import in flight
  var backupRunning = false;   // backup job running on the server
  var backupPollTimer = null;
  var reloadTimer = null;
  var pendingImportFile = null;
  var backups = [];
  var extractState = { step: 1, backupFile: null, assessment: null };

  function $(id) { return document.getElementById(id); }
  function t(key, fallback, params) { return GX.t('databaseConfig.' + key, fallback, params); }

  /* ------------------------------------------------------------ helpers */
  function svgIcon(name) {
    var ns = 'http://www.w3.org/2000/svg';
    var svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('class', 'gx-icon gx-icon--sm');
    svg.setAttribute('aria-hidden', 'true');
    var use = document.createElementNS(ns, 'use');
    use.setAttribute('href', '#gx-i-' + name);
    svg.appendChild(use);
    return svg;
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  /** The server reports "unknown" for files without a version in their name (e.g. uploaded dumps). */
  function versionLabel(version) {
    var text = version == null ? '' : String(version);
    return !text || text.toLowerCase() === 'unknown' ? t('backups.versionUnknown', 'unknown') : text;
  }

  function formatBytes(bytes) {
    var value = Number(bytes) || 0;
    if (value <= 0) return '0 B';
    var units = ['B', 'KB', 'MB', 'GB'];
    var idx = Math.min(Math.floor(Math.log(value) / Math.log(1024)), units.length - 1);
    var scaled = value / Math.pow(1024, idx);
    return scaled.toFixed(idx === 0 ? 0 : 1) + ' ' + units[idx];
  }

  function formatDate(iso) {
    if (!iso) return '';
    var d = new Date(iso);
    if (isNaN(d.getTime())) return String(iso);
    try {
      return d.toLocaleString(document.documentElement.lang || undefined);
    } catch (e) {
      return d.toLocaleString();
    }
  }

  /** Reads a fetch response as JSON without throwing; data is null when the body is not JSON. */
  function readResponse(response) {
    return response.text().then(function (text) {
      var data = null;
      try { data = text ? JSON.parse(text) : null; } catch (e) { data = null; }
      return { ok: response.ok, status: response.status, data: data, text: text };
    });
  }

  function errorText(result, fallback) {
    if (result.data && result.data.error) return String(result.data.error);
    if (!result.ok) return t('error.http', 'Server error (HTTP {0})', [result.status]);
    return fallback || t('error.unknown', 'Unknown error');
  }

  /** The server words its 500 answers as a complete sentence ("Database restore failed: ..."): do not prefix them twice. */
  function failure(result, fallback) {
    var error = new Error(errorText(result, fallback));
    error.complete = result.status >= 500 && !!(result.data && result.data.error);
    return error;
  }

  function failureText(error, key, fallback) {
    return error.complete ? error.message : t(key, fallback, [error.message]);
  }

  /* ------------------------------------------------------------- status */
  /** kind: info | success | danger; busy shows the indeterminate progress bar. */
  function showStatus(message, kind, busy) {
    var region = $('dbStatusRegion');
    if (!region) return;
    while (region.firstChild) region.removeChild(region.firstChild);
    var alert = el('div', 'gx-alert gx-alert--' + (kind || 'info'));
    alert.appendChild(svgIcon(kind === 'success' ? 'check-circle' : (kind === 'danger' ? 'alert' : 'info')));
    var body = el('div', 'gx-alert__body');
    body.appendChild(el('span', null, message));
    if (busy) body.appendChild(el('span', 'dbc-busy'));
    alert.appendChild(body);
    region.appendChild(alert);
    if (region.scrollIntoView) region.scrollIntoView({ block: 'nearest' });
  }

  function updateControls() {
    var btns = document.querySelectorAll('[data-db-action]');
    Array.prototype.forEach.call(btns, function (btn) {
      var blocked = opBusy || backupRunning;
      if (btn.id === 'extractAssessmentBtn') blocked = opBusy;
      btn.disabled = blocked;
    });
    var label = $('createBackupLabel');
    var create = $('createBackupBtn');
    if (label && create) {
      label.textContent = create.getAttribute(backupRunning ? 'data-label-busy' : 'data-label-idle') || label.textContent;
    }
  }

  function setOpBusy(value) {
    opBusy = value;
    updateControls();
  }

  function reloadSoon(ms) {
    if (reloadTimer) window.clearTimeout(reloadTimer);
    reloadTimer = window.setTimeout(function () { window.location.href = PAGE_URL; }, ms);
  }

  /* ---------------------------------------------------------- migration */
  function migrate(toVersion) {
    if (opBusy || !toVersion) return;
    GX.confirm({
      title: t('migrate.confirm.title', 'Migrate the database?'),
      message: t('migrate.confirm.text',
        'The database will be migrated to version {0}. This changes the database structure and cannot be undone automatically. Make sure you have a current backup before you continue. The migration may take a few moments.',
        [toVersion]),
      confirmLabel: t('migrate.confirm.label', 'Migrate database'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      setOpBusy(true);
      showStatus(t('migrate.running', 'Migrating the database to version {0}…', [toVersion]), 'info', true);
      GX.fetch('/config/database/migrate/' + encodeURIComponent(toVersion), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' }
      }).then(readResponse).then(function (result) {
        if (result.ok && result.data && result.data.success) {
          showStatus(t('migrate.done', 'Migration to version {0} completed successfully. Reloading the page…', [toVersion]), 'success');
          reloadSoon(2000);
        } else {
          throw failure(result);
        }
      }).catch(function (error) {
        setOpBusy(false);
        showStatus(failureText(error, 'migrate.failed', 'Migration failed: {0}'), 'danger');
      });
    });
  }

  /* ------------------------------------------------------------ backups */
  function readBackupsFromTable() {
    var rows = document.querySelectorAll('#backupTableBody tr[data-file]');
    backups = Array.prototype.map.call(rows, function (row) {
      return {
        fileName: row.getAttribute('data-file') || '',
        version: row.getAttribute('data-version') || '',
        createdAt: row.getAttribute('data-created') || '',
        sizeBytes: row.getAttribute('data-size') || 0
      };
    });
  }

  function emptyRow() {
    var tr = el('tr', 'dbc-empty-row');
    var td = el('td');
    td.colSpan = 5;
    var box = el('div', 'gx-empty gx-empty--compact');
    var icon = el('span', 'gx-empty__icon');
    var svg = svgIcon('database');
    svg.setAttribute('class', 'gx-icon gx-icon--lg');
    icon.appendChild(svg);
    box.appendChild(icon);
    box.appendChild(el('h3', 'gx-empty__title', t('backups.empty.title', 'No backups available yet')));
    box.appendChild(el('p', null, t('backups.empty.text', 'Create a full backup to protect your data.')));
    td.appendChild(box);
    tr.appendChild(td);
    return tr;
  }

  function backupRow(backup) {
    var tr = el('tr');
    tr.setAttribute('data-file', backup.fileName);
    tr.setAttribute('data-version', backup.version);
    tr.setAttribute('data-created', backup.createdAt);
    tr.setAttribute('data-size', String(backup.sizeBytes));
    tr.appendChild(el('td', 'gx-table__primary', backup.fileName));
    tr.appendChild(el('td', null, versionLabel(backup.version)));
    tr.appendChild(el('td', null, formatDate(backup.createdAt)));
    tr.appendChild(el('td', null, formatBytes(backup.sizeBytes)));

    var actions = el('td', 'gx-table__actions');
    var link = el('a', 'gx-btn gx-btn--ghost gx-btn--sm');
    link.href = '/config/database/download/' + encodeURIComponent(backup.fileName);
    link.setAttribute('download', '');
    link.setAttribute('aria-label', t('backups.action.downloadNamed', 'Download backup {0}', [backup.fileName]));
    link.appendChild(svgIcon('download'));
    link.appendChild(el('span', null, t('backups.action.download', 'Download')));
    var restore = el('button', 'gx-btn gx-btn--danger-ghost gx-btn--sm');
    restore.type = 'button';
    restore.setAttribute('data-db-action', '');
    restore.setAttribute('data-db-restore', '');
    restore.setAttribute('data-file-name', backup.fileName);
    restore.setAttribute('aria-label', t('backups.action.restoreNamed', 'Restore backup {0}', [backup.fileName]));
    restore.appendChild(svgIcon('refresh'));
    restore.appendChild(el('span', null, t('backups.action.restore', 'Restore')));
    actions.appendChild(link);
    actions.appendChild(restore);
    tr.appendChild(actions);
    return tr;
  }

  function renderBackups(list) {
    var tbody = $('backupTableBody');
    if (!tbody) return;
    backups = Array.isArray(list) ? list : [];
    while (tbody.firstChild) tbody.removeChild(tbody.firstChild);
    if (!backups.length) {
      tbody.appendChild(emptyRow());
      return;
    }
    backups.forEach(function (backup) {
      tbody.appendChild(backupRow({
        fileName: String(backup.fileName || ''),
        version: String(backup.version || ''),
        createdAt: String(backup.createdAt || ''),
        sizeBytes: backup.sizeBytes
      }));
    });
    updateControls();
  }

  function loadBackups() {
    GX.fetch('/config/database/backups').then(readResponse).then(function (result) {
      if (result.ok && result.data && result.data.success) {
        renderBackups(result.data.backups || []);
      } else {
        throw failure(result);
      }
    }).catch(function (error) {
      GX.toast(failureText(error, 'backups.loadFailed', 'Could not load backups: {0}'), 'danger');
    });
  }

  function setBackupRunning(running) {
    backupRunning = running;
    updateControls();
  }

  function createBackup() {
    if (opBusy || backupRunning) return;
    showStatus(t('backup.running', 'Creating database backup…'), 'info', true);
    setBackupRunning(true);
    GX.fetch('/config/database/backup', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' }
    }).then(readResponse).then(function (result) {
      if (!result.ok || !result.data || !result.data.success) {
        throw new Error('start');
      }
      pollBackupStatus(true);
    }).catch(function () {
      showStatus(t('backup.startUnconfirmed', 'Could not confirm whether the backup started. Checking its status…'), 'danger', true);
      pollBackupStatus(false);
    });
  }

  function pollBackupStatus(tracking, showPreviousFailure) {
    GX.fetch('/config/database/backup/status', { cache: 'no-store' }).then(function (response) {
      if (response.redirected || response.status === 401 || response.status === 403) {
        var authError = new Error(t('backup.sessionExpired', 'Your session has expired. Sign in again to check the backup.'));
        authError.authentication = true;
        throw authError;
      }
      if (!response.ok) throw new Error('status');
      return response.json();
    }).then(function (data) {
      if (data.state === 'RUNNING') {
        setBackupRunning(true);
        if (!tracking) showStatus(t('backup.running', 'Creating database backup…'), 'info', true);
        backupPollTimer = window.setTimeout(function () { pollBackupStatus(true); }, 2000);
        return;
      }
      setBackupRunning(false);
      if (!tracking && !(showPreviousFailure && data.state === 'FAILED')) return;
      if (data.state === 'SUCCEEDED' && data.backup) {
        showStatus(t('backup.created', 'Backup created successfully: {0}', [data.backup.fileName]), 'success');
        loadBackups();
      } else if (data.state === 'FAILED') {
        showStatus(data.error || t('backup.failed', 'Database backup failed.'), 'danger');
      } else {
        showStatus(t('backup.interrupted', 'Backup did not start or was interrupted. Check the server logs.'), 'danger');
      }
    }).catch(function (error) {
      if (error.authentication) {
        setBackupRunning(false);
        showStatus(error.message, 'danger');
      } else if (tracking) {
        showStatus(t('backup.statusRetry', 'Could not check the backup status. Retrying…'), 'danger', true);
        backupPollTimer = window.setTimeout(function () { pollBackupStatus(true); }, 5000);
      } else {
        setBackupRunning(false);
        showStatus(t('backup.statusError', 'Could not check the backup status.'), 'danger');
      }
    });
  }

  function restoreBackup(fileName) {
    if (opBusy || backupRunning || !fileName) return;
    GX.confirm({
      title: t('restore.confirm.title', 'Restore this backup?'),
      message: t('restore.confirm.text',
        'The backup "{0}" will be restored. All current database content will be overwritten and cannot be recovered afterwards. Create a backup first if you still need the current data.',
        [fileName]),
      confirmLabel: t('restore.confirm.label', 'Restore database'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      setOpBusy(true);
      showStatus(t('restore.running', 'Restoring the database from "{0}"…', [fileName]), 'info', true);
      GX.fetch('/config/database/restore', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ fileName: fileName })
      }).then(readResponse).then(function (result) {
        if (result.data && result.data.success) {
          showStatus(t('restore.done', 'Restore completed successfully. Reloading the page…'), 'success');
          reloadSoon(1800);
        } else {
          throw failure(result, t('restore.failedDefault', 'Restore failed'));
        }
      }).catch(function (error) {
        setOpBusy(false);
        showStatus(failureText(error, 'restore.failed', 'Restore failed: {0}'), 'danger');
      });
    });
  }

  /* ------------------------------------------------------- backup import */
  function parseBackupMetadata(text) {
    var meta = { generatedAt: null, database: null, tables: {}, views: [] };
    var lines = text.split('\n');
    var currentTable = null;
    lines.forEach(function (line) {
      var s = line.trim();
      if (!s) return;
      var m;
      if ((m = s.match(/^--\s*Govinc database backup generated at (.+)$/))) {
        meta.generatedAt = m[1];
      } else if ((m = s.match(/^--\s*Database:\s*(.+)$/))) {
        meta.database = m[1].trim();
      } else if ((m = s.match(/^--\s*Table:\s*`([^`]+)`/))) {
        currentTable = m[1];
        meta.tables[currentTable] = 0;
      } else if ((m = s.match(/^--\s*View:\s*`([^`]+)`/))) {
        meta.views.push(m[1]);
        currentTable = null;
      } else if (currentTable && s.indexOf('INSERT INTO') === 0) {
        meta.tables[currentTable]++;
      }
    });
    return meta;
  }

  function entityBoxes() { return document.querySelectorAll('#importOverview [data-db-entity]'); }

  function overviewRow(list, label, value) {
    list.appendChild(el('dt', null, label));
    list.appendChild(el('dd', null, value));
  }

  function entityRow(name, metaText, isView) {
    var row = el('div', 'dbc-entity-row');
    var label = el('label', 'gx-check-row');
    var box = document.createElement('input');
    box.type = 'checkbox';
    box.value = name;
    box.checked = true;
    box.setAttribute('data-db-entity', '');
    label.appendChild(box);
    label.appendChild(el('span', 'dbc-entity-name', name));
    row.appendChild(label);
    row.appendChild(el('span', 'dbc-entity-meta', isView ? t('import.view', 'View') : metaText));
    return row;
  }

  function renderImportOverview(meta) {
    var host = $('importOverview');
    while (host.firstChild) host.removeChild(host.firstChild);
    var tableNames = Object.keys(meta.tables);
    var totalRows = tableNames.reduce(function (sum, name) { return sum + meta.tables[name]; }, 0);

    if (meta.generatedAt || meta.database || tableNames.length || meta.views.length) {
      var list = el('dl', 'gx-dl');
      if (meta.generatedAt) overviewRow(list, t('import.meta.generated', 'Generated'), meta.generatedAt);
      if (meta.database) overviewRow(list, t('import.meta.database', 'Database'), meta.database);
      if (tableNames.length || meta.views.length) {
        overviewRow(list, t('import.meta.contents', 'Contents'),
          t('import.meta.contentsValue', 'Tables: {0} · Rows: {1} · Views: {2}',
            [tableNames.length, totalRows.toLocaleString(), meta.views.length]));
      }
      host.appendChild(list);
    }

    if (!tableNames.length && !meta.views.length) return;

    var head = el('div', 'dbc-entity-head');
    var allLabel = el('label', 'gx-check-row');
    var all = document.createElement('input');
    all.type = 'checkbox';
    all.id = 'importSelectAll';
    all.checked = true;
    allLabel.appendChild(all);
    allLabel.appendChild(el('span', null, t('import.selectAll', 'Select all')));
    var count = el('span', 'dbc-entity-meta');
    count.id = 'importEntityCount';
    head.appendChild(allLabel);
    head.appendChild(count);
    host.appendChild(head);

    var checklist = el('div', 'gx-checklist');
    checklist.setAttribute('role', 'group');
    checklist.setAttribute('aria-label', t('import.entities.label', 'Tables and views to restore'));
    tableNames.forEach(function (name) {
      checklist.appendChild(entityRow(name, t('import.rows', 'Rows: {0}', [meta.tables[name]]), false));
    });
    meta.views.forEach(function (name) { checklist.appendChild(entityRow(name, '', true)); });
    host.appendChild(checklist);
  }

  function onEntitySelectionChange() {
    var all = entityBoxes();
    var checked = 0;
    Array.prototype.forEach.call(all, function (box) { if (box.checked) checked++; });
    var total = all.length;
    var countEl = $('importEntityCount');
    if (countEl) countEl.textContent = t('import.selected', '{0} / {1} selected', [checked, total]);
    var selectAll = $('importSelectAll');
    if (selectAll) {
      selectAll.checked = total > 0 && checked === total;
      selectAll.indeterminate = checked > 0 && checked < total;
    }
    $('importConfirmBtn').disabled = total > 0 && checked === 0;
  }

  function setImportMessage(text) {
    var host = $('importOverview');
    while (host.firstChild) host.removeChild(host.firstChild);
    if (text) host.appendChild(el('p', 'gx-hint', text));
  }

  function setImportFile(file) {
    if (!file) return;
    if (!/\.sql$/i.test(file.name)) {
      GX.toast(t('import.onlySql', 'Only .sql backup files are accepted.'), 'danger');
      return;
    }
    pendingImportFile = file;
    $('importFileName').textContent = file.name;
    $('importFileSize').textContent = '(' + formatBytes(file.size) + ')';
    setImportMessage(t('import.analysing', 'Analysing backup file…'));
    $('importPreviewSection').hidden = false;
    $('importConfirmBtn').disabled = true;

    var reader = new FileReader();
    reader.onload = function (e) {
      try {
        renderImportOverview(parseBackupMetadata(String(e.target.result)));
      } catch (err) {
        setImportMessage(t('import.parseFailed', 'Could not parse the file contents.'));
      }
      onEntitySelectionChange();
    };
    reader.onerror = function () {
      setImportMessage(t('import.readFailed', 'Could not read the file.'));
      $('importConfirmBtn').disabled = false;
    };
    reader.readAsText(file, 'UTF-8');
  }

  function openImportDialog() {
    if (opBusy) return;
    pendingImportFile = null;
    $('importDropZone').classList.remove('is-dragover');
    $('importPreviewSection').hidden = true;
    setImportMessage('');
    $('importConfirmBtn').disabled = true;
    $('importFileInput').value = '';
    $('importBackupModal').showModal();
  }

  function confirmImport() {
    var file = pendingImportFile;
    if (!file || opBusy) return;
    var selected = Array.prototype.filter.call(entityBoxes(), function (box) { return box.checked; })
      .map(function (box) { return box.value; });

    GX.confirm({
      title: t('import.confirm.title', 'Import backup and overwrite the database?'),
      message: t('import.confirm.text',
        'The file "{0}" will be uploaded and the database will be immediately overwritten with its contents (selected tables and views: {1}). All current content of these tables is lost and cannot be recovered. Create a backup first if you still need the current data.',
        [file.name, selected.length]),
      confirmLabel: t('import.confirm.label', 'Import and restore'),
      danger: true
    }).then(function (yes) {
      if (!yes) return;
      $('importBackupModal').close();
      setOpBusy(true);
      showStatus(t('import.running', 'Uploading and restoring the backup…'), 'info', true);

      var formData = new FormData();
      formData.append('file', file);
      selected.forEach(function (name) { formData.append('tables', name); });

      GX.fetch('/config/database/import', { method: 'POST', body: formData })
        .then(readResponse).then(function (result) {
          if (result.data && result.data.success) {
            showStatus(t('import.done', 'Import and restore completed successfully. Reloading the page…'), 'success');
            reloadSoon(1800);
          } else {
            throw failure(result, t('import.failedDefault', 'Import failed'));
          }
        }).catch(function (error) {
          setOpBusy(false);
          showStatus(failureText(error, 'import.failed', 'Import failed: {0}'), 'danger');
        });
    });
  }

  /* --------------------------------------------------- extract assessment */
  function choiceRow(group, value, title, sub, onSelect) {
    var label = el('label', 'gx-check-row gx-choice');
    var radio = document.createElement('input');
    radio.type = 'radio';
    radio.name = group;
    radio.value = value;
    var main = el('span', 'gx-choice__main');
    main.appendChild(el('span', 'gx-choice__title', title));
    main.appendChild(el('span', 'gx-choice__sub', sub));
    label.appendChild(radio);
    label.appendChild(main);
    radio.addEventListener('change', function () {
      var rows = label.parentNode.querySelectorAll('.gx-choice');
      Array.prototype.forEach.call(rows, function (row) { row.classList.toggle('is-selected', row === label); });
      onSelect();
    });
    return label;
  }

  function renderExtractBackupList() {
    var container = $('extractBackupList');
    while (container.firstChild) container.removeChild(container.firstChild);
    if (!backups.length) {
      var empty = el('div', 'gx-alert gx-alert--info');
      empty.appendChild(svgIcon('info'));
      empty.appendChild(el('div', 'gx-alert__body', t('extract.noBackups', 'No backups available.')));
      container.appendChild(empty);
      return;
    }
    backups.forEach(function (backup) {
      var sub = [
        t('extract.row.version', 'Version {0}', [versionLabel(backup.version)]),
        formatDate(backup.createdAt),
        formatBytes(backup.sizeBytes)
      ].join(' · ');
      container.appendChild(choiceRow('extractBackupChoice', backup.fileName, backup.fileName, sub, function () {
        extractState.backupFile = backup.fileName;
        $('extractNextBtn').disabled = false;
      }));
    });
  }

  function showExtractStep(step) {
    extractState.step = step;
    for (var i = 1; i <= 3; i++) {
      var panel = $('extractStep' + i);
      var crumb = $('extractStepper' + i);
      if (panel) panel.hidden = i !== step;
      if (crumb) {
        crumb.classList.toggle('is-current', i === step);
        crumb.classList.toggle('is-done', i < step);
        if (i === step) crumb.setAttribute('aria-current', 'step'); else crumb.removeAttribute('aria-current');
      }
    }
    var next = $('extractNextBtn');
    $('extractBackBtn').hidden = step === 1;
    next.hidden = step === 3;
    $('extractDownloadBtn').hidden = step !== 3;
    if (step < 3) next.disabled = !(step === 1 ? extractState.backupFile : extractState.assessment);
  }

  function openExtractDialog() {
    if (opBusy) return;
    extractState = { step: 1, backupFile: null, assessment: null };
    renderExtractBackupList();
    showExtractStep(1);
    $('extractAssessmentModal').showModal();
  }

  function loadExtractAssessments() {
    var fileName = extractState.backupFile;
    $('extractSelectedBackup').textContent = fileName;
    var listEl = $('extractAssessmentList');
    var loadingEl = $('extractAssessmentLoading');
    var emptyEl = $('extractAssessmentEmpty');
    while (listEl.firstChild) listEl.removeChild(listEl.firstChild);
    listEl.hidden = true;
    emptyEl.hidden = true;
    loadingEl.hidden = false;
    extractState.assessment = null;
    $('extractNextBtn').disabled = true;

    function failed(error) {
      loadingEl.hidden = true;
      GX.toast(failureText(error, 'extract.loadFailed', 'Failed to read the backup: {0}'), 'danger');
    }

    GX.fetch('/config/database/backups/' + encodeURIComponent(fileName) + '/assessments', {
      headers: { 'Accept': 'application/json' }
    }).then(readResponse).then(function (result) {
      loadingEl.hidden = true;
      if (!result.ok || !result.data || !result.data.success) {
        failed(failure(result));
        return;
      }
      var assessments = result.data.assessments || [];
      if (!assessments.length) {
        emptyEl.hidden = false;
        return;
      }
      listEl.hidden = false;
      assessments.forEach(function (a) {
        var sub = [a.status || '-', a.creationDate || '-', a.catalogName || '-', a.orgUnitName || '-'].join(' · ');
        listEl.appendChild(choiceRow('extractAssessmentChoice', String(a.id),
          a.name || t('extract.unnamed', '(unnamed)'), sub, function () {
            extractState.assessment = a;
            $('extractNextBtn').disabled = false;
          }));
      });
    }).catch(failed);
  }

  function showExtractSummary() {
    var a = extractState.assessment || {};
    $('extractSummaryBackup').textContent = extractState.backupFile || '-';
    $('extractSummaryName').textContent = a.name || '-';
    $('extractSummaryCatalog').textContent = a.catalogName || '-';
    $('extractSummaryOrgUnit').textContent = a.orgUnitName || '-';
    $('extractSummaryStatus').textContent = a.status || '-';
  }

  function downloadExtractedAssessment() {
    if (!extractState.backupFile || !extractState.assessment) return;
    // Direct navigation triggers the browser download
    window.location.href = '/config/database/backups/' + encodeURIComponent(extractState.backupFile)
      + '/assessments/' + encodeURIComponent(extractState.assessment.id) + '/excel';
  }

  /* ---------------------------------------------------------------- init */
  function on(id, type, handler) {
    var node = $(id);
    if (node) node.addEventListener(type, handler);
  }

  function init() {
    readBackupsFromTable();

    document.addEventListener('click', function (event) {
      var migrateBtn = event.target.closest('[data-db-migrate]');
      if (migrateBtn) {
        migrate(migrateBtn.getAttribute('data-to-version'));
        return;
      }
      var restoreBtn = event.target.closest('[data-db-restore]');
      if (restoreBtn) restoreBackup(restoreBtn.getAttribute('data-file-name'));
    });

    on('createBackupBtn', 'click', createBackup);
    on('importBackupBtn', 'click', openImportDialog);
    on('extractAssessmentBtn', 'click', openExtractDialog);

    on('importCloseBtn', 'click', function () { $('importBackupModal').close(); });
    on('importCancelBtn', 'click', function () { $('importBackupModal').close(); });
    on('importConfirmBtn', 'click', confirmImport);
    on('importBackupModal', 'close', function () { if (!opBusy) pendingImportFile = null; });
    on('importFileInput', 'change', function () {
      if (this.files && this.files.length) setImportFile(this.files[0]);
    });
    var overview = $('importOverview');
    if (overview) {
      overview.addEventListener('change', function (event) {
        var target = event.target;
        if (target.id === 'importSelectAll') {
          Array.prototype.forEach.call(entityBoxes(), function (box) { box.checked = target.checked; });
        }
        onEntitySelectionChange();
      });
    }
    var zone = $('importDropZone');
    if (zone) {
      zone.addEventListener('dragover', function (e) { e.preventDefault(); zone.classList.add('is-dragover'); });
      zone.addEventListener('dragleave', function () { zone.classList.remove('is-dragover'); });
      zone.addEventListener('drop', function (e) {
        e.preventDefault();
        zone.classList.remove('is-dragover');
        var files = e.dataTransfer && e.dataTransfer.files;
        if (files && files.length) setImportFile(files[0]);
      });
    }

    on('extractCloseBtn', 'click', function () { $('extractAssessmentModal').close(); });
    on('extractCancelBtn', 'click', function () { $('extractAssessmentModal').close(); });
    on('extractNextBtn', 'click', function () {
      if (extractState.step === 1) {
        showExtractStep(2);
        loadExtractAssessments();
      } else if (extractState.step === 2) {
        showExtractSummary();
        showExtractStep(3);
      }
    });
    on('extractBackBtn', 'click', function () {
      if (extractState.step > 1) showExtractStep(extractState.step - 1);
    });
    on('extractDownloadBtn', 'click', downloadExtractedAssessment);

    // The create button stays disabled until the server confirmed that no backup is running
    if ($('createBackupBtn')) {
      setBackupRunning(true);
      pollBackupStatus(false, true);
    }
    loadBackups();
    window.addEventListener('beforeunload', function () {
      if (backupPollTimer) window.clearTimeout(backupPollTimer);
      if (reloadTimer) window.clearTimeout(reloadTimer);
    });
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();
})();
