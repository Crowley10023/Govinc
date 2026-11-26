/*
 * osa-common.js - behaviour shared by the org service assessment pages (orgservice-assessment.html and
 * orgservice-assessment-simple.html): saving a control / comment, maturity models (answer drop-down instead of a
 * percent input) and the AI answering guide dialog (fragments/osa-guide.html).
 *
 * DOM contract (also used by static/osa-versions.js):
 *   #assessmentForm with hidden inputs id, orgServiceId, assessmentDate
 *   tr.control-row[data-control-id] with .control-name, .control-detail, .control-percent, .control-comment and the
 *   optional .control-applicable (checkbox), [data-osa-answers] (wrapper) > .control-answer (select) + [data-osa-guide] (guide button)
 *   #maturityModelSelect (filled here), #osaSaveStatus (live region)
 * Public API: GX.osa.model (selected maturity model or null), GX.osa.saveControl / saveComment / loadModels /
 * setModel / refreshRowMode / openGuide. Event "osa:modelchange" is dispatched on document when the model changes.
 * Texts: GX.t('osa.*') -> bundle keys js.osa.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var osa = GX.osa = GX.osa || {};

    osa.model = null;
    osa.models = [];

    var pendingSaves = 0;
    var statusTimer = null;

    function byId(id) { return document.getElementById(id); }

    function formValue(name) {
        var el = document.querySelector('#assessmentForm input[name="' + name + '"]');
        return el ? el.value : '';
    }

    function rows() {
        return document.querySelectorAll('.control-row');
    }

    function isApplicable(row) {
        var checkbox = row.querySelector('.control-applicable');
        return checkbox ? checkbox.checked : true;
    }

    /* ------------------------------------------------------------ save feedback */
    function setStatus(text, kind) {
        var el = byId('osaSaveStatus');
        if (!el) return;
        el.textContent = text;
        el.classList.toggle('is-error', kind === 'error');
        el.classList.toggle('is-success', kind === 'success');
        window.clearTimeout(statusTimer);
        if (kind === 'success') statusTimer = window.setTimeout(function () { setStatus('', ''); }, 2500);
    }

    function beginSave() {
        pendingSaves++;
        setStatus(GX.t('common.saving', 'Saving…'), '');
    }

    function endSave(ok) {
        pendingSaves = Math.max(0, pendingSaves - 1);
        if (!ok) {
            setStatus(GX.t('osa.save.failed', 'Failed to save changes.'), 'error');
            GX.toast(GX.t('osa.save.failed', 'Failed to save changes.'), 'danger');
        } else if (pendingSaves === 0) {
            setStatus(GX.t('osa.save.done', 'Changes saved.'), 'success');
        }
        return ok;
    }

    osa.saveControl = function (controlId, applicable, percent) {
        var data = new FormData();
        data.append('id', formValue('id'));
        data.append('orgServiceId', formValue('orgServiceId'));
        data.append('assessmentDate', formValue('assessmentDate'));
        data.append('controlId', controlId);
        data.append('applicable', applicable);
        data.append('percent', percent);
        beginSave();
        return GX.fetch('/orgservice-assessment/save-control', { method: 'POST', body: data })
            .then(function (response) {
                if (!response.ok) throw new Error('HTTP ' + response.status);
                return response.json();
            })
            .then(function (result) { return endSave(!!(result && result.success)); })
            .catch(function () { return endSave(false); });
    };

    osa.saveComment = function (controlId, comment) {
        beginSave();
        return GX.fetch('/orgservice-assessment/save-control-comment', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ id: formValue('id'), controlId: controlId, comment: comment })
        })
            .then(function (response) {
                if (!response.ok) throw new Error('HTTP ' + response.status);
                return response.json();
            })
            .then(function (result) { return endSave(!!(result && result.success)); })
            .catch(function () { return endSave(false); });
    };

    /* ------------------------------------------------------------ maturity models */
    osa.loadModels = function () {
        var select = byId('maturityModelSelect');
        return GX.fetch('/maturitymodel/api/all')
            .then(function (response) {
                if (!response.ok) throw new Error('HTTP ' + response.status);
                return response.json();
            })
            .then(function (data) {
                osa.models = data || [];
                osa.models.forEach(function (model) {
                    var option = document.createElement('option');
                    option.value = model.id;
                    option.textContent = model.name;
                    select.appendChild(option);
                });
            })
            .catch(function () {
                GX.toast(GX.t('osa.models.loadFailed', 'Could not load the maturity models.'), 'danger');
            });
    };

    // Shows the answer drop-down + guide button (model selected) or the percent input (no model) of one row.
    osa.refreshRowMode = function (row) {
        var percent = row.querySelector('.control-percent');
        var wrapper = row.querySelector('[data-osa-answers]');
        var guideBtn = row.querySelector('[data-osa-guide]');
        var hasModel = !!osa.model;
        if (percent) percent.hidden = hasModel;
        if (wrapper) wrapper.hidden = !hasModel;
        if (guideBtn) guideBtn.hidden = !(hasModel && !guideBtn.disabled && isApplicable(row));
    };

    function fillAnswerSelect(row, model) {
        var select = row.querySelector('.control-answer');
        var percent = row.querySelector('.control-percent');
        if (!select) return;
        select.innerHTML = '';
        var placeholder = document.createElement('option');
        placeholder.value = '';
        placeholder.textContent = GX.t('osa.answer.placeholder', 'Select an answer…');
        select.appendChild(placeholder);
        if (model.maturityAnswers && Array.isArray(model.maturityAnswers)) {
            model.maturityAnswers.slice().sort(function (a, b) { return (a.rating || 0) - (b.rating || 0); })
                .forEach(function (answer) {
                    var option = document.createElement('option');
                    option.value = answer.rating;
                    option.textContent = answer.answer;
                    select.appendChild(option);
                });
        }
        if (percent && percent.value && percent.value !== '0') select.value = percent.value;
    }

    osa.setModel = function (model) {
        osa.model = model || null;
        Array.prototype.forEach.call(rows(), function (row) {
            var select = row.querySelector('.control-answer');
            if (osa.model) fillAnswerSelect(row, osa.model); else if (select) select.value = '';
            osa.refreshRowMode(row);
        });
        document.dispatchEvent(new CustomEvent('osa:modelchange'));
    };

    function onModelSelect() {
        var select = byId('maturityModelSelect');
        var model = null;
        if (select.value) {
            osa.models.forEach(function (m) { if (String(m.id) === String(select.value)) model = m; });
        }
        osa.setModel(model);
    }

    document.addEventListener('change', function (event) {
        var target = event.target;
        if (!target || !target.matches) return;
        if (target.id === 'maturityModelSelect') {
            onModelSelect();
        } else if (target.matches('.control-answer')) {
            var row = target.closest('.control-row');
            var percent = row.querySelector('.control-percent');
            if (percent) percent.value = target.value;
            osa.saveControl(row.getAttribute('data-control-id'), isApplicable(row), target.value);
        }
    });

    /* ------------------------------------------------------------ answering guide */
    var guide = { controlId: null, controlName: '', questions: [], answers: [] };

    function resetGuide() {
        guide = { controlId: null, controlName: '', questions: [], answers: [] };
    }

    function guideOverlay(label) {
        var overlay = byId('osa-guide-overlay');
        if (label) {
            byId('osa-guide-overlay-label').textContent = label;
            overlay.classList.add('is-active');
        } else {
            overlay.classList.remove('is-active');
        }
    }

    function guideMessage(text, kind) {
        var box = byId('osa-guide-questions');
        box.innerHTML = '';
        var p = document.createElement('p');
        p.className = kind === 'error' ? 'gx-field-error' : 'gx-hint';
        if (kind === 'error') p.setAttribute('role', 'alert');
        p.textContent = text;
        box.appendChild(p);
    }

    function closeGuide() {
        var dialog = byId('osa-guide-dialog');
        if (dialog && dialog.open) dialog.close();
    }

    function populateGuideAnswers() {
        var list = byId('osa-guide-maturity-list');
        list.innerHTML = '';
        if (!osa.model || !osa.model.maturityAnswers) {
            var hint = document.createElement('p');
            hint.className = 'gx-hint';
            hint.textContent = GX.t('osa.guide.noModelAnswers', 'Select a maturity model to see the available answers here.');
            list.appendChild(hint);
            return;
        }
        osa.model.maturityAnswers.forEach(function (answer) {
            var card = document.createElement('button');
            card.type = 'button';
            card.className = 'gx-guide__answer';
            card.setAttribute('data-answer-text', answer.answer || '');
            var name = document.createElement('span');
            name.className = 'gx-guide__answername';
            name.textContent = answer.answer || '';
            card.appendChild(name);
            if (answer.description) {
                var desc = document.createElement('span');
                desc.className = 'gx-guide__answerdesc';
                desc.textContent = answer.description;
                card.appendChild(desc);
            }
            card.addEventListener('click', function () { applyGuideAnswer(answer.rating, answer.answer); });
            list.appendChild(card);
        });
    }

    function renderGuideQuestions(questions) {
        var box = byId('osa-guide-questions');
        box.innerHTML = '';
        var list = document.createElement('div');
        list.className = 'gx-guide__list';
        questions.forEach(function (question, index) {
            var item = document.createElement('div');
            item.className = 'gx-guide__question';
            var label = document.createElement('p');
            label.className = 'gx-guide__qlabel';
            label.textContent = (index + 1) + '. ' + question;
            var pills = document.createElement('div');
            pills.className = 'gx-guide__pills';
            pills.setAttribute('role', 'group');
            pills.setAttribute('aria-label', label.textContent);
            [['Yes', GX.t('osa.guide.yes', 'Yes')], ['No', GX.t('osa.guide.no', 'No')]].forEach(function (opt) {
                var pill = document.createElement('button');
                pill.type = 'button';
                pill.className = 'gx-pill gx-pill--toggle';
                pill.setAttribute('data-question-index', index);
                pill.setAttribute('data-value', opt[0]);
                pill.setAttribute('aria-pressed', 'false');
                pill.textContent = opt[1];
                pills.appendChild(pill);
            });
            item.appendChild(label);
            item.appendChild(pills);
            list.appendChild(item);
        });
        box.appendChild(list);

        if (!osa.model) {
            var warning = document.createElement('div');
            warning.className = 'gx-alert gx-alert--warning';
            warning.textContent = GX.t('osa.guide.selectModel', 'Select a maturity model to enable answer suggestions.');
            box.appendChild(warning);
        }
        var submit = document.createElement('button');
        submit.type = 'button';
        submit.className = 'gx-btn gx-btn--primary';
        submit.setAttribute('data-osa-guide-submit', '');
        submit.disabled = !osa.model;
        submit.textContent = GX.t('osa.guide.submit', 'Submit answers');
        box.appendChild(submit);
    }

    osa.openGuide = function (btn) {
        var row = btn.closest('.control-row');
        if (!row) return;
        var nameEl = row.querySelector('.control-name');
        var detailEl = row.querySelector('.control-detail');
        var controlId = row.getAttribute('data-control-id');
        var controlName = nameEl ? nameEl.textContent.trim() : '';
        var controlDetail = detailEl ? detailEl.textContent.trim() : '';

        resetGuide();
        guide.controlId = controlId;
        guide.controlName = controlName;

        var info = byId('osa-guide-control-name');
        info.innerHTML = '';
        var heading = document.createElement('h3');
        heading.className = 'gx-guide__controlname';
        heading.textContent = controlName;
        info.appendChild(heading);
        if (controlDetail) {
            var detail = document.createElement('p');
            detail.textContent = controlDetail;
            info.appendChild(detail);
        }
        byId('osa-guide-questions').innerHTML = '';
        populateGuideAnswers();
        byId('osa-guide-dialog').showModal();
        guideOverlay(GX.t('osa.guide.generatingQuestions', 'Generating questions…'));

        GX.fetch('/assessment/generate-answering-guide-questions', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ controlId: controlId, controlName: controlName, controlDetail: controlDetail, securityCatalogId: 0 })
        })
            .then(function (response) { return response.json(); })
            .then(function (resp) {
                guideOverlay('');
                if (guide.controlId !== controlId) return;
                if (resp && resp.questions && Array.isArray(resp.questions)) {
                    guide.questions = resp.questions;
                    renderGuideQuestions(resp.questions);
                } else {
                    guideMessage((resp && resp.message) || GX.t('osa.guide.loadQuestionsFailed', 'Could not load the questions.'), 'error');
                }
            })
            .catch(function () {
                guideOverlay('');
                if (guide.controlId !== controlId) return;
                guideMessage(GX.t('osa.guide.questionsError', 'Error generating questions. Please try again.'), 'error');
            });
    };

    function highlightGuideAnswer(proposed) {
        var matched = null;
        Array.prototype.forEach.call(document.querySelectorAll('#osa-guide-maturity-list .gx-guide__answer'), function (card) {
            var isMatch = card.getAttribute('data-answer-text') === proposed;
            card.classList.toggle('is-suggested', isMatch);
            if (isMatch) matched = card;
        });
        if (matched && matched.scrollIntoView) matched.scrollIntoView({ block: 'nearest' });
    }

    function submitGuideAnswers() {
        var answers = [];
        for (var i = 0; i < guide.questions.length; i++) {
            var selected = document.querySelector('#osa-guide-questions .gx-pill[data-question-index="' + i + '"].is-selected');
            if (!selected) {
                GX.toast(GX.t('osa.guide.answerAll', 'Please answer all questions before submitting.'), 'warning');
                return;
            }
            answers.push(selected.getAttribute('data-value'));
        }
        guide.answers = answers;
        if (!osa.model || !osa.model.maturityAnswers) {
            GX.toast(GX.t('osa.guide.selectModel', 'Select a maturity model to enable answer suggestions.'), 'warning');
            return;
        }
        var maturityModelAnswers = osa.model.maturityAnswers.map(function (a) {
            return { id: a.id, answer: a.answer, rating: a.rating, description: a.description || '' };
        });
        var submittedFor = guide.controlId;
        var box = byId('osa-guide-questions');
        box.hidden = true;
        guideOverlay(GX.t('osa.guide.generatingAnswer', 'Generating answer…'));

        GX.fetch('/assessment/generate-answer-from-guide', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                controlId: guide.controlId,
                securityCatalogId: 0,
                questions: guide.questions,
                answers: answers,
                maturityModelAnswers: maturityModelAnswers
            })
        })
            .then(function (response) { return response.json(); })
            .then(function (resp) {
                guideOverlay('');
                if (guide.controlId !== submittedFor) return;
                box.hidden = false;
                if (resp && resp.proposedAnswer) {
                    highlightGuideAnswer(resp.proposedAnswer);
                } else {
                    GX.toast((resp && resp.message) || GX.t('osa.guide.answerError', 'Error generating answer. Please try again.'), 'danger');
                }
            })
            .catch(function () {
                guideOverlay('');
                box.hidden = false;
                GX.toast(GX.t('osa.guide.answerError', 'Error generating answer. Please try again.'), 'danger');
            });
    }

    // Applies the chosen maturity answer to the row, then asks the AI for a summary that fills the comment.
    function applyGuideAnswer(rating, answerText) {
        var controlId = guide.controlId;
        var controlName = guide.controlName || '';
        var questions = (guide.questions || []).slice();
        var answers = (guide.answers || []).slice();
        if (!controlId) return;
        var row = document.querySelector('.control-row[data-control-id="' + controlId + '"]');
        if (!row) return;
        var select = row.querySelector('.control-answer');
        var percent = row.querySelector('.control-percent');
        if (percent) percent.value = String(rating);
        if (select && osa.model) select.value = String(rating);
        osa.saveControl(controlId, isApplicable(row), String(rating));
        closeGuide();

        GX.fetch('/assessment/generate-answer-summary', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ controlName: controlName, questions: questions, answers: answers, proposedAnswer: answerText || '' })
        })
            .then(function (response) { return response.json(); })
            .then(function (resp) {
                if (resp && resp.success && resp.summary) {
                    var textarea = row.querySelector('.control-comment');
                    if (textarea && !textarea.disabled) {
                        textarea.value = resp.summary;
                        textarea.dispatchEvent(new Event('input', { bubbles: true }));
                    }
                }
            })
            .catch(function () { /* the summary is optional */ });
    }

    document.addEventListener('click', function (event) {
        var target = event.target;
        if (!target || !target.closest) return;
        var guideBtn = target.closest('[data-osa-guide]');
        if (guideBtn) {
            osa.openGuide(guideBtn);
            return;
        }
        if (target.closest('[data-osa-guide-close]')) {
            closeGuide();
            return;
        }
        var pill = target.closest('#osa-guide-questions .gx-pill');
        if (pill) {
            var index = pill.getAttribute('data-question-index');
            Array.prototype.forEach.call(document.querySelectorAll('#osa-guide-questions .gx-pill[data-question-index="' + index + '"]'), function (p) {
                p.classList.remove('is-selected');
                p.setAttribute('aria-pressed', 'false');
            });
            pill.classList.add('is-selected');
            pill.setAttribute('aria-pressed', 'true');
            return;
        }
        if (target.closest('[data-osa-guide-submit]')) {
            submitGuideAnswers();
            return;
        }
        if (target.id === 'osa-guide-dialog') closeGuide();
    });

    document.addEventListener('DOMContentLoaded', function () {
        var dialog = byId('osa-guide-dialog');
        if (!dialog) return;
        dialog.addEventListener('close', function () {
            resetGuide();
            guideOverlay('');
            byId('osa-guide-questions').hidden = false;
            byId('osa-guide-questions').innerHTML = '';
            byId('osa-guide-maturity-list').innerHTML = '';
        });
    });
})();
