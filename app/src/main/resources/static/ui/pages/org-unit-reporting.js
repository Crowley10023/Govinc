/*
 * org-unit-reporting.js - org unit picker and per-catalog maturity/coverage charts of /reporting/org-unit.
 * Data: GET /reporting/org-unit/data?orgUnitId=
 */
(function () {
  'use strict';

  var idInput = document.getElementById('org-unit-id-hidden');
  var label = document.getElementById('org-unit-label');
  var clearBtn = document.getElementById('clearReportingOrgUnitBtn');
  var container = document.getElementById('charts-container');
  var loading = document.getElementById('loading-indicator');
  var placeholder = document.getElementById('chart-placeholder');
  var noData = document.getElementById('no-data-msg');
  var errorBox = document.getElementById('error-msg');
  if (!idInput || !label || !clearBtn || !container) return;

  var charts = [];
  var lastCatalogs = null;
  var requestCounter = 0;

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = text;
    return node;
  }

  function resetView() {
    lastCatalogs = null;
    charts.forEach(function (c) { try { c.destroy(); } catch (e) { /* already gone */ } });
    charts = [];
    container.textContent = '';
    loading.hidden = true;
    noData.hidden = true;
    errorBox.hidden = true;
    placeholder.hidden = true;
  }

  function renderCatalogCharts(catalogs) {
    lastCatalogs = catalogs;
    var theme = GX.theme.applyChartDefaults(window.Chart);
    catalogs.forEach(function (catalog, idx) {
      var pts = catalog.assessments;
      if (!pts || pts.length === 0) return;

      var title = el('h2', 'gx-card__title', catalog.catalogName);
      var head = el('div', 'gx-card__head');
      head.appendChild(title);

      var canvas = el('canvas');
      canvas.id = 'catalog-chart-' + idx;
      canvas.setAttribute('role', 'img');
      canvas.setAttribute('aria-label', GX.t('orgUnitReporting.chartLabel', 'Maturity and coverage per assessment for {0}', [catalog.catalogName]));
      var box = el('div', 'gx-chart gx-chart--lg');
      box.appendChild(canvas);

      var cardBody = el('div', 'gx-card__body gx-card__body--pad');
      cardBody.appendChild(box);
      cardBody.appendChild(el('p', 'gx-reporting-note',
        GX.t('orgUnitReporting.chartNote', 'Bars: average maturity (%). Line: coverage (% of controls answered).')));

      var card = el('section', 'gx-card');
      card.appendChild(head);
      card.appendChild(cardBody);
      container.appendChild(card);

      var maturityData = pts.map(function (p) { return p.averageRating; });
      var coverageData = pts.map(function (p) { return p.coveragePercent; });
      var dateLabels = pts.map(function (p) { return p.dateLabel; });

      charts.push(new window.Chart(canvas, {
        type: 'bar',
        data: {
          labels: dateLabels,
          datasets: [
            {
              type: 'bar',
              label: GX.t('orgUnitReporting.series.maturity', 'Avg maturity (%)'),
              data: maturityData,
              backgroundColor: GX.theme.alpha(theme.brand, 0.75),
              borderColor: theme.brand,
              borderWidth: 1,
              order: 2,
              yAxisID: 'y'
            },
            {
              type: 'line',
              label: GX.t('orgUnitReporting.series.coverage', 'Coverage (%)'),
              data: coverageData,
              borderColor: theme.accent,
              backgroundColor: GX.theme.alpha(theme.accent, 0.1),
              borderWidth: 2,
              pointRadius: 4,
              pointBackgroundColor: theme.accent,
              fill: false,
              tension: 0.2,
              order: 1,
              yAxisID: 'y'
            }
          ]
        },
        options: {
          responsive: true,
          maintainAspectRatio: false,
          plugins: {
            legend: { display: true, position: 'top' },
            tooltip: {
              callbacks: {
                afterBody: function (context) {
                  if (!context || context.length === 0) return [];
                  var p = pts[context[0].dataIndex];
                  return [
                    GX.t('orgUnitReporting.tooltip.assessment', 'Assessment: {0}', [p.assessmentName]),
                    GX.t('orgUnitReporting.tooltip.answered', 'Answered: {0} / {1}', [p.answeredCount, p.totalControls])
                  ];
                }
              }
            }
          },
          scales: {
            x: {
              title: { display: true, text: GX.t('orgUnitReporting.axis.date', 'Assessment date') },
              ticks: { maxRotation: 30, minRotation: 0 }
            },
            y: {
              beginAtZero: true,
              max: 100,
              ticks: { stepSize: 10 },
              title: { display: true, text: '%' }
            }
          }
        }
      }));
    });
  }

  function loadOrgUnitCharts(orgUnitId) {
    var request = ++requestCounter;
    resetView();

    if (!orgUnitId) {
      placeholder.hidden = false;
      return;
    }

    loading.hidden = false;
    fetch('/reporting/org-unit/data?orgUnitId=' + encodeURIComponent(orgUnitId))
      .then(function (resp) {
        if (!resp.ok) throw new Error('HTTP ' + resp.status);
        return resp.json();
      })
      .then(function (catalogs) {
        if (request !== requestCounter) return;
        loading.hidden = true;
        if (!catalogs || catalogs.length === 0 || !window.Chart) {
          noData.hidden = false;
          return;
        }
        renderCatalogCharts(catalogs);
      })
      .catch(function () {
        if (request !== requestCounter) return;
        loading.hidden = true;
        errorBox.hidden = false;
      });
  }

  function clearOrgUnit() {
    idInput.value = '';
    label.textContent = label.getAttribute('data-empty-text') || '';
    label.classList.add('is-empty');
    clearBtn.hidden = true;
    loadOrgUnitCharts('');
  }

  clearBtn.addEventListener('click', clearOrgUnit);

  document.addEventListener('gx:themechange', function () {
    if (!lastCatalogs || !charts.length || !window.Chart) return;
    charts.forEach(function (c) { try { c.destroy(); } catch (e) { /* already gone */ } });
    charts = [];
    container.textContent = '';
    renderCatalogCharts(lastCatalogs);
  });
  if (typeof window.createOrgUnitWizard === 'function') {
    window.createOrgUnitWizard({
      modalId: 'reportingOrgUnitModal',
      openButtonId: 'chooseReportingOrgUnitBtn',
      closeOnSelect: true,
      selectedId: function () { return idInput.value; },
      onSelect: function (unit) {
        idInput.value = String(unit.id);
        label.textContent = unit.name;
        label.classList.remove('is-empty');
        clearBtn.hidden = false;
        loadOrgUnitCharts(unit.id);
      }
    });
  }
})();
