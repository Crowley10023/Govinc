/*
 * assessment-import.js - UI for importing answers from a document (PDF, Word, Excel, text).
 *
 * Flow:
 *   1. "Import answers" opens #assessment-import-dialog (fragments/assessment/import-dialog.html).
 *   2. A file is posted to /assessment/{id}/import/upload (multipart).
 *   3. The server answers with per-control proposals, rendered as table rows with a checkbox,
 *      an answer drop-down and an editable comment per control. A workbook produced by "Export to Excel"
 *      is written back directly on the server and only a result summary is shown.
 *   4. "Apply selected" posts the acknowledged rows to /assessment/{id}/import/apply and reloads the page.
 * Texts: GX.t('<key>', 'English fallback') -> bundle keys js.assessmentImport.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var ui = GX.assessmentUi = GX.assessmentUi || {};
    var maturityAnswers = [];   // [{id, name, rating}] sorted by rating

    function byId(id) { return document.getElementById(id); }

    function setStatus(message, tone) {
        var el = byId('import-status');
        if (!el) return;
        el.textContent = message || '';
        el.classList.toggle('is-error', tone === 'error');
        el.classList.toggle('is-success', tone === 'success');
    }

    function openImport() {
        byId('import-step-upload').hidden = false;
        byId('import-step-review').hidden = true;
        byId('import-step-result').hidden = true;
        byId('import-apply-btn').hidden = true;
        byId('import-proposals-body').innerHTML = '';
        byId('import-summary').textContent = '';
        setStatus('');
        byId('import-analyze-btn').disabled = false;
        var file = byId('import-file-input');
        if (file) file.value = '';
        ui.openDialog('assessment-import-dialog');
    }

    function errorText(body, status) {
        if (body && body.error) return body.error;
        return status ? GX.t('assessmentImport.httpError', 'HTTP {0}', [status]) : GX.t('assessmentImport.unknownError', 'unknown error');
    }

    function runImport() {
        var input = byId('import-file-input');
        if (!input || !input.files || input.files.length === 0) {
            setStatus(GX.t('assessmentImport.chooseFile', 'Please choose a file first.'), 'error');
            return;
        }
        var file = input.files[0];
        var aid = window.assessmentId;
        if (!aid) {
            setStatus(GX.t('assessmentImport.missingId', 'Missing assessment id.'), 'error');
            return;
        }

        var fd = new FormData();
        fd.append('file', file);
        setStatus(GX.t('assessmentImport.reading', 'Reading and analyzing "{0}"…', [file.name]));
        byId('import-analyze-btn').disabled = true;

        GX.fetch('/assessment/' + encodeURIComponent(aid) + '/import/upload', { method: 'POST', body: fd, headers: { 'Accept': 'application/json' } })
            .then(function (r) {
                // Errors are not always JSON (proxy / size limit / expired session answer with HTML or nothing)
                return r.text().then(function (text) {
                    var body = null;
                    try { body = text ? JSON.parse(text) : null; } catch (e) { body = null; }
                    return { ok: r.ok && body !== null, status: r.status, body: body };
                });
            }).then(function (res) {
                byId('import-analyze-btn').disabled = false;
                if (!res.ok) {
                    setStatus(GX.t('assessmentImport.failed', 'Failed: {0}', [errorText(res.body, res.status)]), 'error');
                    return;
                }
                // Excel round-trip: the server already wrote the answers (SSE pushes them into the page)
                if (res.body.directApply) {
                    showDirectApplyResult(res.body);
                    return;
                }
                maturityAnswers = res.body.maturityAnswers || [];
                renderProposals(res.body.proposals || []);
                setStatus(GX.t('assessmentImport.read', 'Read {0} control(s) from "{1}".', [res.body.proposalCount, res.body.fileName]));
            }).catch(function (err) {
                byId('import-analyze-btn').disabled = false;
                setStatus(GX.t('assessmentImport.uploadFailed', 'Upload failed: {0}', [err && err.message ? err.message : err]), 'error');
            });
    }

    function showDirectApplyResult(body) {
        var matched = (body.matched != null) ? body.matched : ((body.answers != null) ? body.answers : (body.applied || 0));
        var written = (body.written != null) ? body.written : ((body.answers != null) ? body.answers : (body.applied || 0));

        byId('import-step-upload').hidden = true;
        byId('import-step-review').hidden = true;
        byId('import-apply-btn').hidden = true;

        byId('import-result-file').textContent = body.fileName || '';
        byId('import-result-rows').textContent = (body.rows != null) ? body.rows : (body.totalRows || 0);
        byId('import-result-matched').textContent = matched;
        byId('import-result-written').textContent = written;
        byId('import-result-comments').textContent = body.comments || 0;
        byId('import-result-skipped').textContent = body.skipped || 0;
        byId('import-step-result').hidden = false;
        setStatus('');
    }

    function cell(content, className) {
        var td = document.createElement('td');
        if (className) td.className = className;
        if (content) td.appendChild(content);
        return td;
    }

    function renderProposals(proposals) {
        var tbody = byId('import-proposals-body');
        tbody.innerHTML = '';
        var exactCount = 0, aiCount = 0, noneCount = 0;

        proposals.forEach(function (p) {
            var tr = document.createElement('tr');
            tr.dataset.controlId = p.controlId;

            var tone, label;
            if (p.matchType === 'EXACT') {
                exactCount++;
                tone = 'success';
                label = GX.t('assessmentImport.source.exact', 'Exact');
            } else if (p.matchType === 'AI') {
                aiCount++;
                tone = 'info';
                label = GX.t('assessmentImport.source.ai', 'AI');
            } else {
                noneCount++;
                tone = 'neutral';
                label = GX.t('assessmentImport.source.none', 'None');
            }

            // Rows with a proposed answer are accepted by default, rows without a match stay unchecked
            var check = document.createElement('input');
            check.type = 'checkbox';
            check.className = 'import-row-check';
            check.checked = p.matchType !== 'NONE';
            check.setAttribute('aria-label', GX.t('assessmentImport.acceptRow', 'Accept {0}', [p.controlName || p.controlReference || '']));

            var source = document.createElement('div');
            var badge = document.createElement('span');
            badge.className = 'gx-badge gx-badge--plain gx-badge--' + tone;
            badge.textContent = label;
            source.appendChild(badge);
            if (typeof p.confidence === 'number') {
                var conf = document.createElement('div');
                conf.className = 'gx-hint';
                conf.textContent = GX.t('assessmentImport.confidence', 'Confidence {0}%', [Math.round(p.confidence * 100)]);
                source.appendChild(conf);
            }

            var control = document.createElement('div');
            var ref = document.createElement('div');
            ref.className = 'gx-table__primary';
            ref.textContent = p.controlReference || '';
            var name = document.createElement('div');
            name.textContent = p.controlName || '';
            control.appendChild(ref);
            control.appendChild(name);

            // First option = not answered, selected when nothing was proposed so that an existing answer is not overwritten
            var select = document.createElement('select');
            select.className = 'gx-select import-row-answer';
            select.setAttribute('aria-label', GX.t('assessmentImport.answerFor', 'Answer for {0}', [p.controlName || p.controlReference || '']));
            var none = document.createElement('option');
            none.value = '';
            none.textContent = GX.t('assessmentImport.notAnswered', '— not answered —');
            none.selected = p.proposedAnswerId === null || p.proposedAnswerId === undefined;
            select.appendChild(none);
            maturityAnswers.forEach(function (a) {
                var opt = document.createElement('option');
                opt.value = a.id;
                opt.textContent = a.name + ' (' + a.rating + '%)';
                opt.selected = a.id === p.proposedAnswerId;
                select.appendChild(opt);
            });

            var commentCell = document.createElement('div');
            var textarea = document.createElement('textarea');
            textarea.className = 'gx-textarea import-row-comment';
            textarea.rows = 3;
            textarea.value = p.comment || '';
            textarea.setAttribute('aria-label', GX.t('assessmentImport.commentFor', 'Comment for {0}', [p.controlName || p.controlReference || '']));
            commentCell.appendChild(textarea);
            if (p.evidence) {
                var details = document.createElement('details');
                details.className = 'gx-import__evidence';
                var summary = document.createElement('summary');
                summary.textContent = GX.t('assessmentImport.evidence', 'Evidence');
                var text = document.createElement('div');
                text.className = 'gx-hint';
                text.textContent = p.evidence;
                details.appendChild(summary);
                details.appendChild(text);
                commentCell.appendChild(details);
            }

            tr.appendChild(cell(check, 'gx-ad-checkcol'));
            tr.appendChild(cell(source));
            tr.appendChild(cell(control));
            tr.appendChild(cell(select));
            tr.appendChild(cell(commentCell));
            tbody.appendChild(tr);
        });

        byId('import-summary').textContent = GX.t('assessmentImport.summary', '{0} control(s) — {1} exact, {2} AI, {3} none',
            [proposals.length, exactCount, aiCount, noneCount]);
        byId('import-step-upload').hidden = true;
        byId('import-step-review').hidden = false;
        byId('import-apply-btn').hidden = false;
    }

    function toggleAll(on) {
        byId('import-proposals-body').querySelectorAll('.import-row-check').forEach(function (cb) { cb.checked = !!on; });
    }

    function applyImport() {
        var aid = window.assessmentId;
        if (!aid) return;

        var items = [];
        byId('import-proposals-body').querySelectorAll('tr').forEach(function (tr) {
            var cb = tr.querySelector('.import-row-check');
            if (!cb || !cb.checked) return;
            var sel = tr.querySelector('.import-row-answer');
            var cmt = tr.querySelector('.import-row-comment');
            var raw = sel ? sel.value : '';
            var ansId = (raw === '' || raw === null) ? null : parseInt(raw, 10);
            if (isNaN(ansId)) ansId = null;
            items.push({ controlId: parseInt(tr.dataset.controlId, 10), answerId: ansId, comment: cmt ? cmt.value : '' });
        });

        if (items.length === 0) {
            setStatus(GX.t('assessmentImport.nothingSelected', 'Nothing selected to apply.'), 'error');
            return;
        }

        var applyBtn = byId('import-apply-btn');
        applyBtn.disabled = true;
        setStatus(GX.t('assessmentImport.applying', 'Applying {0} answer(s)…', [items.length]));

        GX.fetch('/assessment/' + encodeURIComponent(aid) + '/import/apply', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'Accept': 'application/json' },
            body: JSON.stringify({ items: items })
        }).then(function (r) {
            return r.text().then(function (text) {
                var body = null;
                try { body = text ? JSON.parse(text) : null; } catch (e) { body = null; }
                return { ok: r.ok && body !== null, status: r.status, body: body };
            });
        }).then(function (res) {
            applyBtn.disabled = false;
            if (!res.ok) {
                setStatus(GX.t('assessmentImport.applyFailed', 'Apply failed: {0}', [errorText(res.body, res.status)]), 'error');
                return;
            }
            setStatus(GX.t('assessmentImport.applied', 'Applied {0}, skipped {1}. Reloading…', [res.body.applied, res.body.skipped]), 'success');
            setTimeout(function () { window.location.reload(); }, 800);
        }).catch(function (err) {
            applyBtn.disabled = false;
            setStatus(GX.t('assessmentImport.applyFailed', 'Apply failed: {0}', [err && err.message ? err.message : err]), 'error');
        });
    }

    function bind(id, handler) {
        var el = byId(id);
        if (el) el.addEventListener('click', handler);
    }

    document.addEventListener('DOMContentLoaded', function () {
        bind('assessment-import-btn', openImport);
        bind('import-analyze-btn', runImport);
        bind('import-accept-all-btn', function () { toggleAll(true); });
        bind('import-reject-all-btn', function () { toggleAll(false); });
        bind('import-apply-btn', applyImport);
    });
})();
