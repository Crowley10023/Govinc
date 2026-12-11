/*
 * cia.js - CR-008 point 3: CIA protection needs (confidentiality, integrity, availability) shared by the assessment details,
 * the create form and the read-only direct view.
 *
 * cfg (from the server, already translated): { values: {confidentiality: 'HIGH'|null, ...}, criticality, levels: [{id, label, rank,
 * description?}], axes: [{id, label}], notSetLabel, criticalityLabel, seriesLabel, maxRank }.
 *
 * GX.cia.fillBlock(root, cfg)  chart (Chart.js radar, needs the Chart global), chips, criticality, table alternative and the text
 *                              alternative of the chart in an element that contains [data-cia-chart], [data-cia-chips],
 *                              [data-cia-rows] and [data-cia-criticality];
 * GX.cia.drawChart(canvas, cfg, values) one radar chart;
 * GX.cia.buildEditor(host, cfg, values, onChange) one segmented radio group per attribute (arrow keys move within a group).
 * Colours come from the GX tokens (GX.theme.chartColors) and the charts are redrawn on "gx:themechange".
 */
(function () {
  'use strict';

  var GX = window.GX = window.GX || {};
  var cia = GX.cia = GX.cia || {};

  var drawn = [];

  function rank(cfg, id) {
    var level = (cfg.levels || []).filter(function (l) { return l.id === id; })[0];
    return level ? level.rank : 0;
  }

  function levelLabel(cfg, id) {
    var level = (cfg.levels || []).filter(function (l) { return l.id === id; })[0];
    return level ? level.label : cfg.notSetLabel;
  }

  /** The highest level of the values (the derived criticality), null when none is set. */
  function criticalityOf(cfg, values) {
    var best = null;
    (cfg.axes || []).forEach(function (axis) {
      var id = values[axis.id];
      if (id && rank(cfg, id) > rank(cfg, best)) best = id;
    });
    return best;
  }

  function summary(cfg, values) {
    var parts = (cfg.axes || []).map(function (axis) { return axis.label + ' ' + levelLabel(cfg, values[axis.id]); });
    var text = parts.join(', ');
    return cfg.criticalityLabel ? text + '. ' + cfg.criticalityLabel + ' ' + levelLabel(cfg, criticalityOf(cfg, values)) : text;
  }

  function reducedMotion() {
    return !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  /* ------------------------------------------------------------------- chart */
  function drawChart(canvas, cfg, values) {
    if (!canvas || typeof window.Chart === 'undefined') return null;
    var entry = drawn.filter(function (d) { return d.canvas === canvas; })[0];
    if (!entry) { entry = { canvas: canvas }; drawn.push(entry); }
    entry.cfg = cfg;
    entry.values = values;
    var existing = window.Chart.getChart(canvas);
    if (existing) existing.destroy();
    var colors = GX.theme && GX.theme.chartColors ? GX.theme.chartColors() : { text: '#475467', grid: '#e3e8ef', brand: '#2274a5' };
    var fill = GX.theme && GX.theme.alpha ? GX.theme.alpha(colors.brand, 0.25) : 'rgba(34, 116, 165, 0.25)';
    var max = cfg.maxRank || 4;
    var chart = new window.Chart(canvas, {
      type: 'radar',
      data: {
        labels: (cfg.axes || []).map(function (a) { return a.label; }),
        datasets: [{
          label: cfg.seriesLabel || '',
          data: (cfg.axes || []).map(function (a) { return rank(cfg, values[a.id]); }),
          fill: true,
          backgroundColor: fill,
          borderColor: colors.brand,
          pointBackgroundColor: colors.brand,
          pointRadius: 4,
          borderWidth: 2
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        animation: reducedMotion() ? false : undefined,
        scales: {
          r: {
            min: 0,
            max: max,
            ticks: {
              stepSize: 1,
              backdropColor: 'transparent',
              color: colors.text,
              callback: function (value) {
                if (value === 0) return cfg.notSetLabel;
                var level = (cfg.levels || []).filter(function (l) { return l.rank === value; })[0];
                return level ? level.label : '';
              }
            },
            grid: { color: colors.grid },
            angleLines: { color: colors.grid },
            pointLabels: { color: colors.text, font: { size: 13 } }
          }
        },
        plugins: {
          legend: { display: false },
          tooltip: {
            callbacks: {
              label: function (ctx) {
                var rankValue = ctx.raw;
                var level = (cfg.levels || []).filter(function (l) { return l.rank === rankValue; })[0];
                return ctx.label + ': ' + (level ? level.label : cfg.notSetLabel);
              }
            }
          }
        }
      }
    });
    canvas.setAttribute('role', 'img');
    canvas.setAttribute('aria-label', summary(cfg, values));
    return chart;
  }

  document.addEventListener('gx:themechange', function () {
    drawn = drawn.filter(function (d) { return document.body.contains(d.canvas); });
    drawn.forEach(function (d) { drawChart(d.canvas, d.cfg, d.values); });
  });

  /* -------------------------------------------------------------------- block */
  function fillBlock(root, cfg) {
    if (!root || !cfg) return;
    var values = cfg.values || {};
    var canvas = root.querySelector('[data-cia-chart]');
    if (canvas) drawChart(canvas, cfg, values);

    var chips = root.querySelector('[data-cia-chips]');
    if (chips) {
      chips.textContent = '';
      (cfg.axes || []).forEach(function (axis) {
        var item = el('li', 'gx-cia-chip');
        item.appendChild(el('span', 'gx-cia-chip__axis', axis.label));
        var id = values[axis.id];
        item.appendChild(el('span', 'gx-badge' + (id ? ' gx-badge--info' : ' gx-badge--neutral'), levelLabel(cfg, id)));
        chips.appendChild(item);
      });
    }

    var crit = root.querySelector('[data-cia-criticality]');
    if (crit) {
      var level = criticalityOf(cfg, values);
      crit.textContent = '';
      crit.appendChild(el('span', 'gx-cia-chip__axis', cfg.criticalityLabel || ''));
      crit.appendChild(el('span', 'gx-badge' + (level ? ' gx-badge--warning' : ' gx-badge--neutral'), levelLabel(cfg, level)));
    }

    var rows = root.querySelector('[data-cia-rows]');
    if (rows) {
      rows.textContent = '';
      (cfg.axes || []).forEach(function (axis) {
        var tr = document.createElement('tr');
        var th = el('th', null, axis.label);
        th.scope = 'row';
        tr.appendChild(th);
        tr.appendChild(el('td', null, levelLabel(cfg, values[axis.id])));
        rows.appendChild(tr);
      });
    }
  }

  /* ------------------------------------------------------------------- editor */
  var groupCounter = 0;

  /**
   * One fieldset per attribute: radio group "Not set | Low | Medium | High | Critical" and the description of the chosen level
   * underneath (live region). onChange(values) is called on every change. Returns { get(), set(values) }.
   */
  function buildEditor(host, cfg, initial, onChange) {
    var current = {};
    (cfg.axes || []).forEach(function (axis) { current[axis.id] = initial && initial[axis.id] ? initial[axis.id] : null; });
    host.textContent = '';
    var describers = [];

    (cfg.axes || []).forEach(function (axis) {
      var group = 'cia-' + (++groupCounter) + '-' + axis.id;
      var fieldset = el('fieldset', 'gx-cia-group');
      fieldset.appendChild(el('legend', 'gx-label', axis.label));
      var seg = el('div', 'gx-cia-seg');
      var description = el('p', 'gx-hint gx-cia-group__desc');
      description.id = group + '-desc';
      description.setAttribute('aria-live', 'polite');

      var options = [{ id: '', label: cfg.notSetLabel, description: '' }].concat(cfg.levels || []);
      options.forEach(function (option) {
        var label = document.createElement('label');
        var input = document.createElement('input');
        input.type = 'radio';
        input.name = group;
        input.value = option.id;
        input.checked = (current[axis.id] || '') === option.id;
        input.setAttribute('aria-describedby', description.id);
        input.addEventListener('change', function () {
          current[axis.id] = option.id || null;
          describe();
          if (onChange) onChange(Object.assign({}, current));
        });
        label.appendChild(input);
        label.appendChild(el('span', null, option.label));
        seg.appendChild(label);
      });

      function describe() {
        var chosen = options.filter(function (o) { return o.id === (current[axis.id] || ''); })[0];
        description.textContent = chosen && chosen.id ? chosen.label + ': ' + (chosen.description || '') : '';
      }
      describers.push({ describe: describe, axis: axis.id, inputs: seg.querySelectorAll('input') });
      describe();
      fieldset.appendChild(seg);
      fieldset.appendChild(description);
      host.appendChild(fieldset);
    });

    return {
      get: function () { return Object.assign({}, current); },
      set: function (values) {
        describers.forEach(function (d) {
          current[d.axis] = values && values[d.axis] ? values[d.axis] : null;
          Array.prototype.forEach.call(d.inputs, function (input) { input.checked = input.value === (current[d.axis] || ''); });
          d.describe();
        });
      }
    };
  }

  cia.rank = rank;
  cia.levelLabel = levelLabel;
  cia.criticalityOf = criticalityOf;
  cia.summary = summary;
  cia.drawChart = drawChart;
  cia.fillBlock = fillBlock;
  cia.buildEditor = buildEditor;
})();
