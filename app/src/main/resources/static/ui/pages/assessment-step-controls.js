/*
 * assessment-step-controls.js - filters the rows of /assessment/{id}/controls by their qualified-feedback rating.
 * The ratings themselves are saved by qualified-feedback.js, which fires a "change" event on #step-feedback-filter afterwards.
 */
(function () {
    'use strict';

    document.addEventListener('DOMContentLoaded', function () {
        var feedbackFilter = document.getElementById('step-feedback-filter');
        if (!feedbackFilter) return;
        feedbackFilter.addEventListener('change', function () {
            document.querySelectorAll('.step-control-row').forEach(function (row) {
                var rating = row.querySelector('.qualified-feedback-select').value || 'UNSET';
                row.hidden = !!feedbackFilter.value && feedbackFilter.value !== rating;
            });
        });
    });
})();
