/*
 * process-editor.js - graphical editor for one security process on /security-process/{id}.
 * The graph JSON ({schemaVersion, nodes, edges}) is the only model; this script never builds code or HTML from it
 * (all text goes through textContent / value). Endpoints: /api/process-definitions/{id}/*, /api/process-lookups/*.
 */
(function () {
  'use strict';

  var page = document.querySelector('.pe-page');
  if (!page) return;

  var SVGNS = 'http://www.w3.org/2000/svg';
  var NODE_W = 190;
  var NODE_H = 60;
  var processId = page.getAttribute('data-process-id');
  var base = '/api/process-definitions/' + encodeURIComponent(processId);

  function $(id) { return document.getElementById(id); }
  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  var meta = null;
  var definition = null;
  var working = null;
  var graph = { schemaVersion: 1, nodes: [], edges: [] };
  var editable = false;
  var dirty = false;
  var selectedId = null;
  var issues = [];
  var view = { x: 20, y: 20, scale: 1 };
  var history = [];
  var historyIndex = -1;
  var snapTimer = null;
  var counter = 1;

  // ------------------------------------------------------------------ helpers

  function api(url, options) {
    return GX.fetch(url, options).then(function (response) {
      return response.json().catch(function () { return {}; }).then(function (body) {
        if (!response.ok) {
          var error = new Error(body.message || ('HTTP ' + response.status));
          error.body = body;
          throw error;
        }
        return body;
      });
    });
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function svg(tag, attrs) {
    var node = document.createElementNS(SVGNS, tag);
    Object.keys(attrs || {}).forEach(function (key) { node.setAttribute(key, attrs[key]); });
    return node;
  }

  function announce(text) { $('peStatus').textContent = text; }

  function option(id, label) {
    var o = document.createElement('option');
    o.value = id;
    o.textContent = label;
    return o;
  }

  function labelOf(list, id) {
    var found = (list || []).filter(function (o) { return o.id === id; })[0];
    return found ? found.label : id;
  }

  function nodeById(id) { return graph.nodes.filter(function (n) { return n.id === id; })[0]; }

  function outgoing(id) { return graph.edges.filter(function (e) { return e.from === id; }); }

  function nextId(prefix, list) {
    var id;
    do { id = prefix + (counter++); } while (list.some(function (x) { return x.id === id; }));
    return id;
  }

  function issuesFor(nodeId) { return issues.filter(function (i) { return i.nodeId === nodeId; }); }

  // ------------------------------------------------------------------ history and dirty state

  function snapshot() { return JSON.stringify(graph); }

  function pushSnapshot() {
    if (snapTimer) { clearTimeout(snapTimer); snapTimer = null; }
    var s = snapshot();
    if (history[historyIndex] === s) return;
    history = history.slice(0, historyIndex + 1);
    history.push(s);
    if (history.length > 100) history.shift();
    historyIndex = history.length - 1;
    updateButtons();
  }

  function touch(immediate) {
    dirty = true;
    if (immediate) { pushSnapshot(); } else {
      if (snapTimer) clearTimeout(snapTimer);
      snapTimer = setTimeout(pushSnapshot, 500);
    }
    updateButtons();
  }

  function restore(index) {
    historyIndex = index;
    graph = JSON.parse(history[index]);
    dirty = true;
    if (!nodeById(selectedId)) selectedId = null;
    renderAll();
  }

  function undo() { pushSnapshot(); if (historyIndex > 0) restore(historyIndex - 1); }
  function redo() { if (historyIndex < history.length - 1) restore(historyIndex + 1); }

  function updateButtons() {
    $('peUndo').disabled = !editable || historyIndex <= 0;
    $('peRedo').disabled = !editable || historyIndex >= history.length - 1;
    $('peSave').disabled = !editable || !dirty;
    Array.prototype.forEach.call(document.querySelectorAll('[data-add]'), function (b) { b.disabled = !editable; });
    $('peLayout').disabled = !editable;
    var state = definition ? definition.state : 'DRAFT';
    $('peActivate').hidden = !editable;
    $('peDeactivate').hidden = state !== 'ACTIVE';
    $('peDraft').hidden = editable || !working;
  }

  window.addEventListener('beforeunload', function (event) {
    if (dirty && editable) { event.preventDefault(); event.returnValue = ''; }
  });

  // ------------------------------------------------------------------ loading

  function readDefinition(detail) {
    definition = detail;
    working = detail.working || null;
    editable = !!(working && working.editable);
    var g = working && working.graph ? working.graph : null;
    graph = { schemaVersion: 1, nodes: (g && g.nodes) || [], edges: (g && g.edges) || [] };
    graph.nodes.forEach(function (n) { n.config = n.config || {}; });
    dirty = false;
    history = [];
    historyIndex = -1;
    pushSnapshot();
    $('peTitle').textContent = detail.name;
    var parts = [t('processUi.type.' + detail.type, detail.type), t('processUi.state.' + detail.state, detail.state)];
    if (working) parts.push(t('processUi.editor.versionNo', 'Version {0}', [working.versionNumber]));
    if (detail.catalogs && detail.catalogs.length) parts.push(detail.catalogs.map(function (c) { return c.name; }).join(', '));
    $('peSubtitle').textContent = parts.join(' \u00b7 ');
    var notice = $('peNotice');
    if (!editable) {
      notice.textContent = t('processUi.editor.readOnly', 'This version cannot be edited. Start a new draft to change the process.');
      notice.hidden = false;
    } else {
      notice.hidden = true;
    }
    page.classList.toggle('pe-readonly', !editable);
    renderVersions();
    updateButtons();
  }

  function load() {
    return Promise.all([api('/api/process-lookups/meta'), api(base)]).then(function (result) {
      meta = result[0];
      readDefinition(result[1]);
      if (graph.nodes.length && graph.nodes.every(function (n) { return !n.x && !n.y; })) autoLayout(true);
      fit();
      renderAll();
      if (graph.nodes.length) validateRemote(true);
      if (meta.killSwitch) {
        $('peNotice').textContent = t('processUi.list.killSwitchOn', 'An administrator stopped all security processes.');
        $('peNotice').hidden = false;
      }
    }).catch(function (error) { GX.toast(error.message, 'danger'); });
  }

  // ------------------------------------------------------------------ canvas

  function pointOnCanvas(event) {
    var box = $('peCanvas').getBoundingClientRect();
    return { x: (event.clientX - box.left - view.x) / view.scale, y: (event.clientY - box.top - view.y) / view.scale };
  }

  function applyView() {
    $('peViewport').setAttribute('transform', 'translate(' + view.x + ',' + view.y + ') scale(' + view.scale + ')');
  }

  function zoom(factor, cx, cy) {
    var next = Math.min(2, Math.max(0.3, view.scale * factor));
    var box = $('peCanvas').getBoundingClientRect();
    var px = cx == null ? box.width / 2 : cx;
    var py = cy == null ? box.height / 2 : cy;
    view.x = px - (px - view.x) * (next / view.scale);
    view.y = py - (py - view.y) * (next / view.scale);
    view.scale = next;
    applyView();
  }

  function fit() {
    var box = $('peCanvas').getBoundingClientRect();
    if (!graph.nodes.length || !box.width) { view = { x: 20, y: 20, scale: 1 }; applyView(); return; }
    var minX = Math.min.apply(null, graph.nodes.map(function (n) { return n.x; }));
    var minY = Math.min.apply(null, graph.nodes.map(function (n) { return n.y; }));
    var maxX = Math.max.apply(null, graph.nodes.map(function (n) { return n.x + NODE_W; }));
    var maxY = Math.max.apply(null, graph.nodes.map(function (n) { return n.y + NODE_H; }));
    var scale = Math.min(1, (box.width - 40) / (maxX - minX), (box.height - 40) / (maxY - minY));
    view = { scale: Math.max(0.3, scale), x: 20 - minX * Math.max(0.3, scale), y: 20 - minY * Math.max(0.3, scale) };
    applyView();
  }

  function nodeTitle(n) { return n.label || labelOf(meta && meta.nodeKinds, n.kind); }

  function nodeSubtitle(n) {
    var c = n.config || {};
    if (n.kind === 'TRIGGER' && c.event) return labelOf(triggerOptions(c.event), c.event);
    if (n.kind === 'ACTION' && c.action) return labelOf(meta.actions, c.action);
    return labelOf(meta.nodeKinds, n.kind);
  }

  function portOut(n) { return { x: n.x + NODE_W, y: n.y + NODE_H / 2 }; }
  function portIn(n) { return { x: n.x, y: n.y + NODE_H / 2 }; }

  function edgePath(a, b) {
    var dx = Math.max(40, Math.abs(b.x - a.x) / 2);
    return 'M' + a.x + ',' + a.y + ' C' + (a.x + dx) + ',' + a.y + ' ' + (b.x - dx) + ',' + b.y + ' ' + b.x + ',' + b.y;
  }

  var connecting = null;

  function renderCanvas() {
    var vp = $('peViewport');
    vp.textContent = '';
    graph.edges.forEach(function (e) {
      var from = nodeById(e.from);
      var to = nodeById(e.to);
      if (!from || !to) return;
      var a = portOut(from);
      var b = portIn(to);
      var path = svg('path', { d: edgePath(a, b), 'class': 'pe-edge', 'marker-end': 'url(#peArrow)' });
      vp.appendChild(path);
      if (e.branch) {
        var text = svg('text', { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 - 6, 'class': 'pe-edge-label' });
        text.textContent = t('processUi.branch.' + e.branch, e.branch);
        vp.appendChild(text);
      }
      if (editable) {
        var del = svg('path', { d: edgePath(a, b), 'class': 'pe-edge-hit' });
        del.addEventListener('click', function () { selectEdge(e); });
        vp.appendChild(del);
      }
    });
    graph.nodes.forEach(function (n) { vp.appendChild(renderNode(n)); });
    if (connecting) {
      vp.appendChild(svg('path', { d: edgePath(connecting.from, connecting.to), 'class': 'pe-edge pe-edge--temp' }));
    }
  }

  function renderNode(n) {
    var bad = issuesFor(n.id).length > 0;
    var g = svg('g', {
      'class': 'pe-node pe-node--' + n.kind + (n.id === selectedId ? ' pe-node--selected' : '') + (bad ? ' pe-node--issue' : ''),
      transform: 'translate(' + n.x + ',' + n.y + ')', tabindex: '0', role: 'button', 'data-node': n.id
    });
    if (bad) g.setAttribute('aria-description', t('processUi.editor.hasIssues', 'has findings'));
    g.appendChild(svg('rect', { width: NODE_W, height: NODE_H, rx: 8, 'class': 'pe-node-box' }));
    var title = svg('text', { x: 12, y: 24, 'class': 'pe-node-title' });
    title.textContent = clip(nodeTitle(n), 24);
    g.appendChild(title);
    var sub = svg('text', { x: 12, y: 44, 'class': 'pe-node-sub' });
    sub.textContent = clip(nodeSubtitle(n), 28);
    g.appendChild(sub);
    if (bad) {
      var mark = svg('text', { x: NODE_W - 12, y: 20, 'class': 'pe-node-mark', 'text-anchor': 'end' });
      mark.setAttribute('aria-hidden', 'true');
      mark.textContent = '!';
      g.appendChild(mark);
    }
    if (n.kind !== 'TRIGGER') g.appendChild(svg('circle', { cx: 0, cy: NODE_H / 2, r: 5, 'class': 'pe-port pe-port--in' }));
    if (n.kind !== 'END' && editable) {
      var out = svg('circle', { cx: NODE_W, cy: NODE_H / 2, r: 7, 'class': 'pe-port pe-port--out', 'data-port': n.id });
      out.addEventListener('pointerdown', function (event) { startConnect(event, n); });
      g.appendChild(out);
    }
    g.addEventListener('pointerdown', function (event) { startDrag(event, n); });
    g.addEventListener('keydown', function (event) { nodeKey(event, n); });
    g.addEventListener('focus', function () { if (selectedId !== n.id) select(n.id); });
    return g;
  }

  function clip(text, max) { return text && text.length > max ? text.slice(0, max - 1) + '\u2026' : (text || ''); }

  var dragging = null;

  function startDrag(event, n) {
    if (event.target.getAttribute && event.target.getAttribute('data-port')) return;
    select(n.id);
    if (!editable) return;
    var p = pointOnCanvas(event);
    dragging = { node: n, dx: p.x - n.x, dy: p.y - n.y, moved: false };
    event.preventDefault();
  }

  function startConnect(event, n) {
    event.stopPropagation();
    event.preventDefault();
    connecting = { source: n, from: portOut(n), to: pointOnCanvas(event) };
  }

  document.addEventListener('pointermove', function (event) {
    if (dragging) {
      var p = pointOnCanvas(event);
      dragging.node.x = Math.round(p.x - dragging.dx);
      dragging.node.y = Math.round(p.y - dragging.dy);
      dragging.moved = true;
      renderCanvas();
    } else if (connecting) {
      connecting.to = pointOnCanvas(event);
      renderCanvas();
    } else if (panning) {
      view.x = panning.vx + (event.clientX - panning.x);
      view.y = panning.vy + (event.clientY - panning.y);
      applyView();
    }
  });

  document.addEventListener('pointerup', function (event) {
    if (dragging) {
      if (dragging.moved) touch(true);
      dragging = null;
    } else if (connecting) {
      var target = document.elementFromPoint(event.clientX, event.clientY);
      var group = target && target.closest ? target.closest('[data-node]') : null;
      var source = connecting.source;
      connecting = null;
      if (group) connect(source, nodeById(group.getAttribute('data-node')));
      renderCanvas();
    } else if (panning) {
      panning = null;
    }
  });

  var panning = null;

  $('peCanvas').addEventListener('pointerdown', function (event) {
    if (event.target === $('peCanvas') || event.target.id === 'peViewport') {
      panning = { x: event.clientX, y: event.clientY, vx: view.x, vy: view.y };
      select(null);
    }
  });

  $('peCanvas').addEventListener('wheel', function (event) {
    if (!event.ctrlKey && !event.metaKey) return;
    event.preventDefault();
    var box = $('peCanvas').getBoundingClientRect();
    zoom(event.deltaY < 0 ? 1.1 : 0.9, event.clientX - box.left, event.clientY - box.top);
  }, { passive: false });

  function nodeKey(event, n) {
    var step = event.shiftKey ? 40 : 10;
    var moves = { ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step] };
    if (editable && moves[event.key] && event.altKey) {
      n.x += moves[event.key][0];
      n.y += moves[event.key][1];
      touch(true);
      renderCanvas();
      refocus(n.id);
      event.preventDefault();
    } else if (editable && (event.key === 'Delete' || event.key === 'Backspace')) {
      removeNode(n);
      event.preventDefault();
    } else if (event.key === 'Enter') {
      select(n.id);
      var first = $('peProperties').querySelector('input,select,textarea,button');
      if (first) first.focus();
      event.preventDefault();
    }
  }

  function refocus(id) {
    var node = document.querySelector('[data-node="' + id + '"]');
    if (node) node.focus();
  }

  // ------------------------------------------------------------------ editing the graph

  function connect(from, to) {
    if (!editable || !from || !to || from.id === to.id || to.kind === 'TRIGGER') return;
    if (graph.edges.some(function (e) { return e.from === from.id && e.to === to.id; })) return;
    var branch = null;
    if (from.kind === 'CONDITION') {
      var used = outgoing(from.id).map(function (e) { return e.branch; });
      branch = used.indexOf('true') < 0 ? 'true' : 'false';
      if (used.indexOf(branch) >= 0) return;
    }
    graph.edges.push({ id: nextId('e', graph.edges), from: from.id, to: to.id, branch: branch });
    touch(true);
    renderAll();
    announce(t('processUi.editor.connected', 'Connected {0} to {1}', [nodeTitle(from), nodeTitle(to)]));
  }

  function selectEdge(edge) {
    if (!editable) return;
    GX.confirm({
      title: t('processUi.editor.removeEdgeTitle', 'Remove connection?'),
      message: t('processUi.editor.removeEdgeText', 'Remove the connection from "{0}" to "{1}"?',
        [nodeTitle(nodeById(edge.from)), nodeTitle(nodeById(edge.to))]),
      confirmLabel: t('processUi.editor.remove', 'Remove'), danger: true
    }).then(function (yes) {
      if (!yes) return;
      graph.edges = graph.edges.filter(function (e) { return e !== edge; });
      touch(true);
      renderAll();
    });
  }

  function defaultConfig(kind) {
    switch (kind) {
      case 'TRIGGER': return { event: meta.triggers[0].id, from: [], to: [] };
      case 'CONDITION': return { combinator: 'AND', rules: [defaultRule()] };
      case 'ACTION': return { action: 'SEND_EMAIL', mode: 'APPROVAL_REQUIRED', params: defaultParams('SEND_EMAIL') };
      case 'AI_DECISION': return { mode: 'APPROVAL_REQUIRED', instruction: '', contextSelection: ['ASSESSMENT'], allowedOutcomes: [] };
      default: return {};
    }
  }

  function defaultRule() {
    var field = meta.conditionFields[0];
    return { field: field.id, operator: 'EQ', value: defaultValue(field) };
  }

  function defaultValue(field) {
    if (field.kind === 'NUMBER') return 0;
    if (field.kind === 'ASSESSMENT_STATUS') return meta.assessmentStatuses[0].id;
    if (field.kind === 'TASK_STATUS') return meta.taskStatuses[0].id;
    if (field.kind === 'PROTECTION_LEVEL') return meta.protectionLevels[0].id;
    return '';
  }

  function defaultParams(action) {
    switch (action) {
      case 'SEND_EMAIL': return { recipients: [], subject: '', body: '' };
      case 'CREATE_TASK': return { title: '', description: '' };
      case 'CHANGE_ASSESSMENT_STATUS': return { targetStatus: meta.assessmentStatuses[0].id };
      default: return { task: 'trigger.task', targetStatus: meta.taskStatuses[0].id };
    }
  }

  function addNode(kind) {
    if (!editable) return;
    if (graph.nodes.length >= meta.limits.maxNodes) { GX.toast(t('processUi.editor.tooManyNodes', 'The process has too many steps.'), 'warning'); return; }
    if (kind === 'TRIGGER' && graph.nodes.some(function (n) { return n.kind === 'TRIGGER'; })) {
      GX.toast(t('processUi.editor.oneTrigger', 'A process has one trigger.'), 'warning');
      return;
    }
    var box = $('peCanvas').getBoundingClientRect();
    var maxX = graph.nodes.length ? Math.max.apply(null, graph.nodes.map(function (n) { return n.x; })) + NODE_W + 50 : 40;
    var node = {
      id: nextId('n', graph.nodes), kind: kind, label: labelOf(meta.nodeKinds, kind),
      x: graph.nodes.length ? maxX : 40, y: graph.nodes.length ? 40 + (graph.nodes.length % 3) * 20 : Math.max(40, box.height / 3 / view.scale),
      config: defaultConfig(kind)
    };
    graph.nodes.push(node);
    touch(true);
    selectedId = node.id;
    renderAll();
    announce(t('processUi.editor.added', 'Added {0}', [node.label]));
  }

  function removeNode(n) {
    GX.confirm({
      title: t('processUi.editor.removeNodeTitle', 'Remove step?'),
      message: t('processUi.editor.removeNodeText', 'Remove the step "{0}" and its connections?', [nodeTitle(n)]),
      confirmLabel: t('processUi.editor.remove', 'Remove'), danger: true
    }).then(function (yes) {
      if (!yes) return;
      graph.nodes = graph.nodes.filter(function (x) { return x !== n; });
      graph.edges = graph.edges.filter(function (e) { return e.from !== n.id && e.to !== n.id; });
      selectedId = null;
      touch(true);
      renderAll();
      announce(t('processUi.editor.removed', 'Step removed'));
    });
  }

  function autoLayout(quiet) {
    var layer = {};
    var queue = graph.nodes.filter(function (n) { return n.kind === 'TRIGGER'; }).map(function (n) { layer[n.id] = 0; return n.id; });
    if (!queue.length && graph.nodes.length) { layer[graph.nodes[0].id] = 0; queue.push(graph.nodes[0].id); }
    while (queue.length) {
      var id = queue.shift();
      outgoing(id).forEach(function (e) {
        if (layer[e.to] == null || layer[e.to] < layer[id] + 1) {
          if (layer[id] + 1 <= 40) { layer[e.to] = layer[id] + 1; queue.push(e.to); }
        }
      });
    }
    var rows = {};
    graph.nodes.forEach(function (n) {
      var l = layer[n.id] == null ? 0 : layer[n.id];
      rows[l] = (rows[l] || 0);
      n.x = 40 + l * (NODE_W + 60);
      n.y = 40 + rows[l] * (NODE_H + 40);
      rows[l]++;
    });
    if (!quiet) { touch(true); renderAll(); fit(); }
  }

  // ------------------------------------------------------------------ selection and outline

  // Only toggles a class on the canvas, so a focused node keeps the keyboard focus.
  function select(id) {
    selectedId = id;
    Array.prototype.forEach.call(document.querySelectorAll('.pe-node'), function (g) {
      g.classList.toggle('pe-node--selected', g.getAttribute('data-node') === id);
    });
    renderProperties();
    renderOutline();
  }

  function renderOutline() {
    var list = $('peOutline');
    list.textContent = '';
    graph.nodes.forEach(function (n) {
      var li = el('li', 'pe-outline-item' + (n.id === selectedId ? ' is-selected' : ''));
      var head = el('button', 'gx-btn gx-btn--ghost gx-btn--sm pe-outline-head', nodeTitle(n) + ' \u2013 ' + nodeSubtitle(n));
      head.type = 'button';
      head.setAttribute('aria-pressed', n.id === selectedId ? 'true' : 'false');
      head.addEventListener('click', function () { select(n.id); });
      li.appendChild(head);
      if (issuesFor(n.id).length) li.appendChild(el('span', 'gx-badge gx-badge--danger', t('processUi.editor.hasIssues', 'has findings')));
      if (n.kind !== 'END') {
        if (n.kind === 'CONDITION') {
          ['true', 'false'].forEach(function (branch) { li.appendChild(nextSelect(n, branch)); });
        } else {
          var outs = outgoing(n.id);
          outs.forEach(function (e) { li.appendChild(nextSelect(n, null, e)); });
          if (!outs.length || (n.kind !== 'AI_DECISION' && outs.length)) li.appendChild(nextSelect(n, null, null));
        }
      }
      list.appendChild(li);
    });
  }

  function nextSelect(n, branch, edge) {
    var row = el('div', 'pe-next');
    var id = 'peNext_' + n.id + '_' + (branch || (edge ? edge.id : 'new'));
    var label = el('label', 'pe-next-label', branch
      ? t('processUi.editor.nextBranch', 'If {0}, next step', [t('processUi.branch.' + branch, branch)])
      : (edge ? t('processUi.editor.nextStep', 'Next step') : t('processUi.editor.addNext', 'Add next step')));
    label.setAttribute('for', id);
    var select = document.createElement('select');
    select.id = id;
    select.className = 'gx-select';
    select.disabled = !editable;
    select.appendChild(option('', t('processUi.editor.noNext', '\u2014 none \u2014')));
    var current = branch ? outgoing(n.id).filter(function (e) { return e.branch === branch; })[0] : edge;
    graph.nodes.forEach(function (target) {
      if (target.id === n.id || target.kind === 'TRIGGER') return;
      select.appendChild(option(target.id, nodeTitle(target)));
    });
    select.value = current ? current.to : '';
    select.addEventListener('change', function () {
      if (current) graph.edges = graph.edges.filter(function (e) { return e !== current; });
      if (select.value) {
        graph.edges.push({ id: nextId('e', graph.edges), from: n.id, to: select.value, branch: branch });
      }
      touch(true);
      renderCanvas();
      renderOutline();
    });
    row.appendChild(label);
    row.appendChild(select);
    return row;
  }

  // ------------------------------------------------------------------ properties panel

  function field(labelText, control, hint) {
    var wrap = el('div', 'gx-field');
    var id = control.id || ('pe_f' + (counter++));
    control.id = id;
    var label = el('label', 'gx-label', labelText);
    label.setAttribute('for', id);
    wrap.appendChild(label);
    wrap.appendChild(control);
    if (hint) wrap.appendChild(el('p', 'gx-hint', hint));
    return wrap;
  }

  function textInput(value, onInput, opts) {
    var input = document.createElement('input');
    input.type = (opts && opts.type) || 'text';
    input.className = 'gx-input';
    if (opts && opts.max) input.maxLength = opts.max;
    input.value = value == null ? '' : value;
    input.addEventListener('input', function () { onInput(input.value); });
    return input;
  }

  function selectInput(options, value, onChange) {
    var select = document.createElement('select');
    select.className = 'gx-select';
    options.forEach(function (o) { select.appendChild(option(o.id, o.label)); });
    select.value = value == null ? '' : value;
    select.addEventListener('change', function () { onChange(select.value); });
    return select;
  }

  function checkList(options, selected, onChange, legend) {
    var set = el('fieldset', 'pe-checks');
    set.appendChild(el('legend', 'gx-label', legend));
    options.forEach(function (o) {
      var label = el('label', 'gx-check-row');
      var box = document.createElement('input');
      box.type = 'checkbox';
      box.checked = selected.indexOf(o.id) >= 0;
      box.addEventListener('change', function () {
        var next = options.map(function (x) { return x.id; }).filter(function (id) {
          return id === o.id ? box.checked : selected.indexOf(id) >= 0;
        });
        selected = next;
        onChange(next);
      });
      label.appendChild(box);
      label.appendChild(el('span', null, o.label));
      set.appendChild(label);
    });
    return set;
  }

  var entityCache = {};
  var refLabels = {};

  function loadEntities(type, q) {
    var key = type + '|' + (q || '');
    if (entityCache[key]) return Promise.resolve(entityCache[key]);
    return api('/api/process-lookups/entities?type=' + encodeURIComponent(type) + '&limit=50' + (q ? '&q=' + encodeURIComponent(q) : ''))
      .then(function (list) {
        list.forEach(function (o) { refLabels[o.ref] = o.label; });
        entityCache[key] = list;
        return list;
      }).catch(function () { return []; });
  }

  /** Picks an entity: a fixed one, or a value taken from the triggering event (context path). */
  function refPicker(opts) {
    var wrap = el('div', 'pe-ref');
    var search = document.createElement('input');
    search.type = 'search';
    search.className = 'gx-input';
    search.placeholder = t('processUi.editor.searchPlaceholder', 'Search...');
    search.setAttribute('aria-label', t('processUi.editor.search', 'Search'));
    var select = document.createElement('select');
    select.className = 'gx-select';
    select.setAttribute('aria-label', opts.label);
    var literals = [];

    function build() {
      select.textContent = '';
      if (opts.optional) select.appendChild(option('', t('processUi.editor.none', '\u2014 none \u2014')));
      else if (!opts.value) select.appendChild(option('', t('processUi.editor.choose', '\u2014 choose \u2014')));
      var paths = opts.fixedOnly ? [] : meta.contextPaths.filter(function (p) {
        return (p.entityType && opts.types.indexOf(p.entityType) >= 0) || (opts.email && p.email);
      });
      if (paths.length) {
        var group = document.createElement('optgroup');
        group.label = t('processUi.editor.fromEvent', 'From the event');
        paths.forEach(function (p) { group.appendChild(option(p.path, p.label)); });
        select.appendChild(group);
      }
      var shown = literals.slice();
      var isLiteral = opts.value && !paths.some(function (p) { return p.path === opts.value; });
      if (isLiteral && !shown.some(function (l) { return l.ref === opts.value; })) {
        shown.unshift({ ref: opts.value, label: refLabels[opts.value] || (opts.fixedOnly ? '#' + opts.value.split(':')[1] : opts.value) });
      }
      if (shown.length) {
        var fixed = document.createElement('optgroup');
        fixed.label = t('processUi.editor.fixed', 'Fixed');
        shown.forEach(function (l) { fixed.appendChild(option(l.ref, l.label)); });
        select.appendChild(fixed);
      }
      select.value = opts.value || '';
    }

    function fetchLiterals(q) {
      return Promise.all(opts.types.map(function (type) { return loadEntities(type, q); })).then(function (lists) {
        literals = [].concat.apply([], lists);
        build();
      });
    }

    var timer = null;
    search.addEventListener('input', function () {
      clearTimeout(timer);
      timer = setTimeout(function () { fetchLiterals(search.value.trim()); }, 250);
    });
    select.addEventListener('change', function () { opts.value = select.value; opts.onChange(select.value); });
    build();
    fetchLiterals('');
    wrap.appendChild(search);
    wrap.appendChild(select);
    return wrap;
  }

  function templateField(labelText, value, max, multiline, onChange) {
    var wrap = el('div', 'gx-field');
    var control = multiline ? document.createElement('textarea') : document.createElement('input');
    if (multiline) { control.className = 'gx-textarea'; control.rows = 6; } else { control.type = 'text'; control.className = 'gx-input'; }
    control.maxLength = max;
    control.value = value || '';
    control.id = 'pe_t' + (counter++);
    control.addEventListener('input', function () { onChange(control.value); });
    var label = el('label', 'gx-label', labelText);
    label.setAttribute('for', control.id);
    var insert = document.createElement('select');
    insert.className = 'gx-select pe-placeholder';
    insert.setAttribute('aria-label', t('processUi.editor.insertPlaceholder', 'Insert placeholder'));
    insert.appendChild(option('', t('processUi.editor.insertPlaceholder', 'Insert placeholder')));
    meta.placeholders.forEach(function (p) { insert.appendChild(option(p, '{' + p + '}')); });
    insert.addEventListener('change', function () {
      if (!insert.value) return;
      var token = '{' + insert.value + '}';
      var start = control.selectionStart == null ? control.value.length : control.selectionStart;
      var end = control.selectionEnd == null ? start : control.selectionEnd;
      control.value = control.value.slice(0, start) + token + control.value.slice(end);
      control.setSelectionRange(start + token.length, start + token.length);
      insert.value = '';
      onChange(control.value);
      control.focus();
    });
    wrap.appendChild(label);
    wrap.appendChild(control);
    wrap.appendChild(insert);
    return wrap;
  }

  function statusOptions(type) { return type === 'ASSESSMENT' ? meta.assessmentStatuses : meta.taskStatuses; }

  function renderProperties() {
    var host = $('peProperties');
    host.textContent = '';
    var n = nodeById(selectedId);
    if (!n) { host.appendChild(el('p', 'gx-hint', t('processUi.editor.noSelection', 'Select a step to edit its properties.'))); return; }
    var form = el('fieldset', 'pe-form');
    form.disabled = !editable;
    form.appendChild(el('legend', 'gx-sr-only', nodeTitle(n)));
    form.appendChild(field(t('processUi.editor.stepName', 'Step name'), textInput(n.label, function (v) { n.label = v; touch(); renderCanvas(); renderOutline(); }, { max: 100 })));
    var c = n.config;
    switch (n.kind) {
      case 'TRIGGER': triggerProps(form, n, c); break;
      case 'CONDITION': conditionProps(form, n, c); break;
      case 'ACTION': actionProps(form, n, c); break;
      case 'AI_DECISION': aiProps(form, n, c); break;
      case 'APPROVAL': approverField(form, c, t('processUi.editor.approver', 'Approver'), false); break;
      default: form.appendChild(el('p', 'gx-hint', t('processUi.editor.endHelp', 'The run finishes here.')));
    }
    var fs = issuesFor(n.id);
    if (fs.length) {
      var box = el('div', 'gx-alert gx-alert--danger');
      box.setAttribute('role', 'alert');
      fs.forEach(function (i) { box.appendChild(el('p', null, i.message)); });
      form.appendChild(box);
    }
    if (editable) {
      var del = el('button', 'gx-btn gx-btn--danger-ghost', t('processUi.editor.removeStep', 'Remove step'));
      del.type = 'button';
      del.addEventListener('click', function () { removeNode(n); });
      form.appendChild(del);
    }
    host.appendChild(form);
  }

  function triggerOptions(current) {
    if (!current || meta.triggers.some(function (x) { return x.id === current; })) return meta.triggers;
    return [{ id: current, label: t('processUi.editor.triggerUnsupported', 'Trigger no longer supported') }].concat(meta.triggers);
  }

  function triggerProps(form, n, c) {
    var eventSelect = selectInput(triggerOptions(c.event), c.event, function (v) {
      c.event = v; c.from = []; c.to = [];
      touch(true); renderCanvas(); renderOutline(); renderProperties();
      var again = $('peTriggerEvent');
      if (again) again.focus();
    });
    eventSelect.id = 'peTriggerEvent';
    form.appendChild(field(t('processUi.editor.event', 'Event'), eventSelect));
    var trigger = meta.triggers.filter(function (x) { return x.id === c.event; })[0];
    if (trigger && (trigger.statusType === 'ASSESSMENT' || trigger.statusType === 'TASK')) {
      var options = statusOptions(trigger.statusType);
      form.appendChild(el('p', 'gx-hint', t('processUi.editor.statusHint', 'Leave both lists empty to react to every status change.')));
      form.appendChild(checkList(options, c.from || [], function (v) { c.from = v; touch(true); }, t('processUi.editor.fromStatus', 'From status')));
      form.appendChild(checkList(options, c.to || [], function (v) { c.to = v; touch(true); }, t('processUi.editor.toStatus', 'To status')));
    }
  }

  function conditionProps(form, n, c) {
    form.appendChild(field(t('processUi.editor.combinator', 'All rules must match'), selectInput([
      { id: 'AND', label: t('processUi.editor.and', 'All rules (AND)') }, { id: 'OR', label: t('processUi.editor.or', 'Any rule (OR)') }
    ], c.combinator || 'AND', function (v) { c.combinator = v; touch(true); })));
    c.rules = c.rules || [];
    c.rules.forEach(function (rule, index) {
      var box = el('fieldset', 'pe-rule');
      box.appendChild(el('legend', 'gx-label', t('processUi.editor.rule', 'Rule {0}', [index + 1])));
      var fieldDef = meta.conditionFields.filter(function (f) { return f.id === rule.field; })[0] || meta.conditionFields[0];
      box.appendChild(field(t('processUi.editor.ruleField', 'Field'), selectInput(meta.conditionFields, rule.field, function (v) {
        rule.field = v;
        var def = meta.conditionFields.filter(function (f) { return f.id === v; })[0];
        rule.operator = def.operators[0]; rule.value = defaultValue(def);
        touch(true); renderProperties();
      })));
      var ops = meta.conditionOperators.filter(function (o) { return fieldDef.operators.indexOf(o.id) >= 0; });
      box.appendChild(field(t('processUi.editor.ruleOperator', 'Operator'), selectInput(ops, rule.operator, function (v) {
        var wasList = rule.operator === 'IN' || rule.operator === 'NOT_IN';
        rule.operator = v;
        var isList = v === 'IN' || v === 'NOT_IN';
        if (isList && !wasList) rule.value = rule.value === '' || rule.value == null ? [] : [rule.value];
        if (!isList && wasList) rule.value = (rule.value && rule.value[0]) || defaultValue(fieldDef);
        touch(true); renderProperties();
      })));
      box.appendChild(ruleValue(rule, fieldDef));
      if (c.rules.length > 1) {
        var del = el('button', 'gx-btn gx-btn--ghost gx-btn--sm', t('processUi.editor.removeRule', 'Remove rule'));
        del.type = 'button';
        del.addEventListener('click', function () { c.rules.splice(index, 1); touch(true); renderProperties(); });
        box.appendChild(del);
      }
      form.appendChild(box);
    });
    if (c.rules.length < 20) {
      var add = el('button', 'gx-btn gx-btn--secondary gx-btn--sm', t('processUi.editor.addRule', 'Add rule'));
      add.type = 'button';
      add.addEventListener('click', function () { c.rules.push(defaultRule()); touch(true); renderProperties(); });
      form.appendChild(add);
    }
    form.appendChild(el('p', 'gx-hint', t('processUi.editor.branchHint', 'Connect the true and the false branch to the next steps.')));
  }

  var ENTITY_FIELD_TYPE = { 'assessment.catalog': 'SECURITY_CATALOG', 'assessment.orgUnit': 'ORG_UNIT' };

  function ruleValue(rule, fieldDef) {
    var isList = rule.operator === 'IN' || rule.operator === 'NOT_IN';
    var label = t('processUi.editor.ruleValue', 'Value');
    if (fieldDef.kind === 'NUMBER') {
      var input = textInput(rule.value, function (v) { rule.value = v === '' ? '' : Number(v); touch(); }, { type: 'number' });
      input.step = 'any';
      return field(label, input);
    }
    var options = fieldDef.kind === 'ASSESSMENT_STATUS' ? meta.assessmentStatuses
      : fieldDef.kind === 'TASK_STATUS' ? meta.taskStatuses
      : fieldDef.kind === 'PROTECTION_LEVEL' ? meta.protectionLevels : null;
    if (options) {
      if (isList) return checkList(options, Array.isArray(rule.value) ? rule.value : [], function (v) { rule.value = v; touch(true); }, label);
      return field(label, selectInput(options, rule.value, function (v) { rule.value = v; touch(true); }));
    }
    var type = ENTITY_FIELD_TYPE[fieldDef.id] || 'SECURITY_CATALOG';
    if (isList) {
      var values = Array.isArray(rule.value) ? rule.value : [];
      var wrap = el('div', 'gx-field');
      wrap.appendChild(el('span', 'gx-label', label));
      values.forEach(function (v, i) {
        var row = el('div', 'pe-ref-row');
        row.appendChild(refPicker({ types: [type], value: v, label: label, onChange: function (x) { values[i] = x; rule.value = values; touch(true); } }));
        var del = el('button', 'gx-btn gx-btn--ghost gx-btn--sm', t('processUi.editor.remove', 'Remove'));
        del.type = 'button';
        del.addEventListener('click', function () { values.splice(i, 1); rule.value = values; touch(true); renderProperties(); });
        row.appendChild(del);
        wrap.appendChild(row);
      });
      var add = el('button', 'gx-btn gx-btn--secondary gx-btn--sm', t('processUi.editor.addValue', 'Add value'));
      add.type = 'button';
      add.addEventListener('click', function () { values.push(''); rule.value = values; renderProperties(); });
      wrap.appendChild(add);
      return wrap;
    }
    var single = el('div', 'gx-field');
    single.appendChild(el('span', 'gx-label', label));
    single.appendChild(refPicker({ types: [type], value: rule.value, label: label, onChange: function (x) { rule.value = x; touch(true); } }));
    return single;
  }

  function modeFields(form, n, c) {
    form.appendChild(field(t('processUi.editor.mode', 'Execution'), selectInput(meta.executionModes, c.mode || 'APPROVAL_REQUIRED', function (v) {
      c.mode = v; touch(true); renderProperties();
    })));
    if (c.mode === 'AUTOMATIC') {
      var warn = el('div', 'gx-alert gx-alert--warning', n.kind === 'AI_DECISION'
        ? t('processUi.editor.warnAutoAi', 'Without approval the result of the AI is carried out immediately. AI can be wrong; use this only for harmless actions.')
        : t('processUi.editor.warnAuto', 'This step runs without anyone approving it.'));
      warn.setAttribute('role', 'status');
      form.appendChild(warn);
    } else {
      approverField(form, c, t('processUi.editor.approverOptional', 'Approver (default: owner of the process)'), true);
    }
  }

  function approverField(form, c, label, optional) {
    var wrap = el('div', 'gx-field');
    wrap.appendChild(el('span', 'gx-label', label));
    wrap.appendChild(refPicker({
      types: ['USER', 'ROLE'], value: c.approver || '', optional: optional, label: label,
      onChange: function (v) { if (v) c.approver = v; else delete c.approver; touch(true); }
    }));
    form.appendChild(wrap);
  }

  function actionProps(form, n, c) {
    modeFields(form, n, c);
    form.appendChild(field(t('processUi.editor.action', 'Action'), selectInput(meta.actions, c.action, function (v) {
      c.action = v; c.params = defaultParams(v); touch(true); renderCanvas(); renderOutline(); renderProperties();
    })));
    c.params = c.params || defaultParams(c.action);
    paramsFields(form, c.action, c.params, c.mode);
  }

  function paramsFields(form, action, params, mode) {
    switch (action) {
      case 'SEND_EMAIL': emailParams(form, params); break;
      case 'CREATE_TASK': taskParams(form, params); break;
      case 'CHANGE_ASSESSMENT_STATUS': {
        form.appendChild(field(t('processUi.editor.targetStatus', 'New status'), selectInput(meta.assessmentStatuses, params.targetStatus, function (v) {
          params.targetStatus = v; touch(true); renderProperties();
        })));
        if (params.targetStatus === 'CLOSED' && mode !== 'APPROVAL_REQUIRED') {
          form.appendChild(el('div', 'gx-alert gx-alert--warning', t('processUi.editor.closedNeedsApproval', 'Closing an assessment needs an approval.')));
        }
        optionalRef(form, params, 'assessment', ['ASSESSMENT'], t('processUi.editor.targetAssessment', 'Assessment (default: the one of the event)'));
        break;
      }
      default: {
        form.appendChild(field(t('processUi.editor.targetStatus', 'New status'), selectInput(meta.taskStatuses, params.targetStatus, function (v) {
          params.targetStatus = v; touch(true);
        })));
        var wrap = el('div', 'gx-field');
        wrap.appendChild(el('span', 'gx-label', t('processUi.editor.task', 'Task')));
        wrap.appendChild(refPicker({ types: ['GOVERNANCE_TASK'], value: params.task, label: t('processUi.editor.task', 'Task'), onChange: function (v) { params.task = v; touch(true); } }));
        form.appendChild(wrap);
      }
    }
  }

  function optionalRef(form, params, key, types, label) {
    var wrap = el('div', 'gx-field');
    wrap.appendChild(el('span', 'gx-label', label));
    wrap.appendChild(refPicker({
      types: types, value: params[key] || '', optional: true, label: label,
      onChange: function (v) { if (v) params[key] = v; else delete params[key]; touch(true); }
    }));
    form.appendChild(wrap);
  }

  function emailParams(form, params) {
    params.recipients = params.recipients || [];
    var wrap = el('fieldset', 'pe-rule');
    wrap.appendChild(el('legend', 'gx-label', t('processUi.editor.recipients', 'Recipients')));
    params.recipients.forEach(function (r, i) {
      var row = el('div', 'pe-ref-row');
      row.appendChild(refPicker({
        types: ['USER', 'ROLE'], email: true, value: r, label: t('processUi.editor.recipient', 'Recipient {0}', [i + 1]),
        onChange: function (v) { params.recipients[i] = v; touch(true); }
      }));
      var del = el('button', 'gx-btn gx-btn--ghost gx-btn--sm', t('processUi.editor.remove', 'Remove'));
      del.type = 'button';
      del.setAttribute('aria-label', t('processUi.editor.removeRecipient', 'Remove recipient {0}', [i + 1]));
      del.addEventListener('click', function () { params.recipients.splice(i, 1); touch(true); renderProperties(); });
      row.appendChild(del);
      wrap.appendChild(row);
    });
    if (params.recipients.length < meta.limits.maxRecipients) {
      var add = el('button', 'gx-btn gx-btn--secondary gx-btn--sm', t('processUi.editor.addRecipient', 'Add recipient'));
      add.type = 'button';
      add.addEventListener('click', function () { params.recipients.push(''); renderProperties(); });
      wrap.appendChild(add);
    }
    form.appendChild(wrap);
    form.appendChild(templateField(t('processUi.editor.subject', 'Subject'), params.subject, 200, false, function (v) { params.subject = v; delete params.subjectKey; touch(); }));
    form.appendChild(templateField(t('processUi.editor.body', 'Message'), params.body, 10000, true, function (v) { params.body = v; delete params.bodyKey; touch(); }));
  }

  function taskParams(form, params) {
    form.appendChild(templateField(t('processUi.editor.taskTitle', 'Title'), params.title, 255, false, function (v) { params.title = v; delete params.titleKey; touch(); }));
    form.appendChild(templateField(t('processUi.editor.taskDescription', 'Description'), params.description, 5000, true, function (v) { if (v) params.description = v; else delete params.description; delete params.descriptionKey; touch(); }));
    optionalRef(form, params, 'assignee', ['USER'], t('processUi.editor.assignee', 'Assignee'));
    optionalRef(form, params, 'createdBy', ['USER'], t('processUi.editor.createdBy', 'Creator of the task (default: the process owner)'));
    optionalRef(form, params, 'catalog', ['SECURITY_CATALOG'], t('processUi.editor.catalog', 'Security catalog'));
    optionalRef(form, params, 'control', ['SECURITY_CONTROL'], t('processUi.editor.control', 'Security control'));
    optionalRef(form, params, 'domain', ['SECURITY_CONTROL_DOMAIN'], t('processUi.editor.domain', 'Control domain'));
    optionalRef(form, params, 'assessment', ['ASSESSMENT'], t('processUi.editor.assessment', 'Assessment'));
    optionalRef(form, params, 'project', ['GOVERNANCE_PROJECT'], t('processUi.editor.project', 'Project'));
    var due = textInput(params.dueInDays, function (v) { if (v === '') delete params.dueInDays; else params.dueInDays = Math.round(Number(v)); touch(); }, { type: 'number' });
    due.min = 0; due.max = 365;
    form.appendChild(field(t('processUi.editor.dueInDays', 'Due in days'), due));
  }

  function aiProps(form, n, c) {
    modeFields(form, n, c);
    form.appendChild(el('div', 'gx-alert gx-alert--info', t('processUi.editor.aiNotice', 'The selected data is sent to the AI provider. The AI can only choose one of the outcomes below and write the free text of an e-mail or task; it cannot change recipients, targets or links.')));
    var instruction = document.createElement('textarea');
    instruction.className = 'gx-textarea';
    instruction.rows = 6;
    instruction.maxLength = 4000;
    instruction.value = c.instruction || '';
    instruction.addEventListener('input', function () { c.instruction = instruction.value; touch(); });
    form.appendChild(field(t('processUi.editor.instruction', 'Instruction for the AI'), instruction));
    form.appendChild(checkList(meta.aiContextParts, c.contextSelection || [], function (v) { c.contextSelection = v; touch(true); }, t('processUi.editor.aiContext', 'Data sent to the AI')));
    c.allowedOutcomes = c.allowedOutcomes || [];
    c.allowedOutcomes.forEach(function (outcome, index) {
      var box = el('fieldset', 'pe-rule');
      box.appendChild(el('legend', 'gx-label', t('processUi.editor.outcome', 'Outcome {0}', [index + 1])));
      box.appendChild(field(t('processUi.editor.action', 'Action'), selectInput(meta.actions, outcome.action, function (v) {
        outcome.action = v; outcome.params = defaultParams(v); touch(true); renderProperties();
      })));
      outcome.params = outcome.params || defaultParams(outcome.action);
      paramsFields(box, outcome.action, outcome.params, c.mode);
      var del = el('button', 'gx-btn gx-btn--ghost gx-btn--sm', t('processUi.editor.removeOutcome', 'Remove outcome'));
      del.type = 'button';
      del.addEventListener('click', function () { c.allowedOutcomes.splice(index, 1); touch(true); renderProperties(); });
      box.appendChild(del);
      form.appendChild(box);
    });
    if (c.allowedOutcomes.length < 20) {
      var add = el('button', 'gx-btn gx-btn--secondary gx-btn--sm', t('processUi.editor.addOutcome', 'Add outcome'));
      add.type = 'button';
      add.addEventListener('click', function () {
        c.allowedOutcomes.push({ action: 'CREATE_TASK', params: defaultParams('CREATE_TASK') });
        touch(true); renderProperties();
      });
      form.appendChild(add);
    }
  }

  // ------------------------------------------------------------------ findings and versions

  function renderFindings() {
    var list = $('peFindings');
    list.textContent = '';
    if (!issues.length) {
      list.appendChild(el('li', 'gx-hint', t('processUi.editor.noFindings', 'No findings.')));
      return;
    }
    issues.forEach(function (i) {
      var li = el('li');
      if (i.nodeId && nodeById(i.nodeId)) {
        var btn = el('button', 'gx-btn gx-btn--ghost gx-btn--sm pe-finding', nodeTitle(nodeById(i.nodeId)) + ': ' + i.message);
        btn.type = 'button';
        btn.addEventListener('click', function () { select(i.nodeId); refocus(i.nodeId); });
        li.appendChild(btn);
      } else {
        li.appendChild(el('span', 'pe-finding', i.message));
      }
      list.appendChild(li);
    });
  }

  function renderVersions() {
    var list = $('peVersions');
    list.textContent = '';
    ((definition && definition.versions) || []).forEach(function (v) {
      var text = t('processUi.editor.versionNo', 'Version {0}', [v.versionNumber]) + ' \u2013 ' + t('processUi.state.' + v.state, v.state);
      if (v.activatedAt) text += ' \u2013 ' + new Date(v.activatedAt).toLocaleString() + (v.activatedBy ? ' (' + v.activatedBy + ')' : '');
      list.appendChild(el('li', null, text));
    });
  }

  function renderAll() {
    renderCanvas();
    renderOutline();
    renderProperties();
    renderFindings();
    applyView();
    updateButtons();
  }

  // ------------------------------------------------------------------ server actions

  function setIssues(list) {
    issues = list || [];
    renderCanvas();
    renderOutline();
    renderProperties();
    renderFindings();
  }

  function save() {
    pushSnapshot();
    return api(base + '/graph', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(graph) })
      .then(function (detail) {
        definition = detail;
        working = detail.working;
        dirty = false;
        setIssues(detail.issues);
        renderVersions();
        updateButtons();
        GX.toast(t('processUi.editor.saved', 'Saved'), 'success');
        announce(t('processUi.editor.saved', 'Saved'));
        return true;
      }).catch(function (error) {
        if (error.body && error.body.issues) setIssues(error.body.issues);
        GX.toast(error.message, 'danger');
        return false;
      });
  }

  function validateRemote(quiet) {
    var run = dirty && editable ? save() : Promise.resolve(true);
    return run.then(function (ok) {
      if (!ok) return;
      return api(base + '/validate', { method: 'POST' }).then(function (result) {
        setIssues(result.issues);
        if (!quiet) {
          var text = result.valid ? t('processUi.editor.valid', 'The process is valid.') : t('processUi.editor.invalid', '{0} findings', [result.issues.length]);
          GX.toast(text, result.valid ? 'success' : 'warning');
          announce(text);
        }
      });
    }).catch(function (error) { GX.toast(error.message, 'danger'); });
  }

  function activate() {
    var run = dirty ? save() : Promise.resolve(true);
    run.then(function (ok) {
      if (!ok) return;
      return api(base + '/validate', { method: 'POST' }).then(function (result) {
        setIssues(result.issues);
        if (!result.valid) { GX.toast(t('processUi.editor.fixFirst', 'Fix the findings before activating.'), 'warning'); return; }
        return GX.confirm({
          title: t('processUi.editor.activateTitle', 'Activate process?'),
          message: t('processUi.editor.activateText', 'From now on, the process reacts to matching events. Steps set to automatic run without approval.'),
          confirmLabel: t('processUi.editor.activate', 'Activate')
        }).then(function (yes) {
          if (!yes) return;
          return api(base + '/activate', { method: 'POST' }).then(function (detail) {
            readDefinition(detail);
            renderAll();
            GX.toast(t('processUi.editor.activated', 'Process activated'), 'success');
          });
        });
      });
    }).catch(function (error) {
      if (error.body && error.body.issues) setIssues(error.body.issues);
      GX.toast(error.message, 'danger');
    });
  }

  function deactivate() {
    GX.confirm({
      title: t('processUi.editor.deactivateTitle', 'Deactivate process?'),
      message: t('processUi.editor.deactivateText', 'The process stops reacting to events. Runs in progress are not affected.'),
      confirmLabel: t('processUi.editor.deactivate', 'Deactivate'), danger: true
    }).then(function (yes) {
      if (!yes) return;
      api(base + '/deactivate', { method: 'POST' }).then(function (detail) {
        readDefinition(detail);
        renderAll();
        GX.toast(t('processUi.editor.deactivated', 'Process deactivated'), 'success');
      }).catch(function (error) { GX.toast(error.message, 'danger'); });
    });
  }

  function newDraft() {
    api(base + '/draft', { method: 'POST' }).then(function (detail) {
      readDefinition(detail);
      renderAll();
      fit();
      GX.toast(t('processUi.editor.draftStarted', 'New draft started'), 'success');
    }).catch(function (error) { GX.toast(error.message, 'danger'); });
  }

  // ------------------------------------------------------------------ simulation

  function simulate() {
    $('peSimResult').textContent = '';
    $('peSimError').hidden = true;
    $('peSimDialog').showModal();
    loadSimEntities();
  }

  function loadSimEntities() {
    var type = $('peSimType').value;
    var select = $('peSimEntity');
    loadEntities(type, $('peSimSearch').value.trim()).then(function (list) {
      select.textContent = '';
      list.forEach(function (o) { select.appendChild(option(o.ref.split(':')[1], o.label)); });
    });
  }

  $('peSimType').addEventListener('change', loadSimEntities);
  var simTimer = null;
  $('peSimSearch').addEventListener('input', function () { clearTimeout(simTimer); simTimer = setTimeout(loadSimEntities, 250); });

  $('peSimForm').addEventListener('submit', function (event) {
    event.preventDefault();
    var id = $('peSimEntity').value;
    if (!id) return;
    var body = { entityType: $('peSimType').value === 'ASSESSMENT' ? 'ASSESSMENT' : 'GOVERNANCE_TASK', entityId: Number(id), callAi: $('peSimAi').checked };
    var run = dirty && editable ? save() : Promise.resolve(true);
    run.then(function (ok) {
      if (!ok) return;
      $('peSimRun').disabled = true;
      $('peSimError').hidden = true;
      return api(base + '/dry-run', {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
      }).then(showSimulation);
    }).catch(function (error) {
      $('peSimError').textContent = error.message;
      $('peSimError').hidden = false;
    }).then(function () {
      $('peSimRun').disabled = false;
    });
  });

  function showSimulation(report) {
    var host = $('peSimResult');
    host.textContent = '';
    host.appendChild(el('h3', 'gx-card__title', t('processUi.sim.result', 'Result: {0}', [t('processUi.runStatus.' + report.result, report.result)])));
    if (report.error) host.appendChild(el('p', 'gx-alert gx-alert--danger', report.error));
    var list = el('ol', 'pe-sim-steps');
    report.steps.forEach(function (step) {
      var li = el('li');
      var node = nodeById(step.nodeId);
      li.appendChild(el('strong', null, (node ? nodeTitle(node) : step.nodeId) + ' \u2013 ' + t('processUi.runStatus.' + step.status, step.status)));
      if (step.description) li.appendChild(el('p', 'pe-pre', step.description));
      if (step.rationale) li.appendChild(el('p', 'pe-pre', t('processUi.sim.rationale', 'AI: {0}', [step.rationale])));
      if (step.error) li.appendChild(el('p', 'gx-alert gx-alert--danger', step.error));
      list.appendChild(li);
    });
    host.appendChild(list);
  }

  // ------------------------------------------------------------------ wiring

  Array.prototype.forEach.call(document.querySelectorAll('[data-add]'), function (b) {
    b.addEventListener('click', function () { addNode(b.getAttribute('data-add')); });
  });
  $('peUndo').addEventListener('click', undo);
  $('peRedo').addEventListener('click', redo);
  $('peSave').addEventListener('click', save);
  $('peValidate').addEventListener('click', function () { validateRemote(false); });
  $('peSimulate').addEventListener('click', simulate);
  $('peActivate').addEventListener('click', activate);
  $('peDeactivate').addEventListener('click', deactivate);
  $('peDraft').addEventListener('click', newDraft);
  $('peLayout').addEventListener('click', function () { autoLayout(false); });
  $('peZoomIn').addEventListener('click', function () { zoom(1.2); });
  $('peZoomOut').addEventListener('click', function () { zoom(1 / 1.2); });
  $('peFit').addEventListener('click', fit);

  document.addEventListener('keydown', function (event) {
    if (!(event.ctrlKey || event.metaKey) || !editable) return;
    var tag = event.target && event.target.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
    if (event.key === 's') { event.preventDefault(); if (dirty) save(); }
    else if (event.key === 'z' && !event.shiftKey) { event.preventDefault(); undo(); }
    else if (event.key === 'y' || (event.key === 'z' && event.shiftKey)) { event.preventDefault(); redo(); }
  });

  load();
})();
