/*
 * qualified-feedback.js - saves the qualified-feedback rating of a control (assessment details and step-controls pages).
 * Texts: GX.t('qualifiedFeedback.saveFailed', ...) -> bundle key js.qualifiedFeedback.saveFailed
 */
document.addEventListener('DOMContentLoaded', function () {
    'use strict';

    document.querySelectorAll('.qualified-feedback-select:not(:disabled)').forEach(function (select) {
        var previous = select.value;
        select.addEventListener('change', function () {
            var value = select.value;
            select.disabled = true;
            GX.fetch('/assessment/' + window.assessmentId + '/control/' + select.dataset.controlId + '/qualified-feedback', {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ rating: value })
            }).then(function (response) {
                if (!response.ok) throw new Error('Save failed');
                previous = value;
                var page = window.GX && window.GX.assessmentUi;
                if (page && typeof page.applyFilters === 'function') page.applyFilters();
                var stepFilter = document.getElementById('step-feedback-filter');
                if (stepFilter) stepFilter.dispatchEvent(new Event('change'));
            }).catch(function () {
                select.value = previous;
                GX.toast(GX.t('qualifiedFeedback.saveFailed', 'Could not save the qualified feedback.'), 'danger');
            }).finally(function () { select.disabled = false; });
        });
    });
});
