/*
 * security-controls-orgservice-mapping.js - /security-control/orgservice-mapping: filters and saving the org service of a control.
 * Markup: templates/security-controls-orgservice-mapping.html. Needs the shared GX namespace (GX.t, GX.fetch, GX.toast).
 * Texts: GX.t('controlOrgMapping.*') -> bundle keys js.controlOrgMapping.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};

    function byId(id) { return document.getElementById(id); }
    function rows() { return document.querySelectorAll('.control-row'); }

    var statusTimer = null;

    function setStatus(text, kind) {
        var el = byId('mappingStatus');
        el.textContent = text;
        el.classList.toggle('is-error', kind === 'error');
        el.classList.toggle('is-success', kind === 'success');
        window.clearTimeout(statusTimer);
        if (kind === 'success') statusTimer = window.setTimeout(function () { setStatus('', ''); }, 2500);
    }

    /* ------------------------------------------------------------ data */
    function populateServiceSelectors(services) {
        Array.prototype.forEach.call(document.querySelectorAll('.service-selector'), function (select) {
            var current = select.getAttribute('data-current-service');
            while (select.options.length > 1) select.remove(1);
            services.forEach(function (service) {
                var option = document.createElement('option');
                option.value = service.id;
                option.textContent = service.name;
                select.appendChild(option);
            });
            if (current) select.value = current;
        });
    }

    function loadOrgServices() {
        GX.fetch('/orgservices/all')
            .then(function (response) {
                if (!response.ok) throw new Error('HTTP ' + response.status);
                return response.json();
            })
            .then(populateServiceSelectors)
            .catch(function () {
                GX.toast(GX.t('controlOrgMapping.services.loadFailed', 'Could not load the org services.'), 'danger');
            });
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
                GX.toast(GX.t('controlOrgMapping.catalogs.loadFailed', 'Could not load the security catalogs.'), 'danger');
            });
    }

    function populateDomainFilter() {
        var select = byId('filterDomain');
        var domains = Array.prototype.map.call(rows(), function (row) { return (row.getAttribute('data-domain') || '').trim(); })
            .filter(function (domain) { return domain.length > 0; });
        Array.from(new Set(domains)).sort(function (a, b) { return a.localeCompare(b); }).forEach(function (domain) {
            var option = document.createElement('option');
            option.value = domain;
            option.textContent = domain;
            select.appendChild(option);
        });
    }

    /* ------------------------------------------------------------ filters */
    function applyFilters() {
        var catalog = byId('filterCatalog').value;
        var domain = byId('filterDomain').value;
        var text = byId('filterText').value.toLowerCase();
        var tag = byId('filterTag').value.toLowerCase();
        var visible = 0;
        var total = 0;

        Array.prototype.forEach.call(rows(), function (row) {
            total++;
            var name = (row.getAttribute('data-name') || '').toLowerCase();
            var detail = (row.getAttribute('data-detail') || '').toLowerCase();
            var rowTag = (row.getAttribute('data-tag') || '').toLowerCase();
            var catalogIds = (row.getAttribute('data-catalog-id') || '').split(',');
            var match = (text === '' || name.indexOf(text) !== -1 || detail.indexOf(text) !== -1)
                && (catalog === '' || catalogIds.indexOf(catalog) !== -1)
                && (domain === '' || (row.getAttribute('data-domain') || '') === domain)
                && (tag === '' || rowTag.indexOf(tag) !== -1);
            row.hidden = !match;
            if (match) visible++;
        });

        byId('visibleCount').textContent = GX.t('controlOrgMapping.count', '{0} of {1}', [visible, total]);
        byId('noResults').hidden = visible !== 0;
    }

    function clearFilters() {
        byId('filterText').value = '';
        byId('filterCatalog').value = '';
        byId('filterDomain').value = '';
        byId('filterTag').value = '';
        applyFilters();
    }

    /* ------------------------------------------------------------ save */
    function saveMapping(select) {
        var data = new FormData();
        data.append('controlId', select.getAttribute('data-control-id'));
        data.append('serviceId', select.value || '');
        setStatus(GX.t('common.saving', 'Saving…'), '');
        select.classList.remove('is-saved', 'is-error');

        GX.fetch('/security-control/map-service', { method: 'POST', body: data })
            .then(function (response) {
                if (!response.ok) throw new Error('HTTP ' + response.status);
                return response.json();
            })
            .then(function (result) {
                if (!result || result.success !== true) throw new Error('not successful');
                select.classList.add('is-saved');
                select.setAttribute('data-current-service', select.value || '');
                setStatus(GX.t('controlOrgMapping.save.done', 'Mapping saved.'), 'success');
            })
            .catch(function () {
                select.classList.add('is-error');
                setStatus(GX.t('controlOrgMapping.save.failed', 'Failed to save the mapping.'), 'error');
                GX.toast(GX.t('controlOrgMapping.save.failed', 'Failed to save the mapping.'), 'danger');
            });
    }

    function init() {
        if (!byId('filterText')) return;

        document.addEventListener('change', function (event) {
            if (event.target.matches && event.target.matches('.service-selector')) saveMapping(event.target);
        });
        byId('filterText').addEventListener('input', applyFilters);
        byId('filterCatalog').addEventListener('change', applyFilters);
        byId('filterDomain').addEventListener('change', applyFilters);
        byId('filterTag').addEventListener('input', applyFilters);
        byId('clearFiltersBtn').addEventListener('click', clearFilters);

        loadOrgServices();
        loadCatalogs();
        populateDomainFilter();
    }

    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
})();
