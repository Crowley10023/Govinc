/*
 * assessment-compare.js - /reporting/compare: select two assessments and show their maturity answers side by side.
 * Data endpoints: /reporting/compare/assessments, /reporting/compare/data; feedback is saved with a PUT (CSRF via GX.fetch).
 */
(function () {
  'use strict';

  if (!document.getElementById('compareBtn')) return;

  var t = (window.GX && window.GX.t) || function (key, fallback, params) {
    return (params || []).reduce(function (text, p, i) { return text.replace('{' + i + '}', p); }, fallback);
  };
  function $(id) { return document.getElementById(id); }

  var STATUS_LABELS = {
    OPEN: t('assessmentCompare.status.OPEN', 'Open'),
    REVIEW: t('assessmentCompare.status.REVIEW', 'In review'),
    COMPLETED: t('assessmentCompare.status.COMPLETED', 'Completed'),
    CLOSED: t('assessmentCompare.status.CLOSED', 'Closed')
  };
  var STATUS_BADGE = { OPEN: 'gx-badge--info', REVIEW: 'gx-badge--warning', COMPLETED: 'gx-badge--success', CLOSED: 'gx-badge--neutral' };

  var el = {
    catalog: $('catalogSelect'),
    orgUnitId: $('orgUnitId'),
    orgUnitLabel: $('orgUnitLabel'),
    clearOrgUnit: $('clearOrgUnitBtn'),
    select1: $('assessment1Select'),
    select2: $('assessment2Select'),
    compareBtn: $('compareBtn'),
    onlyDiffs: $('onlyDiffsToggle'),
    feedbackWrap: $('compare-feedback-filter-wrap'),
    feedbackFilter: $('compare-feedback-filter'),
    stats: $('diffStats'),
    loading: $('compareLoading'),
    error: $('compareError'),
    result: $('compareResult'),
    header: $('compareHeader'),
    tbody: $('compareTableBody'),
    noRows: $('compareNoRows')
  };
  var currentCompareData = null;
  var placeholders = { select1: el.select1.options[0].textContent, select2: el.select2.options[0].textContent };
  var feedbackOptions = Array.prototype.slice.call(el.feedbackFilter.options, 1).map(function (o) {
    return { value: o.value === 'UNSET' ? '' : o.value, label: o.textContent };
  });

  function make(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function icon(name) {
    var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('class', 'gx-icon');
    svg.setAttribute('aria-hidden', 'true');
    var use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
    use.setAttribute('href', '#gx-i-' + name);
    svg.appendChild(use);
    return svg;
  }

  function formatDate(iso, fallback) {
    var parts = String(iso || '').split('-');
    if (parts.length < 3) return fallback || '';
    var date = new Date(+parts[0], +parts[1] - 1, +parts[2]);
    if (isNaN(date.getTime())) return fallback || '';
    return date.toLocaleDateString(document.documentElement.lang || undefined, { year: 'numeric', month: 'short', day: 'numeric' });
  }

  function showError(message) {
    el.error.textContent = message || '';
    el.error.hidden = !message;
  }

  function resetResult() {
    currentCompareData = null;
    el.result.hidden = true;
    el.stats.hidden = true;
    showError('');
  }

  /* -------------------------------------------------------------- Org unit */
  if (window.createOrgUnitWizard) {
    window.createOrgUnitWizard({
      modalId: 'compareOrgUnitModal',
      openButtonId: 'chooseOrgUnitBtn',
      closeOnSelect: true,
      emptyText: t('assessmentCompare.orgUnit.empty', 'No org units available.'),
      selectedId: function () { return el.orgUnitId.value || ''; },
      onSelect: function (unit) {
        el.orgUnitId.value = String(unit.id);
        el.orgUnitLabel.textContent = unit.name;
        el.orgUnitLabel.classList.remove('gx-badge--neutral');
        el.orgUnitLabel.classList.add('gx-badge--info');
        el.clearOrgUnit.hidden = false;
        loadAssessments();
      }
    });
  }

  el.clearOrgUnit.addEventListener('click', function () {
    el.orgUnitId.value = '';
    el.orgUnitLabel.textContent = el.orgUnitLabel.getAttribute('data-empty') || '';
    el.orgUnitLabel.classList.remove('gx-badge--info');
    el.orgUnitLabel.classList.add('gx-badge--neutral');
    el.clearOrgUnit.hidden = true;
    loadAssessments();
  });

  /* ------------------------------------------------------- Assessment lists */
  function setSelectOptions(select, items, placeholder) {
    var previous = select.value;
    select.innerHTML = '';
    select.appendChild(new Option(placeholder, ''));
    items.forEach(function (item) {
      var label = item.name + ' [' + (STATUS_LABELS[item.status] || item.status) + ']';
      var date = formatDate(item.creationDateIso, item.creationDate);
      if (date) label += ' \u2013 ' + date;
      if (item.orgUnitName) label += ' \u00b7 ' + item.orgUnitName;
      var option = new Option(label, item.id);
      if (String(item.id) === String(previous)) option.selected = true;
      select.appendChild(option);
    });
  }

  function resetAssessmentSelects() {
    [el.select1, el.select2].forEach(function (select) {
      select.innerHTML = '';
      select.appendChild(new Option(t('assessmentCompare.field.assessment.placeholder', 'Select assessment'), ''));
      select.disabled = true;
    });
    el.compareBtn.disabled = true;
    el.onlyDiffs.disabled = true;
  }

  function updateCompareBtn() {
    el.compareBtn.disabled = !(el.select1.value && el.select2.value);
  }

  function loadAssessments() {
    resetResult();
    var catalogId = el.catalog.value;
    if (!catalogId) { resetAssessmentSelects(); return; }
    var url = '/reporting/compare/assessments?catalogId=' + encodeURIComponent(catalogId);
    if (el.orgUnitId.value) url += '&orgUnitId=' + encodeURIComponent(el.orgUnitId.value);
    GX.fetch(url)
      .then(function (r) { if (!r.ok) throw new Error('load'); return r.json(); })
      .then(function (items) {
        setSelectOptions(el.select1, items, placeholders.select1);
        setSelectOptions(el.select2, items, placeholders.select2);
        el.select1.disabled = false;
        el.select2.disabled = false;
        updateCompareBtn();
      })
      .catch(function () {
        resetAssessmentSelects();
        showError(t('assessmentCompare.error.loadAssessments', 'Could not load the assessments. Please try again.'));
      });
  }

  /* ------------------------------------------------------------- Comparison */
  function runCompare() {
    var a1 = el.select1.value;
    var a2 = el.select2.value;
    if (!a1 || !a2) return;
    resetResult();
    el.loading.hidden = false;

    GX.fetch('/reporting/compare/data?a1=' + encodeURIComponent(a1) + '&a2=' + encodeURIComponent(a2))
      .then(function (r) { if (!r.ok) throw new Error('load'); return r.json(); })
      .then(function (data) {
        el.loading.hidden = true;
        if (data.error) { showError(data.error); return; }
        currentCompareData = data;
        renderCompare(data);
        el.result.hidden = false;
        el.onlyDiffs.disabled = false;
        applyDiffFilter();
      })
      .catch(function () {
        el.loading.hidden = true;
        showError(t('assessmentCompare.error.loadData', 'Error loading comparison data. Please try again.'));
      });
  }

  function metaItem(iconName, text) {
    var span = make('span');
    span.appendChild(icon(iconName));
    span.appendChild(make('span', null, text));
    return span;
  }

  function buildAssessmentCard(a) {
    var card = make('div', 'gx-card');
    var body = make('div', 'gx-card__body--pad gx-stack');
    var head = make('div', 'gx-toolbar__row');
    head.appendChild(make('strong', null, a.name || ''));
    head.appendChild(make('span', 'gx-badge ' + (STATUS_BADGE[a.status] || 'gx-badge--neutral'), STATUS_LABELS[a.status] || a.status || ''));
    var meta = make('div', 'gx-row__meta');
    var created = formatDate(a.creationDateIso, a.creationDate);
    var closed = formatDate(a.closeDateIso, a.closeDate);
    if (created) meta.appendChild(metaItem('calendar', created));
    if (closed) meta.appendChild(metaItem('clock', t('assessmentCompare.meta.closed', 'Closed {0}', [closed])));
    if (a.orgUnitName) meta.appendChild(metaItem('building', a.orgUnitName));
    if (a.catalogName) meta.appendChild(metaItem('book', a.catalogName));
    body.appendChild(head);
    body.appendChild(meta);
    card.appendChild(body);
    return card;
  }

  function ratingBadgeClass(rating) {
    if (rating < 0) return 'gx-badge--neutral';
    if (rating <= 25) return 'gx-badge--danger';
    if (rating <= 50) return 'gx-badge--warning';
    if (rating <= 75) return 'gx-badge--info';
    return 'gx-badge--success';
  }

  function answerCell(answer, rating) {
    var td = make('td');
    if (answer === null || answer === undefined || answer === '') {
      var none = make('span', 'gx-hint', '\u2014');
      none.setAttribute('aria-label', t('assessmentCompare.answer.none', 'No answer'));
      td.appendChild(none);
    } else {
      td.appendChild(make('span', 'gx-badge gx-badge--plain ' + ratingBadgeClass(rating), answer));
    }
    return td;
  }

  function feedbackControl(data, row, number, tr, rowIndex) {
    var assessment = data['assessment' + number];
    var id = 'compareFb' + number + '-' + rowIndex;
    var field = make('div', 'gx-field');
    var label = make('label', 'gx-label', t('assessmentCompare.feedback.label', 'Qualified feedback'));
    label.setAttribute('for', id);
    var select = make('select', 'gx-select');
    select.id = id;
    feedbackOptions.forEach(function (option) { select.add(new Option(option.label, option.value)); });
    select.value = row['feedback' + number] || '';
    select.disabled = !data.canEditFeedback || assessment.status === 'CLOSED';
    select.addEventListener('change', function () {
      var previous = row['feedback' + number] || '';
      var value = select.value;
      select.disabled = true;
      GX.fetch('/assessment/' + encodeURIComponent(assessment.id) + '/control/' + encodeURIComponent(row.controlId) + '/qualified-feedback', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ rating: value })
      }).then(function (response) {
        if (!response.ok) throw new Error('save');
        row['feedback' + number] = value;
        applyDiffFilter();
      }).catch(function () {
        select.value = previous;
        GX.toast(t('assessmentCompare.feedback.saveFailed', 'Could not save qualified feedback.'), 'danger');
      }).then(function () {
        select.disabled = !data.canEditFeedback || assessment.status === 'CLOSED';
      });
    });
    field.appendChild(label);
    field.appendChild(select);
    tr.children[2 + number].appendChild(field);
  }

  function renderCompare(data) {
    el.feedbackWrap.hidden = !(data.feedbackEnabled1 || data.feedbackEnabled2);
    el.feedbackFilter.value = '';
    $('th-a1').textContent = data.assessment1.name || t('assessmentCompare.field.assessment1', 'Assessment 1');
    $('th-a2').textContent = data.assessment2.name || t('assessmentCompare.field.assessment2', 'Assessment 2');

    el.header.innerHTML = '';
    el.header.appendChild(buildAssessmentCard(data.assessment1));
    el.header.appendChild(buildAssessmentCard(data.assessment2));

    el.tbody.innerHTML = '';
    var controls = data.controls || [];
    var diffCount = 0;
    controls.forEach(function (row, index) {
      if (!row.same) diffCount++;
      var tr = make('tr', row.same ? '' : 'is-highlight');
      tr.dataset.same = row.same ? '1' : '0';
      tr.appendChild(make('td', null, row.domainName || ''));
      tr.appendChild(make('td', 'gx-table__primary', row.controlReference || ''));
      tr.appendChild(make('td', null, row.controlName || ''));
      tr.appendChild(answerCell(row.answer1, row.rating1));
      tr.appendChild(answerCell(row.answer2, row.rating2));
      [1, 2].forEach(function (number) {
        if (!data['feedbackEnabled' + number] || !row['inAssessment' + number]) return;
        feedbackControl(data, row, number, tr, index);
      });
      tr._compareRow = row;
      el.tbody.appendChild(tr);
    });

    el.stats.textContent = t('assessmentCompare.stats', 'Differences: {0} of {1} controls', [diffCount, controls.length]);
    el.stats.hidden = false;
  }

  function applyDiffFilter() {
    if (!currentCompareData) return;
    var onlyDiffs = el.onlyDiffs.checked;
    var feedback = el.feedbackFilter.value;
    var visible = 0;
    Array.prototype.forEach.call(el.tbody.rows, function (tr) {
      var row = tr._compareRow;
      var matches = !feedback
        || (currentCompareData.feedbackEnabled1 && row.inAssessment1 && (row.feedback1 || 'UNSET') === feedback)
        || (currentCompareData.feedbackEnabled2 && row.inAssessment2 && (row.feedback2 || 'UNSET') === feedback);
      var hide = (onlyDiffs && tr.dataset.same === '1') || !matches;
      tr.hidden = hide;
      if (!hide) visible++;
    });
    el.noRows.hidden = visible !== 0;
  }

  el.catalog.addEventListener('change', loadAssessments);
  el.select1.addEventListener('change', updateCompareBtn);
  el.select2.addEventListener('change', updateCompareBtn);
  el.compareBtn.addEventListener('click', runCompare);
  el.onlyDiffs.addEventListener('change', applyDiffFilter);
  el.feedbackFilter.addEventListener('change', applyDiffFilter);
}());
