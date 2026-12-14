/*
 * assessment-cia.js - CR-008 point 3 on /assessment/{id}: the "Protection needs (CIA)" block and its editing dialog.
 * Data: data-cia of #cia-block (CiaService view); PUT /assessment/{id}/cia {confidentiality, integrity, availability}.
 * Needs ui/cia.js and Chart.js. Texts: GX.t('cia.*') -> bundle keys js.cia.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};

    function byId(id) { return document.getElementById(id); }
    function t(key, fallback, params) { return GX.t(key, fallback, params); }

    document.addEventListener('DOMContentLoaded', function () {
        var block = byId('cia-block');
        if (!block || !GX.cia) return;
        var cfg;
        try { cfg = JSON.parse(block.getAttribute('data-cia')); } catch (e) { return; }
        GX.cia.fillBlock(block, cfg);

        var dialog = byId('cia-dialog');
        var editBtn = byId('cia-edit-btn');
        if (!dialog || !editBtn) return;
        var form = byId('cia-form');
        var error = byId('cia-error');
        var saveBtn = byId('cia-save-btn');
        var preview = byId('cia-preview-chart');
        var previewCriticality = byId('cia-preview-criticality');
        var editor = null;

        function previewValues(values) {
            GX.cia.drawChart(preview, cfg, values);
            var level = GX.cia.criticalityOf(cfg, values);
            previewCriticality.textContent = '';
            var label = document.createElement('span');
            label.className = 'gx-cia-chip__axis';
            label.textContent = cfg.criticalityLabel;
            var badge = document.createElement('span');
            badge.className = 'gx-badge' + (level ? ' gx-badge--warning' : ' gx-badge--neutral');
            badge.textContent = GX.cia.levelLabel(cfg, level);
            previewCriticality.appendChild(label);
            previewCriticality.appendChild(badge);
        }

        function open() {
            error.hidden = true;
            saveBtn.disabled = false;
            editor = GX.cia.buildEditor(byId('cia-groups'), cfg, cfg.values, previewValues);
            if (!dialog.open) dialog.showModal();
            previewValues(editor.get());
            var first = dialog.querySelector('.gx-cia-seg input:checked');
            if (first) first.focus();
        }

        editBtn.addEventListener('click', open);

        form.addEventListener('submit', function (event) {
            event.preventDefault();
            var values = editor.get();
            error.hidden = true;
            saveBtn.disabled = true;
            GX.fetch('/assessment/' + window.assessmentId + '/cia', {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(values)
            }).then(function (r) {
                return r.json().catch(function () { return {}; }).then(function (data) { return { ok: r.ok, data: data }; });
            }).then(function (res) {
                saveBtn.disabled = false;
                if (!res.ok) {
                    error.textContent = res.data.message || t('cia.saveFailed', 'The protection needs could not be saved. Please try again.');
                    error.hidden = false;
                    return;
                }
                cfg = res.data;
                block.setAttribute('data-cia', JSON.stringify(cfg));
                GX.cia.fillBlock(block, cfg);
                dialog.close();
                GX.toast(t('cia.saved', 'The protection needs were saved.'), 'success');
                editBtn.focus();
            }).catch(function () {
                saveBtn.disabled = false;
                error.textContent = t('cia.saveFailed', 'The protection needs could not be saved. Please try again.');
                error.hidden = false;
            });
        });
    });
})();
