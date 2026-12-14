/*
 * assessment-review.js - CR-008 points 2 and 6 on /assessment/{id}:
 *  - copy button of the assessment ID in the top bar,
 *  - "Return for rework" dialog (POST /assessment/{id}/return-for-rework),
 *  - status history popup (GET /assessment/{id}/status-history),
 *  - the note field of the generic "Change status" dialog (required for REVIEW -> OPEN).
 * Markup: assessment-details.html, fragments/assessment/review-dialogs.html, dialogs.html.
 * Texts: GX.t('<key>', 'English fallback') -> bundle keys js.assessmentDetails.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};

    function byId(id) { return document.getElementById(id); }
    function t(key, fallback, params) { return GX.t(key, fallback, params); }

    /* ------------------------------------------------------------ assessment ID */
    function initCopyId() {
        var btn = byId('assessment-id-copy');
        var valueEl = byId('assessment-id-value');
        var status = byId('assessment-id-copy-status');
        if (!btn || !valueEl) return;
        var text = valueEl.textContent.trim();

        function copied() {
            status.textContent = t('assessmentDetails.id.copied', 'Copied!');
            setTimeout(function () { status.textContent = ''; }, 2000);
        }
        function fallbackCopy() {
            var ta = document.createElement('textarea');
            ta.value = text;
            ta.className = 'gx-sr-only';
            document.body.appendChild(ta);
            ta.select();
            try { document.execCommand('copy'); } catch (e) { /* the status below stays empty */ }
            document.body.removeChild(ta);
            copied();
        }
        btn.addEventListener('click', function () {
            if (navigator.clipboard && navigator.clipboard.writeText) {
                navigator.clipboard.writeText(text).then(copied).catch(fallbackCopy);
            } else {
                fallbackCopy();
            }
        });
    }

    /* --------------------------------------------------------- return for rework */
    function initReturn() {
        var form = byId('return-form');
        if (!form) return;
        var note = byId('return-note');
        var noteError = byId('return-note-error');
        var error = byId('return-error');
        var count = byId('return-note-count');
        var max = parseInt(form.getAttribute('data-max-note'), 10) || 2000;
        var extend = byId('return-extend');
        var days = byId('return-days');
        var confirmBtn = byId('return-confirm-btn');

        function updateCount() {
            if (count) count.textContent = t('assessmentDetails.return.count', '{0} / {1}', [note.value.length, max]);
        }
        function syncDays() {
            if (extend && days) days.disabled = !extend.checked;
        }
        note.addEventListener('input', function () { noteError.hidden = true; updateCount(); });
        if (extend) extend.addEventListener('change', syncDays);
        updateCount();
        syncDays();

        byId('return-dialog').addEventListener('close', function () { error.hidden = true; noteError.hidden = true; });

        form.addEventListener('submit', function (event) {
            event.preventDefault();
            error.hidden = true;
            var text = note.value.trim();
            if (!text) {
                noteError.textContent = t('assessmentDetails.return.noteRequired', 'Please enter a note for the interviewees.');
                noteError.hidden = false;
                note.focus();
                return;
            }
            var extendDays = null;
            if (extend && extend.checked) {
                extendDays = parseInt(days.value, 10);
                var limit = parseInt(days.max, 10) || 90;
                if (!(extendDays >= 1 && extendDays <= limit)) {
                    error.textContent = t('assessmentDetails.return.daysInvalid', 'Enter a number of days between 1 and {0}.', [limit]);
                    error.hidden = false;
                    days.focus();
                    return;
                }
            }
            confirmBtn.disabled = true;
            GX.fetch('/assessment/' + window.assessmentId + '/return-for-rework', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ note: text, extendLinkDays: extendDays })
            }).then(function (r) {
                return r.json().catch(function () { return {}; }).then(function (data) { return { ok: r.ok, data: data }; });
            }).then(function (res) {
                if (!res.ok) {
                    confirmBtn.disabled = false;
                    error.textContent = res.data.message || t('assessmentDetails.return.failed', 'The assessment could not be returned. Please try again.');
                    error.hidden = false;
                    return;
                }
                GX.toast(t('assessmentDetails.return.done', 'The assessment was returned for rework.'), 'success');
                window.location.reload();
            }).catch(function () {
                confirmBtn.disabled = false;
                error.textContent = t('assessmentDetails.return.failed', 'The assessment could not be returned. Please try again.');
                error.hidden = false;
            });
        });
    }

    /* ----------------------------------------------------------- status history */
    function formatDate(iso) {
        var date = new Date(iso);
        if (isNaN(date.getTime())) return iso || '';
        return date.toLocaleString(document.documentElement.lang || undefined, { dateStyle: 'medium', timeStyle: 'short' });
    }

    function cell(text) {
        var td = document.createElement('td');
        td.textContent = text == null ? '' : text;
        return td;
    }

    function initHistory() {
        var dialog = byId('status-history-dialog');
        var opener = byId('status-history-btn');
        if (!dialog || !opener) return;
        var status = byId('status-history-status');
        var wrap = byId('status-history-wrap');
        var body = byId('status-history-body');

        opener.addEventListener('click', function () {
            wrap.hidden = true;
            body.textContent = '';
            status.textContent = t('assessmentDetails.history.loading', 'Loading…');
            GX.fetch('/assessment/' + window.assessmentId + '/status-history').then(function (r) {
                if (!r.ok) throw new Error('history');
                return r.json();
            }).then(function (data) {
                var entries = data.entries || [];
                if (!entries.length) {
                    status.textContent = t('assessmentDetails.history.empty', 'No status change has been recorded yet.');
                    return;
                }
                status.textContent = t('assessmentDetails.history.count', '{0} status change(s).', [entries.length]);
                entries.forEach(function (entry) {
                    var tr = document.createElement('tr');
                    tr.appendChild(cell(formatDate(entry.at)));
                    tr.appendChild(cell(t('assessmentDetails.history.fromTo', '{0} → {1}', [entry.fromLabel, entry.toLabel])));
                    tr.appendChild(cell(entry.actor));
                    var noteCell = cell(entry.note || '—');
                    noteCell.className = 'gx-ad-history__note';
                    tr.appendChild(noteCell);
                    body.appendChild(tr);
                });
                wrap.hidden = false;
            }).catch(function () {
                status.textContent = t('assessmentDetails.history.failed', 'The history could not be loaded.');
            });
        });
    }

    /* ------------------------------------------------ generic "Change status" dialog */
    function initChangeStatusNote() {
        var field = byId('change-status-note-field');
        var select = byId('change-status-select');
        if (!field || !select) return;
        var textarea = byId('change-status-note');
        var error = byId('change-status-note-error');
        var form = select.form;

        function sync() {
            var needsNote = select.value === 'OPEN';
            field.hidden = !needsNote;
            textarea.disabled = !needsNote;
            if (!needsNote) error.hidden = true;
        }
        select.addEventListener('change', sync);
        textarea.addEventListener('input', function () { error.hidden = true; });
        form.addEventListener('submit', function (event) {
            if (select.value === 'OPEN' && !textarea.value.trim()) {
                event.preventDefault();
                error.textContent = t('assessmentDetails.return.noteRequired', 'Please enter a note for the interviewees.');
                error.hidden = false;
                textarea.focus();
            }
        });
        sync();
    }

    document.addEventListener('DOMContentLoaded', function () {
        initCopyId();
        initReturn();
        initHistory();
        initChangeStatusNote();
    });
})();
