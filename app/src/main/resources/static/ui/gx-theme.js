/*
 * gx-theme.js - appearance preference (system | light | dark) for the GX design system.
 * The inline script in navigation.html (navHead) already applies the stored preference before the first
 * paint; this script keeps it in sync (OS colour-scheme changes while "system", other tabs), wires the
 * controls and notifies charts/widgets through the "gx:themechange" event on document.
 *   localStorage "gx.theme.v1" = "light" | "dark" (absent = "system")
 *   <html data-gx-theme="light|dark" data-gx-theme-pref="system|light|dark">
 *   controls: [data-gx-theme-set="system|light|dark"] (aria-pressed), [data-gx-theme-toggle] (light <-> dark)
 */
(function () {
  'use strict';

  var GX = window.GX = window.GX || {};
  var KEY = 'gx.theme.v1';
  var root = document.documentElement;
  var query = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;

  function normalize(value) { return value === 'light' || value === 'dark' ? value : 'system'; }

  function readStored() {
    try { return normalize(window.localStorage.getItem(KEY)); } catch (e) { return 'system'; }
  }

  function resolve(preference) {
    return preference === 'dark' || (preference === 'system' && query && query.matches) ? 'dark' : 'light';
  }

  var preference = readStored();

  function syncControls() {
    Array.prototype.forEach.call(document.querySelectorAll('[data-gx-theme-set]'), function (button) {
      button.setAttribute('aria-pressed', button.getAttribute('data-gx-theme-set') === preference ? 'true' : 'false');
    });
  }

  function apply(force) {
    var theme = resolve(preference);
    var changed = root.getAttribute('data-gx-theme') !== theme || root.getAttribute('data-gx-theme-pref') !== preference;
    root.setAttribute('data-gx-theme', theme);
    root.setAttribute('data-gx-theme-pref', preference);
    syncControls();
    if (changed || force) {
      document.dispatchEvent(new CustomEvent('gx:themechange', { bubbles: true, detail: { preference: preference, theme: theme } }));
    }
  }

  GX.theme = {
    /** "system" | "light" | "dark" as chosen by the user */
    preference: function () { return preference; },
    /** "light" | "dark" actually in effect */
    current: function () { return resolve(preference); },
    set: function (value) {
      preference = normalize(value);
      try {
        if (preference === 'system') window.localStorage.removeItem(KEY);
        else window.localStorage.setItem(KEY, preference);
      } catch (e) { /* storage unavailable: preference only lasts for this page */ }
      apply(true);
    },
    toggle: function () { GX.theme.set(resolve(preference) === 'dark' ? 'light' : 'dark'); },
    /** Reads a CSS custom property of the root element (raw value, e.g. for text). */
    cssVar: function (name, fallback) {
      var value = window.getComputedStyle(root).getPropertyValue(name);
      return value && value.trim() ? value.trim() : fallback;
    },
    /** Resolves a CSS custom property to a plain "rgb(r, g, b)" / "rgba(...)" string that canvas libraries (Chart.js) can parse. */
    color: function (name, fallback) {
      var raw = GX.theme.cssVar(name, fallback);
      var ctx = pixelContext();
      if (!ctx) return raw;
      ctx.clearRect(0, 0, 1, 1);
      ctx.fillStyle = fallback || '#000000';
      ctx.fillStyle = raw;
      ctx.fillRect(0, 0, 1, 1);
      var px = ctx.getImageData(0, 0, 1, 1).data;
      return px[3] === 255 ? 'rgb(' + px[0] + ', ' + px[1] + ', ' + px[2] + ')'
        : 'rgba(' + px[0] + ', ' + px[1] + ', ' + px[2] + ', ' + Math.round(px[3] / 2.55) / 100 + ')';
    },
    /** Applies an alpha (0..1) to an "rgb(...)" string returned by color(). */
    alpha: function (color, alpha) {
      var m = /(\d+)\D+(\d+)\D+(\d+)/.exec(color || '');
      return m ? 'rgba(' + m[1] + ', ' + m[2] + ', ' + m[3] + ', ' + alpha + ')' : color;
    },
    /** Theme-dependent colours for Chart.js and other canvas renderers; call again after "gx:themechange". */
    chartColors: function () {
      var c = GX.theme.color;
      return {
        text: c('--gx-text-2', '#475467'),
        grid: c('--gx-border', '#e3e8ef'),
        surface: c('--gx-surface', '#ffffff'),
        brand: c('--gx-brand-fg', '#2274a5'),
        accent: c('--gx-accent', '#ff9505'),
        success: c('--gx-success', '#067647'),
        warning: c('--gx-warning', '#b54708'),
        danger: c('--gx-danger', '#b42318'),
        info: c('--gx-info', '#175cd3'),
        neutral: c('--gx-neutral', '#475467')
      };
    },
    /** Sets Chart.js global text/grid colours from the active theme and returns the colour set. */
    applyChartDefaults: function (Chart) {
      var colors = GX.theme.chartColors();
      if (Chart && Chart.defaults) {
        Chart.defaults.color = colors.text;
        Chart.defaults.borderColor = colors.grid;
      }
      return colors;
    }
  };

  var pixel = null;
  function pixelContext() {
    if (pixel === null) {
      var canvas = document.createElement('canvas');
      canvas.width = canvas.height = 1;
      pixel = canvas.getContext('2d', { willReadFrequently: true }) || false;
    }
    return pixel || null;
  }

  if (query) {
    var onSystemChange = function () { if (preference === 'system') apply(false); };
    if (query.addEventListener) query.addEventListener('change', onSystemChange);
    else if (query.addListener) query.addListener(onSystemChange);
  }

  window.addEventListener('storage', function (event) {
    if (event.key !== KEY && event.key !== null) return;
    preference = readStored();
    apply(false);
  });

  document.addEventListener('click', function (event) {
    var setter = event.target.closest('[data-gx-theme-set]');
    if (setter) {
      GX.theme.set(setter.getAttribute('data-gx-theme-set'));
      return;
    }
    if (event.target.closest('[data-gx-theme-toggle]')) GX.theme.toggle();
  });

  apply(false);
  document.addEventListener('DOMContentLoaded', syncControls);
})();
