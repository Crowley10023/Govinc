/*
 * layout-config.js - live brand preview, font picker and AI theme proposal for /config/layout.
 * The form itself is a plain POST; nothing here changes the field names or the save endpoint.
 */
(function () {
  'use strict';

  /* ------------------------------------------------------- live preview */
  var preview = document.getElementById('themePreview');
  var primary = document.getElementById('primaryColor');
  var primaryDark = document.getElementById('primaryColorDark');
  var accent = document.getElementById('accentColor');
  var fontInput = document.getElementById('fontFamily');

  function syncPreview() {
    if (!preview) return;
    if (primary && primary.value) preview.style.setProperty('--lc-brand', primary.value);
    if (primaryDark && primaryDark.value) preview.style.setProperty('--lc-brand-dark', primaryDark.value);
    if (accent && accent.value) preview.style.setProperty('--lc-accent', accent.value);
    if (fontInput && fontInput.value.trim()) preview.style.setProperty('--lc-font', fontInput.value.trim());
    else preview.style.removeProperty('--lc-font');
  }

  [primary, primaryDark, accent, fontInput].forEach(function (el) {
    if (el) el.addEventListener('input', syncPreview);
  });
  syncPreview();

  /* ------------------------------------------------- contrast hints (WCAG 1.4.3) */
  var MIN_CONTRAST = 4.5;

  function luminance(hex) {
    var m = /^#?([0-9a-f]{6})$/i.exec(hex || '');
    if (!m) return null;
    var v = parseInt(m[1], 16);
    return [(v >> 16) & 255, (v >> 8) & 255, v & 255].map(function (c) {
      var s = c / 255;
      return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }).reduce(function (sum, c, i) { return sum + c * [0.2126, 0.7152, 0.0722][i]; }, 0);
  }

  // Contrast of white against the colour; it is identical for the colour on a white background.
  function contrastOnWhite(hex) {
    var l = luminance(hex);
    return l === null ? null : 1.05 / (l + 0.05);
  }

  function updateContrast(input, out) {
    var ratio = contrastOnWhite(input.value);
    if (ratio === null) { out.textContent = ''; return; }
    var text = ratio.toFixed(2);
    var low = ratio < MIN_CONTRAST;
    out.className = 'lc-contrast ' + (low ? 'gx-alert gx-alert--warning' : 'gx-hint');
    var msg = low
      ? GX.t('a11y.layoutConfig.contrast.low', 'Low contrast: {0}:1 for white text on this colour and for this colour on white. WCAG AA needs at least 4.5:1 for normal text; choose a darker colour.', [text])
      : GX.t('a11y.layoutConfig.contrast.ok', 'Contrast of white text on this colour and of this colour on white: {0}:1 (meets WCAG AA, 4.5:1).', [text]);
    out.textContent = '';
    var body = document.createElement('span');
    body.className = low ? 'gx-alert__body' : '';
    body.textContent = msg;
    out.appendChild(body);
  }

  Array.prototype.forEach.call(document.querySelectorAll('[data-contrast-for]'), function (out) {
    var input = document.getElementById(out.getAttribute('data-contrast-for'));
    if (!input) return;
    var timer = null;
    input.addEventListener('input', function () {
      clearTimeout(timer);
      timer = setTimeout(function () { updateContrast(input, out); }, 300);
    });
    updateContrast(input, out);
  });

  /* --------------------------------------------------------- font picker */
  var FONTS = [
    { label: 'Segoe UI', note: 'default', value: 'Segoe UI, Arial, sans-serif' },
    { label: 'Arial', value: 'Arial, Helvetica, sans-serif' },
    { label: 'Helvetica Neue', value: '"Helvetica Neue", Helvetica, Arial, sans-serif' },
    { label: 'Verdana', value: 'Verdana, Geneva, sans-serif' },
    { label: 'Tahoma', value: 'Tahoma, Verdana, sans-serif' },
    { label: 'Trebuchet MS', value: '"Trebuchet MS", Helvetica, sans-serif' },
    { label: 'Roboto', note: 'material', value: 'Roboto, "Helvetica Neue", Arial, sans-serif' },
    { label: 'Inter', value: 'Inter, "Segoe UI", Arial, sans-serif' },
    { label: 'Open Sans', value: '"Open Sans", Arial, sans-serif' },
    { label: 'Lato', value: 'Lato, Arial, sans-serif' },
    { label: 'Source Sans Pro', value: '"Source Sans Pro", Arial, sans-serif' },
    { label: 'Georgia', note: 'serif', value: 'Georgia, "Times New Roman", serif' },
    { label: 'Palatino', note: 'serif', value: '"Palatino Linotype", Palatino, serif' },
    { label: 'Garamond', note: 'serif', value: 'Garamond, Georgia, serif' },
    { label: 'Times New Roman', note: 'serif', value: '"Times New Roman", Times, serif' },
    { label: 'Consolas', note: 'mono', value: 'Consolas, "Courier New", monospace' },
    { label: 'Courier New', note: 'mono', value: '"Courier New", Courier, monospace' }
  ];
  var NOTES = {
    'default': ['layoutConfig.font.note.default', 'Windows default'],
    material: ['layoutConfig.font.note.material', 'Android / Material'],
    serif: ['layoutConfig.font.note.serif', 'Serif'],
    mono: ['layoutConfig.font.note.mono', 'Monospace']
  };

  var modal = document.getElementById('fontPickerModal');
  var listEl = document.getElementById('fontPickerList');
  var previewEl = document.getElementById('fontPickerPreviewSpan');
  var openBtn = document.getElementById('openFontPickerBtn');
  var selectedFont = null;

  function sampleText() {
    return GX.t('layoutConfig.font.sample', 'The quick brown fox jumps over the lazy dog - 0123456789');
  }

  function showSample(value) {
    previewEl.textContent = value ? sampleText() : '';
    previewEl.style.fontFamily = value || '';
  }

  function optionLabel(font) {
    var note = NOTES[font.note];
    return note ? GX.t('layoutConfig.font.withNote', '{0} ({1})', [font.label, GX.t(note[0], note[1])]) : font.label;
  }

  function buildList() {
    listEl.textContent = '';
    FONTS.forEach(function (font) {
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'lc-font-option';
      btn.setAttribute('aria-pressed', fontInput.value === font.value ? 'true' : 'false');
      var name = document.createElement('span');
      name.className = 'lc-font-option__name';
      name.textContent = optionLabel(font);
      var sample = document.createElement('span');
      sample.className = 'lc-font-option__sample';
      sample.style.fontFamily = font.value;
      sample.textContent = sampleText();
      btn.appendChild(name);
      btn.appendChild(sample);
      btn.addEventListener('click', function () {
        Array.prototype.forEach.call(listEl.children, function (b) { b.setAttribute('aria-pressed', 'false'); });
        btn.setAttribute('aria-pressed', 'true');
        selectedFont = font.value;
        showSample(font.value);
      });
      listEl.appendChild(btn);
    });
  }

  if (openBtn && modal) {
    openBtn.addEventListener('click', function () {
      selectedFont = fontInput.value || null;
      buildList();
      showSample(fontInput.value);
      modal.showModal();
    });
    document.getElementById('fontPickerCancelBtn').addEventListener('click', function () { modal.close(); });
    document.getElementById('fontPickerApplyBtn').addEventListener('click', function () {
      if (selectedFont !== null) {
        fontInput.value = selectedFont;
        syncPreview();
      }
      modal.close();
    });
    modal.addEventListener('click', function (event) { if (event.target === modal) modal.close(); });
  }

  /* ---------------------------------------------------- AI theme proposal */
  var fileInput = document.getElementById('ai-theme-image-input');
  var fileNameEl = document.getElementById('ai-theme-file-name');
  var proposeBtn = document.getElementById('ai-theme-propose-btn');
  var statusEl = document.getElementById('ai-theme-status');
  if (!fileInput || !proposeBtn) return;

  function setStatus(kind, text) {
    statusEl.textContent = '';
    if (!text) return;
    var box = document.createElement('div');
    box.className = 'gx-alert gx-alert--' + kind;
    var body = document.createElement('span');
    body.className = 'gx-alert__body';
    body.textContent = text;
    box.appendChild(body);
    statusEl.appendChild(box);
  }

  /* The proposal only fills the form (live preview and contrast hints follow); saving stays an explicit action. */
  var resetBtn = document.getElementById('ai-theme-reset-btn');

  function normalizeHex(value) {
    var m = /^#?([0-9a-f]{3}|[0-9a-f]{6})$/i.exec((value || '').trim());
    if (!m) return null;
    var hex = m[1].toLowerCase();
    if (hex.length === 3) hex = hex.charAt(0) + hex.charAt(0) + hex.charAt(1) + hex.charAt(1) + hex.charAt(2) + hex.charAt(2);
    return '#' + hex;
  }

  function setField(input, value) {
    if (!input || !value || input.value === value) return false;
    input.value = value;
    input.dispatchEvent(new Event('input', { bubbles: true }));
    return true;
  }

  function applyProposal(theme) {
    var changed = false;
    changed = setField(primary, normalizeHex(theme.primaryColor)) || changed;
    changed = setField(primaryDark, normalizeHex(theme.primaryColorDark)) || changed;
    changed = setField(accent, normalizeHex(theme.accentColor)) || changed;
    var font = typeof theme.fontFamily === 'string' ? theme.fontFamily.trim() : '';
    changed = setField(fontInput, font) || changed;
    return changed;
  }

  resetBtn.addEventListener('click', function () {
    [primary, primaryDark, accent, fontInput].forEach(function (input) {
      if (!input) return;
      input.value = input.defaultValue;
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    setStatus('info', GX.t('layoutConfig.ai.resetDone', 'The form shows the saved values again.'));
  });

  fileInput.addEventListener('change', function () {
    fileNameEl.textContent = (fileInput.files && fileInput.files[0]) ? fileInput.files[0].name : '';
    setStatus('', '');
  });

  function fail(message) {
    proposeBtn.disabled = false;
    setStatus('danger', GX.t('layoutConfig.ai.error', 'Error: {0}', [message]));
  }

  function postTheme(url, body) {
    var options = { method: 'POST' };
    if (body) options.body = body;
    GX.fetch(url, options).then(function (response) {
      if (response.ok) return response.json();
      return response.json().catch(function () { return {}; }).then(function (data) {
        throw new Error(data.error || GX.t('layoutConfig.ai.unknownError', 'Unknown error'));
      });
    }).then(function (data) {
      proposeBtn.disabled = false;
      if (data.error) {
        setStatus('danger', GX.t('layoutConfig.ai.error', 'Error: {0}', [data.error]));
      } else {
        if (applyProposal(data)) {
          setStatus('success', GX.t('layoutConfig.ai.proposed', 'Proposal applied to the form - review and save.'));
        } else {
          setStatus('warning', GX.t('layoutConfig.ai.noUsable', 'The AI proposal contained no usable colours or font.'));
        }
      }
    }).catch(function (err) {
      fail(err.message);
    });
  }

  proposeBtn.addEventListener('click', function () {
    proposeBtn.disabled = true;
    setStatus('info', GX.t('layoutConfig.ai.analysing', 'Analysing and generating the theme - this may take a moment.'));

    if (fileInput.files && fileInput.files[0]) {
      var data = new FormData();
      data.append('imageFile', fileInput.files[0]);
      postTheme('/config/openai/suggest-theme', data);
      return;
    }

    // Only probe for the stored logo when the server rendered one (avoids a 404 request otherwise).
    if (proposeBtn.getAttribute('data-has-logo') !== 'true') {
      postTheme('/config/openai/suggest-theme-noimage', null);
      return;
    }

    GX.fetch('/config/image-upload/preview').then(function (response) {
      if (response.ok) {
        return response.blob().then(function (blob) {
          var form = new FormData();
          form.append('imageFile', blob, 'logo.png');
          postTheme('/config/openai/suggest-theme', form);
        });
      }
      postTheme('/config/openai/suggest-theme-noimage', null);
    }).catch(function () {
      postTheme('/config/openai/suggest-theme-noimage', null);
    });
  });
})();
