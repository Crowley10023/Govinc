/*
 * orgservice-assessment.js - /orgservice-assessment/edit/{orgServiceId}: filters, applicable / percent / comment saving,
 * maturity model answer mode and "copy link". Shared behaviour (saving, maturity models, AI guide) lives in osa-common.js,
 * version handling in static/osa-versions.js. Markup: templates/orgservice-assessment.html.
 * Texts: GX.t('osa.*') -> bundle keys js.osa.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};

    function byId(id) { return document.getElementById(id); }
    function rows() { return document.querySelectorAll('.control-row'); }

    var COMMENT_DELAY = 650;
    var PERCENT_DELAY = 500;

    /* ------------------------------------------------------------ filters */
    function applyFilters() {
        var catalog = byId('filterCatalog').value;
        var text = byId('filterText').value.toLowerCase();
        var onlyApplicable = byId('filterRated').checked;
        var hideLinked = byId('hideRatedByAnother').checked;
        var visible = 0;
        var total = 0;

        Array.prototype.forEach.call(rows(), function (row) {
            total++;
            var name = row.querySelector('.control-name').textContent.toLowerCase();
            var detail = row.querySelector('.control-detail').textContent.toLowerCase();
            var checkbox = row.querySelector('.control-applicable');
            var match = (text === '' || name.indexOf(text) !== -1 || detail.indexOf(text) !== -1)
                && (!onlyApplicable || checkbox.checked)
                && (!hideLinked || !checkbox.disabled)
                && (catalog === '' || row.getAttribute('data-catalog-id') === catalog);
            row.hidden = !match;
            if (match) visible++;
        });

        byId('visibleCount').textContent = GX.t('osa.count', '{0} of {1}', [visible, total]);
        var empty = byId('noResults');
        if (empty) empty.hidden = visible !== 0;
    }

    function clearFilters() {
        byId('filterText').value = '';
        byId('filterRated').checked = false;
        byId('hideRatedByAnother').checked = false;
        byId('filterCatalog').value = '';
        byId('maturityModelSelect').value = '';
        GX.osa.setModel(null);
        applyFilters();
    }

    function loadCatalogs() {
        var select = byId('filterCatalog');
        GX.fetch('/security-catalog/api')
            .then(function (response) {
                if (!response.ok) throw new Error('HTTP ' + response.status);
                return response.json();
            })
            .then(function (catalogs) {
                catalogs.forEach(function (catalog) {
                    var option = document.createElement('option');
                    option.value = catalog.id;
                    option.textContent = catalog.name;
                    select.appendChild(option);
                });
            })
            .catch(function () {
                GX.toast(GX.t('osa.catalogs.loadFailed', 'Could not load the security catalogs.'), 'danger');
            });
    }

    /* ------------------------------------------------------------ row state */
    // Percent / answer are only editable for applicable controls that are not answered by another org service.
    function updatePercentFieldState(row) {
        // A past version is read-only (static/osa-versions.js disables the row controls)
        if (window.OSA_READONLY) return;
        var checkbox = row.querySelector('.control-applicable');
        var percent = row.querySelector('.control-percent');
        var answer = row.querySelector('.control-answer');
        var locked = checkbox.disabled;
        if (!checkbox.checked && !locked) {
            percent.disabled = true;
            answer.disabled = true;
            percent.value = '0';
            answer.value = '';
        } else {
            percent.disabled = locked;
            answer.disabled = locked;
        }
    }

    function onApplicableChange(checkbox) {
        var row = checkbox.closest('.control-row');
        var controlId = row.getAttribute('data-control-id');
        var percent = GX.osa.model ? (row.querySelector('.control-answer').value || '0') : row.querySelector('.control-percent').value;
        updatePercentFieldState(row);
        GX.osa.refreshRowMode(row);
        GX.osa.saveControl(controlId, checkbox.checked, percent);
        applyFilters();
    }

    /* ------------------------------------------------------------ copy link */
    function copyText(text) {
        if (navigator.clipboard && navigator.clipboard.writeText) {
            return navigator.clipboard.writeText(text).catch(function () { return fallbackCopy(text); });
        }
        return fallbackCopy(text);
    }

    function fallbackCopy(text) {
        return new Promise(function (resolve, reject) {
            var area = document.createElement('textarea');
            area.value = text;
            area.setAttribute('readonly', '');
            area.className = 'gx-sr-only';
            document.body.appendChild(area);
            area.select();
            try {
                if (document.execCommand('copy')) resolve(); else reject(new Error('copy failed'));
            } catch (e) {
                reject(e);
            } finally {
                document.body.removeChild(area);
            }
        });
    }

    function copySimpleViewUrl() {
        var url = window.location.origin + '/orgservice-assessment/simple/' + document.querySelector('#assessmentForm input[name="orgServiceId"]').value;
        copyText(url).then(function () {
            GX.toast(GX.t('osa.copy.done', 'Link copied to clipboard.'), 'success');
        }, function () {
            GX.toast(GX.t('osa.copy.failed', 'Could not copy: {0}', [url]), 'danger');
        });
    }

    /* ------------------------------------------------------------ start */
    function init() {
        var commentTimers = {};
        var percentTimers = {};

        byId('assessmentForm').addEventListener('submit', function (event) { event.preventDefault(); });

        document.addEventListener('change', function (event) {
            var target = event.target;
            if (target.matches('.control-applicable')) {
                onApplicableChange(target);
            } else if (target.matches('.control-percent')) {
                var row = target.closest('.control-row');
                var controlId = row.getAttribute('data-control-id');
                window.clearTimeout(percentTimers[controlId]);
                percentTimers[controlId] = window.setTimeout(function () {
                    GX.osa.saveControl(controlId, row.querySelector('.control-applicable').checked, target.value);
                }, PERCENT_DELAY);
            }
        });

        document.addEventListener('input', function (event) {
            var textarea = event.target;
            if (!textarea.matches || !textarea.matches('.control-comment')) return;
            var controlId = textarea.getAttribute('data-control-id');
            window.clearTimeout(commentTimers[controlId]);
            textarea.classList.remove('is-pending');
            commentTimers[controlId] = window.setTimeout(function () {
                // As before, a completely cleared comment is not sent
                if (textarea.value.length === 0) return;
                textarea.classList.add('is-pending');
                GX.osa.saveComment(controlId, textarea.value).then(function () { textarea.classList.remove('is-pending'); });
            }, COMMENT_DELAY);
        });

        byId('filterText').addEventListener('input', applyFilters);
        byId('filterRated').addEventListener('change', applyFilters);
        byId('hideRatedByAnother').addEventListener('change', applyFilters);
        byId('filterCatalog').addEventListener('change', applyFilters);
        byId('clearFiltersBtn').addEventListener('click', clearFilters);
        byId('copyLinkBtn').addEventListener('click', copySimpleViewUrl);

        Array.prototype.forEach.call(rows(), updatePercentFieldState);
        Array.prototype.forEach.call(rows(), GX.osa.refreshRowMode);
        applyFilters();
        GX.osa.loadModels();
        loadCatalogs();
    }

    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
})();
