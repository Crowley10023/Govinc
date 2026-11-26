/*
 * gx-shell.js - behaviour of the GX application shell (app bar, mega menus, drawer,
 * command palette, language switch) plus the GX.t() client-side i18n helper.
 * Loaded by the navigation fragment on every page. No dependencies.
 */
(function () {
  'use strict';

  var GX = window.GX = window.GX || {};
  var messages = window.GX_MESSAGES || {};

  /** Translate a js.* key (without the "js." prefix). {0}, {1} ... are replaced by params. */
  GX.t = function (key, fallback, params) {
    var text = Object.prototype.hasOwnProperty.call(messages, key) ? messages[key] : (fallback != null ? fallback : key);
    if (params) {
      text = String(text).replace(/\{(\d+)\}/g, function (match, index) {
        return params[index] != null ? params[index] : match;
      });
    }
    return text;
  };

  GX.normalize = function (value) {
    return String(value || '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').trim();
  };

  // Remove a consumed ?lang=xx from the address bar so it is not bookmarked/shared.
  try {
    var current = new URL(window.location.href);
    if (current.searchParams.has('lang')) {
      current.searchParams.delete('lang');
      window.history.replaceState(window.history.state, '', current.pathname + current.search + current.hash);
    }
  } catch (e) { /* ignore */ }

  var appbar = document.getElementById('gxAppbar');
  if (!appbar) return;

  var drawerQuery = window.matchMedia('(max-width: 1279px)');
  var toggles = Array.prototype.slice.call(appbar.querySelectorAll('[data-gx-toggle]'));
  var drawerToggle = appbar.querySelector('[data-gx-drawer-toggle]');

  function panelOf(toggle) {
    return document.getElementById(toggle.getAttribute('aria-controls'));
  }

  function refreshState() {
    var anyOpen = appbar.classList.contains('is-drawer-open') || toggles.some(function (t) {
      return t.getAttribute('aria-expanded') === 'true';
    });
    appbar.classList.toggle('is-open', anyOpen);
  }

  function keepInViewport(panel) {
    panel.style.left = '';
    if (drawerQuery.matches || !panel.classList.contains('gx-menu')) return;
    var margin = 12;
    var rect = panel.getBoundingClientRect();
    var overflow = rect.right - (window.innerWidth - margin);
    if (overflow > 0) {
      var shift = Math.min(overflow, rect.left - margin);
      panel.style.left = (-shift) + 'px';
    }
  }

  function setOpen(toggle, open) {
    var panel = panelOf(toggle);
    if (!panel) return;
    toggle.setAttribute('aria-expanded', open ? 'true' : 'false');
    panel.hidden = !open;
    if (open) keepInViewport(panel);
    refreshState();
  }

  function closeAll(except) {
    toggles.forEach(function (t) {
      if (t !== except && t.getAttribute('aria-expanded') === 'true') setOpen(t, false);
    });
  }

  function setDrawer(open) {
    if (!drawerToggle) return;
    appbar.classList.toggle('is-drawer-open', open);
    drawerToggle.setAttribute('aria-expanded', open ? 'true' : 'false');
    if (open) {
      var active = appbar.querySelector('.gx-nav [data-gx-toggle].is-active');
      if (active) setOpen(active, true);
    } else {
      closeAll();
    }
    refreshState();
  }

  toggles.forEach(function (toggle) {
    toggle.addEventListener('click', function (event) {
      event.stopPropagation();
      var open = toggle.getAttribute('aria-expanded') !== 'true';
      closeAll(toggle);
      setOpen(toggle, open);
    });
  });

  if (drawerToggle) {
    drawerToggle.addEventListener('click', function (event) {
      event.stopPropagation();
      setDrawer(!appbar.classList.contains('is-drawer-open'));
    });
  }

  appbar.addEventListener('click', function (event) {
    if (event.target.closest('[data-gx-drawer-close]')) {
      setDrawer(false);
      return;
    }
    if (event.target.closest('[data-gx-dismiss]')) {
      closeAll();
      return;
    }
    if (!event.target.closest('.gx-menu, .gx-dropdown__panel, .gx-nav')) closeAll();
  });

  document.addEventListener('click', function (event) {
    if (!appbar.contains(event.target)) {
      closeAll();
      setDrawer(false);
    }
  });

  document.addEventListener('keydown', function (event) {
    if (event.key !== 'Escape') return;
    var openToggle = toggles.filter(function (t) { return t.getAttribute('aria-expanded') === 'true'; })[0];
    if (openToggle && !drawerQuery.matches) {
      setOpen(openToggle, false);
      openToggle.focus();
    } else if (appbar.classList.contains('is-drawer-open')) {
      setDrawer(false);
      drawerToggle.focus();
    }
  });

  var onBreakpoint = function () { closeAll(); setDrawer(false); };
  if (drawerQuery.addEventListener) drawerQuery.addEventListener('change', onBreakpoint);

  // Skip link: focus page content (pages may mark it with id="gx-main").
  var skip = document.querySelector('.gx-skip');
  if (skip) {
    skip.addEventListener('click', function (event) {
      event.preventDefault();
      var shell = skip.closest('.gx-shell');
      var target = document.getElementById('gx-main') || (shell && shell.nextElementSibling);
      if (target) {
        if (!target.hasAttribute('tabindex')) target.setAttribute('tabindex', '-1');
        target.focus();
      }
    });
  }

  // Language switch keeps the current page and query string.
  document.addEventListener('click', function (event) {
    var link = event.target.closest('[data-gx-lang]');
    if (!link) return;
    event.preventDefault();
    var url = new URL(window.location.href);
    url.searchParams.set('lang', link.getAttribute('data-gx-lang'));
    window.location.assign(url.toString());
  });

  // ---------------------------------------------------------------- Command palette
  var palette = document.getElementById('gxPalette');
  if (!palette || typeof palette.showModal !== 'function') return;

  var input = palette.querySelector('.gx-palette__input');
  var entries = Array.prototype.slice.call(palette.querySelectorAll('[data-gx-search]'));
  var emptyState = palette.querySelector('.gx-palette__empty');
  var visible = entries;
  var selected = 0;

  entries.forEach(function (entry) {
    entry.setAttribute('data-gx-search', GX.normalize(entry.getAttribute('data-gx-search')));
  });

  // Combobox + listbox semantics: the input keeps focus, aria-activedescendant points at the selected option.
  var paletteList = palette.querySelector('.gx-palette__list');
  paletteList.id = paletteList.id || 'gxPaletteList';
  paletteList.setAttribute('role', 'listbox');
  paletteList.setAttribute('aria-label', input.getAttribute('aria-label') || '');
  input.setAttribute('role', 'combobox');
  input.setAttribute('aria-expanded', 'true');
  input.setAttribute('aria-controls', paletteList.id);
  input.setAttribute('aria-autocomplete', 'list');
  entries.forEach(function (entry, i) {
    var link = entry.querySelector('a');
    entry.setAttribute('role', 'none');
    link.setAttribute('role', 'option');
    link.id = 'gxPaletteOpt' + i;
  });
  if (emptyState) emptyState.setAttribute('role', 'status');

  function select(index) {
    if (!visible.length) {
      input.removeAttribute('aria-activedescendant');
      return;
    }
    selected = (index + visible.length) % visible.length;
    visible.forEach(function (entry, i) {
      var link = entry.querySelector('a');
      link.classList.toggle('is-selected', i === selected);
      link.setAttribute('aria-selected', i === selected ? 'true' : 'false');
      if (i === selected) {
        input.setAttribute('aria-activedescendant', link.id);
        link.scrollIntoView({ block: 'nearest' });
      }
    });
  }

  function filter() {
    var terms = GX.normalize(input.value).split(/\s+/).filter(Boolean);
    visible = entries.filter(function (entry) {
      var haystack = entry.getAttribute('data-gx-search');
      var match = terms.every(function (term) { return haystack.indexOf(term) !== -1; });
      entry.hidden = !match;
      return match;
    });
    emptyState.hidden = visible.length > 0;
    select(0);
  }

  function openPalette() {
    closeAll();
    setDrawer(false);
    input.value = '';
    filter();
    palette.showModal();
    input.focus();
  }

  Array.prototype.forEach.call(document.querySelectorAll('[data-gx-palette-open]'), function (button) {
    button.addEventListener('click', function (event) {
      event.stopPropagation();
      openPalette();
    });
  });

  document.addEventListener('keydown', function (event) {
    if ((event.ctrlKey || event.metaKey) && !event.altKey && event.key && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      if (palette.open) palette.close(); else openPalette();
    }
  });

  input.addEventListener('input', filter);
  input.addEventListener('keydown', function (event) {
    if (event.key === 'ArrowDown') { event.preventDefault(); select(selected + 1); }
    else if (event.key === 'ArrowUp') { event.preventDefault(); select(selected - 1); }
    else if (event.key === 'Enter' && visible[selected]) {
      event.preventDefault();
      window.location.assign(visible[selected].querySelector('a').href);
    }
  });

  palette.addEventListener('click', function (event) {
    if (event.target === palette) palette.close();
  });
}());
