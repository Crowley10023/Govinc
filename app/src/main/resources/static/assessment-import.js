/*
 * assessment-import.js - UI for updating the answers of an assessment from several documents and from the internet
 * (CR-002, reworked by CR-008 point 1).
 *
 * Flow:
 *   1. "Import answers" opens #assessment-import-dialog (fragments/assessment/import-dialog.html).
 *   2a. One or several files are posted to /assessment/{id}/import/upload (multipart, field "file" repeated). A single workbook
 *      produced by "Export to Excel" is written back directly on the server and only a result summary is shown. Every other
 *      upload starts a background run.
 *   2b. "Check internet" (ADMIN / ISM only, enabled when the active AI provider supports web search) asks what to search
 *      for (org unit, assessment name, one free text line - never people) and starts a background run:
 *      POST /assessment/{id}/import/web.
 *   3. The job is polled (/import/jobs/{jobId}): progress per file, then the compile / search stage. The dialog can cancel
 *      (also when it is closed).
 *   4. The result list shows per control what the run did (answer changed, comment updated, conflict, unchanged, skipped,
 *      changed meanwhile, rewrite rejected, failed) with the log note. "Undo this run" restores the previous answers and
 *      comments (POST /import/jobs/{jobId}/undo). The page reloads when the dialog is closed after a change.
 * Texts: GX.t('assessmentImport.<key>', 'English fallback') -> bundle keys js.assessmentImport.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var ui = GX.assessmentUi = GX.assessmentUi || {};
    var currentJob = null;      // { aid, id, kind, timer, failures }
    var lastResult = null;      // last job body that carried a result list
    var webInfo = null;
    var changed = false;        // answers or comments were written or restored: reload when the dialog closes
    var POLL_MS = 800;

    function byId(id) { return document.getElementById(id); }
    function t(key, fallback, params) { return GX.t('assessmentImport.' + key, fallback, params); }

    function setStatus(message, tone) {
        var el = byId('import-status');
        if (!el) return;
        el.textContent = message || '';
        el.classList.toggle('is-error', tone === 'error');
        el.classList.toggle('is-success', tone === 'success');
    }

    function dialog() { return byId('assessment-import-dialog'); }

    function maxFiles() {
        var d = dialog();
        var n = d ? parseInt(d.getAttribute('data-max-files'), 10) : NaN;
        return isNaN(n) ? 10 : n;
    }

    function showStep(name) {
        byId('import-step-upload').hidden = name !== 'upload';
        var web = byId('import-step-web');
        if (web) web.hidden = name !== 'web';
        byId('import-step-progress').hidden = name !== 'progress';
        byId('import-step-review').hidden = name !== 'review';
        byId('import-step-result').hidden = name !== 'result';
        byId('import-undo-btn').hidden = !(name === 'review' && lastResult && lastResult.canUndo);
    }

    function openImport() {
        stopPolling();
        lastResult = null;
        changed = false;
        showStep('upload');
        byId('import-results-body').innerHTML = '';
        byId('import-summary').textContent = '';
        setStatus('');
        byId('import-analyze-btn').disabled = false;
        var file = byId('import-file-input');
        if (file) file.value = '';
        loadWebInfo();
        ui.openDialog('assessment-import-dialog');
    }

    function errorText(body, status) {
        if (body && body.error) return body.error;
        return status ? t('httpError', 'HTTP {0}', [status]) : t('unknownError', 'unknown error');
    }

    function readJson(response) {
        // Errors are not always JSON (proxy / size limit / expired session answer with HTML or nothing)
        return response.text().then(function (text) {
            var body = null;
            try { body = text ? JSON.parse(text) : null; } catch (e) { body = null; }
            return { ok: response.ok && body !== null, status: response.status, body: body };
        });
    }

    function base(aid) { return '/assessment/' + encodeURIComponent(aid) + '/import'; }

    /* --------------------------------------------------------- "Check internet" availability */
    function loadWebInfo() {
        var button = byId('import-web-btn');
        var reason = byId('import-web-reason');
        if (!button) return;
        webInfo = null;
        button.disabled = true;
        reason.hidden = false;
        reason.textContent = t('web.checking', 'Checking whether the AI provider supports web search…');
        GX.fetch(base(window.assessmentId) + '/web/info', { headers: { 'Accept': 'application/json' } })
            .then(readJson).then(function (res) {
                if (!res.ok) {
                    reason.textContent = t('web.unavailable', 'Check internet is not available: {0}', [errorText(res.body, res.status)]);
                    return;
                }
                webInfo = res.body;
                if (webInfo.supported && webInfo.open !== false) {
                    button.disabled = false;
                    reason.hidden = true;
                    reason.textContent = '';
                } else {
                    reason.textContent = t('web.unavailable', 'Check internet is not available: {0}',
                        [webInfo.reason || t('web.unavailableGeneric', 'Check internet is not available.')]);
                }
            }).catch(function () {
                reason.textContent = t('web.unavailableGeneric', 'Check internet is not available.');
            });
    }

    function openWebStep() {
        if (!webInfo || !webInfo.supported) return;
        var notSet = t('web.notSet', '(not set)');
        var orgUnit = byId('import-web-orgunit');
        var name = byId('import-web-name');
        byId('import-web-orgunit-value').textContent = webInfo.orgUnit || notSet;
        byId('import-web-name-value').textContent = webInfo.assessmentName || notSet;
        orgUnit.disabled = !webInfo.orgUnit;
        orgUnit.checked = !!webInfo.orgUnit;
        name.disabled = !webInfo.assessmentName;
        name.checked = false;
        var text = byId('import-web-text');
        text.value = '';
        text.maxLength = webInfo.freeTextMax || 200;
        setStatus('');
        showStep('web');
        (orgUnit.disabled ? text : orgUnit).focus();
    }

    function startWeb(event) {
        event.preventDefault();
        var useOrgUnit = byId('import-web-orgunit').checked;
        var useName = byId('import-web-name').checked;
        var freeText = byId('import-web-text').value.trim();
        if (!useOrgUnit && !useName && !freeText) {
            setStatus(t('web.noSubject', 'Choose at least one attribute or enter a search term.'), 'error');
            return;
        }
        var start = byId('import-web-start');
        start.disabled = true;
        setStatus(t('web.starting', 'Starting the search…'));
        GX.fetch(base(window.assessmentId) + '/web', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'Accept': 'application/json' },
            body: JSON.stringify({ useOrgUnit: useOrgUnit, useAssessmentName: useName, freeText: freeText })
        }).then(readJson).then(function (res) {
            start.disabled = false;
            if (!res.ok) {
                setStatus(errorText(res.body, res.status), 'error');
                return;
            }
            startPolling(window.assessmentId, res.body.jobId, 'WEB', res.body.totalControls || 0, []);
        }).catch(function (err) {
            start.disabled = false;
            setStatus(t('failed', 'Failed: {0}', [err && err.message ? err.message : err]), 'error');
        });
    }

    /* ------------------------------------------------------------- upload */
    function runImport() {
        var input = byId('import-file-input');
        if (!input || !input.files || input.files.length === 0) {
            setStatus(t('chooseFile', 'Please choose a file first.'), 'error');
            return;
        }
        var files = Array.prototype.slice.call(input.files);
        if (files.length > maxFiles()) {
            setStatus(t('tooMany', 'Please choose at most {0} files.', [maxFiles()]), 'error');
            return;
        }
        var aid = window.assessmentId;
        if (!aid) {
            setStatus(t('missingId', 'Missing assessment id.'), 'error');
            return;
        }

        var fd = new FormData();
        files.forEach(function (file) { fd.append('file', file); });
        setStatus(files.length === 1
            ? t('reading', 'Reading and analyzing "{0}"…', [files[0].name])
            : t('reading.many', 'Analysing {0} documents…', [files.length]));
        byId('import-analyze-btn').disabled = true;

        GX.fetch(base(aid) + '/upload', { method: 'POST', body: fd, headers: { 'Accept': 'application/json' } })
            .then(readJson).then(function (res) {
                if (!res.ok) {
                    byId('import-analyze-btn').disabled = false;
                    setStatus(t('failed', 'Failed: {0}', [errorText(res.body, res.status)]), 'error');
                    return;
                }
                // Excel round-trip: the server already wrote the answers (SSE pushes them into the page)
                if (res.body.directApply) {
                    byId('import-analyze-btn').disabled = false;
                    showDirectApplyResult(res.body);
                    return;
                }
                startPolling(aid, res.body.jobId, 'DOCUMENTS', res.body.totalControls || 0, res.body.files || []);
            }).catch(function (err) {
                byId('import-analyze-btn').disabled = false;
                setStatus(t('uploadFailed', 'Upload failed: {0}', [err && err.message ? err.message : err]), 'error');
            });
    }

    function showDirectApplyResult(body) {
        var matched = (body.matched != null) ? body.matched : ((body.answers != null) ? body.answers : (body.applied || 0));
        var written = (body.written != null) ? body.written : ((body.answers != null) ? body.answers : (body.applied || 0));

        showStep('result');
        byId('import-result-file').textContent = body.fileName || '';
        byId('import-result-rows').textContent = (body.rows != null) ? body.rows : (body.totalRows || 0);
        byId('import-result-matched').textContent = matched;
        byId('import-result-written').textContent = written;
        byId('import-result-comments').textContent = body.comments || 0;
        byId('import-result-skipped').textContent = body.skipped || 0;
        setStatus('');
    }

    /* ------------------------------------------------- background job */
    function stopPolling() {
        if (currentJob && currentJob.timer) clearTimeout(currentJob.timer);
        currentJob = null;
    }

    function startPolling(aid, jobId, kind, total, fileNames) {
        stopPolling();
        currentJob = { aid: aid, id: jobId, kind: kind, total: total, timer: null, failures: 0 };
        lastResult = null;
        showStep('progress');
        byId('import-cancel-btn').disabled = false;
        setStatus(kind === 'WEB' ? t('web.searching', 'Searching the internet and updating the answers…')
            : (fileNames.length === 1 ? t('reading', 'Reading and analyzing "{0}"…', [fileNames[0]])
                : t('reading.many', 'Analysing {0} documents…', [fileNames.length])));
        updateProgress({
            state: 'QUEUED', percent: 0, kind: kind,
            files: fileNames.map(function (name) { return { name: name, state: 'QUEUED', done: 0, total: total }; })
        });
        poll(currentJob);
    }

    function poll(job) {
        GX.fetch(base(job.aid) + '/jobs/' + encodeURIComponent(job.id), { headers: { 'Accept': 'application/json' } })
            .then(readJson).then(function (res) {
                if (currentJob !== job) return;
                if (!res.ok) {
                    if (res.status === 404) return jobLost();
                    return retryPoll(job);
                }
                job.failures = 0;
                var state = res.body.state;
                if (state === 'DONE') return showResult(res.body);
                if (state === 'FAILED') return jobFailed(res.body);
                if (state === 'CANCELLED') return res.body.results ? showResult(res.body) : jobCancelled();
                updateProgress(res.body);
                job.timer = setTimeout(function () { poll(job); }, POLL_MS);
            }).catch(function () {
                if (currentJob === job) retryPoll(job);
            });
    }

    function retryPoll(job) {
        job.failures++;
        if (job.failures >= 5) return jobLost();
        job.timer = setTimeout(function () { poll(job); }, POLL_MS * 2);
    }

    function backToUpload(message, tone) {
        stopPolling();
        showStep('upload');
        byId('import-analyze-btn').disabled = false;
        setStatus(message, tone);
        loadWebInfo();
    }

    function jobLost() {
        backToUpload(t('jobLost', 'The run could not be followed any more. Please start it again.'), 'error');
    }

    function jobFailed(body) {
        backToUpload(t('failed', 'Failed: {0}', [errorText(body, 0)]), 'error');
    }

    function jobCancelled() {
        backToUpload(t('cancelled', 'Run cancelled.'));
    }

    function fileText(file) {
        var state = file.state || 'QUEUED';
        if (state === 'ANALYSING') return t('file.ANALYSING', 'Analysing: {0} of {1} controls', [file.done || 0, file.total || 0]);
        if (state === 'FAILED') return t('file.FAILED', 'Failed: {0}', [file.error || t('unknownError', 'unknown error')]);
        return t('file.' + state, state);
    }

    function updateProgress(body) {
        var percent = Math.max(0, Math.min(100, body.percent || 0));
        byId('import-progress-bar').style.width = percent + '%';
        byId('import-progress-value').textContent = percent + '%';
        byId('import-progress-track').setAttribute('aria-valuenow', String(percent));

        var list = byId('import-files');
        var files = body.files || [];
        list.hidden = files.length === 0;
        list.innerHTML = '';
        files.forEach(function (file) {
            var li = document.createElement('li');
            var name = document.createElement('span');
            name.textContent = file.name;
            var state = document.createElement('span');
            state.className = 'gx-hint';
            state.textContent = fileText(file);
            li.appendChild(name);
            li.appendChild(state);
            list.appendChild(li);
        });

        var detail = byId('import-progress-detail');
        if (body.state === 'COMPILING') detail.textContent = t('progress.compiling', 'Comparing the findings with the current answers and comments…');
        else if (body.state === 'SEARCHING') detail.textContent = t('web.searching', 'Searching the internet and updating the answers…');
        else if (body.state === 'EXTRACTING' || body.state === 'QUEUED') detail.textContent = t('progress.extracting', 'Reading the document…');
        else detail.textContent = t('progress.percent', '{0}% done', [percent]);
    }

    function cancelJob() {
        var job = currentJob;
        if (!job) return;
        byId('import-cancel-btn').disabled = true;
        setStatus(t('cancelling', 'Cancelling…'));
        GX.fetch(base(job.aid) + '/jobs/' + encodeURIComponent(job.id) + '/cancel', { method: 'POST', headers: { 'Accept': 'application/json' } })
            .catch(function () { /* the next poll reports the state */ });
    }

    /* ------------------------------------------------------ result list */
    var STATUS_VIEW = {
        UNCHANGED: 'neutral',
        ANSWER_CHANGED: 'success',
        COMMENT_UPDATED: 'info',
        CONFLICT: 'warning',
        SKIPPED: 'neutral',
        CHANGED_MEANWHILE: 'warning',
        REWRITE_REJECTED: 'danger',
        FAILED: 'danger'
    };
    var ATTENTION = { CONFLICT: 1, CHANGED_MEANWHILE: 1, REWRITE_REJECTED: 1, FAILED: 1 };

    function number(value) {
        try { return new Intl.NumberFormat(document.documentElement.lang || undefined).format(value); } catch (e) { return String(value); }
    }

    function showResult(body) {
        stopPolling();
        lastResult = body;
        var summary = body.summary || {};
        if ((summary.written || 0) > 0) changed = true;
        renderNotices(body);
        byId('import-web-notice').hidden = body.kind !== 'WEB';
        renderReport(summary, body);
        renderResults(body.results || []);
        byId('import-filter').value = 'all';
        applyFilter();
        byId('import-undo-hint').hidden = !body.canUndo;
        showStep('review');
        setStatus(body.cancelled ? t('result.cancelled', 'The run was cancelled. The controls listed as changed were written; you can undo them.')
            : t('result.finished', 'Run finished: {0} control(s) changed.', [summary.written || 0]), 'success');
        var heading = byId('import-report-title');
        heading.tabIndex = -1;
        heading.focus();
    }

    function renderNotices(body) {
        var box = byId('import-notices');
        box.innerHTML = '';
        (body.notices || []).forEach(function (notice) {
            var alert = document.createElement('div');
            alert.className = 'gx-alert gx-alert--warning';
            alert.setAttribute('role', 'status');
            var text = document.createElement('div');
            text.className = 'gx-alert__body';
            text.textContent = notice.message;
            alert.appendChild(text);
            box.appendChild(alert);
        });
        box.hidden = !(body.notices && body.notices.length);
    }

    function renderReport(s, body) {
        function set(id, value) { byId(id).textContent = number(value || 0); }
        set('import-rep-total', s.total);
        set('import-rep-answer', s.answerChanged);
        set('import-rep-comment', s.commentUpdated);
        set('import-rep-conflict', s.conflict);
        set('import-rep-unchanged', s.unchanged);
        set('import-rep-skipped', s.skipped);
        set('import-rep-meanwhile', s.changedMeanwhile);
        set('import-rep-rejected', s.rewriteRejected);
        set('import-rep-failed', s.failed);
        set('import-rep-sources', body.sourcesUsed);
        var attention = (s.conflict || 0) + (s.changedMeanwhile || 0) + (s.rewriteRejected || 0) + (s.failed || 0);
        byId('import-summary').textContent = t('result.summary', '{0} control(s): {1} answer(s) changed, {2} comment(s) updated, {3} unchanged, {4} need attention',
            [number(s.total || 0), number(s.answerChanged || 0), number(s.commentUpdated || 0), number((s.unchanged || 0) + (s.skipped || 0)), number(attention)]);
    }

    function textDiv(className, text) {
        var div = document.createElement('div');
        if (className) div.className = className;
        div.textContent = text;
        return div;
    }

    function cell(content) {
        var td = document.createElement('td');
        if (content) td.appendChild(content);
        return td;
    }

    function renderResults(results) {
        var tbody = byId('import-results-body');
        tbody.innerHTML = '';
        results.forEach(function (r) {
            var tr = document.createElement('tr');
            tr.dataset.controlId = r.controlId;
            tr.dataset.status = r.status;
            tr.dataset.written = r.written ? '1' : '';

            var control = document.createElement('div');
            control.appendChild(textDiv('gx-table__primary', r.controlReference || ''));
            control.appendChild(textDiv('', r.controlName || ''));

            var result = document.createElement('div');
            var badge = document.createElement('span');
            badge.className = 'gx-badge gx-badge--plain gx-badge--' + (STATUS_VIEW[r.status] || 'neutral');
            badge.textContent = t('status.' + r.status, r.status);
            result.appendChild(badge);
            if (r.restored === true) result.appendChild(textDiv('gx-hint', t('result.restored', 'Restored')));
            else if (r.restored === false) result.appendChild(textDiv('gx-hint is-error', t('result.notRestored', 'Not restored (edited since)')));

            var answer = document.createElement('div');
            if (r.status === 'ANSWER_CHANGED') {
                answer.textContent = t('result.answer', '{0} → {1}', [r.oldAnswerName || t('result.noAnswer', 'none'), r.newAnswerName || '']);
            } else if (r.status !== 'SKIPPED') {
                answer.textContent = t('result.answerKept', 'Answer unchanged');
            }

            var note = document.createElement('div');
            if (r.logNote) note.appendChild(textDiv('gx-import__note', r.logNote));
            if (r.reason) note.appendChild(textDiv('gx-hint', t('reason.' + r.reason, r.reason)));

            tr.appendChild(cell(control));
            tr.appendChild(cell(result));
            tr.appendChild(cell(answer));
            tr.appendChild(cell(note));
            tbody.appendChild(tr);
        });
    }

    function matchesFilter(tr, filter) {
        var status = tr.dataset.status;
        switch (filter) {
            case 'changed': return tr.dataset.written === '1';
            case 'attention': return !!ATTENTION[status];
            case 'unchanged': return status === 'UNCHANGED' || status === 'SKIPPED';
            default: return true;
        }
    }

    function applyFilter() {
        var filter = byId('import-filter').value;
        var visible = 0;
        byId('import-results-body').querySelectorAll('tr').forEach(function (tr) {
            var show = matchesFilter(tr, filter);
            tr.hidden = !show;
            if (show) visible++;
        });
        byId('import-filter-empty').hidden = visible !== 0;
    }

    /* ------------------------------------------------------------ undo */
    function undoRun() {
        var result = lastResult;
        if (!result || !result.canUndo || !window.assessmentId) return;
        var count = (result.summary && result.summary.written) || 0;
        GX.confirm({
            title: t('undo.title', 'Undo this run?'),
            message: t('undo.message', 'The previous answers and comments of the {0} control(s) this run changed will be restored. Controls that were edited since stay as they are.', [count]),
            confirmLabel: t('undo.confirm', 'Undo run'),
            danger: true
        }).then(function (yes) {
            if (!yes) return;
            var button = byId('import-undo-btn');
            button.disabled = true;
            GX.fetch(base(window.assessmentId) + '/jobs/' + encodeURIComponent(result.jobId) + '/undo', { method: 'POST', headers: { 'Accept': 'application/json' } })
                .then(readJson).then(function (res) {
                    button.disabled = false;
                    if (!res.ok) {
                        setStatus(t('undo.failed', 'Undo failed: {0}', [errorText(res.body, res.status)]), 'error');
                        return;
                    }
                    changed = true;
                    lastResult = res.body;
                    renderResults(res.body.results || []);
                    applyFilter();
                    byId('import-undo-btn').hidden = true;
                    byId('import-undo-hint').hidden = true;
                    setStatus(t('undo.done', 'Restored {0} control(s); {1} not restored because they were edited since; {2} failed.',
                        [res.body.restored || 0, res.body.skipped || 0, res.body.failed || 0]), 'success');
                }).catch(function (err) {
                    button.disabled = false;
                    setStatus(t('undo.failed', 'Undo failed: {0}', [err && err.message ? err.message : err]), 'error');
                });
        });
    }

    function bind(id, event, handler) {
        var el = byId(id);
        if (el) el.addEventListener(event, handler);
    }

    document.addEventListener('DOMContentLoaded', function () {
        bind('assessment-import-btn', 'click', openImport);
        bind('import-analyze-btn', 'click', runImport);
        bind('import-cancel-btn', 'click', cancelJob);
        bind('import-undo-btn', 'click', undoRun);
        bind('import-web-btn', 'click', openWebStep);
        bind('import-step-web', 'submit', startWeb);
        bind('import-web-back', 'click', function () { setStatus(''); showStep('upload'); byId('import-web-btn').focus(); });
        bind('import-filter', 'change', applyFilter);
        // Closing the dialog while a run is active cancels it (the AI quota is not wasted on a result nobody sees);
        // after changes the page is reloaded so that the answers and comments are shown
        var d = dialog();
        if (d) d.addEventListener('close', function () {
            if (currentJob) {
                cancelJob();
                stopPolling();
            }
            if (changed) {
                changed = false;
                window.location.reload();
            }
        });
    });
})();
