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
  var pageVisible = entries;     // navigation entries matching the query (client side, immediate)
  var dataEntries = [];          // application data results (server side, after a short pause)
  var visible = entries;         // both, in display order: the keyboard handling works on this list
  var selected = 0;
  var searchTimer = null;
  var searchRequest = null;      // AbortController of the running request
  var searchSerial = 0;
  var searchState = 'idle';      // idle | loading | error | done
  var MIN_CHARS = 2;
  var SEARCH_DELAY = 200;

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
  // The single status line: "no match", "searching" or "search unavailable" (polite live region)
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

  function searchTerm() {
    return String(input.value || '').replace(/\s+/g, ' ').trim();
  }

  function updateStatus() {
    var message = '';
    if (searchState === 'loading') message = GX.t('nav.search.loading', 'Searching…');
    else if (searchState === 'error') message = GX.t('nav.search.error', 'Search is currently unavailable.');
    else if (!visible.length) message = emptyState.getAttribute('data-gx-empty-text');
    emptyState.textContent = message;
    emptyState.hidden = message === '';
    emptyState.classList.toggle('gx-palette__empty--inline', visible.length > 0);
  }

  function refreshVisible(keepSelection) {
    var previous = visible[selected];
    visible = pageVisible.concat(dataEntries);
    var index = keepSelection ? visible.indexOf(previous) : -1;
    select(index >= 0 ? index : 0);
    updateStatus();
  }

  function filter() {
    var terms = GX.normalize(input.value).split(/\s+/).filter(Boolean);
    pageVisible = entries.filter(function (entry) {
      var haystack = entry.getAttribute('data-gx-search');
      var match = terms.every(function (term) { return haystack.indexOf(term) !== -1; });
      entry.hidden = !match;
      return match;
    });
    refreshVisible(false);
  }

  // ---- application data (assessments, org units, ...): GET /api/search, grouped, authorized on the server
  function clearData() {
    Array.prototype.forEach.call(paletteList.querySelectorAll('.gx-palette__groupitem'), function (item) { item.remove(); });
    dataEntries = [];
  }

  function safeUrl(url) {
    return typeof url === 'string' && /^\/(?!\/)/.test(url) ? url : '/';
  }

  function resultOption(id, hit, groupLabel, extraClass) {
    var wrap = document.createElement('div');
    wrap.setAttribute('role', 'none');
    var link = document.createElement('a');
    link.className = 'gx-palette__link' + (extraClass ? ' ' + extraClass : '');
    link.setAttribute('role', 'option');
    link.id = id;
    link.href = safeUrl(hit.url);
    var ns = 'http://www.w3.org/2000/svg';
    var svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('class', 'gx-icon gx-icon--sm');
    svg.setAttribute('aria-hidden', 'true');
    var use = document.createElementNS(ns, 'use');
    use.setAttribute('href', '#gx-i-' + (/^[a-z0-9-]+$/.test(hit.icon || '') ? hit.icon : 'search'));
    svg.appendChild(use);
    link.appendChild(svg);
    var text = document.createElement('span');
    text.className = 'gx-palette__text';
    var title = document.createElement('span');
    title.className = 'gx-palette__label';
    title.textContent = hit.title || '';
    text.appendChild(title);
    if (hit.subtitle) {
      var sub = document.createElement('span');
      sub.className = 'gx-palette__sub';
      sub.textContent = hit.subtitle;
      text.appendChild(sub);
    }
    link.appendChild(text);
    if (groupLabel) {
      var section = document.createElement('span');
      section.className = 'gx-palette__section';
      section.textContent = groupLabel;
      link.appendChild(section);
    }
    wrap.appendChild(link);
    return wrap;
  }

  function renderGroups(groups) {
    clearData();
    var counter = 0;
    groups.forEach(function (group, g) {
      var item = document.createElement('li');
      item.setAttribute('role', 'none');
      item.className = 'gx-palette__groupitem';
      var box = document.createElement('div');
      box.setAttribute('role', 'group');
      var headingId = 'gxPaletteGroup' + g;
      box.setAttribute('aria-labelledby', headingId);
      var heading = document.createElement('div');
      heading.className = 'gx-palette__group';
      heading.id = headingId;
      heading.setAttribute('role', 'presentation');
      heading.textContent = group.label || '';
      box.appendChild(heading);
      (group.hits || []).forEach(function (hit) {
        var option = resultOption('gxPaletteData' + (counter++), { url: hit.url, title: hit.title, subtitle: hit.subtitle, icon: group.icon }, group.label);
        box.appendChild(option);
        dataEntries.push(option);
      });
      if (group.showAllUrl) {
        var all = resultOption('gxPaletteData' + (counter++), {
          url: group.showAllUrl, icon: 'arrow-right',
          title: GX.t('nav.search.showAll', 'Show all: {0}', [group.label])
        }, '', 'gx-palette__link--all');
        box.appendChild(all);
        dataEntries.push(all);
      }
      item.appendChild(box);
      paletteList.appendChild(item);
    });
  }

  function cancelSearch() {
    clearTimeout(searchTimer);
    searchTimer = null;
    searchSerial++;
    if (searchRequest) { searchRequest.abort(); searchRequest = null; }
  }

  function runSearch(term) {
    var serial = ++searchSerial;
    if (searchRequest) searchRequest.abort();
    searchRequest = typeof AbortController === 'function' ? new AbortController() : null;
    searchState = 'loading';
    updateStatus();
    var options = { credentials: 'same-origin', headers: { 'Accept': 'application/json' } };
    if (searchRequest) options.signal = searchRequest.signal;
    window.fetch('/api/search?q=' + encodeURIComponent(term), options)
      .then(function (response) {
        var json = (response.headers.get('content-type') || '').indexOf('json') !== -1;
        if (!response.ok || !json) throw new Error('search failed: ' + response.status);
        return response.json();
      })
      .then(function (result) {
        if (serial !== searchSerial) return;
        renderGroups(Array.isArray(result.groups) ? result.groups : []);
        searchState = 'done';
        refreshVisible(true);
      })
      .catch(function (error) {
        if (serial !== searchSerial || (error && error.name === 'AbortError')) return;
        clearData();
        searchState = 'error';
        refreshVisible(true);
      });
  }

  // Called on every input: outdated results disappear at once, the new request starts after a short pause
  function scheduleSearch() {
    cancelSearch();
    clearData();
    searchState = 'idle';
    var term = searchTerm();
    if (term.length < MIN_CHARS) return;
    searchTimer = setTimeout(function () { runSearch(term); }, SEARCH_DELAY);
  }

  function openPalette() {
    closeAll();
    setDrawer(false);
    cancelSearch();
    clearData();
    searchState = 'idle';
    input.value = '';
    filter();
    palette.showModal();
    input.focus();
  }

  palette.addEventListener('close', function () {
    cancelSearch();
    clearData();
    searchState = 'idle';
  });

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

  input.addEventListener('input', function () {
    scheduleSearch();
    filter();
  });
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
