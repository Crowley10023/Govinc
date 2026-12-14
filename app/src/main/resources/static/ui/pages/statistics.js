/*
 * statistics.js - /statistics dashboard: loads /api/dashboard, fills KPIs and tables and draws the
 * Chart.js charts with GX design tokens (read from CSS custom properties) and localised texts.
 */
(function () {
  'use strict';

  var root = document.getElementById('gx-main');
  var statusEl = document.getElementById('statsStatus');
  var errorBox = document.getElementById('statsError');

  function el(id) { return document.getElementById(id); }

  function tokens() {
    return GX.theme.chartColors();
  }

  function formatDate(iso) {
    var m = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso || '');
    if (!m) return iso || '';
    var date = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]));
    try {
      return date.toLocaleDateString(document.documentElement.lang || undefined, { year: 'numeric', month: 'short', day: 'numeric' });
    } catch (e) {
      return iso;
    }
  }

  function statusLabel(status) {
    if (!status) return '';
    var label = root.getAttribute('data-status-' + String(status).toLowerCase());
    return label || status;
  }

  function statusTone(status) {
    switch (status) {
      case 'OPEN': return 'info';
      case 'REVIEW': return 'warning';
      case 'COMPLETED': return 'success';
      default: return 'neutral';
    }
  }

  function clear(node) {
    while (node.firstChild) node.removeChild(node.firstChild);
  }

  function cell(text, className) {
    var td = document.createElement('td');
    if (className) td.className = className;
    td.textContent = text;
    return td;
  }

  function messageRow(tbody, colspan, text) {
    var tr = document.createElement('tr');
    var td = cell(text, 'gx-hint');
    td.setAttribute('colspan', String(colspan));
    tr.appendChild(td);
    tbody.appendChild(tr);
  }

  function noData() { return GX.t('statistics.noData', 'No data'); }

  function chartDefaults(colors) {
    Chart.defaults.color = colors.text;
    Chart.defaults.borderColor = colors.grid;
    Chart.defaults.font.family = window.getComputedStyle(document.body).fontFamily;
  }

  function reducedMotion() {
    return window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  }

  function barOptions(colors, datasetLabel, horizontal) {
    var valueAxis = { beginAtZero: true, ticks: { precision: 0 }, grid: { color: colors.grid } };
    var categoryAxis = { grid: { display: false } };
    return {
      responsive: true,
      maintainAspectRatio: false,
      indexAxis: horizontal ? 'y' : 'x',
      animation: reducedMotion() ? false : undefined,
      scales: horizontal ? { x: valueAxis, y: categoryAxis } : { x: categoryAxis, y: valueAxis },
      plugins: {
        legend: { display: true, position: 'bottom', labels: { boxWidth: 12 } },
        tooltip: {
          callbacks: {
            label: function (ctx) {
              var value = horizontal ? ctx.parsed.x : ctx.parsed.y;
              return GX.t('statistics.tooltip.assessments', 'Assessments: {0}', [value]);
            }
          }
        }
      }
    };
  }

  var drawn = {};

  function drawBarChart(canvasId, labels, values, datasetLabel, colorKey, horizontal) {
    var canvas = el(canvasId);
    if (typeof Chart === 'undefined' || !canvas) return;
    drawn[canvasId] = [canvasId, labels, values, datasetLabel, colorKey, horizontal];
    var colors = tokens();
    chartDefaults(colors);
    var existing = Chart.getChart(canvas);
    if (existing) existing.destroy();
    new Chart(canvas, {
      type: 'bar',
      data: { labels: labels, datasets: [{ label: datasetLabel, data: values, backgroundColor: colors[colorKey], borderRadius: 4, maxBarThickness: 36 }] },
      options: barOptions(colors, datasetLabel, horizontal)
    });
  }

  document.addEventListener('gx:themechange', function () {
    Object.keys(drawn).forEach(function (id) { drawBarChart.apply(null, drawn[id]); });
  });

  function maxIndex(values) {
    var best = 0;
    values.forEach(function (v, i) { if (v > values[best]) best = i; });
    return best;
  }

  function renderMonthly(monthly) {
    var rows = el('monthlyTable').querySelector('tbody');
    var summary = el('monthlySummary');
    var canvas = el('monthlyChart');
    clear(rows);
    if (!monthly || !monthly.length) {
      messageRow(rows, 2, noData());
      summary.textContent = noData();
      canvas.setAttribute('aria-label', noData());
      return;
    }
    var labels = monthly.map(function (m) { return m.label; });
    var values = monthly.map(function (m) { return m.count; });
    var total = values.reduce(function (a, b) { return a + b; }, 0);

    monthly.forEach(function (m) {
      var tr = document.createElement('tr');
      tr.appendChild(cell(m.label));
      tr.appendChild(cell(String(m.count), 'gx-table__num'));
      rows.appendChild(tr);
    });

    var text;
    if (total === 0) {
      text = GX.t('statistics.monthly.summaryNone', 'No assessments were created in the last 12 months.');
    } else {
      var top = maxIndex(values);
      text = GX.t('statistics.monthly.summary', '{0} assessments created in the last 12 months; the most in {1} ({2}).', [total, labels[top], values[top]]);
    }
    summary.textContent = text;
    canvas.setAttribute('aria-label', GX.t('statistics.monthly.aria', 'Bar chart of assessments created per month. {0}', [text]));
    drawBarChart('monthlyChart', labels, values, GX.t('statistics.chart.created', 'Assessments created'), 'brand', false);
  }

  function renderDistribution(distribution) {
    var rows = el('distributionTable').querySelector('tbody');
    var summary = el('distributionSummary');
    var canvas = el('distributionChart');
    var wrap = el('distributionWrap');
    clear(rows);
    if (!distribution || !distribution.length) {
      messageRow(rows, 2, noData());
      summary.textContent = noData();
      wrap.classList.add('gx-hidden');
      return;
    }
    var labels = distribution.map(function (d) {
      return d.catalogName || GX.t('statistics.catalogFallback', 'Catalog #{0}', [d.catalogId || '']);
    });
    var values = distribution.map(function (d) { return d.count; });

    distribution.forEach(function (d, i) {
      var tr = document.createElement('tr');
      tr.appendChild(cell(labels[i]));
      tr.appendChild(cell(String(d.count), 'gx-table__num'));
      rows.appendChild(tr);
    });

    var top = maxIndex(values);
    var text = GX.t('statistics.distribution.summary', '{0} security catalogs; the most assessments: {1} ({2}).', [distribution.length, labels[top], values[top]]);
    summary.textContent = text;
    canvas.setAttribute('aria-label', GX.t('statistics.distribution.aria', 'Bar chart of assessments per security catalog. {0}', [text]));
    wrap.style.height = Math.max(180, distribution.length * 34 + 70) + 'px';
    drawBarChart('distributionChart', labels, values, GX.t('statistics.chart.assessments', 'Assessments'), 'info', true);
  }

  function renderRecent(recent) {
    var rows = el('recentTable').querySelector('tbody');
    clear(rows);
    if (!recent || !recent.length) {
      messageRow(rows, 4, GX.t('statistics.recent.none', 'No recent assessments'));
      return;
    }
    recent.forEach(function (a) {
      var tr = document.createElement('tr');
      var nameCell = document.createElement('td');
      nameCell.className = 'gx-table__primary';
      var link = document.createElement('a');
      link.href = '/assessment/' + encodeURIComponent(a.id == null ? '' : a.id);
      link.textContent = a.name || GX.t('statistics.assessmentFallback', 'Assessment #{0}', [a.id == null ? '' : a.id]);
      nameCell.appendChild(link);
      tr.appendChild(nameCell);
      tr.appendChild(cell(a.catalogName || '—'));
      tr.appendChild(cell(a.creationDate ? formatDate(a.creationDate) : '—'));
      var statusCell = document.createElement('td');
      if (a.status) {
        var badge = document.createElement('span');
        badge.className = 'gx-badge gx-badge--' + statusTone(a.status);
        badge.textContent = statusLabel(a.status);
        statusCell.appendChild(badge);
      }
      tr.appendChild(statusCell);
      rows.appendChild(tr);
    });
  }

  /* ------------------------------------------------ assessments per security catalog (CR-007 point 4) */

  var miniCharts = [];

  function field(card, name) { return card.querySelector('[data-f="' + name + '"]'); }

  function trendText(trend, percent, current, previous) {
    switch (trend) {
      case 'NEW': return GX.t('statistics.catalogKpi.trend.new', 'New: nothing in the previous 12 months.');
      case 'UP': return GX.t('statistics.catalogKpi.trend.up', 'Up {0}% compared with the previous 12 months ({1}).', [percent, previous]);
      case 'DOWN': return GX.t('statistics.catalogKpi.trend.down', 'Down {0}% compared with the previous 12 months ({1}).', [percent, previous]);
      default: return GX.t('statistics.catalogKpi.trend.same', 'No change compared with the previous 12 months ({0}).', [previous]);
    }
  }

  function fillTrend(node, trend, percent, current, previous) {
    var visible = document.createElement('span');
    visible.setAttribute('aria-hidden', 'true');
    if (trend === 'NEW') visible.textContent = GX.t('statistics.catalogKpi.trend.newShort', 'new');
    else if (trend === 'UP') visible.textContent = '\u25B2 ' + percent + '%';
    else if (trend === 'DOWN') visible.textContent = '\u25BC ' + percent + '%';
    else visible.textContent = '\u25B6 0%';
    var spoken = document.createElement('span');
    spoken.className = 'gx-sr-only';
    spoken.textContent = trendText(trend, percent, current, previous);
    node.appendChild(visible);
    node.appendChild(spoken);
    if (trend === 'UP' || trend === 'NEW') node.classList.add('gx-catkpi__trend--up');
    if (trend === 'DOWN') node.classList.add('gx-catkpi__trend--down');
  }

  function drawMiniChart(chart) {
    if (typeof Chart === 'undefined') return;
    var colors = tokens();
    chartDefaults(colors);
    var existing = Chart.getChart(chart.canvas);
    if (existing) existing.destroy();
    new Chart(chart.canvas, {
      type: 'bar',
      data: {
        labels: chart.labels,
        datasets: [
          { label: chart.createdLabel, data: chart.created, backgroundColor: colors.brand, borderRadius: 3, maxBarThickness: 14 },
          { label: chart.finishedLabel, data: chart.finished, backgroundColor: colors.success, borderRadius: 3, maxBarThickness: 14 }
        ]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        animation: reducedMotion() ? false : undefined,
        scales: {
          x: { grid: { display: false }, ticks: { autoSkip: true, maxRotation: 0 } },
          y: { beginAtZero: true, ticks: { precision: 0 }, grid: { color: colors.grid } }
        },
        plugins: { legend: { display: true, position: 'bottom', labels: { boxWidth: 10, font: { size: 11 } } } }
      }
    });
  }

  function sum(values) { return values.reduce(function (a, b) { return a + b; }, 0); }

  function catalogCard(template, entry, name, months, labels, isTotal) {
    var card = template.content.firstElementChild.cloneNode(true);
    if (isTotal) card.classList.add('gx-catkpi--total');
    field(card, 'name').textContent = name;
    field(card, 'created').textContent = String(entry.created);
    field(card, 'finished').textContent = String(entry.finished);
    fillTrend(field(card, 'createdTrend'), entry.createdTrend, entry.createdChangePercent, entry.created, entry.previousCreated);
    fillTrend(field(card, 'finishedTrend'), entry.finishedTrend, entry.finishedChangePercent, entry.finished, entry.previousFinished);

    var rate = field(card, 'rate');
    if (entry.finishRatePercent == null) {
      var dash = document.createElement('span');
      dash.setAttribute('aria-hidden', 'true');
      dash.textContent = '\u2013';
      var none = document.createElement('span');
      none.className = 'gx-sr-only';
      none.textContent = GX.t('statistics.catalogKpi.rateNone', 'No assessments were created, so there is no finish rate.');
      rate.appendChild(dash);
      rate.appendChild(none);
    } else {
      rate.textContent = entry.finishRatePercent + '%';
    }

    var numLabels = card.querySelectorAll('.gx-catkpi__num .gx-kpi__label');
    var createdLabel = numLabels[0].textContent;
    var finishedLabel = numLabels[1].textContent;
    var canvas = field(card, 'chart');
    canvas.setAttribute('aria-label', GX.t('statistics.catalogKpi.chart.aria',
      'Bar chart of assessments created and finished per month for {0}. Created: {1}, finished: {2}.', [name, entry.created, entry.finished]));
    field(card, 'caption').textContent = GX.t('statistics.catalogKpi.table.caption', 'Assessments created and finished per month: {0}', [name]);

    var rows = field(card, 'rows');
    labels.forEach(function (label, i) {
      var tr = document.createElement('tr');
      tr.appendChild(cell(label));
      tr.appendChild(cell(String(entry.monthlyCreated[i]), 'gx-table__num'));
      tr.appendChild(cell(String(entry.monthlyFinished[i]), 'gx-table__num'));
      rows.appendChild(tr);
    });

    miniCharts.push({
      canvas: canvas,
      labels: labels.map(function (label) { return String(label).split(' ')[0]; }),
      created: entry.monthlyCreated,
      finished: entry.monthlyFinished,
      createdLabel: createdLabel,
      finishedLabel: finishedLabel
    });
    return card;
  }

  function renderCatalogKpis(kpis) {
    var section = el('catalogKpiSection');
    if (!kpis || !kpis.total) {
      section.classList.add('gx-hidden');
      return;
    }
    var grid = el('catalogKpiGrid');
    var template = el('catalogKpiTemplate');
    clear(grid);
    miniCharts = [];
    el('catalogKpiPeriod').textContent = GX.t('statistics.catalogKpi.period', '{0} to {1}, compared with the previous 12 months.',
      [kpis.monthLabels[0], kpis.monthLabels[kpis.monthLabels.length - 1]]);

    grid.appendChild(catalogCard(template, kpis.total, GX.t('statistics.catalogKpi.total', 'All catalogs'), kpis.months, kpis.monthLabels, true));
    (kpis.catalogs || []).forEach(function (entry) {
      var name = entry.catalogName || GX.t('statistics.catalogFallback', 'Catalog #{0}', [entry.catalogId || '']);
      grid.appendChild(catalogCard(template, entry, name, kpis.months, kpis.monthLabels, false));
    });
    miniCharts.forEach(drawMiniChart);

    var inactive = kpis.inactiveCatalogs || [];
    var box = el('catalogKpiInactive');
    var list = el('catalogKpiInactiveList');
    clear(list);
    if (inactive.length) {
      el('catalogKpiInactiveTitle').textContent = GX.t('statistics.catalogKpi.inactive.title', 'Catalogs without activity ({0})', [inactive.length]);
      inactive.forEach(function (c) {
        var li = document.createElement('li');
        li.textContent = c.catalogName || GX.t('statistics.catalogFallback', 'Catalog #{0}', [c.catalogId || '']);
        list.appendChild(li);
      });
      box.classList.remove('gx-hidden');
    } else {
      box.classList.add('gx-hidden');
    }
  }

  document.addEventListener('gx:themechange', function () { miniCharts.forEach(drawMiniChart); });

  function render(data) {
    el('assessmentsCount').textContent = data.assessmentsCount != null ? data.assessmentsCount : '0';
    el('maturityAnswers').textContent = data.maturityAnswers != null ? data.maturityAnswers : '0';
    el('catalogsCount').textContent = data.distribution && data.distribution.length ? data.distribution.length : '0';
    var latest = data.recentAssessments && data.recentAssessments.length ? data.recentAssessments[0].creationDate : null;
    el('recentSummary').textContent = latest ? formatDate(latest) : '—';

    renderCatalogKpis(data.catalogKpis);
    renderMonthly(data.monthlyCreatedAssessments);
    renderDistribution(data.distribution);
    renderRecent(data.recentAssessments);
  }

  GX.fetch('/api/dashboard', { headers: { 'Accept': 'application/json' } })
    .then(function (response) {
      if (!response.ok) throw new Error('HTTP ' + response.status);
      return response.json();
    })
    .then(function (data) {
      render(data);
      statusEl.textContent = GX.t('statistics.status.loaded', 'Statistics loaded.');
    })
    .catch(function () {
      statusEl.textContent = '';
      errorBox.classList.remove('gx-hidden');
      ['monthlySummary', 'distributionSummary'].forEach(function (id) { el(id).textContent = ''; });
      ['monthlyTable', 'distributionTable', 'recentTable'].forEach(function (id) {
        var rows = el(id).querySelector('tbody');
        clear(rows);
        messageRow(rows, id === 'recentTable' ? 4 : 2, noData());
      });
      el('distributionWrap').classList.add('gx-hidden');
      el('catalogKpiSection').classList.add('gx-hidden');
      el('monthlyChart').parentNode.classList.add('gx-hidden');
      GX.toast(GX.t('statistics.error.loadFailed', 'Statistics could not be loaded.'), 'danger');
    });
})();
