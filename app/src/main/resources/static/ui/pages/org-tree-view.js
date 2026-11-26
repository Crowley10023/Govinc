/*
 * org-tree-view.js - interactive org chart of /orgunits/tree-view (SVG, pan / zoom, drill-down, edit / create / delete).
 * Markup: templates/org-tree-view.html. Needs the shared GX namespace (gx-shell.js: GX.t, gx-ui.js: GX.toast / GX.confirm / GX.fetch).
 * Keyboard: the tree uses a roving tabindex. Arrow keys move between org units, Enter / Space opens the selected unit,
 * Tab reaches the actions of the selected unit, + / - / 0 zoom. Texts: GX.t('orgTree.*') -> bundle keys js.orgTree.*
 */
(function () {
    'use strict';

    var SVG_NS = 'http://www.w3.org/2000/svg';
    var viewport = document.getElementById('treeViewport');
    if (!viewport) return;

    var svg = document.getElementById('orgTreeSvg');
    var treeGroup = document.getElementById('orgTreeGroup');
    // Layer for the per-unit action groups: a sibling of the tree, drawn on top, panned / zoomed together with it.
    var actionsGroup = svgEl('g', { id: 'orgTreeActions' });
    treeGroup.parentNode.appendChild(actionsGroup);

    var MIN_ZOOM = 0.5;
    var MAX_ZOOM = 3;
    var ZOOM_STEP = 0.1;
    var NODE_W = 280;
    var NODE_H = 152;
    var NODE_GAP = 5;
    var LEVEL_GAP = 220;
    var TOP_PAD_Y = 110;
    var PAD_X = 160;
    var CONNECTOR_LANE_OFFSET = 38;

    var panX = 0, panY = 0, zoomLevel = 1;
    var isPanning = false, startX = 0, startY = 0;

    var state = {
        rootId: null,
        focusId: null,
        tabId: null,
        refocusAfterRender: false,
        treeApiUrl: viewport.getAttribute('data-tree-api-url') || '',
        nodesById: new Map(),
        parentById: new Map(),
        lastPositions: new Map(),
        treeLoaded: false
    };

    function byId(id) { return document.getElementById(id); }

    /* ------------------------------------------------------------ data loading */
    function loadTreeFromBackend() {
        if (!state.treeApiUrl) return Promise.resolve();
        byId('orgTreeError').hidden = true;
        return fetch(state.treeApiUrl, { credentials: 'same-origin' })
            .then(function (resp) {
                if (!resp.ok) throw new Error('HTTP ' + resp.status);
                return resp.json();
            })
            .then(function (tree) {
                var previousFocusId = state.focusId;
                state.nodesById.clear();
                state.parentById.clear();
                indexTree(tree, null);
                state.rootId = tree.id;
                state.focusId = (previousFocusId !== null && state.nodesById.has(previousFocusId)) ? previousFocusId : tree.id;
                state.treeLoaded = true;
                byId('orgTreeLoading').hidden = true;
                renderFocusedTree();
            })
            .catch(function () {
                byId('orgTreeLoading').hidden = true;
                if (!state.treeLoaded) byId('orgTreeError').hidden = false;
                byId('focusLabel').textContent = GX.t('orgTree.loadFailed', 'Could not load org tree data.');
                GX.toast(GX.t('orgTree.loadFailed', 'Could not load org tree data.'), 'danger');
            });
    }

    function indexTree(node, parentId) {
        if (!node || node.id === null || node.id === undefined) return;
        if (!Array.isArray(node.children)) node.children = [];
        node.children.sort(function (a, b) {
            var aName = (a && a.name ? a.name : '').toLowerCase();
            var bName = (b && b.name ? b.name : '').toLowerCase();
            return aName.localeCompare(bName);
        });
        state.nodesById.set(node.id, node);
        if (parentId !== null) state.parentById.set(node.id, parentId);
        node.children.forEach(function (child) { indexTree(child, node.id); });
    }

    function isVirtualRoot(node) {
        return !!node && Number(node.id) === 0;
    }

    function unitName(node) {
        return node && node.name ? node.name : GX.t('orgTree.node.unnamed', 'Unnamed org unit');
    }

    /* ------------------------------------------------------------ drill controls */
    function initDrillNavigation() {
        byId('navUpBtn').addEventListener('click', function () {
            if (state.rootId !== null && state.focusId !== state.rootId) focusNode(state.rootId, false);
        });
        var topLevelSelect = byId('topLevelSelect');
        topLevelSelect.addEventListener('change', function () {
            var selectedValue = topLevelSelect.value;
            if (!selectedValue) {
                focusNode(state.rootId, false);
                return;
            }
            var targetId = Number(selectedValue);
            if (!isNaN(targetId) && state.nodesById.has(targetId)) focusNode(targetId, false);
        });
        updateDrillControls();
    }

    function updateDrillControls() {
        var focusLabel = byId('focusLabel');
        var topLevelSelect = byId('topLevelSelect');
        var currentNode = state.nodesById.get(state.focusId);
        var rootNode = state.nodesById.get(state.rootId);

        byId('navUpBtn').disabled = state.focusId === state.rootId;
        if (!currentNode) {
            focusLabel.textContent = GX.t('orgTree.focus.label', 'Focused: {0}', ['-']);
        } else if (isVirtualRoot(currentNode)) {
            focusLabel.textContent = GX.t('orgTree.focus.label', 'Focused: {0}', [GX.t('orgTree.focus.topLevel', 'Top-level organisation chart')]);
        } else {
            focusLabel.textContent = GX.t('orgTree.focus.label', 'Focused: {0}', [currentNode.name]);
        }

        var rootChildren = rootNode && Array.isArray(rootNode.children) ? rootNode.children : [];
        var hasTopLevelChoice = isVirtualRoot(rootNode) && rootChildren.length > 0;
        byId('topLevelField').hidden = !hasTopLevelChoice;
        if (!hasTopLevelChoice) return;

        topLevelSelect.innerHTML = '';
        var allOption = document.createElement('option');
        allOption.value = '';
        allOption.textContent = GX.t('orgTree.topLevel.all', 'All top-level units');
        topLevelSelect.appendChild(allOption);
        rootChildren.forEach(function (child) {
            var option = document.createElement('option');
            option.value = String(child.id);
            option.textContent = child.name || GX.t('orgTree.topLevel.fallback', 'Org unit {0}', [child.id]);
            topLevelSelect.appendChild(option);
        });
        if (state.focusId === state.rootId) {
            topLevelSelect.value = '';
        } else if (state.parentById.get(state.focusId) === state.rootId) {
            topLevelSelect.value = String(state.focusId);
        }
    }

    function focusNode(nodeId, fromKeyboard) {
        if (!state.nodesById.has(nodeId)) return;
        state.focusId = nodeId;
        if (!isVirtualRoot(state.nodesById.get(nodeId))) state.tabId = nodeId;
        state.refocusAfterRender = !!fromKeyboard;
        renderFocusedTree();
        centerFocusedView();
        updateDrillControls();
    }

    /* ------------------------------------------------------------ layout + render */
    function renderFocusedTree() {
        if (!state.treeLoaded) return;
        var focusNodeData = state.nodesById.get(state.focusId);
        if (!focusNodeData) return;

        treeGroup.innerHTML = '';
        actionsGroup.innerHTML = '';

        var renderRoots = isVirtualRoot(focusNodeData) ? (focusNodeData.children || []) : [focusNodeData];
        var subtreeUnits = new Map();
        renderRoots.forEach(function (root) { computeSubtreeUnits(root, subtreeUnits); });
        var unitPx = NODE_W + NODE_GAP;

        var positions = new Map();
        var currentLeftUnits = 0;
        renderRoots.forEach(function (root) {
            currentLeftUnits += layoutSubtree(root, 0, currentLeftUnits, positions, subtreeUnits, unitPx);
        });
        state.lastPositions = positions;

        if (state.tabId === null || !positions.has(state.tabId)) {
            state.tabId = !isVirtualRoot(focusNodeData) ? focusNodeData.id : (renderRoots.length ? renderRoots[0].id : null);
        }

        positions.forEach(function (pos) {
            (pos.node.children || []).forEach(function (child) {
                var childPos = positions.get(child.id);
                if (childPos) drawRectangularLink(pos.x, pos.y + NODE_H, childPos.x, childPos.y, pos.depth);
            });
        });
        positions.forEach(function (pos) {
            var isFocus = !isVirtualRoot(focusNodeData) && pos.node.id === focusNodeData.id;
            drawNodeCard(pos.node, pos.x, pos.y, isFocus, pos.depth);
        });

        updateDrillControls();

        if (state.refocusAfterRender) {
            state.refocusAfterRender = false;
            focusNodeElement(state.tabId);
        }
    }

    function centerFocusedView() {
        var focusedPos = state.lastPositions.get(state.focusId);
        if (!focusedPos) return;
        panX = viewport.clientWidth / 2 - focusedPos.x * zoomLevel;
        panY = viewport.clientHeight / 2 - (focusedPos.y + NODE_H / 2) * zoomLevel;
        updateTransform();
    }

    // Keeps the node that received keyboard focus inside the visible part of the viewport.
    function ensureVisible(nodeId) {
        var pos = state.lastPositions.get(nodeId);
        if (!pos) return;
        var margin = 24;
        var vw = viewport.clientWidth, vh = viewport.clientHeight;
        var left = panX + (pos.x - NODE_W / 2) * zoomLevel;
        var right = panX + (pos.x + NODE_W / 2) * zoomLevel;
        var top = panY + pos.y * zoomLevel;
        var bottom = panY + (pos.y + NODE_H) * zoomLevel;
        if (right > vw - margin) panX -= right - (vw - margin);
        if (left < margin) panX += margin - left;
        if (bottom > vh - margin) panY -= bottom - (vh - margin);
        if (top < margin) panY += margin - top;
        updateTransform();
    }

    function getDepth(node) {
        var children = node && Array.isArray(node.children) ? node.children : [];
        if (children.length === 0) return 0;
        return 1 + Math.max.apply(null, children.map(getDepth));
    }

    // Subtree width in abstract units (one leaf = one unit) so that sibling subtrees never overlap.
    function computeSubtreeUnits(node, cache) {
        if (!node || node.id === null || node.id === undefined) return 1;
        if (cache.has(node.id)) return cache.get(node.id);
        var children = Array.isArray(node.children) ? node.children : [];
        var units = 1;
        if (children.length > 0) {
            var total = 0;
            children.forEach(function (child) { total += computeSubtreeUnits(child, cache); });
            units = Math.max(1, total);
        }
        cache.set(node.id, units);
        return units;
    }

    function layoutSubtree(node, depth, leftUnits, positions, unitCache, unitPx) {
        var widthUnits = unitCache.get(node.id) || 1;
        var x = PAD_X + (leftUnits + widthUnits / 2) * unitPx;
        var y = TOP_PAD_Y + depth * LEVEL_GAP;
        positions.set(node.id, { node: node, x: x, y: y, depth: depth });
        var cursor = leftUnits;
        (node.children || []).forEach(function (child) {
            layoutSubtree(child, depth + 1, cursor, positions, unitCache, unitPx);
            cursor += unitCache.get(child.id) || 1;
        });
        return widthUnits;
    }

    /* ------------------------------------------------------------ SVG helpers */
    function svgEl(name, attrs) {
        var el = document.createElementNS(SVG_NS, name);
        if (attrs) Object.keys(attrs).forEach(function (key) { el.setAttribute(key, String(attrs[key])); });
        return el;
    }

    function addText(parent, text, x, y, cls) {
        var el = svgEl('text', { x: x, y: y, 'class': cls });
        el.textContent = text;
        parent.appendChild(el);
        return el;
    }

    function wrapText(text, maxCharsPerLine) {
        var words = String(text || '').split(/\s+/).filter(Boolean);
        if (words.length === 0) return [''];
        var lines = [];
        var current = '';
        words.forEach(function (word) {
            var trial = current ? current + ' ' + word : word;
            if (trial.length <= maxCharsPerLine) {
                current = trial;
            } else {
                if (current) lines.push(current);
                current = word;
            }
        });
        if (current) lines.push(current);
        return lines;
    }

    function truncate(text, max) {
        return text.length > max ? text.substring(0, max - 1) + '\u2026' : text;
    }

    function drawRectangularLink(x1, y1, x2, y2, depth) {
        var laneY = TOP_PAD_Y + depth * LEVEL_GAP + NODE_H + CONNECTOR_LANE_OFFSET;
        var midY = Math.min(laneY, y2 - 14);
        treeGroup.appendChild(svgEl('path', {
            d: 'M ' + x1 + ' ' + y1 + ' V ' + midY + ' H ' + x2 + ' V ' + y2,
            'class': 'gx-ot-link'
        }));
    }

    // A focusable SVG button (role="button") that reacts to click, Enter and Space.
    function svgButton(parent, o) {
        var g = svgEl('g', {
            'class': 'gx-ot-btn node-interactive ' + o.cls,
            role: 'button',
            tabindex: o.tab,
            'aria-label': o.label,
            'data-node-act': String(o.nodeId)
        });
        var tip = svgEl('title');
        tip.textContent = o.label;
        g.appendChild(tip);
        g.appendChild(svgEl('rect', { x: o.x, y: o.y, width: o.w, height: o.h, rx: 6, ry: 6 }));
        addText(g, o.text, o.x + o.w / 2, o.y + o.h / 2 + (o.textDy || 4), null);
        g.addEventListener('click', function (event) {
            event.stopPropagation();
            o.onActivate();
        });
        g.addEventListener('keydown', function (event) {
            if (event.key === 'Enter' || event.key === ' ') {
                event.preventDefault();
                event.stopPropagation();
                o.onActivate();
            }
        });
        parent.appendChild(g);
        return g;
    }

    function drawNodeCard(node, centerX, topY, isFocus, depth) {
        var name = unitName(node);
        var leaderName = node.leader && node.leader.name ? node.leader.name : GX.t('orgTree.node.unassigned', 'Unassigned');
        var isTab = state.tabId === node.id;
        var rowTab = isTab ? '0' : '-1';
        var hasChildren = node.children && node.children.length > 0;

        // The treeitem only holds the unit name; the actions live in a separate layer (#orgTreeActions) at the same position,
        // so there is no interactive content nested in the treeitem and no foreign children inside the tree.
        var place = 'translate(' + (centerX - NODE_W / 2) + ', ' + topY + ')';
        var attrs = {
            'class': 'gx-ot-node node-interactive' + (isFocus ? ' is-focus' : ''),
            transform: place,
            role: 'treeitem',
            tabindex: rowTab,
            'aria-level': depth + 1,
            'aria-selected': isFocus ? 'true' : 'false',
            'aria-label': GX.t('orgTree.node.label', '{0}, leader: {1}', [name, leaderName]),
            'data-node-id': node.id
        };
        if (hasChildren) attrs['aria-expanded'] = 'true';
        var g = svgEl('g', attrs);

        g.appendChild(svgEl('rect', { 'class': 'gx-ot-node__shell', width: NODE_W, height: NODE_H, rx: 12, ry: 12 }));
        g.appendChild(svgEl('rect', { 'class': 'gx-ot-node__bar', width: NODE_W, height: 34, rx: 12, ry: 12 }));
        // The treeitem holds only one text element (the unit name) so its visible text is contained in the accessible name (WCAG 2.5.3);
        // the repeated name in the bar and the leader are decorative text in the actions layer (the label already names them).
        var lines = wrapText(name, 30).slice(0, 2);
        var nameText = svgEl('text', { x: 16, y: 56, 'class': 'gx-ot-node__name' });
        lines.forEach(function (line, idx) {
            var span = svgEl('tspan', idx === 0 ? {} : { x: 16, dy: 17 });
            span.textContent = idx < lines.length - 1 ? line + ' ' : line;
            nameText.appendChild(span);
        });
        g.appendChild(nameText);

        var actions = svgEl('g', {
            'class': 'gx-ot-actions',
            transform: place,
            role: 'group',
            'aria-label': GX.t('a11y.orgTree.actions', 'Actions for {0}', [name])
        });
        addText(actions, truncate(name, 28), 14, 22, 'gx-ot-node__title').setAttribute('aria-hidden', 'true');
        addText(actions, leaderName, 16, 92, 'gx-ot-node__leader').setAttribute('aria-hidden', 'true');
        var assess = svgEl('a', {
            'class': 'gx-ot-node__assess node-interactive',
            href: '/assessment/list?orgUnit=' + encodeURIComponent(node.id),
            tabindex: rowTab,
            'data-node-act': node.id
        });
        addText(assess, GX.t('orgTree.node.assessment', 'Latest assessment'), 16, 112, null);
        assess.addEventListener('click', function (event) { event.stopPropagation(); });
        actions.appendChild(assess);

        svgButton(actions, {
            x: NODE_W - 82, y: 120, w: 70, h: 24, cls: 'gx-ot-btn--edit', tab: rowTab, nodeId: node.id,
            text: GX.t('orgTree.node.edit', 'Edit'),
            label: GX.t('orgTree.node.edit.label', 'Edit {0}', [name]),
            onActivate: function () { openEditModal(node); }
        });
        svgButton(actions, {
            x: NODE_W - 158, y: 120, w: 70, h: 24, cls: 'gx-ot-btn--danger', tab: rowTab, nodeId: node.id,
            text: GX.t('orgTree.node.delete', 'Delete'),
            label: GX.t('orgTree.node.delete.label', 'Delete {0}', [name]),
            onActivate: function () { requestDeleteOrgUnit(node); }
        });
        svgButton(actions, {
            x: NODE_W - 30, y: 7, w: 20, h: 20, cls: 'gx-ot-btn--add', tab: rowTab, nodeId: node.id,
            text: '+', textDy: 5,
            label: GX.t('orgTree.node.addChild.label', 'Add child org unit to {0}', [name]),
            onActivate: function () { openCreateChildModal(node); }
        });

        g.addEventListener('click', function () { focusNode(node.id, false); });
        g.addEventListener('focus', function () { setTabNode(node.id); });
        g.addEventListener('keydown', function (event) { onNodeKeydown(event, g, node); });
        treeGroup.appendChild(g);
        actionsGroup.appendChild(actions);
    }

    /* ------------------------------------------------------------ keyboard (roving tabindex) */
    function setTabNode(nodeId) {
        if (state.tabId === nodeId) return;
        state.tabId = nodeId;
        Array.prototype.forEach.call(treeGroup.querySelectorAll('[data-node-id]'), function (el) {
            el.setAttribute('tabindex', Number(el.getAttribute('data-node-id')) === nodeId ? '0' : '-1');
        });
        Array.prototype.forEach.call(actionsGroup.querySelectorAll('[data-node-act]'), function (el) {
            el.setAttribute('tabindex', Number(el.getAttribute('data-node-act')) === nodeId ? '0' : '-1');
        });
    }

    function focusNodeElement(nodeId) {
        if (nodeId === null || nodeId === undefined) return;
        var el = treeGroup.querySelector('[data-node-id="' + nodeId + '"]');
        if (!el) return;
        setTabNode(nodeId);
        if (typeof el.focus === 'function') el.focus({ preventScroll: true });
        ensureVisible(nodeId);
    }

    function siblingsOf(node) {
        var parentId = state.parentById.get(node.id);
        var parent = parentId !== undefined ? state.nodesById.get(parentId) : null;
        if (parent && state.lastPositions.has(parent.id)) return parent.children || [node];
        var focusData = state.nodesById.get(state.focusId);
        if (parent && isVirtualRoot(focusData) && parent.id === focusData.id) return focusData.children || [node];
        return [node];
    }

    function onNodeKeydown(event, g, node) {
        if (event.target !== g || event.altKey || event.ctrlKey || event.metaKey) return;
        var target = null;
        var siblings, index;
        switch (event.key) {
            case 'Enter':
            case ' ':
                event.preventDefault();
                focusNode(node.id, true);
                return;
            case 'ArrowDown':
                target = node.children && node.children.length ? node.children[0] : null;
                break;
            case 'ArrowUp': {
                var parentId = state.parentById.get(node.id);
                target = parentId !== undefined && state.lastPositions.has(parentId) ? state.nodesById.get(parentId) : null;
                break;
            }
            case 'ArrowRight':
            case 'ArrowLeft':
                siblings = siblingsOf(node);
                index = siblings.indexOf(node) + (event.key === 'ArrowRight' ? 1 : -1);
                target = index >= 0 && index < siblings.length ? siblings[index] : null;
                break;
            case 'Home':
            case 'End':
                siblings = siblingsOf(node);
                target = siblings[event.key === 'Home' ? 0 : siblings.length - 1];
                break;
            default:
                return;
        }
        event.preventDefault();
        if (target && state.lastPositions.has(target.id)) focusNodeElement(target.id);
    }

    /* ------------------------------------------------------------ pan + zoom */
    function updateTransform() {
        var t = 'translate(' + panX + ', ' + panY + ') scale(' + zoomLevel + ')';
        treeGroup.setAttribute('transform', t);
        actionsGroup.setAttribute('transform', t);
    }

    function updateZoomDisplay() {
        byId('zoomLevel').textContent = Math.round(zoomLevel * 100) + '%';
    }

    function zoomBy(delta) {
        zoomLevel = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoomLevel + delta));
        updateTransform();
        updateZoomDisplay();
    }

    function resetView() {
        panX = 0;
        panY = 0;
        zoomLevel = 1;
        updateTransform();
        updateZoomDisplay();
    }

    function initPanZoomControls() {
        byId('zoomInBtn').addEventListener('click', function () { zoomBy(ZOOM_STEP); });
        byId('zoomOutBtn').addEventListener('click', function () { zoomBy(-ZOOM_STEP); });
        byId('resetZoomBtn').addEventListener('click', resetView);

        viewport.addEventListener('wheel', function (e) {
            e.preventDefault();
            var rect = svg.getBoundingClientRect();
            var mouseX = e.clientX - rect.left;
            var mouseY = e.clientY - rect.top;
            var oldZoom = zoomLevel;
            zoomLevel = e.deltaY > 0 ? Math.max(zoomLevel - ZOOM_STEP, MIN_ZOOM) : Math.min(zoomLevel + ZOOM_STEP, MAX_ZOOM);
            // Zoom towards the mouse position
            panX = mouseX - (mouseX - panX) * zoomLevel / oldZoom;
            panY = mouseY - (mouseY - panY) * zoomLevel / oldZoom;
            updateTransform();
            updateZoomDisplay();
        }, { passive: false });

        viewport.addEventListener('keydown', function (e) {
            if (e.altKey || e.ctrlKey || e.metaKey) return;
            if (e.key === '+' || e.key === '=') zoomBy(ZOOM_STEP);
            else if (e.key === '-' || e.key === '_') zoomBy(-ZOOM_STEP);
            else if (e.key === '0') resetView();
        });

        svg.addEventListener('mousedown', function (e) {
            if (e.button !== 0) return;
            if (e.target && e.target.closest && e.target.closest('.node-interactive')) return;
            isPanning = true;
            startX = e.clientX - panX;
            startY = e.clientY - panY;
            svg.classList.add('grabbing');
        });
        document.addEventListener('mousemove', function (e) {
            if (!isPanning) return;
            panX = e.clientX - startX;
            panY = e.clientY - startY;
            updateTransform();
        });
        document.addEventListener('mouseup', function () {
            isPanning = false;
            svg.classList.remove('grabbing');
        });

        updateTransform();
        updateZoomDisplay();
    }

    /* ------------------------------------------------------------ edit / create dialog (embedded org unit form) */
    var editModal = byId('editModal');
    var editModalBody = byId('editModalBody');
    var editModalPickers = byId('editModalPickers');

    function clearEditBody() {
        editModalBody.innerHTML = '';
        editModalPickers.innerHTML = '';
    }

    function showEditModal(title) {
        byId('editModalTitle').textContent = title;
        if (!editModal.open) {
            if (typeof editModal.showModal === 'function') editModal.showModal(); else editModal.setAttribute('open', '');
        }
    }

    function closeEditModal() {
        if (editModal.open) {
            if (typeof editModal.close === 'function') editModal.close(); else editModal.removeAttribute('open');
        }
    }

    function setEditNote(text, isError) {
        clearEditBody();
        var note = document.createElement('div');
        note.className = 'gx-ot-edit__note' + (isError ? ' gx-ot-edit__note--error' : '');
        note.setAttribute('role', isError ? 'alert' : 'status');
        note.textContent = text;
        editModalBody.appendChild(note);
    }

    function initEditModal() {
        byId('closeEditModal').addEventListener('click', closeEditModal);
        editModal.addEventListener('click', function (event) {
            if (event.target === editModal) closeEditModal();
        });
        editModal.addEventListener('close', clearEditBody);

        window.addEventListener('message', function (event) {
            if (event.origin !== window.location.origin) return;
            if (!event.data) return;
            if (event.data.type === 'orgunitEditCancelled') {
                closeEditModal();
            } else if (event.data.type === 'orgunitSaved') {
                closeEditModal();
                reloadAfterChange();
            }
        });
    }

    function reloadAfterChange() {
        state.refocusAfterRender = true;
        return loadTreeFromBackend();
    }

    function openEditModal(node) {
        showEditModal(GX.t('orgTree.edit.title', 'Edit org unit: {0}', [unitName(node)]));
        setEditNote(GX.t('orgTree.edit.loading', 'Loading the org unit form…'), false);
        GX.fetch('/orgunits/edit/' + encodeURIComponent(node.id) + '?embed=true')
            .then(function (response) { return response.text(); })
            .then(function (html) { renderEmbeddedEditForm(html); })
            .catch(function () { setEditNote(GX.t('orgTree.edit.loadFailed', 'Could not load the edit form.'), true); });
    }

    function openCreateChildModal(parentNode) {
        showEditModal(GX.t('orgTree.create.title', 'Create child org unit for: {0}', [unitName(parentNode)]));
        setEditNote(GX.t('orgTree.create.loading', 'Loading the create form…'), false);
        GX.fetch('/orgunits/create?embed=true&parentId=' + encodeURIComponent(parentNode.id))
            .then(function (response) { return response.text(); })
            .then(function (html) {
                renderEmbeddedEditForm(html);
                var nameInput = editModalBody.querySelector('form input[name="name"]');
                if (nameInput) nameInput.focus();
            })
            .catch(function () { setEditNote(GX.t('orgTree.create.loadFailed', 'Could not load the create form.'), true); });
    }

    function renderEmbeddedEditForm(html) {
        var doc = new DOMParser().parseFromString(html, 'text/html');
        var sourceForm = doc.querySelector('.form-container form, main form, form');
        var formContainer = doc.querySelector('.form-container') || (sourceForm ? (sourceForm.closest('.gx-card') || sourceForm) : null);
        if (!formContainer) {
            setEditNote(GX.t('orgTree.edit.renderFailed', 'Could not display the form.'), true);
            return;
        }

        clearEditBody();
        editModalBody.appendChild(formContainer.cloneNode(true));

        // The picker dialogs live outside .form-container in the embedded page; move them next to this dialog and wire the form.
        ['parentOrgUnitModal', 'leaderPicker'].forEach(function (pickerId) {
            var picker = doc.getElementById(pickerId);
            if (picker) editModalPickers.appendChild(document.importNode(picker, true));
        });
        if (window.GX && typeof GX.initOrgUnitEditForm === 'function') GX.initOrgUnitEditForm();

        var form = editModalBody.querySelector('form');
        if (form) {
            if (!form.querySelector('input[name="embed"]')) {
                var embedInput = document.createElement('input');
                embedInput.type = 'hidden';
                embedInput.name = 'embed';
                embedInput.value = 'true';
                form.appendChild(embedInput);
            }
            form.addEventListener('submit', onEmbeddedFormSubmit);
        }

        var cancelLink = editModalBody.querySelector('#cancelOrgUnitEdit') || editModalBody.querySelector('.btn-secondary');
        if (cancelLink) {
            cancelLink.addEventListener('click', function (event) {
                event.preventDefault();
                closeEditModal();
            });
        }
    }

    function onEmbeddedFormSubmit(event) {
        event.preventDefault();
        var form = event.currentTarget;
        var submitBtn = form.querySelector('button[type="submit"]');
        if (submitBtn) submitBtn.disabled = true;

        var formData = new FormData(form);
        if (!formData.has('embed')) formData.append('embed', 'true');

        GX.fetch(form.getAttribute('action') || '/orgunits/save', {
            method: 'POST',
            body: formData,
            headers: { 'X-Requested-With': 'XMLHttpRequest' }
        })
            .then(function (response) { return response.text(); })
            .then(function (html) {
                if (html.indexOf('orgunitSaved') !== -1) {
                    closeEditModal();
                    GX.toast(GX.t('orgTree.save.done', 'The org unit has been saved.'), 'success');
                    reloadAfterChange();
                    return;
                }
                renderEmbeddedEditForm(html);
            })
            .catch(function () {
                setEditNote(GX.t('orgTree.save.failed', 'Saving failed. Please try again.'), true);
            })
            .then(function () {
                if (submitBtn && document.body.contains(submitBtn)) submitBtn.disabled = false;
            });
    }

    /* ------------------------------------------------------------ delete */
    function requestDeleteOrgUnit(node) {
        if (node.children && node.children.length > 0) {
            GX.toast(GX.t('orgTree.delete.hasChildren', 'This org unit cannot be deleted because it has children.'), 'warning');
            return;
        }

        GX.confirm({
            title: GX.t('orgTree.delete.title', 'Delete org unit'),
            message: GX.t('orgTree.delete.text', 'Delete org unit "{0}"?', [unitName(node)]),
            confirmLabel: GX.t('orgTree.delete.confirm', 'Delete'),
            danger: true
        }).then(function (confirmed) {
            if (!confirmed) return;
            GX.fetch('/orgunits/' + encodeURIComponent(node.id), {
                method: 'DELETE',
                headers: { 'Accept': 'application/json' }
            })
                .then(function (resp) {
                    return resp.json().then(function (p) { return p; }, function () { return null; }).then(function (payload) {
                        if (!resp.ok) {
                            throw new Error(payload && payload.message ? payload.message : GX.t('orgTree.delete.failed', 'Delete failed.'));
                        }
                        return payload;
                    });
                })
                .then(function () {
                    var fallbackFocus = state.parentById.get(node.id) || state.rootId;
                    GX.toast(GX.t('orgTree.delete.done', 'The org unit has been deleted.'), 'success');
                    reloadAfterChange().then(function () {
                        if (state.nodesById.has(fallbackFocus)) focusNode(fallbackFocus, true);
                    });
                })
                .catch(function (err) {
                    GX.toast(err.message || GX.t('orgTree.delete.failed', 'Delete failed.'), 'danger');
                });
        });
    }

    /* ------------------------------------------------------------ start */
    function start() {
        if (!state.treeApiUrl) return;
        byId('orgTreeRetry').addEventListener('click', function () {
            byId('orgTreeLoading').hidden = false;
            loadTreeFromBackend();
        });
        loadTreeFromBackend().then(function () {
            initPanZoomControls();
            initDrillNavigation();
            initEditModal();
        });
    }

    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
})();
