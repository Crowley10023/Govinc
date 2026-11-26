/*
 * orgservice-assessment-simple.js - /orgservice-assessment/simple/{orgServiceId}: filter, percent / comment saving.
 * Shared behaviour (saving, maturity models, AI guide) lives in osa-common.js, versions in static/osa-versions.js,
 * the e-mail dialog in osa-email.js. Markup: templates/orgservice-assessment-simple.html.
 * Texts: GX.t('osaSimple.*') -> bundle keys js.osaSimple.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var COMMENT_DELAY = 650;

    function byId(id) { return document.getElementById(id); }
    function rows() { return document.querySelectorAll('.control-row'); }

    function applyFilter() {
        var query = byId('filterText').value.toLowerCase();
        var visible = 0;
        var total = 0;
        Array.prototype.forEach.call(rows(), function (row) {
            total++;
            var name = row.querySelector('.control-name').textContent.toLowerCase();
            var detail = row.querySelector('.control-detail').textContent.toLowerCase();
            var show = !query || name.indexOf(query) !== -1 || detail.indexOf(query) !== -1;
            row.hidden = !show;
            if (show) visible++;
        });
        byId('visibleCount').textContent = GX.t('osaSimple.count', '{0} of {1}', [visible, total]);
        byId('noControls').hidden = visible !== 0;
    }

    function init() {
        var timers = {};

        byId('assessmentForm').addEventListener('submit', function (event) { event.preventDefault(); });
        byId('filterText').addEventListener('input', applyFilter);

        document.addEventListener('change', function (event) {
            var input = event.target;
            if (!input.matches || !input.matches('.control-percent')) return;
            var row = input.closest('.control-row');
            GX.osa.saveControl(row.getAttribute('data-control-id'), true, input.value);
        });

        document.addEventListener('input', function (event) {
            var textarea = event.target;
            if (!textarea.matches || !textarea.matches('.control-comment')) return;
            var controlId = textarea.getAttribute('data-control-id');
            window.clearTimeout(timers[controlId]);
            textarea.classList.add('is-pending');
            timers[controlId] = window.setTimeout(function () {
                GX.osa.saveComment(controlId, textarea.value).then(function () { textarea.classList.remove('is-pending'); });
            }, COMMENT_DELAY);
        });

        Array.prototype.forEach.call(rows(), GX.osa.refreshRowMode);
        GX.osa.loadModels();
    }

    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
})();
