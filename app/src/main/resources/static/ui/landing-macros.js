/*
 * landing-macros.js - the "Macros" section of the landing page (CR-007 point 1): tiles start the wizard,
 * "Customise" opens the dialog with the personal selection and order (GET/PUT/DELETE /api/me/landing-macros).
 */
(function () {
  'use strict';

  var card = document.getElementById('gxMacros');
  var tiles = document.getElementById('gxMacroTiles');
  if (!card || !tiles || !window.GX || !GX.macroApi) return;

  var empty = document.getElementById('gxMacrosEmpty');
  var customiseButton = document.getElementById('gxMacrosCustomise');

  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function icon(name, small) {
    var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('class', small ? 'gx-icon gx-icon--sm' : 'gx-icon');
    svg.setAttribute('aria-hidden', 'true');
    var use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
    use.setAttribute('href', '#gx-i-' + name);
    svg.appendChild(use);
    return svg;
  }

  card.addEventListener('click', function (event) {
    var tile = event.target.closest('[data-macro-id]');
    if (!tile || !tiles.contains(tile)) return;
    GX.macroWizard.open({ macroId: tile.getAttribute('data-macro-id') });
  });

  function renderTiles(list) {
    tiles.textContent = '';
    list.forEach(function (macro) {
      var item = el('li');
      var button = el('button', 'gx-tile');
      button.type = 'button';
      button.setAttribute('data-macro-id', String(macro.id));
      var iconBox = el('span', 'gx-tile__icon');
      iconBox.appendChild(icon(macro.icon || 'sparkles'));
      var text = el('span', 'gx-tile__text');
      text.appendChild(el('span', 'gx-tile__title', macro.name));
      if (macro.description) text.appendChild(el('span', 'gx-tile__desc', macro.description));
      button.appendChild(iconBox);
      button.appendChild(text);
      item.appendChild(button);
      tiles.appendChild(item);
    });
    tiles.hidden = list.length === 0;
    if (empty) empty.hidden = list.length !== 0;
  }

  /* --------------------------------------------------------- customise */
  function openCustomise() {
    GX.macroApi.request('/api/me/landing-macros').then(showDialog).catch(function (error) {
      GX.toast(error.message, 'danger');
    });
  }

  function showDialog(landing) {
    var dialog = el('dialog', 'gx gx-modal gx-modal--lg');
    dialog.setAttribute('aria-labelledby', 'gxMacroCustomiseTitle');

    var head = el('div', 'gx-modal__head');
    var title = el('h2', 'gx-modal__title', t('macroUi.customise.title', 'Customise macros'));
    title.id = 'gxMacroCustomiseTitle';
    var close = el('button', 'gx-iconbtn');
    close.type = 'button';
    close.setAttribute('aria-label', t('macroUi.customise.close', 'Close'));
    close.appendChild(icon('x'));
    head.appendChild(title);
    head.appendChild(close);

    var body = el('div', 'gx-modal__body');
    body.appendChild(el('p', 'gx-modal__text', t('macroUi.customise.intro', 'Choose the macros that are shown on your landing page and set their order.')));
    if (landing.newCount > 0) {
      var note = el('div', 'gx-alert gx-alert--info');
      note.setAttribute('role', 'status');
      note.appendChild(icon('info'));
      note.appendChild(el('div', 'gx-alert__body', t('macroUi.customise.newMacros', '{0} new macro(s) available. Tick them to show them on your landing page.', [landing.newCount])));
      body.appendChild(note);
    }
    var live = el('p', 'gx-sr-only');
    live.setAttribute('role', 'status');
    live.setAttribute('aria-live', 'polite');
    var list = el('ol', 'mc-list');
    list.setAttribute('aria-label', t('macroUi.customise.list', 'Macros'));
    body.appendChild(list);
    body.appendChild(live);

    var foot = el('div', 'gx-modal__foot');
    var reset = el('button', 'gx-btn gx-btn--ghost mc-reset', t('macroUi.customise.reset', 'Reset to default'));
    reset.type = 'button';
    var cancel = el('button', 'gx-btn gx-btn--secondary', t('macroUi.customise.cancel', 'Cancel'));
    cancel.type = 'button';
    var save = el('button', 'gx-btn gx-btn--primary', t('macroUi.customise.save', 'Save'));
    save.type = 'button';
    foot.appendChild(reset);
    foot.appendChild(cancel);
    foot.appendChild(save);
    dialog.appendChild(head);
    dialog.appendChild(body);
    dialog.appendChild(foot);
    document.body.appendChild(dialog);

    function rows() { return Array.prototype.slice.call(list.children); }

    function refreshMoveButtons() {
      var all = rows();
      all.forEach(function (row, index) {
        row.querySelector('[data-mc-up]').disabled = index === 0;
        row.querySelector('[data-mc-down]').disabled = index === all.length - 1;
      });
    }

    function move(row, delta) {
      var all = rows();
      var index = all.indexOf(row);
      var target = index + delta;
      if (target < 0 || target >= all.length) return;
      if (delta < 0) list.insertBefore(row, all[target]); else list.insertBefore(all[target], row);
      refreshMoveButtons();
      var button = row.querySelector(delta < 0 ? '[data-mc-up]' : '[data-mc-down]');
      (button.disabled ? row.querySelector(delta < 0 ? '[data-mc-down]' : '[data-mc-up]') : button).focus();
      live.textContent = t('macroUi.customise.moved', '{0} moved to position {1} of {2}', [row.getAttribute('data-name'), target + 1, all.length]);
    }

    landing.macros.forEach(function (macro) {
      var row = el('li', 'mc-row');
      row.setAttribute('data-id', String(macro.id));
      row.setAttribute('data-name', macro.name);
      var label = el('label', 'gx-check-row mc-row__main');
      var box = el('input');
      box.type = 'checkbox';
      box.checked = !!macro.selected;
      var text = el('span');
      var nameLine = el('span', 'mc-row__name', macro.name);
      if (macro.isNew) {
        nameLine.appendChild(document.createTextNode(' '));
        nameLine.appendChild(el('span', 'gx-badge gx-badge--info', t('macroUi.customise.new', 'New')));
      }
      text.appendChild(nameLine);
      if (macro.description) {
        text.appendChild(document.createElement('br'));
        text.appendChild(el('span', 'gx-hint', macro.description));
      }
      label.appendChild(box);
      label.appendChild(text);
      var up = el('button', 'gx-iconbtn');
      up.type = 'button';
      up.setAttribute('data-mc-up', '');
      up.setAttribute('aria-label', t('macroUi.customise.moveUp', 'Move {0} up', [macro.name]));
      up.appendChild(icon('chevron-down'));
      up.firstChild.style.transform = 'rotate(180deg)';
      var down = el('button', 'gx-iconbtn');
      down.type = 'button';
      down.setAttribute('data-mc-down', '');
      down.setAttribute('aria-label', t('macroUi.customise.moveDown', 'Move {0} down', [macro.name]));
      down.appendChild(icon('chevron-down'));
      up.addEventListener('click', function () { move(row, -1); });
      down.addEventListener('click', function () { move(row, 1); });
      row.appendChild(label);
      row.appendChild(up);
      row.appendChild(down);
      list.appendChild(row);
    });
    refreshMoveButtons();

    function done(result, message) {
      renderTiles(result.landing);
      GX.toast(message, 'success');
      dialog.close();
    }

    function fail(error) {
      GX.toast(error.message, 'danger');
      save.disabled = false;
      reset.disabled = false;
    }

    save.addEventListener('click', function () {
      var ids = rows().filter(function (row) { return row.querySelector('input').checked; })
        .map(function (row) { return Number(row.getAttribute('data-id')); });
      save.disabled = true;
      GX.macroApi.request('/api/me/landing-macros', { method: 'PUT', json: { macroIds: ids } })
        .then(function (result) { done(result, t('macroUi.customise.saved', 'Your macros were saved.')); }, fail);
    });
    reset.addEventListener('click', function () {
      reset.disabled = true;
      GX.macroApi.request('/api/me/landing-macros', { method: 'DELETE' })
        .then(function (result) { done(result, t('macroUi.customise.resetDone', 'The default selection is shown again.')); }, fail);
    });
    cancel.addEventListener('click', function () { dialog.close(); });
    close.addEventListener('click', function () { dialog.close(); });
    dialog.addEventListener('click', function (event) { if (event.target === dialog) dialog.close(); });
    dialog.addEventListener('close', function () {
      if (dialog.parentNode) dialog.parentNode.removeChild(dialog);
    });
    dialog.showModal();
    var first = list.querySelector('input');
    if (first) first.focus(); else cancel.focus();
  }

  if (customiseButton) customiseButton.addEventListener('click', openCustomise);
}());
