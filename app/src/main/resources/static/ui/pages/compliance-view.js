/*
 * compliance-view.js - org unit picker, clear button and details dialog (maturity chart, answers)
 * of /compliance/view. Per-org-unit details come from window.GxComplianceDetails (inlined by the template).
 */
(function () {
  'use strict';

  var COLORS = ['#667eea', '#764ba2', '#f093fb', '#4facfe', '#43e97b', '#fa709a', '#fee140', '#30cfd0'];

  var orgIdInput = document.getElementById('orgUnitId');
  var orgLabel = document.getElementById('orgUnitLabel');
  var clearBtn = document.getElementById('clearOrgUnitBtn');
  var dialog = document.getElementById('complianceDetailsDialog');
  var body = document.getElementById('complianceDetailsBody');
  var chart = null;
  var shown = null;
  function showOrgUnit(id, name) {
    orgIdInput.value = id;
    orgLabel.textContent = name;
    orgLabel.classList.remove('is-empty');
    clearBtn.hidden = false;
  }

  function clearOrgUnit() {
    orgIdInput.value = '';
    orgLabel.textContent = orgLabel.getAttribute('data-empty-text') || '';
    orgLabel.classList.add('is-empty');
    clearBtn.hidden = true;
  }

  if (orgIdInput && orgLabel && clearBtn) {
    clearBtn.addEventListener('click', clearOrgUnit);
    if (typeof window.createOrgUnitWizard === 'function') {
      window.createOrgUnitWizard({
        modalId: 'complianceOrgUnitModal',
        openButtonId: 'chooseOrgUnitBtn',
        closeOnSelect: true,
        selectedId: function () { return orgIdInput.value; },
        onSelect: function (unit) { showOrgUnit(unit.id, unit.name); }
      });
    }
  }

  function destroyChart() {
    if (chart) {
      chart.destroy();
      chart = null;
    }
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = text;
    return node;
  }

  function buildSection(title) {
    var section = el('section', 'gx-compliance-section');
    section.appendChild(el('h3', 'gx-card__title', title));
    return section;
  }

  function buildAnswersTable(answers) {
    var wrap = el('div', 'gx-table-wrap');
    var table = el('table', 'gx-table gx-table--compact');
    var head = el('tr');
    [GX.t('complianceView.details.control', 'Control'), GX.t('complianceView.details.answer', 'Answer'),
      GX.t('complianceView.details.score', 'Score')].forEach(function (label, index) {
      var th = el('th', index === 2 ? 'gx-table__num' : '', label);
      th.scope = 'col';
      head.appendChild(th);
    });
    table.appendChild(el('thead')).appendChild(head);
    var tbody = el('tbody');
    answers.forEach(function (ans) {
      var tr = el('tr');
      tr.appendChild(el('td', 'gx-break', ans.controlName || GX.t('complianceView.details.unknownControl', 'Unknown')));
      tr.appendChild(el('td', '', ans.answerText || GX.t('complianceView.details.notAnswered', 'Not answered')));
      tr.appendChild(el('td', 'gx-table__num', ans.score ? GX.t('complianceView.details.percent', '{0} %', [ans.score]) : '—'));
      tbody.appendChild(tr);
    });
    table.appendChild(tbody);
    wrap.appendChild(table);
    return wrap;
  }

  function createMaturityChart(canvas, distribution) {
    if (!window.Chart) return;
    destroyChart();
    var theme = GX.theme.applyChartDefaults(window.Chart);
    var labels = Object.keys(distribution);
    var data = labels.map(function (label) { return distribution[label]; });
    chart = new window.Chart(canvas, {
      type: 'doughnut',
      data: {
        labels: labels,
        datasets: [{
          data: data,
          backgroundColor: labels.map(function (label, i) { return COLORS[i % COLORS.length]; }),
          borderColor: theme.surface,
          borderWidth: 2
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: true,
        plugins: {
          legend: { position: 'bottom', labels: { font: { size: 12 }, padding: 15, usePointStyle: true } },
          tooltip: {
            callbacks: {
              label: function (context) {
                var total = context.dataset.data.reduce(function (a, b) { return a + b; }, 0);
                var percentage = ((context.parsed / total) * 100).toFixed(1);
                return context.label + ': ' + context.parsed + ' (' + percentage + '%)';
              }
            }
          }
        }
      }
    });
  }

  function openDetails(id) {
    var details = (window.GxComplianceDetails && window.GxComplianceDetails[id]) || {};
    var distribution = details.maturityDistribution || {};
    var answers = Array.isArray(details.latestAssessmentAnswers) ? details.latestAssessmentAnswers : [];
    var hasDistribution = Object.keys(distribution).length > 0;

    destroyChart();
    body.textContent = '';
    var canvas = null;

    if (hasDistribution) {
      var chartSection = buildSection(GX.t('complianceView.details.distribution', 'Maturity level distribution'));
      var box = el('div', 'gx-chart gx-chart--narrow');
      canvas = el('canvas');
      canvas.setAttribute('role', 'img');
      canvas.setAttribute('aria-label', GX.t('complianceView.details.distribution', 'Maturity level distribution'));
      box.appendChild(canvas);
      chartSection.appendChild(box);
      body.appendChild(chartSection);
    }
    if (answers.length > 0) {
      var answersSection = buildSection(GX.t('complianceView.details.latestAnswers', 'Latest assessment – control answers'));
      answersSection.appendChild(buildAnswersTable(answers));
      body.appendChild(answersSection);
    }
    if (!hasDistribution && answers.length === 0) {
      body.appendChild(el('p', 'gx-hint', GX.t('complianceView.details.none', 'No assessment details available.')));
    }

    dialog.showModal();
    if (canvas) {
      shown = { canvas: canvas, distribution: distribution };
      createMaturityChart(canvas, distribution);
    }
  }

  if (dialog && body) {
    document.addEventListener('gx:themechange', function () {
      if (shown && dialog.open) createMaturityChart(shown.canvas, shown.distribution);
    });
    document.addEventListener('click', function (event) {
      var detailsBtn = event.target.closest('[data-gx-details]');
      if (detailsBtn) {
        openDetails(detailsBtn.getAttribute('data-id'));
        return;
      }
      if (event.target === dialog) dialog.close();
    });
    dialog.addEventListener('close', destroyChart);
  }
})();
