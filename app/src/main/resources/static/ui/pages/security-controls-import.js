/*
 * security-controls-import.js - CSV import wizard of /security-control/list:
 * 1 file -> 2 language detection / translation -> 3 preview + AI similarity check -> 4 catalog -> 5 confirm.
 * All CSV content is rendered with textContent only. Endpoints: /api/security-control/detect-language,
 * /api/security-control/translate, /api/security-control/import/analyze-single, /api/security-catalogs, /security-control/import.
 */
(function () {
  'use strict';

  var dialog = document.getElementById('csvImportModal');
  var importBtn = document.getElementById('importBtn');
  if (!dialog || !importBtn) return;

  var MAX_FILE_SIZE = 10 * 1024 * 1024;
  var JSON_HEADERS = { 'Content-Type': 'application/json', 'Accept': 'application/json' };

  var csvData = [];
  var analysisResults = {};
  var analysisInProgress = {};
  var analysisFailureReason = '';

  function t(key, fallback, params) {
    return window.GX && typeof GX.t === 'function' ? GX.t(key, fallback, params) : fallback;
  }

  function $(id) { return document.getElementById(id); }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function clip(text, max) {
    return text.length > max ? text.substring(0, max) + '...' : text;
  }

  // Toasts would sit below the modal top layer, so errors are shown inline in the wizard.
  function error(message) {
    var box = $('wizardError');
    box.textContent = message;
    box.hidden = false;
  }

  function clearError() {
    $('wizardError').hidden = true;
  }

  function postJson(url, body) {
    return GX.fetch(url, { method: 'POST', headers: JSON_HEADERS, body: JSON.stringify(body) })
      .then(function (response) {
        if (!response.ok) {
          // The error handlers answer with a localised JSON message (e.g. "No AI provider is configured ...")
          return response.text().then(function (text) {
            var failure = new Error('HTTP ' + response.status);
            try { failure.serverMessage = (JSON.parse(text).error || JSON.parse(text).message || '').toString(); } catch (e) { failure.serverMessage = ''; }
            throw failure;
          });
        }
        return response.json();
      });
  }

  function setProgress(barId, textId, done, total, textKey, textFallback) {
    $(barId).style.width = (total ? (done / total) * 100 : 0) + '%';
    $(textId).textContent = t(textKey, textFallback, [done, total]);
  }

  /* ------------------------------------------------------------ wizard */
  var STEP_COUNT = 5;

  function goToStep(step) {
    clearError();
    for (var i = 1; i <= STEP_COUNT; i++) $('step' + i).hidden = i !== step;
    Array.prototype.forEach.call($('wizardStepper').children, function (item) {
      var number = parseInt(item.getAttribute('data-step'), 10);
      item.classList.toggle('is-current', number === step);
      item.classList.toggle('is-done', number < step);
      if (number === step) item.setAttribute('aria-current', 'step'); else item.removeAttribute('aria-current');
    });
    var body = dialog.querySelector('.gx-modal__body');
    if (body) body.scrollTop = 0;
  }

  function showPreviewState() {
    $('previewTableSection').hidden = false;
    $('previewButtonGroup').hidden = false;
    $('analysisProgress').hidden = true;
    $('analysisResultsSection').hidden = true;
  }

  function resetForm() {
    csvData = [];
    analysisResults = {};
    analysisInProgress = {};
    $('csvFile').value = '';
    $('step1NextBtn').disabled = true;
    Array.prototype.forEach.call(document.querySelectorAll('input[name="languages"]'), function (box) { box.checked = false; });
    $('noCatalog').checked = true;
    $('catalogSelect').value = '';
    $('catalogName').value = '';
    $('catalogDescription').value = '';
    $('catalogRevision').value = '';
    $('existingCatalogFields').hidden = true;
    $('newCatalogFields').hidden = true;
    $('translationProgress').hidden = true;
    $('step2NextBtn').disabled = false;
    $('step2BackBtn').disabled = false;
    $('detectedLanguage').textContent = t('securityControls.import.lang.detecting', 'Detecting…');
    $('confidenceText').textContent = '';
    $('submitImportBtn').disabled = false;
    showPreviewState();
    var matchDialog = $('matchDetailModal');
    if (matchDialog && matchDialog.open) matchDialog.close();
    goToStep(1);
  }

  importBtn.addEventListener('click', function () {
    resetForm();
    loadAvailableCatalogs();
    dialog.showModal();
  });
  dialog.addEventListener('close', resetForm);
  $('wizardCloseBtn').addEventListener('click', function () { dialog.close(); });
  $('cancelBtn').addEventListener('click', function () { dialog.close(); });

  /* ----------------------------------------------------- step 1: file */
  $('csvFile').addEventListener('change', function (event) {
    clearError();
    var file = event.target.files[0];
    var next = $('step1NextBtn');
    next.disabled = !file;
    if (!file) return;
    if (!file.name.toLowerCase().endsWith('.csv')) {
      error(t('securityControls.import.fileType', 'Please select a CSV file.'));
      event.target.value = '';
      next.disabled = true;
    } else if (file.size > MAX_FILE_SIZE) {
      error(t('securityControls.import.fileSize', 'File size must be less than 10 MB.'));
      event.target.value = '';
      next.disabled = true;
    }
  });

  $('step1NextBtn').addEventListener('click', function () {
    var file = $('csvFile').files[0];
    if (!file) return;
    var reader = new FileReader();
    reader.onload = function (e) {
      if (String(e.target.result).indexOf('\uFFFD') >= 0) {
        error(t('securityControls.import.encoding', 'The file is not UTF-8 encoded (unreadable characters were found). Please save it as UTF-8 and try again.'));
        return;
      }
      if (parseCsv(e.target.result)) {
        goToStep(2);
        detectLanguage();
      }
    };
    reader.readAsText(file);
  });

  function parseCsvRaw(text) {
    var rows = [];
    var row = [];
    var field = '';
    var inQuotes = false;
    var i = 0;

    function endRow() {
      row.push(field);
      if (row.some(function (f) { return f.trim(); })) rows.push(row);
      row = [];
      field = '';
    }

    while (i < text.length) {
      var ch = text[i];
      var next = i + 1 < text.length ? text[i + 1] : '';
      if (ch === '"') {
        if (inQuotes && next === '"') { field += '"'; i += 2; continue; }
        inQuotes = !inQuotes;
        i++;
        continue;
      }
      if (ch === ',' && !inQuotes) { row.push(field); field = ''; i++; continue; }
      if ((ch === '\n' || ch === '\r') && !inQuotes) {
        if (field || row.length > 0) endRow();
        i += ch === '\r' && next === '\n' ? 2 : 1;
        continue;
      }
      field += ch;
      i++;
    }
    if (field || row.length > 0) endRow();
    return rows;
  }

  function parseCsv(text) {
    try {
      var allRows = parseCsvRaw(text);
      if (allRows.length < 2) {
        error(t('securityControls.import.csv.tooShort', 'CSV file must contain at least a header row and one data row.'));
        return false;
      }
      var expected = ['name', 'detail', 'reference', 'domain'];
      var headers = allRows[0];
      var headersValid = expected.every(function (header, index) {
        return headers[index] && headers[index].toLowerCase().trim() === header;
      });
      if (!headersValid) {
        error(t('securityControls.import.csv.headers', 'CSV headers must start with: name,detail,reference,domain'));
        return false;
      }

      csvData = [];
      for (var i = 1; i < allRows.length; i++) {
        var columns = allRows[i];
        if (columns.length < 4) continue;
        var row = {
          rowNumber: i,
          name: (columns[0] || '').trim(),
          detail: (columns[1] || '').trim(),
          reference: (columns[2] || '').trim(),
          domain: (columns[3] || '').trim(),
          valid: true,
          errors: [],
          action: 'new',
          matchingRate: 'none',
          suggestedMatch: null,
          analyzed: false,
          translatedName: null,
          translatedDetail: null,
          translatedDomain: null
        };
        if (!row.name) {
          row.valid = false;
          row.errors.push(t('securityControls.import.row.nameRequired', 'Name is required'));
        }
        if (!row.domain) {
          row.valid = false;
          row.errors.push(t('securityControls.import.row.domainRequired', 'Domain is required'));
        }
        csvData.push(row);
      }
      if (csvData.length === 0) {
        error(t('securityControls.import.csv.noRows', 'No valid data rows found in CSV file.'));
        return false;
      }
      return true;
    } catch (e) {
      error(t('securityControls.import.csv.error', 'Error parsing CSV: {0}', [e.message]));
      return false;
    }
  }

  /* --------------------------------- step 2: language + translation */
  // Language name in the UI language ("Deutsch" in the German UI); the English name / code of the answer is the fallback
  function languageLabel(code, englishName) {
    if (!code || code === 'unknown') return t('securityControls.import.lang.unknown', 'Unknown');
    try {
      var name = new Intl.DisplayNames([document.documentElement.lang || 'en'], { type: 'language' }).of(code);
      if (name && name !== code) return name.charAt(0).toUpperCase() + name.slice(1);
    } catch (e) { /* unsupported code or browser: fall through */ }
    return englishName || code.charAt(0).toUpperCase() + code.slice(1);
  }

  function detectLanguage() {
    var sample = csvData.slice(0, 3).map(function (row) { return row.name + ' ' + row.detail; }).join(' ');
    var detected = $('detectedLanguage');
    var confidenceText = $('confidenceText');
    detected.textContent = t('securityControls.import.lang.detecting', 'Detecting…');
    confidenceText.className = 'gx-hint';
    confidenceText.textContent = '';

    postJson('/api/security-control/detect-language', { content: sample, method: 'detect' })
      .then(function (result) {
        var language = result.detectedLanguage;
        detected.textContent = languageLabel(language, result.languageName);
        var confidence = result.confidence ? Math.round(result.confidence * 100) : t('securityControls.import.lang.confidenceNone', 'n/a');
        confidenceText.textContent = t('securityControls.import.lang.confidence', 'Confidence: {0}%', [confidence]);
      })
      .catch(function (e) {
        console.error('Language detection error:', e);
        detected.textContent = t('securityControls.import.lang.failed', 'Unable to detect');
        confidenceText.className = 'gx-field-error';
        confidenceText.textContent = e && e.serverMessage
          ? t('securityControls.import.lang.failedReason', 'Error: Could not detect language ({0})', [e.serverMessage])
          : t('securityControls.import.lang.failedDetail', 'Error: Could not detect language');
      });
  }

  function translateInPlace(languages, callback) {
    var progress = $('translationProgress');
    var nextBtn = $('step2NextBtn');
    var backBtn = $('step2BackBtn');
    progress.hidden = false;
    nextBtn.disabled = true;
    backBtn.disabled = true;
    var tasks = [];
    csvData.filter(function (row) { return row.valid; }).forEach(function (row) {
      languages.forEach(function (lang) { tasks.push({ row: row, lang: lang }); });
    });
    var total = tasks.length;
    var completed = 0;
    var failed = 0;
    var reason = '';
    setProgress('translationProgressBar', 'translationProgressText', 0, total, 'securityControls.import.translate.count', '{0}/{1} items translated…');

    function step() {
      if (!dialog.open) return; // wizard closed meanwhile: resetForm() already cleaned up
      if (tasks.length === 0) {
        progress.hidden = true;
        nextBtn.disabled = false;
        backBtn.disabled = false;
        callback(failed, reason);
        return;
      }
      var task = tasks.shift();
      postJson('/api/security-control/translate', {
        language: task.lang,
        name: task.row.name || '',
        detail: task.row.detail || '',
        domain: task.row.domain || ''
      }).then(function (result) {
        if (result.success && result.translated) {
          task.row.translatedName = result.translated.name || task.row.name;
          task.row.translatedDetail = result.translated.detail || task.row.detail;
          task.row.translatedDomain = result.translated.domain || task.row.domain;
        } else {
          failed++;
        }
      }).catch(function (e) {
        console.error('Translation error:', e);
        failed++;
        if (!reason) reason = (e && e.serverMessage) || (e && e.message) || '';
      }).then(function () {
        completed++;
        setProgress('translationProgressBar', 'translationProgressText', completed, total, 'securityControls.import.translate.count', '{0}/{1} items translated…');
        window.setTimeout(step, 100);
      });
    }
    step();
  }

  $('step2BackBtn').addEventListener('click', function () { goToStep(1); });
  $('step2NextBtn').addEventListener('click', function () {
    var languages = Array.prototype.map.call(document.querySelectorAll('input[name="languages"]:checked'), function (box) { return box.value; });
    clearError();
    var proceed = function (failed, reason) {
      if (failed > 0) {
        // Do not silently continue with half-translated data: the user decides (untick the languages to skip translation)
        csvData.forEach(function (row) { row.translatedName = null; row.translatedDetail = null; row.translatedDomain = null; });
        error(t('securityControls.import.translate.failed', 'Translation failed for {0} item(s) ({1}). Untick the languages to continue without translation.',
          [failed, (reason || t('securityControls.import.lang.unknown', 'Unknown')).replace(/\.$/, '')]));
        return;
      }
      displayPreview();
      goToStep(3);
    };
    if (languages.length === 0) proceed(0, ''); else translateInPlace(languages, proceed);
  });

  /* ------------------------------------------------- step 3: preview */
  function displayName(row) { return row.translatedName || row.name; }
  function displayDetail(row) { return row.translatedDetail || row.detail; }
  function displayDomain(row) { return row.translatedDomain || row.domain; }

  function addCell(tr, text, title) {
    var td = el('td', null, text);
    if (title) td.title = title;
    tr.appendChild(td);
    return td;
  }

  function addClippedCells(tr, row) {
    var name = displayName(row);
    var detail = displayDetail(row);
    addCell(tr, clip(name, 30), name);
    addCell(tr, clip(detail, 35), detail);
    addCell(tr, row.reference);
    addCell(tr, displayDomain(row));
  }

  function badge(kind, text) {
    return el('span', 'gx-badge gx-badge--' + kind + ' gx-badge--plain', text);
  }

  function displayPreview() {
    var valid = csvData.filter(function (row) { return row.valid; }).length;
    var invalid = csvData.length - valid;
    var domains = {};
    csvData.forEach(function (row) { if (row.domain) domains[row.domain] = true; });

    var stats = $('previewStats');
    stats.textContent = '';
    stats.appendChild(badge('neutral', t('securityControls.import.preview.total', 'Total rows: {0}', [csvData.length])));
    stats.appendChild(badge('success', t('securityControls.import.preview.valid', 'Valid rows: {0}', [valid])));
    stats.appendChild(badge(invalid > 0 ? 'danger' : 'neutral', t('securityControls.import.preview.invalid', 'Invalid rows: {0}', [invalid])));
    stats.appendChild(badge('neutral', t('securityControls.import.preview.domains', 'Unique domains: {0}', [Object.keys(domains).length])));

    $('previewWarnings').hidden = invalid === 0;
    $('previewWarningText').textContent = invalid > 0
      ? t('securityControls.import.preview.warning', '{0} row(s) have validation errors.', [invalid]) : '';

    var body = $('previewTableBody');
    body.textContent = '';
    csvData.forEach(function (row) {
      var tr = document.createElement('tr');
      tr.appendChild(el('td', 'gx-table__num', String(row.rowNumber)));
      addClippedCells(tr, row);
      var status = el('td');
      status.appendChild(row.valid
        ? badge('success', t('securityControls.import.status.valid', 'Valid'))
        : badge('danger', row.errors.join(', ')));
      tr.appendChild(status);
      body.appendChild(tr);
    });
  }

  $('step3BackBtn').addEventListener('click', function () { goToStep(2); });

  $('step3SkipBtn').addEventListener('click', function () {
    csvData.forEach(function (row) { if (row.valid) row.action = 'new'; });
    goToStep(4);
    updateStep4Summary();
  });

  $('step3AnalysisBtn').addEventListener('click', function () {
    $('previewTableSection').hidden = true;
    $('previewButtonGroup').hidden = true;
    $('analysisProgress').hidden = false;
    analyzeControlsSimilarity();
  });

  $('step3ContinueBtn').addEventListener('click', function () {
    goToStep(4);
    updateStep4Summary();
  });

  $('step3BackFromAnalysisBtn').addEventListener('click', showPreviewState);

  function showAnalysisResults() {
    $('analysisProgress').hidden = true;
    $('analysisResultsSection').hidden = false;
    var failed = csvData.filter(function (row) { return row.valid && row.analysisFailed; }).length;
    var notice = $('analysisUnavailable');
    notice.hidden = failed === 0;
    $('analysisUnavailableText').textContent = failed === 0 ? '' : t('securityControls.import.analysis.unavailable',
      'The similarity check could not be completed for {0} row(s): {1} These rows will be created as new controls unless you change the action.',
      [failed, analysisFailureReason || t('securityControls.import.lang.unknown', 'Unknown')]);
  }

  function analyzeControlsSimilarity() {
    var controls = csvData.filter(function (row) { return row.valid; });
    analysisResults = {};
    analysisInProgress = {};
    analysisFailureReason = '';
    controls.forEach(function (control) { control.analysisFailed = false; });
    var total = controls.length;
    var completed = 0;
    setProgress('progressBar', 'progressText', 0, total, 'securityControls.import.analysis.count', '{0}/{1} controls analyzed…');

    if (total === 0) {
      showAnalysisResults();
      return;
    }

    function finished(control, result) {
      if (result) analysisResults[control.rowNumber] = result;
      analysisInProgress[control.rowNumber] = false;
      completed++;
      setProgress('progressBar', 'progressText', completed, total, 'securityControls.import.analysis.count', '{0}/{1} controls analyzed…');
      updateAnalysisResultsTable();
      if (completed === total) window.setTimeout(showAnalysisResults, 500);
    }

    controls.forEach(function (control) {
      analysisInProgress[control.rowNumber] = true;
      postJson('/api/security-control/import/analyze-single', {
        name: displayName(control),
        detail: displayDetail(control),
        reference: control.reference,
        domain: control.domain
      }).then(function (result) {
        finished(control, result);
      }, function (e) {
        console.error('Error analyzing control:', e);
        control.analysisFailed = true;
        if (!analysisFailureReason) analysisFailureReason = (e && e.serverMessage) || (e && e.message) || '';
        finished(control, null);
      });
    });
  }

  function matchLabel(rate) {
    if (rate === 'high') return t('securityControls.import.match.high', 'High');
    if (rate === 'medium') return t('securityControls.import.match.medium', 'Medium');
    if (rate === 'low') return t('securityControls.import.match.low', 'Low');
    return t('securityControls.import.match.none', 'None');
  }

  var MATCH_KIND = { high: 'success', medium: 'warning', low: 'info' };

  function option(value, label, selected) {
    var node = el('option', null, label);
    node.value = value;
    node.selected = !!selected;
    return node;
  }

  function actionSelect(row) {
    var select = el('select', 'gx-select');
    select.setAttribute('aria-label', t('securityControls.import.action.selectLabel', 'Action for row {0}', [row.rowNumber]));
    var current = row.action || 'new';
    if (row.matchingRate !== 'none' && row.suggestedMatch) {
      var mergeValue = 'merge:' + row.suggestedMatch.existingControlId;
      select.appendChild(option(mergeValue, t('securityControls.import.action.merge', 'Merge'), current === mergeValue));
      select.appendChild(option('new', t('securityControls.import.action.new', 'Create new'), current === 'new'));
    } else {
      select.appendChild(option('new', t('securityControls.import.action.new', 'Create new'), current !== 'skip'));
    }
    select.appendChild(option('skip', t('securityControls.import.action.skip', 'Skip'), current === 'skip'));
    select.addEventListener('change', function () {
      row.action = select.value;
      updateStep4Summary();
    });
    return select;
  }

  function updateAnalysisResultsTable() {
    var body = $('analysisResultsTableBody');
    body.textContent = '';
    csvData.forEach(function (row) {
      if (!row.valid) return;
      var analysis = analysisResults[row.rowNumber];
      if (analysis) {
        row.matchingRate = analysis.matchingRate;
        row.action = analysis.matchingRate !== 'none' && analysis.suggestedMergeControl
          ? 'merge:' + analysis.suggestedMergeControl.existingControlId : 'new';
        if (analysis.suggestedMergeControl) row.suggestedMatch = analysis.suggestedMergeControl;
        row.analyzed = true;
      }
      var running = !!analysisInProgress[row.rowNumber];

      var tr = document.createElement('tr');
      tr.appendChild(el('td', 'gx-table__num', String(row.rowNumber)));
      addClippedCells(tr, row);

      var matchCell = el('td');
      var matchBadge;
      if (MATCH_KIND[row.matchingRate]) matchBadge = badge(MATCH_KIND[row.matchingRate], matchLabel(row.matchingRate));
      else if (row.analysisFailed) matchBadge = badge('warning', t('securityControls.import.status.notAnalyzed', 'Not analyzed'));
      else if (row.analyzed) matchBadge = badge('neutral', matchLabel('none'));
      else matchBadge = badge('neutral', t('securityControls.import.status.pending', 'Pending…'));
      if (row.suggestedMatch && row.matchingRate !== 'none') {
        var button = el('button', 'gx-sc-match');
        button.type = 'button';
        button.setAttribute('data-row', String(row.rowNumber));
        button.appendChild(matchBadge);
        matchCell.appendChild(button);
      } else {
        matchCell.appendChild(matchBadge);
      }
      tr.appendChild(matchCell);

      var actionCell = el('td');
      actionCell.appendChild(actionSelect(row));
      tr.appendChild(actionCell);

      var status = el('td');
      status.appendChild(running
        ? badge('info', t('securityControls.import.status.analyzing', 'Analyzing…'))
        : badge('success', t('securityControls.import.status.valid', 'Valid')));
      tr.appendChild(status);
      body.appendChild(tr);
    });
  }

  $('analysisResultsTableBody').addEventListener('click', function (event) {
    var button = event.target.closest('.gx-sc-match');
    if (button) openMatchDetail(parseInt(button.getAttribute('data-row'), 10));
  });

  function infoItem(list, label, value, extraClass) {
    list.appendChild(el('dt', null, label));
    var dd = el('dd', extraClass);
    if (value && value.nodeType) dd.appendChild(value); else dd.textContent = value;
    list.appendChild(dd);
  }

  function openMatchDetail(rowNumber) {
    var row = csvData.filter(function (r) { return r.rowNumber === rowNumber; })[0];
    if (!row || !row.suggestedMatch) return;
    var match = row.suggestedMatch;
    var analysis = analysisResults[rowNumber];
    var nameLabel = t('securityControls.match.name', 'Name');
    var detailLabel = t('securityControls.match.detail', 'Detail');
    var domainLabel = t('securityControls.match.domain', 'Domain');

    var grid = el('div', 'gx-sc-compare');

    var left = el('div');
    left.appendChild(el('h3', 'gx-sc-compare__title', t('securityControls.match.imported', 'Imported control')));
    var leftList = el('dl', 'gx-dl');
    infoItem(leftList, nameLabel, displayName(row));
    if (displayDetail(row)) infoItem(leftList, detailLabel, displayDetail(row));
    infoItem(leftList, domainLabel, displayDomain(row));
    left.appendChild(leftList);

    var right = el('div');
    right.appendChild(el('h3', 'gx-sc-compare__title gx-sc-compare__title--match', t('securityControls.match.existing', 'Matched existing control')));
    var rightList = el('dl', 'gx-dl');
    infoItem(rightList, nameLabel, match.existingControlName);
    if (match.existingControlDetail) infoItem(rightList, detailLabel, match.existingControlDetail);
    infoItem(rightList, t('securityControls.match.controlId', 'Control ID'), '#' + match.existingControlId);
    if (analysis && analysis.matchingRate) {
      infoItem(rightList, t('securityControls.match.level', 'Match level'),
        badge(MATCH_KIND[analysis.matchingRate] || 'neutral', matchLabel(analysis.matchingRate)));
    }
    right.appendChild(rightList);

    grid.appendChild(left);
    grid.appendChild(right);

    var content = $('matchDetailContent');
    content.textContent = '';
    content.appendChild(grid);
    if (analysis && analysis.aiAnalysis) {
      var ai = el('div', 'gx-sc-ai');
      ai.appendChild(el('h3', 'gx-sc-compare__title', t('securityControls.match.ai', 'AI analysis')));
      ai.appendChild(el('pre', 'gx-pre', analysis.aiAnalysis));
      content.appendChild(ai);
    }
    $('matchDetailModal').showModal();
  }

  /* --------------------------------------------- steps 4 and 5: catalog */
  function importCounts() {
    var total = 0;
    var merge = 0;
    csvData.forEach(function (row) {
      if (row.valid && row.action !== 'skip') {
        total++;
        if (row.action && row.action.indexOf('merge:') === 0) merge++;
      }
    });
    return { total: total, merge: merge, created: total - merge };
  }

  function summaryBox(target, title, lines) {
    var box = el('div', 'gx-alert gx-alert--success');
    var body = el('div', 'gx-alert__body');
    body.appendChild(el('span', 'gx-alert__title', title));
    var list = el('ul', 'gx-sc-notes');
    lines.forEach(function (line) { list.appendChild(el('li', null, line)); });
    body.appendChild(list);
    box.appendChild(body);
    target.textContent = '';
    target.appendChild(box);
  }

  function updateStep4Summary() {
    var counts = importCounts();
    summaryBox($('step4Summary'), t('securityControls.import.summary.toImport', 'Controls to import: {0}', [counts.total]), [
      t('securityControls.import.summary.new', 'New controls: {0}', [counts.created]),
      t('securityControls.import.summary.merge', 'Merge with existing: {0}', [counts.merge])
    ]);
  }

  function selectedCatalogOption() {
    return document.querySelector('input[name="catalogOption"]:checked').value;
  }

  function updateStep5Summary() {
    var counts = importCounts();
    var choice = selectedCatalogOption();
    var lines = [
      t('securityControls.import.summary.total', 'Total controls: {0}', [counts.total]),
      t('securityControls.import.summary.new', 'New controls: {0}', [counts.created]),
      t('securityControls.import.summary.merge', 'Merge with existing: {0}', [counts.merge])
    ];
    if (choice === 'existing') {
      var select = $('catalogSelect');
      if (select.value) lines.push(t('securityControls.import.summary.catalog', 'Catalog: {0}', [select.options[select.selectedIndex].text]));
    } else if (choice === 'new') {
      lines.push(t('securityControls.import.summary.newCatalog', 'New catalog: {0}', [$('catalogName').value]));
    }
    summaryBox($('step5Summary'), t('securityControls.import.summary.plan', 'Import plan'), lines);
  }

  function loadAvailableCatalogs() {
    var radio = $('existingCatalog');
    var status = $('existingCatalogStatus');
    GX.fetch('/api/security-catalogs', { headers: { 'Accept': 'application/json' } })
      .then(function (response) { return response.ok ? response.json() : []; })
      .catch(function () { return []; })
      .then(function (catalogs) {
        var select = $('catalogSelect');
        while (select.options.length > 1) select.remove(1);
        (catalogs || []).forEach(function (catalog) {
          select.appendChild(option(catalog.id, catalog.name + (catalog.revision ? ' (' + catalog.revision + ')' : ''), false));
        });
        var available = catalogs && catalogs.length > 0;
        radio.disabled = !available;
        status.textContent = available
          ? t('securityControls.import.catalog.link', 'Link to existing catalog')
          : t('securityControls.import.catalog.noneAvailable', 'No catalogs available');
      });
  }

  Array.prototype.forEach.call(document.getElementsByName('catalogOption'), function (radio) {
    radio.addEventListener('change', function () {
      $('existingCatalogFields').hidden = radio.value !== 'existing' || !radio.checked;
      $('newCatalogFields').hidden = radio.value !== 'new' || !radio.checked;
    });
  });

  $('step4BackBtn').addEventListener('click', function () { goToStep(3); });
  $('step4NextBtn').addEventListener('click', function () {
    var choice = selectedCatalogOption();
    if (choice === 'existing' && !$('catalogSelect').value) {
      error(t('securityControls.import.catalog.selectRequired', 'Please select a catalog.'));
      return;
    }
    if (choice === 'new' && !$('catalogName').value) {
      error(t('securityControls.import.catalog.nameRequired', 'Please enter a catalog name.'));
      return;
    }
    goToStep(5);
    updateStep5Summary();
  });
  $('step5BackBtn').addEventListener('click', function () { goToStep(4); });

  /* ------------------------------------------------------------ submit */
  $('submitImportBtn').addEventListener('click', function () {
    var submit = $('submitImportBtn');
    var file = $('csvFile').files && $('csvFile').files[0];
    if (!file) {
      error(t('securityControls.import.noFile', 'Please select a CSV file to import.'));
      return;
    }
    var choice = selectedCatalogOption();
    var formData = new FormData();
    formData.append('file', file);
    formData.append('catalogOption', choice);
    if (choice === 'existing') formData.append('existingCatalogId', $('catalogSelect').value);
    if (choice === 'new') {
      formData.append('catalogName', $('catalogName').value);
      formData.append('catalogDescription', $('catalogDescription').value);
      formData.append('catalogRevision', $('catalogRevision').value);
    }

    var mergeActions = {};
    csvData.forEach(function (row) {
      if (!row.valid) return;
      var data = { action: row.action, translatedName: row.translatedName, translatedDetail: row.translatedDetail, translatedDomainName: row.translatedDomain };
      if (row.action && row.action.indexOf('merge:') === 0 && row.suggestedMatch) {
        data.candidateControlId = row.suggestedMatch.existingControlId;
        data.candidateControlName = row.suggestedMatch.existingControlName;
        data.candidateControlDetail = row.suggestedMatch.existingControlDetail;
        data.matchConfidence = row.suggestedMatch.matchPercentage;
      }
      mergeActions[row.name] = data;
    });
    formData.append('mergeActions', JSON.stringify(mergeActions));

    submit.disabled = true;
    GX.fetch('/security-control/import', { method: 'POST', body: formData, headers: { 'Accept': 'application/json' } })
      .then(function (response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        return response.json();
      })
      .then(function (result) {
        // The list page shows this result as a toast (see security-controls.js); a redirecting fetch would lose the flash message.
        try {
          window.sessionStorage.setItem('gx.securityControls.importResult', JSON.stringify({
            message: result.message || '',
            type: result.success ? 'success' : 'danger'
          }));
        } catch (e) { /* storage unavailable */ }
        window.location.href = '/security-control/list';
      })
      .catch(function (e) {
        console.error('Import error:', e);
        submit.disabled = false;
        error(t('securityControls.import.failed', 'Error importing security controls: {0}', [e.message]));
      });
  });
})();
