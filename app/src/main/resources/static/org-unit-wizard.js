/*
 * org-unit-wizard.js - behaviour of the shared org unit picker dialog (templates/fragments/org-unit-picker.html).
 *
 *   var picker = createOrgUnitWizard({
 *     modalId: 'orgUnitModal',          // id of the <dialog>
 *     openButtonId: 'openOrgUnitModal', // button that opens the picker
 *     viewportId: '...', cancelButtonId: '...', // optional, default: the data-orgpicker-* hooks inside the dialog
 *     dataUrl: '/assessmentdetails/orgunits', closeOnSelect: true, emptyText: null,
 *     selectedId: function () { return currentId; }, onSelect: function (unit) {}
 *   });
 *   picker.open(); picker.close(); picker.refresh();   // refresh() drops the cached org units
 */
(function (window) {
    'use strict';

    var SVG_NS = 'http://www.w3.org/2000/svg';

    function toId(value) {
        if (value === null || value === undefined || value === '') {
            return null;
        }
        return String(value);
    }

    function fetchOrgUnits(url) {
        return fetch(url).then(function (response) {
            if (!response.ok) {
                throw new Error('Failed to load org units');
            }
            return response.json();
        });
    }

    function t(key, fallback, params) {
        return window.GX && typeof window.GX.t === 'function' ? window.GX.t(key, fallback, params) : fallback;
    }

    function icon(name) {
        var svg = document.createElementNS(SVG_NS, 'svg');
        svg.setAttribute('class', 'gx-icon gx-icon--sm');
        svg.setAttribute('aria-hidden', 'true');
        var use = document.createElementNS(SVG_NS, 'use');
        use.setAttribute('href', '#gx-i-' + name);
        svg.appendChild(use);
        return svg;
    }

    function byName(a, b) {
        return String(a.name).localeCompare(String(b.name));
    }

    function createOrgUnitWizard(options) {
        var config = Object.assign({
            dataUrl: '/assessmentdetails/orgunits',
            closeOnSelect: true,
            emptyText: null,
            selectedId: function () { return null; },
            onSelect: function () {}
        }, options || {});

        var dialog = document.getElementById(config.modalId);
        var openButton = document.getElementById(config.openButtonId);
        if (!dialog || !openButton) {
            return null;
        }
        var viewport = (config.viewportId && document.getElementById(config.viewportId))
            || dialog.querySelector('[data-orgpicker-viewport]');
        if (!viewport) {
            return null;
        }
        var crumbs = dialog.querySelector('[data-orgpicker-crumbs]');
        var upButton = dialog.querySelector('[data-orgpicker-up]');

        var orgUnitsCache = null;
        var orgUnitMap = {};
        var roots = [];
        var path = [];
        var pending = null;

        function isOpen() {
            return dialog.open === true || dialog.hasAttribute('open');
        }

        function closeDialog() {
            if (typeof dialog.close === 'function') {
                if (dialog.open) {
                    dialog.close();
                }
            } else {
                dialog.removeAttribute('open');
            }
        }

        function openDialog() {
            if (isOpen()) {
                return;
            }
            if (typeof dialog.showModal === 'function') {
                dialog.showModal();
            } else {
                dialog.setAttribute('open', '');
            }
        }

        function buildTree(units) {
            orgUnitMap = {};
            units.forEach(function (unit) {
                orgUnitMap[unit.id] = unit;
            });
            var childIds = new Set();
            units.forEach(function (unit) {
                if (Array.isArray(unit.children)) {
                    unit.children.forEach(function (child) {
                        if (orgUnitMap[child.id]) {
                            childIds.add(child.id);
                        }
                    });
                }
            });
            roots = units.filter(function (unit) { return !childIds.has(unit.id); }).sort(byName);
        }

        function childrenOf(unit) {
            if (!Array.isArray(unit.children) || unit.children.length === 0) {
                return [];
            }
            return unit.children
                .map(function (child) { return orgUnitMap[child.id]; })
                .filter(Boolean)
                .sort(byName);
        }

        function currentUnits() {
            return path.length ? childrenOf(path[path.length - 1]) : roots;
        }

        function message(text, kind) {
            viewport.textContent = '';
            var p = document.createElement('p');
            p.className = kind === 'error' ? 'gx-alert gx-alert--danger' : 'gx-hint';
            p.setAttribute('role', kind === 'error' ? 'alert' : 'status');
            p.textContent = text;
            viewport.appendChild(p);
            renderNav();
        }

        function renderNav() {
            if (upButton) {
                upButton.hidden = path.length === 0;
            }
            if (!crumbs) {
                return;
            }
            crumbs.textContent = '';
            var trail = [{ label: t('orgPicker.root', 'All org units'), depth: 0 }];
            path.forEach(function (unit, index) {
                trail.push({ label: unit.name, depth: index + 1 });
            });
            trail.forEach(function (entry, index) {
                var li = document.createElement('li');
                if (index === trail.length - 1) {
                    li.setAttribute('aria-current', 'page');
                    li.textContent = entry.label;
                } else {
                    var btn = document.createElement('button');
                    btn.type = 'button';
                    btn.className = 'gx-orgpicker__crumb';
                    btn.textContent = entry.label;
                    btn.addEventListener('click', function () {
                        path = path.slice(0, entry.depth);
                        render(null);
                    });
                    li.appendChild(btn);
                }
                crumbs.appendChild(li);
            });
        }

        function handleSelect(unit) {
            config.onSelect(unit);
            if (config.closeOnSelect) {
                closeDialog();
            }
        }

        function focusRow(unitId) {
            var target = null;
            if (unitId !== null) {
                target = viewport.querySelector('.gx-orgpicker__select[data-unit-id="' + unitId + '"]');
            }
            if (!target) {
                target = viewport.querySelector('.gx-orgpicker__select.is-selected')
                    || viewport.querySelector('.gx-orgpicker__select');
            }
            if (target) {
                target.focus();
            }
        }

        function drill(unit) {
            path.push(unit);
            render(null);
        }

        function goUp() {
            if (path.length === 0) {
                return;
            }
            var left = path.pop();
            render(String(left.id));
        }

        function render(focusId) {
            var units = currentUnits();
            var selectedId = toId(config.selectedId());
            renderNav();
            viewport.textContent = '';

            if (!units || units.length === 0) {
                var empty = document.createElement('p');
                empty.className = 'gx-hint';
                empty.setAttribute('role', 'status');
                empty.textContent = config.emptyText || t('orgUnitWizard.empty', 'No org units available.');
                viewport.appendChild(empty);
                return;
            }

            var list = document.createElement('ul');
            list.className = 'gx-orgpicker__list';
            units.forEach(function (unit) {
                var children = childrenOf(unit);
                var isSelected = selectedId !== null && String(unit.id) === selectedId;

                var row = document.createElement('li');
                row.className = 'gx-orgpicker__row';

                var selectBtn = document.createElement('button');
                selectBtn.type = 'button';
                selectBtn.className = 'gx-orgpicker__select' + (isSelected ? ' is-selected' : '');
                selectBtn.setAttribute('data-unit-id', String(unit.id));
                if (isSelected) {
                    selectBtn.setAttribute('aria-current', 'true');
                }
                var name = document.createElement('span');
                name.className = 'gx-orgpicker__name';
                name.textContent = unit.name;
                selectBtn.appendChild(name);
                if (isSelected) {
                    selectBtn.appendChild(icon('check'));
                }
                selectBtn.addEventListener('click', function () { handleSelect(unit); });
                row.appendChild(selectBtn);

                if (children.length > 0) {
                    var drillBtn = document.createElement('button');
                    drillBtn.type = 'button';
                    drillBtn.className = 'gx-orgpicker__drill';
                    drillBtn.setAttribute('data-orgpicker-drill', '');
                    drillBtn.title = t('orgUnitWizard.drill', 'Show sub-units');
                    drillBtn.setAttribute('aria-label', drillBtn.title + ': ' + unit.name);
                    drillBtn.appendChild(icon('chevron-right'));
                    drillBtn.addEventListener('click', function () { drill(unit); });
                    row.appendChild(drillBtn);
                }
                list.appendChild(row);
            });
            viewport.appendChild(list);
            focusRow(focusId);
        }

        function show() {
            path = [];
            render(null);
        }

        function load() {
            if (Array.isArray(orgUnitsCache)) {
                return Promise.resolve(orgUnitsCache);
            }
            if (pending) {
                return pending;
            }
            pending = fetchOrgUnits(config.dataUrl)
                .then(function (units) {
                    orgUnitsCache = Array.isArray(units) ? units : [];
                    pending = null;
                    return orgUnitsCache;
                }, function (error) {
                    pending = null;
                    throw error;
                });
            return pending;
        }

        function ensureAndOpen() {
            openDialog();
            if (Array.isArray(orgUnitsCache)) {
                buildTree(orgUnitsCache);
                show();
                return;
            }
            path = [];
            message(t('orgPicker.loading', 'Loading org units…'), 'status');
            load().then(function (units) {
                if (!isOpen()) {
                    return;
                }
                buildTree(units);
                show();
            }).catch(function () {
                var text = t('orgUnitWizard.loadFailed', 'Could not load org units. Please try again.');
                message(text, 'error');
                if (window.GX && typeof window.GX.toast === 'function') {
                    window.GX.toast(text, 'danger');
                }
            });
        }

        openButton.addEventListener('click', ensureAndOpen);

        var closeButtons = Array.prototype.slice.call(dialog.querySelectorAll('[data-orgpicker-close]'));
        var cancelButton = config.cancelButtonId ? document.getElementById(config.cancelButtonId) : null;
        if (cancelButton && closeButtons.indexOf(cancelButton) === -1) {
            closeButtons.push(cancelButton);
        }
        closeButtons.forEach(function (button) {
            button.addEventListener('click', closeDialog);
        });

        if (upButton) {
            upButton.addEventListener('click', goUp);
        }

        // Clicks on the backdrop hit the dialog element itself (the content fills the rest of the box).
        dialog.addEventListener('click', function (event) {
            if (event.target === dialog) {
                closeDialog();
            }
        });

        viewport.addEventListener('keydown', function (event) {
            var current = document.activeElement;
            if (!current || !current.classList || !current.classList.contains('gx-orgpicker__select')) {
                return;
            }
            var selects = Array.prototype.slice.call(viewport.querySelectorAll('.gx-orgpicker__select'));
            var index = selects.indexOf(current);
            if (event.key === 'ArrowDown' && index < selects.length - 1) {
                selects[index + 1].focus();
            } else if (event.key === 'ArrowUp' && index > 0) {
                selects[index - 1].focus();
            } else if (event.key === 'Home') {
                selects[0].focus();
            } else if (event.key === 'End') {
                selects[selects.length - 1].focus();
            } else if (event.key === 'ArrowRight') {
                var drillBtn = current.parentNode.querySelector('[data-orgpicker-drill]');
                if (!drillBtn) {
                    return;
                }
                drillBtn.click();
            } else if (event.key === 'ArrowLeft') {
                if (path.length === 0) {
                    return;
                }
                goUp();
            } else {
                return;
            }
            event.preventDefault();
        });

        return {
            refresh: function () {
                orgUnitsCache = null;
            },
            open: ensureAndOpen,
            close: closeDialog
        };
    }

    window.createOrgUnitWizard = createOrgUnitWizard;
})(window);
