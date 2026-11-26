/*
 * assessment-import.js - UI for importing answers from a document (PDF, Word, Excel, text).
 *
 * Flow:
 *   1. "Import answers" opens #assessment-import-dialog (fragments/assessment/import-dialog.html).
 *   2. A file is posted to /assessment/{id}/import/upload (multipart). A workbook produced by "Export to Excel" is written
 *      back directly on the server and only a result summary is shown. Every other document starts a background job.
 *   3. The job is polled (/import/jobs/{jobId}); the dialog shows progress and can cancel (also when it is closed).
 *   4. When the job is done the result report (answered high / low, comment only, not covered, failed, share of the document
 *      analysed), the notices and the review table are shown. Rows with a high confidence answer are pre-selected.
 *   5. "Apply selected" posts the acknowledged rows to /import/apply; existing answers and comments are kept unless
 *      "Replace existing" is ticked. The page reloads afterwards.
 * Texts: GX.t('<key>', 'English fallback') -> bundle keys js.assessmentImport.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var ui = GX.assessmentUi = GX.assessmentUi || {};
    var maturityAnswers = [];   // [{id, name, rating}] sorted by rating
    var currentJob = null;      // { id, timer, failures }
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

    function showStep(name) {
        byId('import-step-upload').hidden = name !== 'upload';
        byId('import-step-progress').hidden = name !== 'progress';
        byId('import-step-review').hidden = name !== 'review';
        byId('import-step-result').hidden = name !== 'result';
        byId('import-apply-btn').hidden = name !== 'review';
    }

    function openImport() {
        stopPolling();
        showStep('upload');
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

    /* ------------------------------------------------------------- upload */
    function runImport() {
        var input = byId('import-file-input');
        if (!input || !input.files || input.files.length === 0) {
            setStatus(t('chooseFile', 'Please choose a file first.'), 'error');
            return;
        }
        var file = input.files[0];
        var aid = window.assessmentId;
        if (!aid) {
            setStatus(t('missingId', 'Missing assessment id.'), 'error');
            return;
        }

        var fd = new FormData();
        fd.append('file', file);
        setStatus(t('reading', 'Reading and analyzing "{0}"…', [file.name]));
        byId('import-analyze-btn').disabled = true;

        GX.fetch('/assessment/' + encodeURIComponent(aid) + '/import/upload', { method: 'POST', body: fd, headers: { 'Accept': 'application/json' } })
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
                startPolling(aid, res.body.jobId, file.name, res.body.totalControls || 0);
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

    function startPolling(aid, jobId, fileName, total) {
        stopPolling();
        currentJob = { aid: aid, id: jobId, fileName: fileName, total: total, timer: null, failures: 0 };
        showStep('progress');
        byId('import-cancel-btn').disabled = false;
        setStatus(t('reading', 'Reading and analyzing "{0}"…', [fileName]));
        updateProgress({ state: 'EXTRACTING', totalControls: total, controlsDone: 0 });
        poll(currentJob);
    }

    function poll(job) {
        GX.fetch('/assessment/' + encodeURIComponent(job.aid) + '/import/jobs/' + encodeURIComponent(job.id), { headers: { 'Accept': 'application/json' } })
            .then(readJson).then(function (res) {
                if (currentJob !== job) return;
                if (!res.ok) {
                    if (res.status === 404) return jobLost();
                    return retryPoll(job);
                }
                job.failures = 0;
                var state = res.body.state;
                if (state === 'DONE') return showReview(res.body);
                if (state === 'FAILED') return jobFailed(res.body);
                if (state === 'CANCELLED') return jobCancelled();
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

    function jobLost() {
        stopPolling();
        showStep('upload');
        byId('import-analyze-btn').disabled = false;
        setStatus(t('jobLost', 'The analysis could not be followed any more. Please upload the document again.'), 'error');
    }

    function jobFailed(body) {
        stopPolling();
        showStep('upload');
        byId('import-analyze-btn').disabled = false;
        setStatus(t('failed', 'Failed: {0}', [errorText(body, 0)]), 'error');
    }

    function jobCancelled() {
        stopPolling();
        showStep('upload');
        byId('import-analyze-btn').disabled = false;
        setStatus(t('cancelled', 'Analysis cancelled.'));
    }

    function updateProgress(body) {
        var total = body.totalControls || (currentJob ? currentJob.total : 0);
        var done = body.controlsDone || 0;
        var percent = total > 0 ? Math.min(100, Math.round(100 * done / total)) : 0;
        byId('import-progress-bar').style.width = percent + '%';
        byId('import-progress-value').textContent = percent + '%';
        byId('import-progress-track').setAttribute('aria-valuenow', String(percent));
        var detail = byId('import-progress-detail');
        if (body.state === 'EXTRACTING' || (body.state === 'QUEUED')) {
            detail.textContent = t('progress.extracting', 'Reading the document…');
        } else {
            var text = t('progress.detail', '{0} of {1} controls analysed', [done, total]);
            if (body.controlsFailed) text += ' · ' + t('progress.failed', '{0} failed', [body.controlsFailed]);
            detail.textContent = text;
        }
    }

    function cancelJob() {
        var job = currentJob;
        if (!job) return;
        byId('import-cancel-btn').disabled = true;
        setStatus(t('cancelling', 'Cancelling…'));
        GX.fetch('/assessment/' + encodeURIComponent(job.aid) + '/import/jobs/' + encodeURIComponent(job.id) + '/cancel', { method: 'POST', headers: { 'Accept': 'application/json' } })
            .catch(function () { /* the next poll reports the state */ });
    }

    /* ------------------------------------------------------ review */
    var STATUS_VIEW = {
        ANSWERED_HIGH: { tone: 'success', key: 'status.high', fallback: 'High confidence' },
        ANSWERED_LOW: { tone: 'warning', key: 'status.low', fallback: 'Low confidence' },
        COMMENT_ONLY: { tone: 'info', key: 'status.commentOnly', fallback: 'Comment only' },
        NOT_COVERED: { tone: 'neutral', key: 'status.notCovered', fallback: 'Not covered' },
        FAILED: { tone: 'danger', key: 'status.failed', fallback: 'Failed' }
    };

    function number(value) {
        try { return new Intl.NumberFormat(document.documentElement.lang || undefined).format(value); } catch (e) { return String(value); }
    }

    function showReview(body) {
        stopPolling();
        maturityAnswers = body.maturityAnswers || [];
        renderNotices(body.notices || []);
        renderReport(body.summary || {});
        renderProposals(body.proposals || []);
        byId('import-filter').value = 'all';
        byId('import-overwrite').checked = false;
        applyFilter();
        refreshExistingHints();
        showStep('review');
        setStatus('');
    }

    function renderNotices(notices) {
        var box = byId('import-notices');
        box.innerHTML = '';
        notices.forEach(function (notice) {
            var alert = document.createElement('div');
            alert.className = 'gx-alert gx-alert--warning';
            alert.setAttribute('role', 'status');
            var body = document.createElement('div');
            body.className = 'gx-alert__body';
            body.textContent = notice.message;
            alert.appendChild(body);
            box.appendChild(alert);
        });
        box.hidden = notices.length === 0;
    }

    function renderReport(s) {
        function set(id, value) { byId(id).textContent = value; }
        set('import-rep-total', number(s.total || 0));
        set('import-rep-high', number(s.answeredHigh || 0));
        set('import-rep-low', number(s.answeredLow || 0));
        set('import-rep-comment', number(s.commentOnly || 0));
        set('import-rep-notcovered', number(s.notCovered || 0));
        set('import-rep-failed', number(s.failed || 0));
        set('import-rep-withresult', t('report.percent', '{0} ({1}%)', [number((s.answeredHigh || 0) + (s.answeredLow || 0) + (s.commentOnly || 0)), s.withResultPercent || 0]));
        var analysed = s.pages > 0
            ? t('report.analysedPages', '{0} characters, {1} pages ({2}%)', [number(s.analysedChars || 0), s.pages, s.analysedPercent || 0])
            : t('report.analysedChars', '{0} characters ({1}%)', [number(s.analysedChars || 0), s.analysedPercent || 0]);
        set('import-rep-analysed', analysed);
        byId('import-summary').textContent = t('reviewSummary', '{0} control(s): {1} answered, {2} comment only, {3} not covered, {4} failed',
            [number(s.total || 0), number((s.answeredHigh || 0) + (s.answeredLow || 0)), number(s.commentOnly || 0), number(s.notCovered || 0), number(s.failed || 0)]);
    }

    function cell(content, className) {
        var td = document.createElement('td');
        if (className) td.className = className;
        if (content) td.appendChild(content);
        return td;
    }

    function textDiv(className, text) {
        var div = document.createElement('div');
        if (className) div.className = className;
        div.textContent = text;
        return div;
    }

    function renderProposals(proposals) {
        var tbody = byId('import-proposals-body');
        tbody.innerHTML = '';
        proposals.forEach(function (p) {
            var view = STATUS_VIEW[p.status] || STATUS_VIEW.NOT_COVERED;
            var tr = document.createElement('tr');
            tr.dataset.controlId = p.controlId;
            tr.dataset.status = p.status;
            tr.dataset.quote = p.quoteStatus || 'NONE';
            tr.dataset.hasExistingAnswer = p.existingAnswerId ? '1' : '';
            tr.dataset.hasExistingComment = p.existingComment ? '1' : '';
            var label = p.controlName || p.controlReference || '';

            // Only high confidence answers are pre-selected; low confidence, comment-only and not-covered rows are the reviewer's choice
            var check = document.createElement('input');
            check.type = 'checkbox';
            check.className = 'import-row-check';
            check.checked = p.status === 'ANSWERED_HIGH';
            check.disabled = p.status === 'FAILED';
            check.setAttribute('aria-label', t('acceptRow', 'Accept {0}', [label]));

            var source = document.createElement('div');
            var badge = document.createElement('span');
            badge.className = 'gx-badge gx-badge--plain gx-badge--' + view.tone;
            badge.textContent = t(view.key, view.fallback);
            source.appendChild(badge);
            if (typeof p.confidence === 'number' && p.status !== 'FAILED') {
                source.appendChild(textDiv('gx-hint', t('confidence', 'Confidence {0}%', [Math.round(p.confidence * 100)])));
            }

            var control = document.createElement('div');
            control.appendChild(textDiv('gx-table__primary', p.controlReference || ''));
            control.appendChild(textDiv('', p.controlName || ''));

            // First option = no answer, selected when nothing was proposed so that an existing answer is not overwritten
            var answerCell = document.createElement('div');
            var select = document.createElement('select');
            select.className = 'gx-select import-row-answer';
            select.setAttribute('aria-label', t('answerFor', 'Answer for {0}', [label]));
            var none = document.createElement('option');
            none.value = '';
            none.textContent = t('notAnswered', '— not answered —');
            none.selected = p.proposedAnswerId === null || p.proposedAnswerId === undefined;
            select.appendChild(none);
            maturityAnswers.forEach(function (a) {
                var opt = document.createElement('option');
                opt.value = a.id;
                opt.textContent = a.name + ' (' + a.rating + '%)';
                opt.selected = a.id === p.proposedAnswerId;
                select.appendChild(opt);
            });
            select.disabled = p.status === 'FAILED';
            answerCell.appendChild(select);
            if (p.existingAnswerId) {
                var existing = textDiv('gx-hint import-existing-answer', '');
                existing.dataset.name = p.existingAnswerName || '';
                answerCell.appendChild(existing);
            }

            var commentCell = document.createElement('div');
            var textarea = document.createElement('textarea');
            textarea.className = 'gx-textarea import-row-comment';
            textarea.rows = 3;
            textarea.value = p.comment || '';
            textarea.disabled = p.status === 'FAILED';
            textarea.setAttribute('aria-label', t('commentFor', 'Comment for {0}', [label]));
            commentCell.appendChild(textarea);
            if (p.status === 'FAILED') {
                commentCell.appendChild(textDiv('gx-hint is-error', t('failedReason', 'Analysis failed: {0}', [p.failureReason || t('unknownError', 'unknown error')])));
            }
            if (p.evidence) {
                var details = document.createElement('details');
                details.className = 'gx-import__evidence';
                var summary = document.createElement('summary');
                summary.textContent = t('evidence', 'Evidence');
                details.appendChild(summary);
                details.appendChild(textDiv('gx-hint', p.evidence));
                commentCell.appendChild(details);
            }
            if (p.quoteStatus === 'UNVERIFIED') {
                commentCell.appendChild(textDiv('gx-hint is-error', t('quoteUnverified', 'The quote the AI gave was not found in the document and was removed. Please check the statement.')));
            }
            if (p.existingComment) {
                var existingComment = textDiv('gx-hint import-existing-comment', '');
                commentCell.appendChild(existingComment);
            }

            tr.appendChild(cell(check, 'gx-ad-checkcol'));
            tr.appendChild(cell(source));
            tr.appendChild(cell(control));
            tr.appendChild(cell(answerCell));
            tr.appendChild(cell(commentCell));
            tbody.appendChild(tr);
        });
    }

    /* "What would an apply replace": follows the "Replace existing" switch */
    function refreshExistingHints() {
        var overwrite = byId('import-overwrite').checked;
        byId('import-proposals-body').querySelectorAll('tr').forEach(function (tr) {
            var answerHint = tr.querySelector('.import-existing-answer');
            if (answerHint) {
                answerHint.textContent = overwrite
                    ? t('existing.replace', 'Replaces the existing answer ({0}).', [answerHint.dataset.name])
                    : t('existing.kept', 'The existing answer ({0}) is kept.', [answerHint.dataset.name]);
            }
            var commentHint = tr.querySelector('.import-existing-comment');
            if (commentHint) {
                commentHint.textContent = overwrite
                    ? t('existingComment.replace', 'Replaces the existing comment.')
                    : t('existingComment.kept', 'The existing comment is kept.');
            }
        });
    }

    function matchesFilter(tr, filter) {
        var status = tr.dataset.status;
        switch (filter) {
            case 'review': return status === 'ANSWERED_LOW' || tr.dataset.quote === 'UNVERIFIED';
            case 'commentOnly': return status === 'COMMENT_ONLY';
            case 'notCovered': return status === 'NOT_COVERED';
            case 'failed': return status === 'FAILED';
            default: return true;
        }
    }

    function applyFilter() {
        var filter = byId('import-filter').value;
        var visible = 0;
        byId('import-proposals-body').querySelectorAll('tr').forEach(function (tr) {
            var show = matchesFilter(tr, filter);
            tr.hidden = !show;
            if (show) visible++;
        });
        byId('import-filter-empty').hidden = visible !== 0;
    }

    var GROUP_STATUS = { high: 'ANSWERED_HIGH', low: 'ANSWERED_LOW', commentOnly: 'COMMENT_ONLY', notCovered: 'NOT_COVERED' };

    /** Select all rows of one confidence group (toggles: when all are selected already they are cleared); "none" clears everything. */
    function selectGroup(group) {
        var rows = Array.prototype.slice.call(byId('import-proposals-body').querySelectorAll('tr'));
        if (group === 'none') {
            rows.forEach(function (tr) { tr.querySelector('.import-row-check').checked = false; });
            return;
        }
        var members = rows.filter(function (tr) { return tr.dataset.status === GROUP_STATUS[group] && !tr.querySelector('.import-row-check').disabled; });
        var allOn = members.length > 0 && members.every(function (tr) { return tr.querySelector('.import-row-check').checked; });
        members.forEach(function (tr) { tr.querySelector('.import-row-check').checked = !allOn; });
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
            setStatus(t('nothingSelected', 'Nothing selected to apply.'), 'error');
            return;
        }

        var applyBtn = byId('import-apply-btn');
        applyBtn.disabled = true;
        setStatus(t('applyingItems', 'Applying {0} item(s)…', [items.length]));

        GX.fetch('/assessment/' + encodeURIComponent(aid) + '/import/apply', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'Accept': 'application/json' },
            body: JSON.stringify({ overwrite: byId('import-overwrite').checked, items: items })
        }).then(readJson).then(function (res) {
            applyBtn.disabled = false;
            if (!res.ok) {
                setStatus(t('applyFailed', 'Apply failed: {0}', [errorText(res.body, res.status)]), 'error');
                return;
            }
            setStatus(t('appliedSummary', 'Applied {0} answer(s) and {1} comment(s); {2} left unchanged. Reloading…',
                [res.body.written || 0, res.body.comments || 0, (res.body.kept || 0) + (res.body.skipped || 0)]), 'success');
            setTimeout(function () { window.location.reload(); }, 800);
        }).catch(function (err) {
            applyBtn.disabled = false;
            setStatus(t('applyFailed', 'Apply failed: {0}', [err && err.message ? err.message : err]), 'error');
        });
    }

    function bind(id, handler) {
        var el = byId(id);
        if (el) el.addEventListener('click', handler);
    }

    document.addEventListener('DOMContentLoaded', function () {
        bind('assessment-import-btn', openImport);
        bind('import-analyze-btn', runImport);
        bind('import-cancel-btn', cancelJob);
        bind('import-apply-btn', applyImport);
        var filter = byId('import-filter');
        if (filter) filter.addEventListener('change', applyFilter);
        var overwrite = byId('import-overwrite');
        if (overwrite) overwrite.addEventListener('change', refreshExistingHints);
        Array.prototype.forEach.call(document.querySelectorAll('[data-import-select]'), function (button) {
            button.addEventListener('click', function () { selectGroup(button.getAttribute('data-import-select')); });
        });
        // Closing the dialog while an analysis runs cancels it (the AI quota is not wasted on a result nobody sees)
        var dialog = byId('assessment-import-dialog');
        if (dialog) dialog.addEventListener('close', function () {
            if (currentJob) {
                cancelJob();
                stopPolling();
            }
        });
    });
})();
