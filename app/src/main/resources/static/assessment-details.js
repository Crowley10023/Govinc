/*
 * assessment-details.js - core behaviour of the assessment page (/assessment/{id}).
 *
 * Responsibilities: dialog helper, answer / override / not-applicable handling, filters, completion bar,
 * domain completeness, charts, answering guide, users / compliance check / org services / direct URL dialogs.
 * The wizard (assessment-wizard.js), import (assessment-import.js), e-mail (ui/pages/assessment-email.js) and the
 * remaining page actions (ui/pages/assessment-actions.js) build on the GX.assessmentUi helpers defined here.
 * Texts: GX.t('<key>', 'English fallback') - bundle keys are prefixed with "js." (assessmentDetails.*).
 * Needs jQuery, Chart.js and the shared GX namespace (gx-shell.js / gx-ui.js).
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var ui = GX.assessmentUi = GX.assessmentUi || {};

    /* ------------------------------------------------------------ helpers */
    function icon(name, small) {
        return '<svg class="gx-icon' + (small ? ' gx-icon--sm' : '') + '" aria-hidden="true"><use href="#gx-i-' + name + '"/></svg>';
    }

    function notifyError(message) {
        GX.toast(message, 'danger');
    }

    function escapeText(value) {
        return $('<span/>').text(value == null ? '' : value).html();
    }

    /* ------------------------------------------------------------ dialogs */
    ui.openDialog = function (id) {
        var dialog = typeof id === 'string' ? document.getElementById(id) : id;
        if (!dialog || dialog.open) return dialog;
        if (typeof dialog.showModal === 'function') dialog.showModal(); else dialog.setAttribute('open', '');
        return dialog;
    };

    ui.closeDialog = function (id) {
        var dialog = typeof id === 'string' ? document.getElementById(id) : id;
        if (!dialog || !dialog.open) return;
        if (typeof dialog.close === 'function') dialog.close(); else dialog.removeAttribute('open');
    };

    // data-gx-open="<dialog id>" opens (data-gx-close is handled by gx-ui.js),
    // a click on the backdrop closes dialogs that are not marked data-gx-modal-static.
    document.addEventListener('click', function (event) {
        var target = event.target;
        if (!target || !target.closest) return;
        var opener = target.closest('[data-gx-open]');
        if (opener) {
            ui.openDialog(opener.getAttribute('data-gx-open'));
            return;
        }
        if (target.tagName === 'DIALOG' && !target.hasAttribute('data-gx-modal-static')) ui.closeDialog(target);
    });

    function setHidden(selector, hidden) {
        $(selector).prop('hidden', !!hidden);
    }

    function showFieldError(selector, message) {
        $(selector).text(message).prop('hidden', false);
    }

    /* --------------------------------------------------------------- CSRF */
    $(function () {
        var csrf = GX.csrf();
        if (csrf.token && csrf.header) {
            $(document).ajaxSend(function (e, xhr) {
                xhr.setRequestHeader(csrf.header, csrf.token);
            });
        }
    });

    /* ------------------------------------------------ not-applicable rows */
    function isRowNotApplicable(row) {
        return row && row.getAttribute('data-not-applicable') === 'true';
    }

    var ROW_CONTROLS = '.answer-select, .comment-textarea, .gx-guide-btn, .gx-override-toggle';

    function captureBaseDisabledState(row) {
        if (!row) return;
        row.querySelectorAll(ROW_CONTROLS).forEach(function (el) {
            if (!el.hasAttribute('data-base-disabled')) {
                el.setAttribute('data-base-disabled', el.disabled ? 'true' : 'false');
            }
        });
    }

    function setRowNotApplicableState(row, isNotApplicable) {
        if (!row) return;
        captureBaseDisabledState(row);
        row.setAttribute('data-not-applicable', isNotApplicable ? 'true' : 'false');
        row.classList.toggle('is-na', !!isNotApplicable);

        var select = row.querySelector('.answer-select');
        if (isNotApplicable && select) {
            select.value = '';
            row.setAttribute('data-selected-answer', '');
        }
        row.querySelectorAll(ROW_CONTROLS).forEach(function (el) {
            el.disabled = !!isNotApplicable || el.getAttribute('data-base-disabled') === 'true';
        });
    }

    function persistNotApplicable(controlId, assessmentId, isNotApplicable) {
        return GX.fetch('/assessment/' + assessmentId + '/control/' + controlId + '/not-applicable', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ notApplicable: !!isNotApplicable })
        }).then(function (response) {
            if (!response.ok) throw new Error('not-applicable update failed');
            return response.json();
        });
    }

    function answerSelect(controlId) {
        return $('select.answer-select[data-control-id="' + controlId + '"]');
    }

    /* ----------------------------------------------------------- override */
    function toggleOverride(checkbox) {
        var controlId = checkbox.getAttribute('data-control-id');
        var assessmentId = checkbox.getAttribute('data-assessment-id');

        if (checkbox.checked) {
            // Enable override - apply the first available answer
            var firstOption = answerSelect(controlId).find('option').filter(function () { return !!$(this).val(); }).first();
            if (firstOption.length === 0) {
                checkbox.checked = false;
                return;
            }
            var answerId = firstOption.val();
            $.ajax({
                url: '/assessment/' + assessmentId + '/answer-override',
                type: 'POST',
                data: { controlId: controlId, answerId: answerId },
                success: function () { updateControlAfterOverride(controlId, answerId); },
                error: function () {
                    notifyError(GX.t('assessmentDetails.error.overrideFailed', 'Could not override the answer. Please try again.'));
                    checkbox.checked = false;
                }
            });
        } else {
            // Disable override - revert to the org service answer
            $.ajax({
                url: '/assessment/' + assessmentId + '/control/' + controlId + '/remove-override',
                type: 'POST',
                success: function () { updateControlAfterRemoveOverride(controlId, assessmentId); },
                error: function () {
                    notifyError(GX.t('assessmentDetails.error.overrideRevertFailed', 'Could not revert to the org service answer. Please try again.'));
                    checkbox.checked = true;
                }
            });
        }
    }

    function fetchControlState(controlId, assessmentId, callback) {
        $.ajax({
            url: '/assessment/' + assessmentId + '/control/' + controlId + '/state',
            type: 'GET',
            dataType: 'json',
            success: callback,
            error: function () { /* the UI is already updated locally */ }
        });
    }

    function updateControlAfterOverride(controlId, answerId) {
        fetchControlState(controlId, window.assessmentId || 0, function (state) {
            var $dropdown = answerSelect(controlId);
            $dropdown.val(answerId);
            var $row = $dropdown.closest('tr');
            if ($row.length === 0) return;

            var $toggle = $row.find('.gx-override-toggle[data-control-id="' + controlId + '"]');
            if ($toggle.length > 0 && !$toggle.prop('checked')) $toggle.prop('checked', true);

            // Keep showing the org service name even when the override is active
            var $origin = $row.find('.gx-ctrl__origin-name');
            if (state.orgServiceName && $origin.length > 0) $origin.text(state.orgServiceName);

            $dropdown.prop('disabled', false).attr('data-base-disabled', 'false').removeClass('is-taken-over');

            var $textarea = $row.find('textarea[data-control-id="' + controlId + '"]');
            if ($textarea.length > 0) {
                $textarea.prop('disabled', false).attr('data-base-disabled', 'false');
                $textarea.prop('placeholder', GX.t('assessmentDetails.control.commentPlaceholder', 'Add comment (optional)'));
            }

            var $guideBtn = $row.find('.gx-guide-btn[data-control-id="' + controlId + '"]');
            if ($guideBtn.length > 0) {
                $guideBtn.prop('disabled', false).attr('data-base-disabled', 'false');
                $guideBtn.prop('title', GX.t('assessmentDetails.control.guideTitle', 'Get AI-powered answering guide'));
            }
        });
    }

    function updateControlAfterRemoveOverride(controlId, assessmentId) {
        fetchControlState(controlId, assessmentId, function (state) {
            var $dropdown = answerSelect(controlId);
            var $row = $dropdown.closest('tr');
            if ($row.length === 0) return;

            $dropdown.val(state.orgServiceAnswerId ? state.orgServiceAnswerId : '');

            var $toggle = $row.find('.gx-override-toggle[data-control-id="' + controlId + '"]');
            if ($toggle.length > 0 && $toggle.prop('checked')) $toggle.prop('checked', false);

            var $origin = $row.find('.gx-ctrl__origin-name');
            if (state.orgServiceName && $origin.length > 0) $origin.first().text(state.orgServiceName);

            $dropdown.prop('disabled', true).attr('data-base-disabled', 'true').addClass('is-taken-over');

            var $textarea = $row.find('textarea[data-control-id="' + controlId + '"]');
            if ($textarea.length > 0) {
                $textarea.val(state.orgServiceComment ? state.orgServiceComment : '');
                $textarea.prop('disabled', true).attr('data-base-disabled', 'true');
                $textarea.prop('placeholder', GX.t('assessmentDetails.control.noOrgServiceComment', 'No comment from org service'));
            }

            var $guideBtn = $row.find('.gx-guide-btn[data-control-id="' + controlId + '"]');
            if ($guideBtn.length > 0) {
                $guideBtn.prop('disabled', true).attr('data-base-disabled', 'true');
                $guideBtn.prop('title', GX.t('assessmentDetails.control.guideTakenOver', 'Disabled for taken-over answers'));
            }
        });
    }

    /* -------------------------------------------- filters and completion */
    var filterState = {
        showUnansweredOnly: false,
        selectedMaturityLevel: '',
        totalControls: 0,
        answeredControls: 0,
        maturityAnswers: []
    };

    function debounce(func, wait) {
        var timeout;
        return function () {
            var context = this, args = arguments;
            clearTimeout(timeout);
            timeout = setTimeout(function () { func.apply(context, args); }, wait);
        };
    }

    function updateCompletionDisplay() {
        var percentage = filterState.totalControls > 0
            ? Math.round((filterState.answeredControls / filterState.totalControls) * 100)
            : 0;
        var answeredEl = document.getElementById('answered-count');
        var totalEl = document.getElementById('total-count');
        var percentEl = document.getElementById('completion-percentage');
        var fillEl = document.getElementById('completion-bar-fill');

        if (answeredEl) answeredEl.textContent = filterState.answeredControls;
        if (totalEl) totalEl.textContent = filterState.totalControls;
        if (percentEl) percentEl.textContent = percentage + '%';
        if (fillEl) {
            fillEl.style.width = percentage + '%';
            fillEl.classList.toggle('is-done', percentage >= 100);
        }
    }

    function updateAnsweredCount() {
        filterState.totalControls = 0;
        filterState.answeredControls = 0;
        document.querySelectorAll('.answer-select').forEach(function (select) {
            if (isRowNotApplicable(select.closest('tr'))) return;
            filterState.totalControls++;
            if (select.value && select.value.trim() !== '') filterState.answeredControls++;
        });
        updateCompletionDisplay();
    }

    function checkDomainCompleteness() {
        document.querySelectorAll('[data-gx-domain-done]').forEach(function (doneEl) {
            var domainId = doneEl.getAttribute('data-domain-id');
            var applicable = 0;
            var answered = 0;
            document.querySelectorAll('.answer-select[data-domain-id="' + domainId + '"]').forEach(function (select) {
                if (isRowNotApplicable(select.closest('tr'))) return;
                applicable++;
                if (select.value) answered++;
            });
            doneEl.hidden = !(applicable > 0 && answered === applicable);
            var countEl = document.querySelector('[data-gx-domain-count][data-domain-id="' + domainId + '"]');
            if (countEl) countEl.textContent = applicable > 0 ? answered + ' / ' + applicable : '';
        });
    }

    function populateMaturityFilter() {
        // CR-008 point 5: the filter works on the stored answer text; a translated option only changes the label
        var maturityLabels = {};
        document.querySelectorAll('.answer-select').forEach(function (select) {
            select.querySelectorAll('option').forEach(function (option) {
                var key = (option.getAttribute('data-gx-original') || option.text).trim();
                if (option.value && key) maturityLabels[key] = option.text.trim();
            });
        });
        filterState.maturityAnswers = Object.keys(maturityLabels).sort();

        var filterSelect = document.getElementById('filter-maturity-select');
        if (filterSelect && filterState.maturityAnswers.length > 0) {
            while (filterSelect.options.length > 1) filterSelect.remove(1);
            filterState.maturityAnswers.forEach(function (level) {
                var option = document.createElement('option');
                option.value = level;
                option.textContent = maturityLabels[level];
                filterSelect.appendChild(option);
            });
        }
    }

    // Sort controls within each domain table by the given attribute (name / reference / tag)
    function sortControls(sortBy) {
        if (!sortBy) sortBy = 'name';
        document.querySelectorAll('details.gx-domain').forEach(function (domain) {
            var tbody = domain.querySelector('table.gx-ctrl-table tbody');
            if (!tbody) return;
            var rows = Array.from(tbody.querySelectorAll('tr')).filter(function (r) {
                return r.getAttribute('data-control-id') !== null;
            });
            rows.sort(function (a, b) {
                var va = (a.getAttribute('data-control-' + sortBy) || '').trim();
                var vb = (b.getAttribute('data-control-' + sortBy) || '').trim();
                if (!va && !vb) return 0;
                if (!va) return 1;
                if (!vb) return -1;
                return va.localeCompare(vb, undefined, { numeric: true, sensitivity: 'base' });
            });
            rows.forEach(function (r) { tbody.appendChild(r); });
        });
    }

    function applyFilters() {
        var allRows = document.querySelectorAll('.gx-ctrl-table tbody tr[data-control-id]');
        var feedbackFilter = document.getElementById('filter-qualified-feedback');
        var feedbackValue = feedbackFilter ? feedbackFilter.value : '';
        var isFilterActive = filterState.showUnansweredOnly || filterState.selectedMaturityLevel || feedbackValue;
        var visibleCount = 0;
        var totalCount = 0;

        checkDomainCompleteness();

        allRows.forEach(function (row) {
            var select = row.querySelector('.answer-select');
            if (!select) return;
            totalCount++;
            var showRow = true;
            var feedbackSelect = row.querySelector('.qualified-feedback-select');

            if (feedbackValue && (!feedbackSelect || (feedbackSelect.value || 'UNSET') !== feedbackValue)) {
                row.hidden = true;
                return;
            }

            if (isRowNotApplicable(row)) {
                row.hidden = !!filterState.showUnansweredOnly;
                if (!filterState.showUnansweredOnly) visibleCount++;
                return;
            }

            if (filterState.showUnansweredOnly && select.value && select.value.trim() !== '') showRow = false;

            if (showRow && filterState.selectedMaturityLevel) {
                if (select.value) {
                    var selectedOption = select.querySelector('option[value="' + select.value + '"]');
                    if (selectedOption && selectedOption.text.trim() !== filterState.selectedMaturityLevel) showRow = false;
                } else {
                    var matchingOption = false;
                    var options = select.querySelectorAll('option');
                    for (var i = 0; i < options.length; i++) {
                        if (options[i].text.trim() === filterState.selectedMaturityLevel) {
                            matchingOption = true;
                            break;
                        }
                    }
                    if (!matchingOption) showRow = false;
                }
            }

            row.hidden = !showRow;
            if (showRow) visibleCount++;
        });

        var visibleDomains = 0;
        document.querySelectorAll('details.gx-domain').forEach(function (domain) {
            var doneEl = domain.querySelector('[data-gx-domain-done]');
            var domainComplete = doneEl && !doneEl.hidden;
            if (filterState.showUnansweredOnly && domainComplete) {
                domain.hidden = true;
                return;
            }
            var hasVisibleRow = false;
            domain.querySelectorAll('tbody tr[data-control-id]').forEach(function (row) {
                if (!row.hidden) hasVisibleRow = true;
            });
            domain.hidden = !hasVisibleRow && !!isFilterActive;
            if (!domain.hidden) visibleDomains++;
        });

        var emptyEl = document.getElementById('controls-empty');
        if (emptyEl) emptyEl.hidden = !(isFilterActive && visibleDomains === 0 && totalCount > 0);
        if (domainToggle) domainToggle.refresh();
        var countEl = document.getElementById('controls-result-count');
        if (countEl) {
            countEl.textContent = GX.t('assessmentDetails.filter.count', '{0} of {1} controls shown', [visibleCount, totalCount]);
        }
    }

    function initializeFilterBar() {
        updateAnsweredCount();
        populateMaturityFilter();

        var unansweredToggle = document.getElementById('filter-unanswered-toggle');
        if (unansweredToggle) {
            unansweredToggle.addEventListener('change', function (e) {
                filterState.showUnansweredOnly = e.target.checked;
                applyFilters();
            });
        }
        var maturitySelect = document.getElementById('filter-maturity-select');
        if (maturitySelect) {
            maturitySelect.addEventListener('change', function (e) {
                filterState.selectedMaturityLevel = e.target.value;
                applyFilters();
            });
        }
        var feedbackFilter = document.getElementById('filter-qualified-feedback');
        if (feedbackFilter) feedbackFilter.addEventListener('change', applyFilters);

        var sortSelect = document.getElementById('filter-sort-select');
        if (sortSelect) {
            sortSelect.addEventListener('change', function (e) {
                sortControls(e.target.value || 'name');
                applyFilters();
            });
            sortControls(sortSelect.value || 'name');
        }

        var expandBtn = document.getElementById('expand-collapse-all-btn');
        if (expandBtn) {
            domainToggle = GX.bindExpandAll({
                button: expandBtn,
                label: document.getElementById('expand-collapse-label'),
                itemSelector: 'details.gx-domain',
                expandText: function () { return GX.t('assessmentDetails.filter.expandAll', 'Expand all'); },
                collapseText: function () { return GX.t('assessmentDetails.filter.collapseAll', 'Collapse all'); }
            });
        }

        updateCompletionDisplay();
        applyFilters();
    }

    /* -------------------------------------------------- expand / collapse */
    var domainToggle = null;

    /* ------------------------------------------------------------- charts */
    var chartInstance = null;
    var maturityChartInstance = null;

    function gradientColors(n, start, end) {
        var cols = [];
        for (var i = 0; i < n; i++) {
            var t = n === 1 ? 0 : i / (n - 1);
            cols.push('rgb(' + Math.round(start.r + (end.r - start.r) * t) + ',' +
                Math.round(start.g + (end.g - start.g) * t) + ',' +
                Math.round(start.b + (end.b - start.b) * t) + ')');
        }
        return cols;
    }

    function renderLegend(data, colors) {
        var legend = document.getElementById('answer-summary-legend');
        if (!legend) return;
        legend.innerHTML = '';
        data.forEach(function (item, idx) {
            var row = document.createElement('div');
            row.className = 'gx-legend__item';
            row.setAttribute('role', 'listitem');
            row.style.borderLeftColor = colors[idx];
            var label = document.createElement('span');
            label.className = 'gx-legend__label';
            label.textContent = item.label;
            var values = document.createElement('span');
            values.className = 'gx-legend__values';
            var count = document.createElement('span');
            count.className = 'gx-legend__count';
            count.textContent = GX.t('assessmentDetails.summary.answers', '{0} answer(s)', [item.count]);
            var percent = document.createElement('span');
            percent.className = 'gx-legend__percent';
            percent.textContent = item.percent + '%';
            values.appendChild(count);
            values.appendChild(percent);
            row.appendChild(label);
            row.appendChild(values);
            legend.appendChild(row);
        });
    }

    function initializeAnswerSummaryChart() {
        var ctx = document.getElementById('answerSummaryChart');
        if (!ctx) return;
        var dataItems = document.querySelectorAll('[data-gx-legend-item]');
        if (dataItems.length === 0) return;

        var data = [];
        dataItems.forEach(function (item) {
            data.push({
                label: item.getAttribute('data-label'),
                count: parseInt(item.getAttribute('data-count'), 10),
                percent: item.getAttribute('data-percent')
            });
        });
        data.sort(function (a, b) { return a.label.localeCompare(b.label); });

        // First legend item = red, last = green
        var colors = gradientColors(data.length, { r: 255, g: 59, b: 48 }, { r: 34, g: 197, b: 94 });
        var theme = GX.theme.applyChartDefaults(Chart);

        chartInstance = new Chart(ctx, {
            type: 'doughnut',
            data: {
                labels: data.map(function (d) { return d.label; }),
                datasets: [{
                    data: data.map(function (d) { return d.count; }),
                    backgroundColor: colors,
                    borderColor: theme.surface,
                    borderWidth: 3
                }]
            },
            options: { responsive: false, maintainAspectRatio: true, plugins: { legend: { display: false } } }
        });
        renderLegend(data, colors);
    }

    function updatePieChart() {
        if (!chartInstance) return;
        var counts = {};
        document.querySelectorAll('.answer-select').forEach(function (sel) {
            if (isRowNotApplicable(sel.closest('tr'))) return;
            var selected = sel.options[sel.selectedIndex];
            if (!selected || !selected.value) return;
            var label = (selected.getAttribute('data-gx-original') || selected.textContent || '').trim();
            if (!label) return;
            counts[label] = (counts[label] || 0) + 1;
        });
        var data = Object.keys(counts).map(function (label) {
            return { label: label, count: counts[label] };
        }).sort(function (a, b) { return a.label.localeCompare(b.label); });
        if (data.length === 0) return;

        var total = data.reduce(function (sum, d) { return sum + d.count; }, 0);
        var colors = gradientColors(data.length, { r: 220, g: 53, b: 69 }, { r: 40, g: 167, b: 69 });
        chartInstance.data.labels = data.map(function (d) { return d.label; });
        chartInstance.data.datasets[0].data = data.map(function (d) { return d.count; });
        chartInstance.data.datasets[0].backgroundColor = colors;
        chartInstance.update();
        renderLegend(data.map(function (d) {
            return { label: d.label, count: d.count, percent: total > 0 ? Math.round(d.count / total * 100) : 0 };
        }), colors);
    }

    function initializeMaturityRatingChart() {
        var ctx = document.getElementById('maturityRatingChart');
        if (!ctx) return;

        var domainNames = {};
        document.querySelectorAll('[data-gx-domain-name]').forEach(function (e) {
            var id = e.getAttribute('data-domain-id');
            if (id) domainNames[id] = e.getAttribute('data-domain-name') || GX.t('assessmentDetails.chart.domainFallback', 'Domain {0}', [id]);
        });

        // Always read from the live selects so the chart reflects the current selections
        var agg = {};
        var ratingsList = [];
        var ratingToLabel = {};

        document.querySelectorAll('select.answer-select').forEach(function (sel) {
            var row = sel.closest('tr');
            if (row && row.getAttribute('data-not-applicable') === 'true') return;
            Array.from(sel.options).forEach(function (opt) {
                var r = parseFloat(opt.getAttribute('data-rating'));
                var t = (opt.getAttribute('data-gx-original') || opt.textContent || '').trim();
                if (opt.value && !isNaN(r) && t) ratingToLabel[r] = t;
            });
            var domainId = sel.getAttribute('data-domain-id');
            if (!domainId) return;
            // Unanswered applicable controls count as 0, like in the PDF and Word reports
            var selectedOpt = sel.options[sel.selectedIndex];
            var rating = (selectedOpt && selectedOpt.value) ? parseFloat(selectedOpt.getAttribute('data-rating')) : 0;
            if (isNaN(rating)) rating = 0;
            ratingsList.push(rating);
            if (!agg[domainId]) agg[domainId] = { sum: 0, count: 0 };
            agg[domainId].sum += rating;
            agg[domainId].count += 1;
        });

        var domainData = Object.keys(agg).map(function (did) {
            var cnt = agg[did].count;
            return {
                name: domainNames[did] || GX.t('assessmentDetails.chart.domainFallback', 'Domain {0}', [did]),
                average: cnt > 0 ? agg[did].sum / cnt : 0
            };
        });

        var allRatings = Object.keys(ratingToLabel).map(Number).sort(function (a, b) { return a - b; });
        var detectedMaxRating = allRatings.length > 0
            ? allRatings[allRatings.length - 1]
            : (ratingsList.length > 0 ? Math.max.apply(null, ratingsList) : 5);

        if (domainData.length === 0) return;
        domainData.sort(function (a, b) { return a.name.localeCompare(b.name); });

        var labels = domainData.map(function (d) { return d.name; });
        var values = domainData.map(function (d) { return parseFloat(d.average.toFixed(2)); });

        // Size the chart height so that every bar is about 1.5em high
        if (ctx.parentElement) {
            var rootFontSize = parseFloat(getComputedStyle(document.documentElement).fontSize) || 16;
            ctx.parentElement.style.height = ((labels.length || 1) * 1.5 + 2) * rootFontSize + 'px';
        }

        if (maturityChartInstance) maturityChartInstance.destroy();

        var xMax = detectedMaxRating > 5 ? 100 : detectedMaxRating;
        var step = detectedMaxRating > 5 ? 10 : 1;

        var theme = GX.theme.applyChartDefaults(Chart);
        maturityChartInstance = new Chart(ctx, {
            type: 'bar',
            data: {
                labels: labels,
                datasets: [{
                    label: GX.t('assessmentDetails.chart.averageMaturity', 'Average maturity per domain'),
                    data: values,
                    backgroundColor: GX.theme.alpha(theme.brand, 0.75),
                    borderColor: theme.brand,
                    borderWidth: 2,
                    borderRadius: 0
                }]
            },
            options: {
                indexAxis: 'y',
                responsive: true,
                maintainAspectRatio: false,
                plugins: {
                    legend: { display: true, position: 'top' },
                    tooltip: {
                        callbacks: {
                            label: function (context) {
                                var v = context.parsed.x;
                                var closest = null;
                                var closestDiff = Infinity;
                                allRatings.forEach(function (r) {
                                    var diff = Math.abs(r - v);
                                    if (diff < closestDiff) { closestDiff = diff; closest = r; }
                                });
                                return (closest !== null && ratingToLabel[closest]) ? ratingToLabel[closest] : '';
                            }
                        }
                    }
                },
                scales: {
                    x: {
                        beginAtZero: true,
                        max: xMax,
                        ticks: {
                            stepSize: step,
                            // Show the maturity answer label instead of the raw number
                            callback: function (value) { return ratingToLabel[value] || ''; }
                        }
                    },
                    y: { ticks: { autoSkip: false, maxTicksLimit: labels.length } }
                }
            }
        });
    }

    var debouncedUpdateMaturityChart = debounce(function () {
        try { initializeMaturityRatingChart(); } catch (e) { /* chart is optional */ }
    }, 300);
    var debouncedUpdatePieChart = debounce(updatePieChart, 300);

    function refreshAfterAnswerChange() {
        updateAnsweredCount();
        checkDomainCompleteness();
        debouncedUpdateMaturityChart();
        debouncedUpdatePieChart();
    }

    ui.resizeCharts = function () {
        if (chartInstance) chartInstance.resize();
        if (maturityChartInstance) maturityChartInstance.resize();
    };

    document.addEventListener('gx:themechange', function () {
        if (chartInstance) {
            var theme = GX.theme.applyChartDefaults(Chart);
            chartInstance.data.datasets[0].borderColor = theme.surface;
            chartInstance.update('none');
        }
        if (maturityChartInstance) {
            try { initializeMaturityRatingChart(); } catch (e) { /* chart is optional */ }
        }
    });
    ui.applyFilters = applyFilters;
    ui.updateAnsweredCount = updateAnsweredCount;
    ui.checkDomainCompleteness = checkDomainCompleteness;
    ui.setRowNotApplicableState = setRowNotApplicableState;
    ui.debouncedUpdateMaturityChart = debouncedUpdateMaturityChart;
    ui.debouncedUpdatePieChart = debouncedUpdatePieChart;
    ui.icon = icon;

    /* ----------------------------------------------------- answering guide */
    var currentGuide = { controlId: null, controlName: null, securityCatalogId: null, questions: [], answers: {}, proposedAnswer: null, comment: null };

    function resetGuideState() {
        currentGuide = { controlId: null, controlName: null, securityCatalogId: null, questions: [], answers: {}, proposedAnswer: null, comment: null };
    }

    function guideShowOverlay(label) {
        $('#answering-guide-overlay-label').text(label || GX.t('assessmentDetails.loading', 'Loading…'));
        $('#answering-guide-overlay').addClass('is-active');
    }

    function guideHideOverlay() {
        $('#answering-guide-overlay').removeClass('is-active');
    }

    function guideError(message) {
        $('#answering-guide-questions').empty().append($('<p class="gx-field-error" role="alert"/>').text(message));
    }

    function openAnsweringGuide(controlId, controlName, controlDetail, securityCatalogId) {
        resetGuideState();
        currentGuide.controlId = controlId;
        currentGuide.controlName = controlName;
        currentGuide.securityCatalogId = securityCatalogId;

        // CR-008 point 5: the dialog shows the control as the page shows it (translated or original); the AI gets the stored texts
        var $shown = answerSelect(controlId).closest('tr');
        var $shownName = $shown.find('.gx-ctrl__name').first();
        var $shownDetail = $shown.find('.gx-ctrl__detail').first();
        var $name = $('#answering-guide-control-name').empty();
        $name.append($('<h3 class="gx-guide__controlname"/>').text($shownName.length ? $shownName.text().trim() : (controlName || ''))
            .attr('lang', $shownName.attr('lang') || null));
        if (controlDetail) $name.append($('<p/>').text($shownDetail.length ? $shownDetail.text().trim() : controlDetail).attr('lang', $shownDetail.attr('lang') || null));
        $('#answering-guide-questions').empty();
        ui.openDialog('answering-guide-dialog');
        guideShowOverlay(GX.t('assessmentDetails.guide.generatingQuestions', 'Generating questions…'));
        populateGuideMaturityAnswers(controlId);

        // Discard the response if the guide was reopened for another control while the request was in flight
        var openedForControlId = controlId;
        $.ajax({
            url: '/assessment/generate-answering-guide-questions',
            type: 'POST',
            contentType: 'application/json',
            data: JSON.stringify({
                controlId: controlId,
                controlName: controlName,
                controlDetail: controlDetail,
                securityCatalogId: securityCatalogId
            }),
            success: function (response) {
                guideHideOverlay();
                if (currentGuide.controlId !== openedForControlId) return;
                if (response && response.questions && Array.isArray(response.questions)) {
                    currentGuide.questions = response.questions;
                    displayGuideQuestions(response.questions);
                } else {
                    guideError(GX.t('assessmentDetails.guide.loadQuestionsFailed', 'Could not load the questions.'));
                }
            },
            error: function (xhr) {
                guideHideOverlay();
                var message = GX.t('assessmentDetails.guide.questionsError', 'Error generating questions. Please try again.');
                if (xhr.responseJSON && xhr.responseJSON.message) message = xhr.responseJSON.message;
                guideError(message);
            }
        });
    }

    function displayGuideQuestions(questions) {
        var $container = $('#answering-guide-questions').empty();
        var $list = $('<div class="gx-guide__list"/>');
        questions.forEach(function (q, index) {
            var $item = $('<div class="gx-guide__question"/>');
            $item.append($('<p class="gx-guide__qlabel"/>').text((index + 1) + '. ' + q));
            var $pills = $('<div class="gx-guide__pills" role="group"/>');
            [['Yes', GX.t('assessmentDetails.guide.yes', 'Yes')], ['No', GX.t('assessmentDetails.guide.no', 'No')]].forEach(function (opt) {
                $pills.append($('<button type="button" class="gx-pill gx-pill--toggle"/>')
                    .attr('data-question-index', index).attr('data-value', opt[0]).attr('aria-pressed', 'false').text(opt[1]));
            });
            $item.append($pills);
            $list.append($item);
        });
        $container.append($list);
        $container.append($('<button type="button" class="gx-btn gx-btn--primary" data-gx-guide-submit/>')
            .text(GX.t('assessmentDetails.guide.submit', 'Submit answers')));
    }

    $(document).on('click', '#answering-guide-questions .gx-pill', function () {
        var idx = $(this).attr('data-question-index');
        $('#answering-guide-questions .gx-pill[data-question-index="' + idx + '"]').removeClass('is-selected').attr('aria-pressed', 'false');
        $(this).addClass('is-selected').attr('aria-pressed', 'true');
    });

    $(document).on('click', '[data-gx-guide-submit]', function () {
        submitGuideAnswers();
    });

    function maturityModelAnswersFor(controlId) {
        var answers = [];
        answerSelect(controlId).find('option').each(function () {
            var val = $(this).val();
            if (!val) return;
            answers.push({
                id: val,
                answer: $(this).attr('data-gx-original') || $(this).text(),
                rating: $(this).attr('data-rating') !== undefined ? Number($(this).attr('data-rating')) : null,
                description: $(this).attr('data-description') || ''
            });
        });
        return answers;
    }

    function submitGuideAnswers() {
        var answers = [];
        for (var i = 0; i < currentGuide.questions.length; i++) {
            var $selected = $('#answering-guide-questions .gx-pill[data-question-index="' + i + '"].is-selected');
            if ($selected.length === 0) {
                notifyError(GX.t('assessmentDetails.guide.answerAll', 'Please answer all questions before submitting.'));
                return;
            }
            answers.push($selected.attr('data-value'));
        }
        currentGuide.answers = answers;

        var maturityModelAnswers = maturityModelAnswersFor(currentGuide.controlId);
        if (maturityModelAnswers.length === 0) {
            notifyError(GX.t('assessmentDetails.guide.noMaturityAnswers', 'No maturity model answers found for this control.'));
            return;
        }

        $('#answering-guide-questions').hide();
        guideShowOverlay(GX.t('assessmentDetails.guide.generatingAnswer', 'Generating answer…'));

        var submittedControlId = currentGuide.controlId;
        $.ajax({
            url: '/assessment/generate-answer-from-guide',
            type: 'POST',
            contentType: 'application/json',
            data: JSON.stringify({
                controlId: currentGuide.controlId,
                controlName: currentGuide.controlName,
                securityCatalogId: currentGuide.securityCatalogId,
                questions: currentGuide.questions,
                answers: answers,
                maturityModelAnswers: maturityModelAnswers
            }),
            success: function (response) {
                guideHideOverlay();
                if (currentGuide.controlId !== submittedControlId) return;
                $('#answering-guide-questions').show();
                if (response && response.proposedAnswer) {
                    currentGuide.proposedAnswer = response.proposedAnswer;
                    currentGuide.comment = response.comment || null;
                    highlightSuggestedAnswer(response.proposedAnswer);
                } else {
                    notifyError(GX.t('assessmentDetails.guide.answerError', 'Error generating answer. Please try again.'));
                }
            },
            error: function (xhr) {
                guideHideOverlay();
                var message = GX.t('assessmentDetails.guide.answerError', 'Error generating answer. Please try again.');
                if (xhr.responseJSON && xhr.responseJSON.message) message = xhr.responseJSON.message;
                notifyError(message);
                $('#answering-guide-questions').show();
            }
        });
    }

    // Right panel: the maturity answers of the control's drop-down
    function populateGuideMaturityAnswers(controlId) {
        var $list = $('#guide-maturity-answers-list').empty();
        var $select = answerSelect(controlId);
        if ($select.length === 0) {
            $list.append($('<p class="gx-hint"/>').text(GX.t('assessmentDetails.guide.noAnswersAvailable', 'No maturity answers available.')));
            return;
        }
        var items = [];
        $select.find('option').each(function () {
            var val = $(this).val();
            if (!val) return;
            items.push({ id: val, text: ($(this).attr('data-gx-original') || $(this).text()).trim(), label: $(this).text().trim(),
                desc: $(this).attr('data-description-tr') || $(this).attr('data-description') || '' });
        });
        if (items.length === 0) {
            $list.append($('<p class="gx-hint"/>').text(GX.t('assessmentDetails.guide.noAnswersFound', 'No maturity answers found.')));
            return;
        }
        items.forEach(function (item) {
            var $card = $('<button type="button" class="gx-guide__answer"/>')
                .attr('data-answer-id', item.id).attr('data-answer-text', item.text);
            $card.append($('<span class="gx-guide__answername"/>').text(item.label));
            if (item.desc) $card.append($('<span class="gx-guide__answerdesc"/>').text(item.desc));
            $card.on('click', function () { applyAnswerFromGuide(item.id, item.text); });
            $list.append($card);
        });
    }

    function highlightSuggestedAnswer(proposedAnswerText) {
        $('.gx-guide__answer').removeClass('is-suggested');
        var $matched = null;
        $('.gx-guide__answer').each(function () {
            if (($(this).attr('data-answer-text') || '').trim() === proposedAnswerText.trim()) {
                $(this).addClass('is-suggested');
                $matched = $(this);
            }
        });
        if ($matched && $matched[0].scrollIntoView) $matched[0].scrollIntoView({ block: 'nearest' });
    }

    function applyAnswerFromGuide(answerId, answerText) {
        var controlId = currentGuide.controlId;
        if (!controlId) return;
        var $select = answerSelect(controlId);
        if ($select.length === 0) {
            notifyError(GX.t('assessmentDetails.guide.noDropdown', 'Could not find the answer drop-down for this control.'));
            return;
        }
        var comment = currentGuide.comment || null;
        var assessmentId = window.assessmentId || 0;

        // Close the dialog first so that the page update is visible
        ui.closeDialog('answering-guide-dialog');

        function doApplyAnswer() {
            $select.val(answerId).change();
        }

        if (comment && assessmentId) {
            var $textarea = $('textarea.comment-textarea[data-control-id="' + controlId + '"]');
            if ($textarea.length > 0 && !$textarea.prop('disabled')) {
                $textarea.val(comment);
                // Cancel a pending debounce timer so that this immediate save wins
                if (window._commentSaveTimers && window._commentSaveTimers[controlId]) {
                    clearTimeout(window._commentSaveTimers[controlId]);
                    delete window._commentSaveTimers[controlId];
                }
            }
            // Save the comment first, so that the SSE broadcast of the answer save already contains it
            GX.fetch('/assessment/' + assessmentId + '/control/' + controlId + '/comment', {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ comment: comment })
            }).then(doApplyAnswer, doApplyAnswer);
        } else {
            doApplyAnswer();
        }
    }

    /* -------------------------------------------------- word report progress */
    var progressTimer = null;

    function resetProgress() {
        $('#progress-bar-fill').css('width', '0%');
        $('#progress-percentage').text('0%');
        $('#progress-status').text(GX.t('assessmentDetails.report.initializing', 'Initializing…')).removeClass('gx-field-error');
        $('#word-report-progress-foot').prop('hidden', true);
    }

    function stopProgressPolling() {
        if (progressTimer) {
            clearInterval(progressTimer);
            progressTimer = null;
        }
    }

    function startProgressPolling() {
        stopProgressPolling();
        var assessmentId = window.currentAssessmentIdForProgress;
        progressTimer = setInterval(function () {
            $.ajax({
                url: '/assessment/' + assessmentId + '/word-report-progress',
                type: 'GET',
                dataType: 'json',
                success: function (data) {
                    $('#progress-bar-fill').css('width', data.percent + '%');
                    $('#progress-percentage').text(data.percent + '%');
                    $('#progress-status').text(data.status);
                },
                error: function () { /* keep polling */ }
            });
        }, 1000);
    }

    function reportFileName(response, fallback) {
        var match = /filename="?([^";]+)"?/i.exec(response.headers.get('Content-Disposition') || '');
        return match ? match[1] : fallback;
    }

    // The report is fetched (not navigated to) so that a failure is shown in the dialog instead of replacing the page
    function downloadWordReport(href) {
        GX.fetch(href)
            .then(function (response) {
                if (!response.ok) {
                    var failure = new Error('HTTP ' + response.status);
                    failure.status = response.status;
                    throw failure;
                }
                return response.blob().then(function (blob) {
                    return { blob: blob, name: reportFileName(response, 'assessment_' + window.currentAssessmentIdForProgress + '.docx') };
                });
            })
            .then(function (file) {
                stopProgressPolling();
                $('#progress-bar-fill').css('width', '100%');
                $('#progress-percentage').text('100%');
                $('#progress-status').text(GX.t('assessmentDetails.report.complete', 'Report generation complete'));
                var url = URL.createObjectURL(file.blob);
                var link = document.createElement('a');
                link.href = url;
                link.download = file.name;
                document.body.appendChild(link);
                link.click();
                document.body.removeChild(link);
                setTimeout(function () { URL.revokeObjectURL(url); }, 10000);
                setTimeout(function () { ui.closeDialog('word-report-progress-dialog'); }, 1500);
            })
            .catch(function (error) {
                stopProgressPolling();
                $('#progress-status').addClass('gx-field-error').text(error && error.status
                    ? GX.t('assessmentDetails.report.failedHttp', 'The report could not be created (HTTP {0}). Please try again or check the server log.', [error.status])
                    : GX.t('assessmentDetails.report.failed', 'The report could not be created. Please check your connection and try again.'));
                $('#word-report-progress-foot').prop('hidden', false);
            });
    }

    /* ------------------------------------------------------ page start-up */
    $(function () {
        function renderUserPills(users) {
            if (!Array.isArray(users) || users.length === 0) {
                return '<span class="gx-hint">' + escapeText(GX.t('assessmentDetails.value.none', 'None')) + '</span>';
            }
            var html = '<div class="gx-chips">';
            users.forEach(function (user) {
                html += $('<span class="gx-chip"/>').text(user.name || '').prop('outerHTML');
            });
            return html + '</div>';
        }

        // Org unit picker (shared dialog fragments/org-unit-picker.html)
        if (window.createOrgUnitWizard && document.getElementById('choose-orgunit-btn')) {
            var hiddenInput = document.getElementById('orgunit-hidden');
            hiddenInput.value = window.currentOrgUnitId || '';
            window.createOrgUnitWizard({
                modalId: 'orgunit-modal-bg',
                openButtonId: 'choose-orgunit-btn',
                closeOnSelect: true,
                selectedId: function () { return hiddenInput.value || window.currentOrgUnitId || ''; },
                onSelect: function (unit) {
                    hiddenInput.value = String(unit.id);
                    document.getElementById('orgunit-form').submit();
                }
            });
        }

        // IS managers / assessors dialog
        $('#choose-users-btn').click(function () {
            var assessmentId = window.assessmentId || 0;
            var addAssessorMode = !!window.assessmentAddAssessorMode;
            var usersEndpoint = addAssessorMode ? ('/assessment/' + assessmentId + '/assessors') : '/users/api';
            var $select = $('#users-multiselect');
            setHidden('#users-modal-error', true);
            ui.openDialog('users-dialog');
            $select.prop('disabled', true).empty().append($('<option/>').text(GX.t('assessmentDetails.loading', 'Loading…')));

            var assignedUserIds = window.assessmentAssignedUserIds || [];
            $.getJSON(usersEndpoint, function (users) {
                $select.empty();
                if (!$.isArray(users) || users.length === 0) {
                    $select.append($('<option>').val('').text(addAssessorMode
                        ? GX.t('assessmentDetails.users.noAssessors', '(No assessors found)')
                        : GX.t('assessmentDetails.users.noUsers', '(No users found)')));
                } else if (addAssessorMode) {
                    var assignedSet = new Set((assignedUserIds || []).map(function (id) { return String(id); }));
                    var usersToAdd = users.filter(function (user) { return !assignedSet.has(String(user.id)); });
                    if (usersToAdd.length === 0) {
                        $select.append($('<option>').val('').text(GX.t('assessmentDetails.users.allAdded', '(All assessors are already added)')));
                    } else {
                        usersToAdd.forEach(function (user) {
                            $select.append($('<option>').val(user.id).text(user.name + ' (' + user.email + ')'));
                        });
                    }
                } else {
                    users.forEach(function (user) {
                        var $opt = $('<option>').val(user.id).text(user.name + ' (' + user.email + ')');
                        if (assignedUserIds.includes(user.id) || assignedUserIds.includes(user.id.toString())) $opt.prop('selected', true);
                        $select.append($opt);
                    });
                }
                $select.prop('disabled', false);
            }).fail(function () {
                $select.empty().append($('<option value=""/>').text(addAssessorMode
                    ? GX.t('assessmentDetails.users.loadAssessorsFailed', '(Could not load assessors)')
                    : GX.t('assessmentDetails.users.loadUsersFailed', '(Could not load users)')));
            });
        });

        $('#users-modal-form').submit(function (event) {
            event.preventDefault();
            var selected = $('#users-multiselect').val() || [];
            var assessmentId = window.assessmentId || 0;
            var addAssessorMode = !!window.assessmentAddAssessorMode;
            var updateEndpoint = addAssessorMode ? ('/assessment/' + assessmentId + '/assessors') : ('/assessment/' + assessmentId + '/users');

            if (addAssessorMode && selected.length === 0) {
                showFieldError('#users-modal-error', GX.t('assessmentDetails.users.selectOne', 'Please select at least one user to add.'));
                return;
            }
            $('#users-modal-save-btn').prop('disabled', true);
            setHidden('#users-modal-error', true);
            $.ajax({
                url: updateEndpoint,
                type: 'PUT',
                contentType: 'application/json',
                data: JSON.stringify(selected),
                success: function (updatedUsers) {
                    $('#assessment-users-cell').html(renderUserPills(updatedUsers));
                    ui.closeDialog('users-dialog');
                    $('#users-modal-save-btn').prop('disabled', false);
                    // Keep the assigned user ids in sync so that reopening preselects correctly
                    window.assessmentAssignedUserIds = (updatedUsers || []).map(function (u) { return u.id; });
                },
                error: function (xhr) {
                    var msg = GX.t('assessmentDetails.users.updateFailed', 'Could not update users.');
                    if (xhr.responseJSON && xhr.responseJSON.message) msg += ' ' + xhr.responseJSON.message;
                    showFieldError('#users-modal-error', msg);
                    $('#users-modal-save-btn').prop('disabled', false);
                }
            });
        });

        // Compliance check dialog
        $('#choose-compliance-check-btn').click(function () {
            var $select = $('#compliance-check-select');
            var currentId = window.currentComplianceCheckId;
            var catalogId = window.securityCatalogId || 0;
            setHidden('#compliance-check-modal-error', true);
            $select.prop('disabled', true).empty().append($('<option value=""/>').text(GX.t('assessmentDetails.loading', 'Loading…')));
            ui.openDialog('compliance-check-dialog');

            $.getJSON('/assessment/compliance-checks?catalogId=' + encodeURIComponent(catalogId), function (checks) {
                $select.empty().append($('<option>').val('').text(GX.t('assessmentDetails.compliance.dialogNone', '-- None --')));
                if (Array.isArray(checks)) {
                    checks.forEach(function (check) {
                        var label = check.name || '';
                        if (check.description) label += ' - ' + check.description;
                        var $option = $('<option>').val(check.id).text(label);
                        if (currentId != null && String(check.id) === String(currentId)) $option.prop('selected', true);
                        $select.append($option);
                    });
                }
                $select.prop('disabled', false);
            }).fail(function () {
                $select.empty().append($('<option value=""/>').text(GX.t('assessmentDetails.compliance.loadFailedOption', '(Could not load compliance checks)'))).prop('disabled', true);
                showFieldError('#compliance-check-modal-error', GX.t('assessmentDetails.compliance.loadFailed', 'Could not load compliance checks.'));
            });
        });

        $('#compliance-check-form').submit(function (event) {
            event.preventDefault();
            var assessmentId = window.assessmentId || 0;
            var selectedValue = $('#compliance-check-select').val();
            $('#compliance-check-save-btn').prop('disabled', true);
            setHidden('#compliance-check-modal-error', true);
            $.ajax({
                url: '/assessment/' + assessmentId + '/compliance-check',
                type: 'PUT',
                contentType: 'application/json',
                data: JSON.stringify({ complianceCheckId: selectedValue ? Number(selectedValue) : null }),
                success: function (response) {
                    window.currentComplianceCheckId = response && response.id != null ? response.id : null;
                    ui.closeDialog('compliance-check-dialog');
                    window.location.reload();
                },
                error: function (xhr) {
                    var message = GX.t('assessmentDetails.compliance.updateFailed', 'Could not update the compliance check.');
                    if (xhr.responseJSON && xhr.responseJSON.message) message += ' ' + xhr.responseJSON.message;
                    showFieldError('#compliance-check-modal-error', message);
                    $('#compliance-check-save-btn').prop('disabled', false);
                }
            });
        });

        // Org services dialog
        $('#choose-orgservices-btn').click(function () {
            var assessmentId = window.assessmentId || 0;
            var $list = $('#orgservice-list');
            ui.openDialog('orgservice-dialog');
            $list.empty().append($('<em/>').text(GX.t('assessmentDetails.loading', 'Loading…')));

            function failure(message) {
                $list.empty().append($('<p class="gx-field-error" role="alert"/>').text(message));
            }
            $.getJSON('/assessment/all-orgservices', function (allServices) {
                $.getJSON('/assessment/' + assessmentId + '/orgservice-ids', function (assignedIds) {
                    $list.empty();
                    if (Array.isArray(allServices) && allServices.length > 0) {
                        allServices.forEach(function (os) {
                            var checked = Array.isArray(assignedIds) && assignedIds.map(String).indexOf(String(os.id)) !== -1;
                            var $label = $('<label class="gx-check-row"/>');
                            $label.append($('<input type="checkbox" name="orgServiceIds"/>').val(os.id).prop('checked', checked));
                            $label.append($('<span/>').text(os.name));
                            $list.append($label);
                        });
                    } else {
                        $list.append($('<p class="gx-hint"/>').text(GX.t('assessmentDetails.orgServices.none', 'No org services available.')));
                    }
                }).fail(function () {
                    failure(GX.t('assessmentDetails.orgServices.loadAssignedFailed', 'Could not load the assigned org services.'));
                });
            }).fail(function () {
                failure(GX.t('assessmentDetails.orgServices.loadFailed', 'Could not load org services.'));
            });
        });

        $('#orgservice-form').submit(function (event) {
            event.preventDefault();
            var assessmentId = window.assessmentId || 0;
            var selected = [];
            $('#orgservice-list input[name="orgServiceIds"]:checked').each(function () { selected.push(Number($(this).val())); });
            $('#orgservice-modal-save').prop('disabled', true);
            $.ajax({
                url: '/assessment/' + assessmentId + '/orgservices',
                type: 'PUT',
                contentType: 'application/json',
                data: JSON.stringify(selected),
                success: function () { location.reload(); },
                error: function () {
                    notifyError(GX.t('assessmentDetails.orgServices.updateFailed', 'Could not update the org services.'));
                    $('#orgservice-modal-save').prop('disabled', false);
                }
            });
        });

        // Answering guide button (delegated: rows can be re-rendered)
        $(document).on('click', '.gx-guide-btn', function () {
            openAnsweringGuide($(this).data('control-id'), $(this).data('control-name'), $(this).data('control-detail'), window.securityCatalogId || 0);
        });
        var guideDialog = document.getElementById('answering-guide-dialog');
        if (guideDialog) {
            guideDialog.addEventListener('close', function () {
                guideHideOverlay();
                $('#answering-guide-questions').empty().show();
                $('#guide-maturity-answers-list').empty();
                resetGuideState();
            });
        }

        // Direct URL
        $('#create-url-btn').click(function () {
            var assessmentId = window.assessmentId || 0;
            var $btn = $('#create-url-btn');
            $btn.prop('disabled', true);
            $.ajax({
                url: '/assessment/' + assessmentId + '/create-url',
                type: 'POST',
                success: function (data) {
                    $btn.prop('disabled', false);
                    if (data && data.directUrl) {
                        var fullUrl = data.externalUrl || (window.location.origin + data.directUrl);
                        $('#create-url-modal-link').attr('href', fullUrl).text(fullUrl);
                        $('#create-url-modal-expiry').text(data.expirationDate || '');
                        $('#create-url-copy-status').text('');
                        ui.openDialog('create-url-dialog');
                        $('#assessment-url-link').attr('href', fullUrl).attr('title', fullUrl).text(fullUrl);
                        $('#assessment-external-url-row').prop('hidden', false);
                        $('#assessment-url-expiry-value').text(data.expirationDate || '');
                        $('#assessment-url-expiry').prop('hidden', !data.expirationDate);
                        $('#assessment-url-none').prop('hidden', true);
                    }
                },
                error: function () {
                    $btn.prop('disabled', false);
                    notifyError(GX.t('assessmentDetails.url.createFailed', 'Error creating the URL. Please try again.'));
                }
            });
        });

        // Copy buttons of the internal / external link rows in the details table
        $(document).on('click', '[data-ad-copy]', function () {
            var $btn = $(this);
            var url = $($btn.attr('data-ad-copy')).attr('href') || '';
            var $status = $btn.closest('.gx-ad-urlrow').find('[data-ad-copy-status]');
            if (!url) return;
            function copied() {
                $status.text(GX.t('assessmentDetails.url.copied', 'Copied!'));
                setTimeout(function () { $status.text(''); }, 2000);
            }
            function fallbackCopy() {
                var ta = document.createElement('textarea');
                ta.value = url;
                ta.className = 'gx-sr-only';
                document.body.appendChild(ta);
                ta.select();
                document.execCommand('copy');
                document.body.removeChild(ta);
                copied();
            }
            if (navigator.clipboard && navigator.clipboard.writeText) {
                navigator.clipboard.writeText(url).then(copied).catch(fallbackCopy);
            } else {
                fallbackCopy();
            }
        });

        $('#create-url-copy-btn').click(function () {
            var url = $('#create-url-modal-link').text().trim();
            if (!url) return;
            function copied() {
                $('#create-url-copy-status').text(GX.t('assessmentDetails.url.copied', 'Copied!'));
                setTimeout(function () { $('#create-url-copy-status').text(''); }, 2000);
            }
            function fallbackCopy() {
                var ta = document.createElement('textarea');
                ta.value = url;
                ta.className = 'gx-sr-only';
                document.body.appendChild(ta);
                ta.select();
                document.execCommand('copy');
                document.body.removeChild(ta);
                copied();
            }
            if (navigator.clipboard && navigator.clipboard.writeText) {
                navigator.clipboard.writeText(url).then(copied).catch(fallbackCopy);
            } else {
                fallbackCopy();
            }
        });

        // Save the answer when the drop-down changes (delegated: also fired by wizard / guide)
        $(document).on('change', '.answer-select', function () {
            try {
                var select = $(this);
                var controlId = select.data('control-id');
                var answerId = select.val();
                var $feedback = select.siblings('.answer-feedback').first();
                if ($feedback.length === 0) {
                    $feedback = $('<span class="answer-feedback" role="status" aria-live="polite"></span>');
                    select.after($feedback);
                }
                $feedback.empty();
                select.removeClass('is-saved is-error');

                var assessmentId = window.assessmentId || 0;
                if (!answerId || !assessmentId || !controlId) return;

                var $row = select.closest('tr');
                var isOverride = false;
                if ($row.length > 0) {
                    var $ov = $row.find('.gx-override-toggle[data-control-id="' + controlId + '"]');
                    if ($ov.length > 0) isOverride = !!$ov.prop('checked');
                }

                $.ajax({
                    url: '/assessment/' + assessmentId + '/answer',
                    type: 'POST',
                    traditional: true,
                    contentType: 'application/x-www-form-urlencoded; charset=UTF-8',
                    data: { controlId: controlId, answerId: answerId, isOverride: isOverride },
                    success: function () {
                        select.addClass('is-saved');
                        $feedback.html('<span class="gx-ad-saved" title="' + escapeText(GX.t('assessmentDetails.answer.saved', 'Saved')) + '">' + icon('check-circle', true) +
                            '<span class="gx-sr-only">' + escapeText(GX.t('assessmentDetails.answer.saved', 'Saved')) + '</span></span>');
                        setTimeout(function () {
                            $feedback.empty();
                            select.removeClass('is-saved');
                        }, 1500);

                        // data-selected-answer is used by charts and filters
                        var $tr = select.closest('tr');
                        if ($tr.length > 0) {
                            var $chosen = select.find('option:selected');
                            $tr.attr('data-selected-answer', ($chosen.attr('data-gx-original') || $chosen.text() || '').trim());
                        }
                        if (isOverride) {
                            var $ovcb = $tr.find('.gx-override-toggle[data-control-id="' + controlId + '"]');
                            if ($ovcb.length > 0 && !$ovcb.prop('checked')) $ovcb.prop('checked', true);
                        }
                        refreshAfterAnswerChange();
                    },
                    error: function (jqXHR) {
                        select.addClass('is-error');
                        var msg = (jqXHR && jqXHR.responseText) ? jqXHR.responseText : GX.t('assessmentDetails.answer.saveError', 'Error saving the answer.');
                        if ((msg || '').trim().toLowerCase() === 'not_applicable') {
                            var $trNa = select.closest('tr');
                            if ($trNa.length > 0) {
                                setRowNotApplicableState($trNa.get(0), true);
                                $trNa.find('.not-applicable-checkbox').prop('checked', true);
                                refreshAfterAnswerChange();
                                applyFilters();
                            }
                            msg = GX.t('assessmentDetails.answer.naMessage', 'This control is marked as not applicable.');
                        }
                        $feedback.empty().append($('<span class="gx-field-error"/>').text(msg));
                    }
                });
            } catch (e) {
                console.error('Error in answer-select change handler', e);
            }
        });

        $(document).on('change', '.gx-override-toggle', function () {
            toggleOverride(this);
        });

        $(document).on('change', '.not-applicable-checkbox', function () {
            var checkbox = this;
            var controlId = checkbox.getAttribute('data-control-id');
            var assessmentId = checkbox.getAttribute('data-assessment-id');
            var isNotApplicable = checkbox.checked;
            var row = checkbox.closest('tr');

            if (!controlId || !assessmentId || !row) {
                checkbox.checked = !isNotApplicable;
                return;
            }
            setRowNotApplicableState(row, isNotApplicable);
            refreshAfterAnswerChange();
            applyFilters();

            persistNotApplicable(controlId, assessmentId, isNotApplicable).catch(function () {
                checkbox.checked = !isNotApplicable;
                setRowNotApplicableState(row, !isNotApplicable);
                refreshAfterAnswerChange();
                applyFilters();
                notifyError(GX.t('assessmentDetails.na.updateFailed', 'Could not update the not-applicable state.'));
            });
        });

        // Word report: show progress while the browser downloads the file
        $('#word-report-btn').click(function (e) {
            e.preventDefault();
            var href = $(this).attr('href');
            resetProgress();
            ui.openDialog('word-report-progress-dialog');
            startProgressPolling();
            downloadWordReport(href);
        });
        var progressDialog = document.getElementById('word-report-progress-dialog');
        if (progressDialog) {
            progressDialog.addEventListener('close', function () {
                stopProgressPolling();
                resetProgress();
            });
        }

        // Initial state
        document.querySelectorAll('tr[data-control-id]').forEach(function (row) {
            captureBaseDisabledState(row);
            setRowNotApplicableState(row, isRowNotApplicable(row));
        });
        initializeFilterBar();
        checkDomainCompleteness();
        setTimeout(initializeAnswerSummaryChart, 100);
        setTimeout(function () {
            try { initializeMaturityRatingChart(); } catch (e) { /* chart is optional */ }
        }, 250);

        document.body.addEventListener('change', function (e) {
            if (e.target.classList && e.target.classList.contains('answer-select')) {
                checkDomainCompleteness();
                updateAnsweredCount();
                debouncedUpdateMaturityChart();
                debouncedUpdatePieChart();
            }
        });
    });
})();
