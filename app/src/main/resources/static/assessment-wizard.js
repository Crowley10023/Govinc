/*
 * assessment-wizard.js - guided, AI-powered wizard that walks through all controls of an assessment.
 *
 * The dialog shell lives in fragments/assessment/ai-dialogs.html; the content of the containers
 * (#wizard-control-info, #wizard-answer-cards, #wizard-comment-area, #wizard-ai-guide, #wizard-minimap) is rendered here.
 * Hooks are data-gx-wizard="<action>" (open | close | prev | next | skip | clear-comment | retry | submit-guide | review-unanswered),
 * data-gx-wizard-answer, data-gx-wizard-pill and data-gx-wizard-goto. Texts: GX.t('<key>', 'English fallback') -> js.assessmentWizard.*.
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var ui = GX.assessmentUi = GX.assessmentUi || {};

    var FOCUS_KEY = 'gx.assessment.restoreFocus';

    var wizardState = {
        active: false,
        controls: [],          // { controlId, controlName, controlDetail, domainId, domainName, reference, tag, answered, answerId, answerText, comment, takenOver, overridden, disabled }
        currentIndex: 0,
        maturityAnswers: [],   // [{ id, answer, rating, description }]
        assessmentId: 0,
        securityCatalogId: 0,
        aiGuesses: {},         // controlId -> { suggestedAnswerId, loading, failed }
        aiGuideCache: {},      // controlId -> { questions, answers, loading, failed, guideSuggestedAnswerId }
        saving: false,
        totalControls: 0,
        answeredCount: 0
    };

    function icon(name) {
        return '<svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-' + name + '"/></svg>';
    }

    function escapeHtml(str) {
        if (!str) return '';
        return $('<span/>').text(str).html();
    }

    function currentControl() {
        return wizardState.controls[wizardState.currentIndex];
    }

    function isCurrent(ctrl) {
        var cur = currentControl();
        return !!cur && cur.controlId === ctrl.controlId;
    }

    /* ---------------------------------------------------------- open / close */
    function openWizard() {
        wizardState.assessmentId = window.assessmentId || 0;
        wizardState.securityCatalogId = window.securityCatalogId || 0;
        wizardState.active = true;
        wizardState.aiGuesses = {};
        wizardState.aiGuideCache = {};
        wizardState.currentIndex = 0;
        wizardState.saving = false;

        var feedbackFilter = document.getElementById('wizard-feedback-filter');
        var pageFilter = document.getElementById('filter-qualified-feedback');
        if (feedbackFilter) {
            feedbackFilter.value = pageFilter ? pageFilter.value : '';
            feedbackFilter.onchange = function () {
                saveCurrentComment();
                collectControlsFromDOM();
                wizardState.currentIndex = 0;
                renderCurrentControl();
                prefetchNextGuesses();
            };
        }

        collectControlsFromDOM();
        collectMaturityAnswers();

        ui.openDialog('wizard-dialog');
        showWizardLoading(GX.t('assessmentWizard.loading.order', 'AI is analyzing the best assessment order…'));
        requestAIOrder();
    }

    function postJson(url, payload, success, error) {
        $.ajax({
            url: url,
            type: 'POST',
            contentType: 'application/json',
            data: JSON.stringify(payload),
            success: success,
            error: error
        });
    }

    function putComment(controlId, comment) {
        return GX.fetch('/assessment/' + wizardState.assessmentId + '/control/' + controlId + '/comment', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ comment: comment })
        });
    }

    function cancelPendingCommentSave(controlId) {
        if (window._commentSaveTimers && window._commentSaveTimers[controlId]) {
            clearTimeout(window._commentSaveTimers[controlId]);
            delete window._commentSaveTimers[controlId];
        }
    }

    function closeWizard() {
        wizardState.active = false;
        var dialog = document.getElementById('wizard-dialog');
        var ctrl = currentControl();
        var comment = (ctrl && !ctrl.disabled) ? ($('#wizard-comment-input').val() || '') : null;
        var commentChanged = ctrl && !ctrl.disabled && comment !== null && comment !== ctrl.comment;

        function finish() {
            if (dialog) dialog.removeEventListener('cancel', onCancel);
            ui.closeDialog(dialog);
            // The page reloads: remember the opener so that the keyboard focus is restored afterwards
            try { window.sessionStorage.setItem(FOCUS_KEY, 'assessment-wizard-btn'); } catch (e) { /* storage unavailable */ }
            // Reload to sync all changes
            window.location.reload();
        }

        if (commentChanged) {
            ctrl.comment = comment;
            var $textarea = $('textarea.comment-textarea[data-control-id="' + ctrl.controlId + '"]');
            if ($textarea.length && !$textarea.prop('disabled')) $textarea.val(comment);
            // Save directly (not via the debounce timer) and then reload
            cancelPendingCommentSave(ctrl.controlId);
            putComment(ctrl.controlId, comment).then(finish, finish);
        } else {
            finish();
        }
    }

    function onCancel(event) {
        event.preventDefault();
        closeWizard();
    }

    /* ------------------------------------------------------ collect from DOM */
    function collectControlsFromDOM() {
        var controls = [];
        var feedbackFilter = document.getElementById('wizard-feedback-filter');
        $('tr[data-control-id]').each(function () {
            var $row = $(this);
            var feedback = $row.find('.qualified-feedback-select').val() || 'UNSET';
            if (feedbackFilter && feedbackFilter.value && feedbackFilter.value !== feedback) return;

            var $select = $row.find('.answer-select');
            var answerId = $select.val() || '';
            var $domain = $row.closest('details.gx-domain');
            var overridden = $row.find('.gx-override-toggle:checked').length > 0;

            // CR-008 point 5: the AI gets the stored texts (data-gx-original is set on a translated element); the wizard shows the page's texts
            var $detail = $row.find('.gx-ctrl__detail').first();
            var $domainTitle = $domain.find('.gx-domain__title').first();
            var $nameShown = $row.find('.gx-ctrl__name').first();
            var $chosenOption = $select.find('option:selected');
            controls.push({
                controlId: $row.data('control-id'),
                controlName: $row.data('control-name') || '',
                controlNameShown: $nameShown.length ? $nameShown.text().trim() : ($row.data('control-name') || ''),
                controlDetail: ($detail.attr('data-gx-original') || $detail.text()).trim(),
                controlDetailShown: $detail.text().trim(),
                domainId: $domain.attr('data-domain-id') || '',
                domainName: ($domainTitle.attr('data-gx-original') || $domainTitle.text()).trim(),
                domainNameShown: $domainTitle.text().trim(),
                reference: $row.data('control-reference') || '',
                tag: $row.data('control-tag') || '',
                answered: !!answerId,
                answerId: answerId,
                answerText: answerId ? ($chosenOption.attr('data-gx-original') || $chosenOption.text()).trim() : '',
                comment: $row.find('.comment-textarea').val() || '',
                takenOver: $row.find('.gx-ctrl__origin').length > 0,
                overridden: overridden,
                disabled: $select.prop('disabled') && !overridden
            });
        });
        wizardState.controls = controls;
        wizardState.totalControls = controls.length;
        wizardState.answeredCount = controls.filter(function (c) { return c.answered; }).length;
    }

    function collectMaturityAnswers() {
        var answers = [];
        var $firstSelect = $('select.answer-select').first();
        $firstSelect.find('option').each(function () {
            var val = $(this).val();
            if (!val) return;
            answers.push({
                id: val,
                answer: ($(this).attr('data-gx-original') || $(this).text()).trim(),
                label: $(this).text().trim(),
                rating: $(this).attr('data-rating') !== undefined ? Number($(this).attr('data-rating')) : null,
                description: $(this).attr('data-description') || '',
                descriptionShown: $(this).attr('data-description-tr') || $(this).attr('data-description') || ''
            });
        });
        wizardState.maturityAnswers = answers;
    }

    /* --------------------------------------------------------------- AI order */
    function requestAIOrder() {
        var controlsData = wizardState.controls.map(function (c) {
            return { name: c.controlName, domainName: c.domainName, reference: c.reference, detail: c.controlDetail, answered: c.answered };
        });
        postJson('/assessment/wizard-order-controls', { controls: controlsData, securityCatalogId: wizardState.securityCatalogId },
            function (resp) {
                if (resp && resp.success && resp.order) reorderControls(resp.order);
                hideWizardLoading();
                var startIdx = 0;
                for (var i = 0; i < wizardState.controls.length; i++) {
                    if (!wizardState.controls[i].answered && !wizardState.controls[i].disabled) {
                        startIdx = i;
                        break;
                    }
                }
                wizardState.currentIndex = startIdx;
                renderCurrentControl();
                prefetchNextGuesses();
            },
            function () {
                hideWizardLoading();
                renderCurrentControl();
                prefetchNextGuesses();
            });
    }

    function reorderControls(order) {
        var original = wizardState.controls.slice();
        var reordered = [];
        var used = new Set();
        for (var i = 0; i < order.length; i++) {
            var idx = order[i];
            if (idx >= 0 && idx < original.length && !used.has(idx)) {
                reordered.push(original[idx]);
                used.add(idx);
            }
        }
        for (var j = 0; j < original.length; j++) {
            if (!used.has(j)) reordered.push(original[j]);
        }
        wizardState.controls = reordered;
    }

    /* ------------------------------------------------------------ prefetching */
    function prefetchNextGuesses() {
        var previousAnswers = [];
        for (var i = 0; i < wizardState.controls.length; i++) {
            var c = wizardState.controls[i];
            if (c.answered && c.answerText) previousAnswers.push({ controlName: c.controlName, answer: c.answerText });
            if (previousAnswers.length >= 10) break;
        }
        for (var offset = 0; offset <= 2; offset++) {
            var idx = wizardState.currentIndex + offset;
            if (idx >= wizardState.controls.length) continue;
            var ctrl = wizardState.controls[idx];
            if (ctrl.disabled) continue;
            if (previousAnswers.length > 0 && !wizardState.aiGuesses[ctrl.controlId]) prefetchGuessForControl(ctrl, previousAnswers);
            if (!wizardState.aiGuideCache[ctrl.controlId]) prefetchGuideForControl(ctrl);
        }
    }

    function prefetchGuessForControl(ctrl, previousAnswers) {
        wizardState.aiGuesses[ctrl.controlId] = { loading: true };
        if (isCurrent(ctrl)) renderMaturityAnswerCards(currentControl());
        postJson('/assessment/wizard-guess-answer', {
            controlName: ctrl.controlName,
            controlDetail: ctrl.controlDetail,
            domainName: ctrl.domainName,
            maturityModelAnswers: wizardState.maturityAnswers,
            previousAnswers: previousAnswers
        }, function (resp) {
            wizardState.aiGuesses[ctrl.controlId] = (resp && resp.success && resp.suggestedAnswerId)
                ? { suggestedAnswerId: resp.suggestedAnswerId, loading: false }
                : { loading: false, failed: true };
            if (isCurrent(ctrl)) renderMaturityAnswerCards(currentControl());
        }, function () {
            wizardState.aiGuesses[ctrl.controlId] = { loading: false, failed: true };
            if (isCurrent(ctrl)) renderMaturityAnswerCards(currentControl());
        });
    }

    function prefetchGuideForControl(ctrl) {
        if (ctrl.disabled || wizardState.aiGuideCache[ctrl.controlId]) return;
        wizardState.aiGuideCache[ctrl.controlId] = { loading: true, questions: null, answers: {} };
        postJson('/assessment/generate-answering-guide-questions', {
            controlId: ctrl.controlId,
            controlName: ctrl.controlName,
            controlDetail: ctrl.controlDetail,
            securityCatalogId: wizardState.securityCatalogId
        }, function (resp) {
            if (resp && resp.success && resp.questions) {
                wizardState.aiGuideCache[ctrl.controlId] = { loading: false, questions: resp.questions, answers: {} };
                if (isCurrent(ctrl)) renderGuideQuestions(ctrl, resp.questions, {});
            } else {
                wizardState.aiGuideCache[ctrl.controlId] = { loading: false, failed: true };
                if (isCurrent(ctrl)) renderAIGuideSection(ctrl);
            }
        }, function (xhr) {
            wizardState.aiGuideCache[ctrl.controlId] = { loading: false, failed: true, message: serverMessage(xhr) };
            if (isCurrent(ctrl)) renderAIGuideSection(ctrl);
        });
    }

    /** Localised message of a failed AI call (503 not configured / 502 provider failure), or '' */
    function serverMessage(xhr) {
        return (xhr && xhr.responseJSON && xhr.responseJSON.message) ? String(xhr.responseJSON.message) : '';
    }

    /* ------------------------------------------------------------- rendering */
    function renderCurrentControl() {
        var ctrl = currentControl();
        if (!ctrl) {
            var feedbackFilter = document.getElementById('wizard-feedback-filter');
            if (feedbackFilter && feedbackFilter.value) {
                $('#wizard-control-info').text(GX.t('assessmentWizard.noMatch', 'No controls match the selected feedback.'));
                $('#wizard-answer-cards, #wizard-comment-area, #wizard-ai-guide').empty();
                updateWizardProgress();
                updateNavigationState();
                return;
            }
            renderWizardComplete();
            return;
        }

        updateWizardProgress();
        updateNavigationState();

        var $info = $('#wizard-control-info').empty();
        var badges = '';
        if (ctrl.domainName) badges += '<span class="gx-badge gx-badge--neutral gx-badge--plain">' + escapeHtml(ctrl.domainNameShown || ctrl.domainName) + '</span>';
        if (ctrl.reference) {
            badges += '<span class="gx-badge gx-badge--info gx-badge--plain">' +
                escapeHtml(GX.t('assessmentWizard.reference', 'Ref: {0}', [ctrl.reference])) + '</span>';
        }
        $info.html(
            '<div class="gx-wizard__badges">' + badges + '</div>' +
            '<h3 class="gx-wizard__controltitle">' + escapeHtml(ctrl.controlNameShown || ctrl.controlName) + '</h3>' +
            '<div class="gx-wizard__detail">' + escapeHtml(ctrl.controlDetailShown || ctrl.controlDetail || GX.t('assessmentWizard.noDetail', 'No detail available')) + '</div>'
        );

        var originalFeedback = document.querySelector('tr[data-control-id="' + ctrl.controlId + '"] .qualified-feedback-select');
        if (originalFeedback) {
            var field = document.createElement('div');
            field.className = 'gx-field';
            var label = document.createElement('label');
            label.className = 'gx-label';
            label.setAttribute('for', 'wizard-feedback-select');
            label.textContent = GX.t('assessmentWizard.feedbackLabel', 'Qualified feedback');
            var feedbackSelect = originalFeedback.cloneNode(true);
            feedbackSelect.id = 'wizard-feedback-select';
            feedbackSelect.value = originalFeedback.value;
            feedbackSelect.addEventListener('change', function () {
                originalFeedback.value = feedbackSelect.value;
                originalFeedback.dispatchEvent(new Event('change', { bubbles: true }));
            });
            field.appendChild(label);
            field.appendChild(feedbackSelect);
            $info.append(field);
        }

        if (ctrl.disabled) {
            $info.append('<div class="gx-alert gx-alert--info">' + icon('lock') + '<div class="gx-alert__body">' +
                escapeHtml(GX.t('assessmentWizard.takenOver', 'This control is managed by an org service and cannot be edited here.')) + '</div></div>');
        }

        renderMaturityAnswerCards(ctrl);

        $('#wizard-comment-area').html(
            '<label class="gx-label" for="wizard-comment-input">' + escapeHtml(GX.t('assessmentWizard.comment.label', 'Comment (optional)')) + '</label>' +
            '<textarea id="wizard-comment-input" class="gx-textarea" placeholder="' +
            escapeHtml(GX.t('assessmentWizard.comment.placeholder', 'Add notes or context for this assessment…')) + '"' +
            (ctrl.disabled ? ' disabled' : '') + '>' + escapeHtml(ctrl.comment || '') + '</textarea>' +
            (!ctrl.disabled ? '<button type="button" class="gx-btn gx-btn--ghost gx-btn--sm" data-gx-wizard="clear-comment">' +
                escapeHtml(GX.t('assessmentWizard.comment.clear', 'Clear')) + '</button>' : '')
        );

        renderAIGuideSection(ctrl);
        $('.gx-wizard__left').scrollTop(0);
    }

    function renderMaturityAnswerCards(ctrl) {
        var $answers = $('#wizard-answer-cards').empty();

        var guideCache = wizardState.aiGuideCache[ctrl.controlId];
        var guideSuggestedId = (guideCache && guideCache.guideSuggestedAnswerId) ? String(guideCache.guideSuggestedAnswerId) : null;
        var guessCache = wizardState.aiGuesses[ctrl.controlId];
        var guessSuggestedId = (guessCache && !guessCache.loading && !guessCache.failed && guessCache.suggestedAnswerId)
            ? String(guessCache.suggestedAnswerId) : null;
        var guessLoading = !!(guessCache && guessCache.loading === true);

        wizardState.maturityAnswers.forEach(function (ans) {
            var isSelected = ctrl.answerId && String(ctrl.answerId) === String(ans.id);
            var isGuideSuggested = guideSuggestedId && String(ans.id) === guideSuggestedId;
            var isGuessSuggested = guessSuggestedId && String(ans.id) === guessSuggestedId;
            var classes = 'gx-wizard__card';
            if (isSelected) classes += ' is-selected';
            if (isGuideSuggested && !isSelected) classes += ' is-guide-suggested';
            else if (isGuessSuggested && !isSelected) classes += ' is-suggested';

            var ratingBar = '';
            if (ans.rating !== null && ans.rating !== undefined) {
                ratingBar = '<span class="gx-progress__track"><span class="gx-progress__bar" style="width:' + Number(ans.rating) + '%"></span></span>';
            }
            var pills = '';
            if (isSelected) pills += '<span class="gx-badge gx-badge--success gx-badge--plain">' + icon('check') + '<span class="gx-sr-only">' +
                escapeHtml(GX.t('assessmentWizard.selected', 'Selected')) + '</span></span>';
            if (isGuessSuggested) pills += '<span class="gx-badge gx-badge--info gx-badge--plain">' + escapeHtml(GX.t('assessmentWizard.basedOnPrevious', 'Based on previous answers')) + '</span>';
            if (isGuideSuggested) pills += '<span class="gx-badge gx-badge--warning gx-badge--plain">' + escapeHtml(GX.t('assessmentWizard.basedOnGuide', 'Based on guide')) + '</span>';

            $answers.append(
                '<button type="button" class="' + classes + '" data-gx-wizard-answer="' + escapeHtml(String(ans.id)) +
                '" data-answer-text="' + escapeHtml(ans.answer) + '" aria-pressed="' + (isSelected ? 'true' : 'false') + '"' +
                (ctrl.disabled ? ' disabled' : '') + '>' +
                '<span class="gx-wizard__cardtop"><span class="gx-wizard__cardname">' + escapeHtml(ans.label || ans.answer) + '</span>' +
                '<span class="gx-wizard__pills">' + pills + '</span></span>' +
                (ans.descriptionShown || ans.description ? '<span class="gx-wizard__carddesc">' + escapeHtml(ans.descriptionShown || ans.description) + '</span>' : '') +
                ratingBar + '</button>'
            );
        });

        if (guessLoading) {
            $answers.append('<p class="gx-wizard__hint"><span class="gx-spinner gx-spinner--sm" aria-hidden="true"></span><span>' +
                escapeHtml(GX.t('assessmentWizard.analyzingPrevious', 'Analyzing previous answers…')) + '</span></p>');
        }
    }

    function guideHeader() {
        return '<div class="gx-wizard__guidehead">' + icon('sparkles') + '<h3>' +
            escapeHtml(GX.t('assessmentWizard.guide.title', 'AI guided assessment')) + '</h3></div>';
    }

    function guideLoadingHtml() {
        return '<div class="gx-wizard__guidebox">' + guideHeader() +
            '<p class="gx-wizard__hint"><span class="gx-spinner gx-spinner--sm" aria-hidden="true"></span><span>' +
            escapeHtml(GX.t('assessmentWizard.guide.generating', 'Generating assessment questions…')) + '</span></p></div>';
    }

    function renderAIGuideSection(ctrl) {
        var $guide = $('#wizard-ai-guide');
        if (ctrl.disabled) {
            $guide.html('<div class="gx-alert gx-alert--warning">' + icon('lock') + '<div class="gx-alert__body">' +
                escapeHtml(GX.t('assessmentWizard.readOnly', 'This control is read-only and cannot be assessed here.')) + '</div></div>');
            return;
        }
        var cached = wizardState.aiGuideCache[ctrl.controlId];

        if (!cached) {
            // Not started yet: show the spinner and fetch
            $guide.html(guideLoadingHtml());
            prefetchGuideForControl(ctrl);
            return;
        }
        if (cached.loading) {
            $guide.html(guideLoadingHtml());
            return;
        }
        if (cached.failed) {
            $guide.html('<div class="gx-wizard__guidebox">' + guideHeader() +
                '<p class="gx-field-error" role="alert">' + escapeHtml(cached.message || GX.t('assessmentWizard.guide.failed', 'Could not generate questions.')) + '</p>' +
                '<button type="button" class="gx-btn gx-btn--secondary gx-btn--sm" data-gx-wizard="retry">' + icon('refresh') + '<span>' +
                escapeHtml(GX.t('assessmentWizard.guide.retry', 'Retry')) + '</span></button></div>');
            return;
        }
        if (cached.questions) renderGuideQuestions(ctrl, cached.questions, cached.answers || {});
    }

    function renderGuideQuestions(ctrl, questions, userAnswers) {
        var html = '<div class="gx-wizard__guidebox">' + guideHeader() + '<div class="gx-guide__list">';
        questions.forEach(function (q, idx) {
            var yes = userAnswers[idx] === 'Yes';
            var no = userAnswers[idx] === 'No';
            html += '<div class="gx-guide__question">' +
                '<p class="gx-guide__qlabel">' + (idx + 1) + '. ' + escapeHtml(q) + '</p>' +
                '<div class="gx-guide__pills" role="group">' +
                '<button type="button" class="gx-pill gx-pill--toggle' + (yes ? ' is-selected' : '') + '" data-gx-wizard-pill data-q-idx="' + idx + '" data-value="Yes" aria-pressed="' + yes + '">' +
                escapeHtml(GX.t('assessmentWizard.guide.yes', 'Yes')) + '</button>' +
                '<button type="button" class="gx-pill gx-pill--toggle' + (no ? ' is-selected' : '') + '" data-gx-wizard-pill data-q-idx="' + idx + '" data-value="No" aria-pressed="' + no + '">' +
                escapeHtml(GX.t('assessmentWizard.guide.no', 'No')) + '</button></div></div>';
        });
        var allAnswered = questions.length > 0 && Object.keys(userAnswers).length === questions.length;
        html += '</div><button type="button" class="gx-btn gx-btn--primary" data-gx-wizard="submit-guide"' + (allAnswered ? '' : ' disabled') + '>' +
            escapeHtml(GX.t('assessmentWizard.guide.recommend', 'Get AI recommendation')) + '</button></div>';
        $('#wizard-ai-guide').html(html);
    }

    /* ------------------------------------------------------------ actions */
    function selectAnswer(answerId, answerText) {
        var ctrl = currentControl();
        if (!ctrl || ctrl.disabled) return;
        ctrl.answerId = answerId;
        ctrl.answerText = answerText;
        ctrl.answered = true;
        renderMaturityAnswerCards(ctrl);
        saveCurrentAnswer();
    }

    function retryGuide() {
        var ctrl = currentControl();
        if (!ctrl) return;
        delete wizardState.aiGuideCache[ctrl.controlId];
        renderAIGuideSection(ctrl);
    }

    function guidePill(btn) {
        var $btn = $(btn);
        var idx = $btn.attr('data-q-idx');
        var ctrl = currentControl();
        if (!ctrl) return;
        $btn.siblings('.gx-pill').removeClass('is-selected').attr('aria-pressed', 'false');
        $btn.addClass('is-selected').attr('aria-pressed', 'true');
        var cache = wizardState.aiGuideCache[ctrl.controlId];
        if (cache) {
            cache.answers[idx] = $btn.attr('data-value');
            var allAnswered = cache.questions.length > 0 && Object.keys(cache.answers).length === cache.questions.length;
            if (allAnswered) $btn.closest('.gx-wizard__guidebox').find('[data-gx-wizard="submit-guide"]').prop('disabled', false);
        }
    }

    function submitGuide() {
        var ctrl = currentControl();
        if (!ctrl) return;
        var cache = wizardState.aiGuideCache[ctrl.controlId];
        if (!cache || !cache.questions) return;

        var answers = [];
        for (var i = 0; i < cache.questions.length; i++) {
            if (!cache.answers[i]) {
                GX.toast(GX.t('assessmentWizard.guide.answerAll', 'Please answer all questions.'), 'warning');
                return;
            }
            answers.push(cache.answers[i]);
        }

        var $submit = $('#wizard-ai-guide').find('[data-gx-wizard="submit-guide"]');
        $submit.prop('disabled', true).text(GX.t('assessmentWizard.guide.analyzing', 'Analyzing…'));

        postJson('/assessment/generate-answer-from-guide', {
            controlId: ctrl.controlId,
            controlName: ctrl.controlName,
            securityCatalogId: wizardState.securityCatalogId,
            questions: cache.questions,
            answers: answers,
            maturityModelAnswers: wizardState.maturityAnswers
        }, function (resp) {
            if (!(resp && resp.proposedAnswerId)) {
                $('#wizard-ai-guide').find('[data-gx-wizard="submit-guide"]').prop('disabled', false).text(GX.t('assessmentWizard.guide.recommend', 'Get AI recommendation'));
                GX.toast(GX.t('assessmentWizard.guide.error', 'Error analyzing the answers. Please try again.'), 'danger');
                return;
            }
            // Highlight the suggestion - the user still has to select it
            cache.guideSuggestedAnswerId = resp.proposedAnswerId;
            renderMaturityAnswerCards(ctrl);
            $('#wizard-ai-guide').find('[data-gx-wizard="submit-guide"]').prop('disabled', true).text(GX.t('assessmentWizard.guide.analyzed', 'Analyzed'));

            // The proposal carries a comment; save it immediately so the SSE broadcast of the following answer save contains it
            if (resp.comment) {
                $('#wizard-comment-input').val(resp.comment);
                cancelPendingCommentSave(ctrl.controlId);
                putComment(ctrl.controlId, resp.comment).then(function () {
                    ctrl.comment = resp.comment;
                    var $ta = $('textarea.comment-textarea[data-control-id="' + ctrl.controlId + '"]');
                    if ($ta.length && !$ta.prop('disabled')) $ta.val(resp.comment);
                });
            }
        }, function (xhr) {
            $('#wizard-ai-guide').find('[data-gx-wizard="submit-guide"]').prop('disabled', false).text(GX.t('assessmentWizard.guide.recommend', 'Get AI recommendation'));
            GX.toast(serverMessage(xhr) || GX.t('assessmentWizard.guide.error', 'Error analyzing the answers. Please try again.'), 'danger');
        });
    }

    /* ----------------------------------------------------------- navigation */
    function advance() {
        saveCurrentComment();
        wizardState.currentIndex++;
        if (wizardState.currentIndex >= wizardState.controls.length) {
            renderWizardComplete();
            return;
        }
        renderCurrentControl();
        prefetchNextGuesses();
    }

    function goPrevious() {
        saveCurrentComment();
        if (wizardState.currentIndex > 0) {
            wizardState.currentIndex--;
            renderCurrentControl();
        }
    }

    function goTo(index) {
        if (index >= 0 && index < wizardState.controls.length) {
            saveCurrentComment();
            wizardState.currentIndex = index;
            renderCurrentControl();
            prefetchNextGuesses();
        }
    }

    function goToFirstUnanswered() {
        for (var i = 0; i < wizardState.controls.length; i++) {
            if (!wizardState.controls[i].answered && !wizardState.controls[i].disabled) {
                wizardState.currentIndex = i;
                renderCurrentControl();
                prefetchNextGuesses();
                return;
            }
        }
        renderWizardComplete();
    }

    /* ------------------------------------------------------------ saving */
    function saveCurrentAnswer() {
        var ctrl = currentControl();
        if (!ctrl || !ctrl.answerId || ctrl.disabled) return;
        if (!wizardState.assessmentId) return;

        // The page drop-down is the single save path (its change handler persists the answer)
        var $select = $('select.answer-select[data-control-id="' + ctrl.controlId + '"]');
        if ($select.length) $select.val(ctrl.answerId).trigger('change');

        wizardState.answeredCount = wizardState.controls.filter(function (c) { return c.answered; }).length;
        updateWizardProgress();
    }

    function saveCurrentComment() {
        var ctrl = currentControl();
        if (!ctrl || ctrl.disabled) return;
        var comment = $('#wizard-comment-input').val() || '';
        if (comment !== ctrl.comment) {
            ctrl.comment = comment;
            // ui/gx-autosave.js listens for native "input" events (jQuery trigger() would not reach it)
            var $textarea = $('textarea.comment-textarea[data-control-id="' + ctrl.controlId + '"]');
            if ($textarea.length && !$textarea.prop('disabled')) {
                $textarea.val(comment);
                $textarea[0].dispatchEvent(new Event('input', { bubbles: true }));
            }
        }
    }

    function clearComment() {
        $('#wizard-comment-input').val('');
        saveCurrentComment();
    }

    /* ------------------------------------------------------ progress and nav UI */
    function updateWizardProgress() {
        var total = wizardState.controls.length;
        var answered = wizardState.controls.filter(function (c) { return c.answered; }).length;
        var pct = total > 0 ? Math.round((answered / total) * 100) : 0;

        $('#wizard-progress-control').text(GX.t('assessmentWizard.progress.control', 'Control {0} of {1}', [wizardState.currentIndex + 1, total]));
        $('#wizard-progress-answered').text(GX.t('assessmentWizard.progress.answered', '{0} answered', [answered]));
        $('#wizard-progress-pct').text(pct + '%');
        $('#wizard-progress-bar-fill').css('width', pct + '%');
        renderMinimap();
    }

    function updateNavigationState() {
        var isFirst = wizardState.currentIndex === 0;
        var isLast = wizardState.currentIndex >= wizardState.controls.length - 1;
        $('#wizard-prev-btn').prop('disabled', isFirst);
        $('#wizard-next-btn').prop('disabled', isLast);
        $('#wizard-next-label').text(isLast ? GX.t('assessmentWizard.finish', 'Finish') : GX.t('assessmentWizard.next', 'Next'));
    }

    function renderMinimap() {
        var $map = $('#wizard-minimap').empty();
        var maxVisible = 50;
        var step = wizardState.controls.length > maxVisible ? Math.ceil(wizardState.controls.length / maxVisible) : 1;
        for (var i = 0; i < wizardState.controls.length; i += step) {
            var ctrl = wizardState.controls[i];
            var classes = 'gx-wizard__dot';
            if (i === wizardState.currentIndex) classes += ' is-current';
            else if (ctrl.answered) classes += ' is-answered';
            else if (ctrl.disabled) classes += ' is-disabled';
            $map.append($('<button type="button"/>').addClass(classes).attr('data-gx-wizard-goto', i)
                .attr('title', ctrl.controlName).attr('aria-label', ctrl.controlName)
                .attr('aria-current', i === wizardState.currentIndex ? 'step' : null));
        }
    }

    function renderWizardComplete() {
        var answered = wizardState.controls.filter(function (c) { return c.answered; }).length;
        var total = wizardState.controls.length;
        var pct = total > 0 ? Math.round((answered / total) * 100) : 0;

        $('#wizard-control-info').html(
            '<div class="gx-empty gx-empty--compact">' +
            '<span class="gx-empty__icon"><svg class="gx-icon" aria-hidden="true"><use href="#gx-i-check-circle"/></svg></span>' +
            '<h3 class="gx-empty__title">' + escapeHtml(GX.t('assessmentWizard.complete.title', 'Assessment wizard complete')) + '</h3>' +
            '<p>' + escapeHtml(GX.t('assessmentWizard.complete.summary', 'You have answered {0} of {1} controls ({2}% complete).', [answered, total, pct])) + '</p>' +
            (pct < 100
                ? '<p>' + escapeHtml(GX.t('assessmentWizard.complete.hintOpen', 'Some controls are still unanswered. You can close the wizard and continue manually, or review them now.')) + '</p>' +
                  '<button type="button" class="gx-btn gx-btn--primary" data-gx-wizard="review-unanswered">' +
                  escapeHtml(GX.t('assessmentWizard.complete.review', 'Review unanswered')) + '</button>'
                : '<p>' + escapeHtml(GX.t('assessmentWizard.complete.hintDone', 'All controls have been assessed. You can close this wizard now.')) + '</p>') +
            '</div>'
        );
        $('#wizard-answer-cards, #wizard-comment-area, #wizard-ai-guide').empty();
        updateWizardProgress();
    }

    function showWizardLoading(text) {
        $('#wizard-loading-overlay').addClass('is-active');
        $('#wizard-loading-label').text(text || GX.t('assessmentWizard.loading.default', 'Loading…'));
    }

    function hideWizardLoading() {
        $('#wizard-loading-overlay').removeClass('is-active');
    }

    /* --------------------------------------------------------------- events */
    document.addEventListener('click', function (e) {
        var target = e.target;
        if (!target || !target.closest) return;

        var action = target.closest('[data-gx-wizard]');
        if (action) {
            switch (action.getAttribute('data-gx-wizard')) {
                case 'open': openWizard(); break;
                case 'close': closeWizard(); break;
                case 'prev': goPrevious(); break;
                case 'next':
                case 'skip': advance(); break;
                case 'clear-comment': clearComment(); break;
                case 'retry': retryGuide(); break;
                case 'submit-guide': submitGuide(); break;
                case 'review-unanswered': goToFirstUnanswered(); break;
                default: break;
            }
            return;
        }
        var card = target.closest('[data-gx-wizard-answer]');
        if (card) {
            selectAnswer(card.getAttribute('data-gx-wizard-answer'), card.getAttribute('data-answer-text'));
            return;
        }
        var pill = target.closest('[data-gx-wizard-pill]');
        if (pill) {
            guidePill(pill);
            return;
        }
        var dot = target.closest('[data-gx-wizard-goto]');
        if (dot) goTo(parseInt(dot.getAttribute('data-gx-wizard-goto'), 10));
    });

    document.addEventListener('DOMContentLoaded', function () {
        var dialog = document.getElementById('wizard-dialog');
        if (dialog) dialog.addEventListener('cancel', onCancel);
    });

    window.addEventListener('load', function () {
        var id = null;
        try {
            id = window.sessionStorage.getItem(FOCUS_KEY);
            window.sessionStorage.removeItem(FOCUS_KEY);
        } catch (e) { /* storage unavailable */ }
        var opener = id ? document.getElementById(id) : null;
        if (opener) opener.focus();
    });

    ui.openWizard = openWizard;
})();
