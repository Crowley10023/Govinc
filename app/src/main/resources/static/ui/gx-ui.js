/*
 * gx-ui.js - shared behaviour of GX components: toast, confirm dialog, sortable tables,
 * clickable rows, declarative confirmation (data-gx-confirm), dialog close buttons (data-gx-close) and CSRF helpers.
 * Loaded through navigation :: navHead on every page. No dependencies.
 */
(function () {
  'use strict';

  var GX = window.GX = window.GX || {};

  function t(key, fallback, params) {
    return typeof GX.t === 'function' ? GX.t(key, fallback, params) : (fallback || key);
  }

  /** Gives the Quill toolbar buttons (icon-only) and the editing area accessible names. */
  GX.labelQuill = function (quill) {
    var toolbar = quill && quill.getModule && quill.getModule('toolbar');
    if (toolbar && toolbar.container) {
      [['.ql-bold', 'bold', 'Bold'], ['.ql-italic', 'italic', 'Italic'], ['.ql-underline', 'underline', 'Underline'],
       ['.ql-list[value="ordered"]', 'orderedList', 'Numbered list'], ['.ql-list[value="bullet"]', 'bulletList', 'Bulleted list'],
       ['.ql-link', 'link', 'Link'], ['.ql-clean', 'clean', 'Clear formatting']].forEach(function (d) {
        var btn = toolbar.container.querySelector(d[0]);
        if (btn) btn.setAttribute('aria-label', t('a11y.quill.' + d[1], d[2]));
      });
    }
    if (quill && quill.root) {
      quill.root.setAttribute('role', 'textbox');
      quill.root.setAttribute('aria-multiline', 'true');
      quill.root.setAttribute('aria-label', t('a11y.quill.editor', 'Message text'));
    }
  };

  /* ---------------------------------------------------------------- CSRF */
  GX.csrf = function () {
    var token = document.querySelector('meta[name="_csrf"]');
    var header = document.querySelector('meta[name="_csrf_header"]');
    var holder = document.querySelector('[data-csrf-token]');
    return {
      token: token ? token.content : (holder ? holder.getAttribute('data-csrf-token') : ''),
      header: header ? header.content : (holder ? holder.getAttribute('data-csrf-header') : 'X-CSRF-TOKEN')
    };
  };

  /** fetch() wrapper that adds the CSRF header to state-changing requests. */
  GX.fetch = function (url, options) {
    var opts = options || {};
    var method = (opts.method || 'GET').toUpperCase();
    if (method !== 'GET' && method !== 'HEAD') {
      var csrf = GX.csrf();
      opts.headers = opts.headers || {};
      if (csrf.token) opts.headers[csrf.header] = csrf.token;
    }
    if (!opts.credentials) opts.credentials = 'same-origin';
    return window.fetch(url, opts);
  };

  /** Submit a POST (with CSRF token) by building a form; used by delete buttons. */
  GX.post = function (action, fields) {
    var form = document.createElement('form');
    form.method = 'POST';
    form.action = action;
    var data = Object.assign({}, fields || {});
    var csrf = GX.csrf();
    if (csrf.token) data._csrf = csrf.token;
    Object.keys(data).forEach(function (name) {
      var input = document.createElement('input');
      input.type = 'hidden';
      input.name = name;
      input.value = data[name];
      form.appendChild(input);
    });
    document.body.appendChild(form);
    form.submit();
  };

  /* --------------------------------------------------------------- Toast */
  var ICONS = { info: 'alert', success: 'check-circle', warning: 'alert', danger: 'alert' };

  function toastHost() {
    var host = document.getElementById('gxToasts');
    if (!host) {
      host = document.createElement('div');
      host.id = 'gxToasts';
      host.className = 'gx gx-toasts';
      host.setAttribute('role', 'status');
      host.setAttribute('aria-live', 'polite');
      document.body.appendChild(host);
    }
    // An open modal <dialog> lives in the top layer, above everything else in the page: show the toasts inside it
    var open = document.querySelectorAll('dialog[open]');
    var parent = open.length ? open[open.length - 1] : document.body;
    if (host.parentNode !== parent) parent.appendChild(host);
    return host;
  }

  // The host goes back to the page when the dialog that carried it closes (its toasts would vanish with it)
  document.addEventListener('close', function (event) {
    var host = document.getElementById('gxToasts');
    if (host && event.target !== host && event.target.contains && event.target.contains(host)) document.body.appendChild(host);
  }, true);

  /** GX.toast('Saved', 'success') - type: info | success | warning | danger. Returns the element. */
  GX.toast = function (message, type, timeout) {
    var kind = ICONS[type] ? type : 'info';
    var el = document.createElement('div');
    el.className = 'gx-toast gx-toast--' + kind;
    if (kind === 'danger') el.setAttribute('role', 'alert');

    var text = document.createElement('span');
    text.className = 'gx-toast__text';
    text.textContent = message;
    var close = document.createElement('button');
    close.type = 'button';
    close.className = 'gx-toast__close';
    close.setAttribute('aria-label', t('common.close', 'Close'));
    close.innerHTML = '<svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-x"/></svg>';

    function dismiss() { if (el.parentNode) el.parentNode.removeChild(el); }
    close.addEventListener('click', dismiss);
    el.appendChild(text);
    el.appendChild(close);
    toastHost().appendChild(el);

    var ms = timeout == null ? (kind === 'danger' ? 8000 : 4500) : timeout;
    if (ms > 0) {
      // Auto-dismiss is paused while the pointer or keyboard focus is on the toast (WCAG 2.2.1)
      var timer = window.setTimeout(dismiss, ms);
      var pause = function () { window.clearTimeout(timer); };
      var resume = function () { window.clearTimeout(timer); timer = window.setTimeout(dismiss, ms); };
      el.addEventListener('mouseenter', pause);
      el.addEventListener('focusin', pause);
      el.addEventListener('mouseleave', resume);
      el.addEventListener('focusout', resume);
    }
    return el;
  };

  /* -------------------------------------------------------------- Confirm */
  /**
   * GX.confirm({title, message, hint, confirmLabel, cancelLabel, danger}) -> Promise<boolean>.
   * hint is an optional highlighted (warning) note below the message.
   * Replaces window.confirm(); Esc / backdrop / cancel resolve with false.
   */
  GX.confirm = function (options) {
    var o = options || {};
    return new Promise(function (resolve) {
      var dlg = document.createElement('dialog');
      dlg.className = 'gx gx-modal' + (o.danger ? ' gx-modal--danger' : '');
      dlg.setAttribute('aria-labelledby', 'gxConfirmTitle');
      dlg.setAttribute('aria-describedby', 'gxConfirmText');

      var head = document.createElement('div');
      head.className = 'gx-modal__head';
      var title = document.createElement('h2');
      title.id = 'gxConfirmTitle';
      title.className = 'gx-modal__title';
      title.textContent = o.title || t('common.confirm.title', 'Please confirm');
      head.appendChild(title);

      var body = document.createElement('div');
      body.className = 'gx-modal__body';
      var text = document.createElement('p');
      text.id = 'gxConfirmText';
      text.className = 'gx-modal__text';
      text.textContent = o.message || '';
      body.appendChild(text);
      if (o.hint) {
        var hint = document.createElement('div');
        hint.className = 'gx-alert gx-alert--warning';
        hint.setAttribute('data-gx-confirm-hint', '');
        var hintIcon = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        hintIcon.setAttribute('class', 'gx-icon');
        hintIcon.setAttribute('aria-hidden', 'true');
        var hintUse = document.createElementNS('http://www.w3.org/2000/svg', 'use');
        hintUse.setAttribute('href', '#gx-i-info');
        hintIcon.appendChild(hintUse);
        var hintBody = document.createElement('div');
        hintBody.className = 'gx-alert__body';
        hintBody.textContent = o.hint;
        hint.appendChild(hintIcon);
        hint.appendChild(hintBody);
        body.appendChild(hint);
      }

      var foot = document.createElement('div');
      foot.className = 'gx-modal__foot';
      var cancel = document.createElement('button');
      cancel.type = 'button';
      cancel.className = 'gx-btn gx-btn--secondary';
      cancel.textContent = o.cancelLabel || t('common.cancel', 'Cancel');
      var ok = document.createElement('button');
      ok.type = 'button';
      ok.className = 'gx-btn ' + (o.danger ? 'gx-btn--danger' : 'gx-btn--primary');
      ok.textContent = o.confirmLabel || t('common.confirm', 'Confirm');
      foot.appendChild(cancel);
      foot.appendChild(ok);

      dlg.appendChild(head);
      dlg.appendChild(body);
      dlg.appendChild(foot);
      document.body.appendChild(dlg);

      var result = false;
      cancel.addEventListener('click', function () { dlg.close(); });
      ok.addEventListener('click', function () { result = true; dlg.close(); });
      dlg.addEventListener('close', function () {
        if (dlg.parentNode) dlg.parentNode.removeChild(dlg);
        resolve(result);
      });
      dlg.addEventListener('click', function (e) { if (e.target === dlg) dlg.close(); });
      dlg.showModal();
      (o.danger ? cancel : ok).focus();
    });
  };

  /*
   * Declarative confirmation:
   *   <form data-gx-confirm="Delete?" data-gx-confirm-title=".." data-gx-confirm-label=".." data-gx-confirm-danger>
   *   <button type="submit" data-gx-confirm="..."> inside a form
   */
  document.addEventListener('submit', function (event) {
    var form = event.target;
    var submitter = event.submitter;
    var source = (submitter && submitter.hasAttribute && submitter.hasAttribute('data-gx-confirm')) ? submitter
      : (form.hasAttribute && form.hasAttribute('data-gx-confirm') ? form : null);
    if (!source || form.__gxConfirmed) return;
    event.preventDefault();
    GX.confirm({
      title: source.getAttribute('data-gx-confirm-title') || undefined,
      message: source.getAttribute('data-gx-confirm'),
      confirmLabel: source.getAttribute('data-gx-confirm-label') || undefined,
      danger: source.hasAttribute('data-gx-confirm-danger')
    }).then(function (yes) {
      if (!yes) return;
      form.__gxConfirmed = true;
      if (typeof form.requestSubmit === 'function' && submitter) form.requestSubmit(submitter); else form.submit();
    });
  }, true);

  /* ----------------------------------------------------------- Dialog close */
  /* <button data-gx-close> closes the nearest enclosing <dialog> (modals, pickers, confirmation steps). */
  document.addEventListener('click', function (event) {
    var closer = event.target.closest && event.target.closest('[data-gx-close]');
    if (!closer) return;
    var dialog = closer.closest('dialog');
    if (dialog && typeof dialog.close === 'function') dialog.close();
  });

  /* ------------------------------------------------- Focus return after a dialog
     A native modal dialog gives the focus back to the element that was focused when it was opened. When that element
     lives in a menu or popover that closed in the meantime (user menu -> personal settings, Reports -> Word report) the
     focus would be lost, so it goes to the control that opens the menu (aria-controls) instead. */
  (function () {
    var proto = window.HTMLDialogElement && window.HTMLDialogElement.prototype;
    if (!proto || typeof proto.showModal !== 'function' || typeof WeakMap !== 'function') return;
    var openers = new WeakMap();
    var showModal = proto.showModal;
    proto.showModal = function () {
      if (!this.open) openers.set(this, document.activeElement);
      return showModal.apply(this, arguments);
    };

    function usable(el) {
      return !!el && el.isConnected && el.getClientRects().length > 0 && !el.disabled;
    }

    document.addEventListener('close', function (event) {
      var dialog = event.target;
      if (!dialog || dialog.tagName !== 'DIALOG') return;
      var opener = openers.get(dialog);
      openers.delete(dialog);
      if (!opener) return;
      // the browser moves the focus after the close event: check one task later
      window.setTimeout(function () {
        if (document.activeElement && document.activeElement !== document.body) return;
        var target = opener;
        if (!usable(target)) {
          var hidden = opener.closest && opener.closest('[hidden]');
          target = hidden && hidden.id ? document.querySelector('[aria-controls="' + hidden.id + '"]') : null;
        }
        if (usable(target)) target.focus();
      }, 0);
    }, true);
  }());

  /* ------------------------------------------------------ Sortable tables */
  function cellValue(row, index) {
    var cell = row.cells[index];
    if (!cell) return '';
    var raw = cell.getAttribute('data-sort-value');
    return raw != null ? raw : cell.textContent;
  }

  var textCollator = null;
  function collator() {
    if (!textCollator) {
      try {
        textCollator = new Intl.Collator(document.documentElement.lang || undefined, { sensitivity: 'base', numeric: true });
      } catch (e) {
        textCollator = new Intl.Collator(undefined, { sensitivity: 'base', numeric: true });
      }
    }
    return textCollator;
  }

  function compare(a, b, numeric) {
    if (numeric) {
      var x = parseFloat(a), y = parseFloat(b);
      x = isNaN(x) ? -Infinity : x;
      y = isNaN(y) ? -Infinity : y;
      return x === y ? 0 : (x < y ? -1 : 1);
    }
    // page-language collation (Czech "ch" after "h"), case and accent insensitive, natural number order
    return collator().compare(String(a).trim(), String(b).trim());
  }

  /** Make <table data-gx-sortable> sortable: put data-sort="text|number" on sortable <th>. */
  GX.sortTable = function (table, th, direction) {
    var tbody = table.tBodies[0];
    if (!tbody) return;
    var index = th.cellIndex;
    var numeric = th.getAttribute('data-sort') === 'number';
    var dir = direction || (th.getAttribute('aria-sort') === 'ascending' ? 'descending' : 'ascending');
    var rows = Array.prototype.slice.call(tbody.rows);
    rows.sort(function (r1, r2) {
      var c = compare(cellValue(r1, index), cellValue(r2, index), numeric);
      return dir === 'ascending' ? c : -c;
    });
    rows.forEach(function (r) { tbody.appendChild(r); });
    Array.prototype.forEach.call(table.tHead.rows[0].cells, function (cell) { cell.removeAttribute('aria-sort'); });
    th.setAttribute('aria-sort', dir);
  };

  /* ------------------------------------------------- Expand / collapse all */
  /**
   * Wires a toggle button that opens or closes every <details> matching `itemSelector` inside `root`.
   * The label and aria-pressed follow the real state (pressed = all visible items are open), also when the
   * user opens or closes single items. Only the `open` attribute is touched (no re-render).
   * options: { button, label, root, itemSelector, expandText, collapseText }. Returns { refresh }.
   */
  GX.bindExpandAll = function (options) {
    var button = options.button;
    var label = options.label || button;
    var root = options.root || document;
    var selector = options.itemSelector || 'details';
    if (!button) return { refresh: function () {} };

    function items() { return Array.prototype.slice.call(root.querySelectorAll(selector)); }

    function refresh() {
      var visible = items().filter(function (item) { return !item.hidden; });
      var allOpen = visible.length > 0 && visible.every(function (item) { return item.open; });
      button.setAttribute('aria-pressed', allOpen ? 'true' : 'false');
      label.textContent = allOpen ? options.collapseText() : options.expandText();
      return allOpen;
    }

    var scheduled = false;
    function scheduleRefresh() {
      if (scheduled) return;
      scheduled = true;
      window.requestAnimationFrame(function () { scheduled = false; refresh(); });
    }

    button.addEventListener('click', function () {
      var open = !refresh();
      items().forEach(function (item) { item.open = open; });
      refresh();
    });
    // 'toggle' does not bubble: listen in the capture phase (one listener for any number of items)
    root.addEventListener('toggle', function (event) {
      if (event.target.matches && event.target.matches(selector)) scheduleRefresh();
    }, true);
    refresh();
    return { refresh: refresh };
  };

  function initTables() {
    Array.prototype.forEach.call(document.querySelectorAll('table[data-gx-sortable]'), function (table) {
      if (!table.tHead) return;
      Array.prototype.forEach.call(table.tHead.rows[0].cells, function (th) {
        if (!th.hasAttribute('data-sort') || th.querySelector('.gx-table__sort')) return;
        var btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'gx-table__sort';
        while (th.firstChild) btn.appendChild(th.firstChild);
        th.appendChild(btn);
        btn.addEventListener('click', function () { GX.sortTable(table, th); });
      });
    });

    // Clickable rows: <tr data-href="/x"> (links and buttons inside keep their own behaviour)
    document.addEventListener('click', function (event) {
      var row = event.target.closest && event.target.closest('tr[data-href]');
      if (!row || event.target.closest('a, button, input, select, textarea, label')) return;
      window.location.href = row.getAttribute('data-href');
    });
    document.addEventListener('keydown', function (event) {
      if (event.key !== 'Enter') return;
      var row = event.target.matches && event.target.matches('tr[data-href]') ? event.target : null;
      if (row) window.location.href = row.getAttribute('data-href');
    });
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', initTables);
  else initTables();

  /* An <img data-gx-fallback="/url"> that fails to load (e.g. the configured logo) is replaced once by the fallback.
     Error events do not bubble, so this listens in the capture phase and also covers images parsed later. */
  document.addEventListener('error', function (event) {
    var img = event.target;
    if (!img || img.tagName !== 'IMG') return;
    var fallback = img.getAttribute('data-gx-fallback');
    if (!fallback || img.hasAttribute('data-gx-fallback-used')) return;
    img.setAttribute('data-gx-fallback-used', '');
    img.src = fallback;
  }, true);
})();
