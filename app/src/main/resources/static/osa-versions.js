/*
 * osa-versions.js - versions of an org service assessment (shared by orgservice-assessment.html and
 * orgservice-assessment-simple.html; this file is a static asset and is not processed by Thymeleaf):
 *   - version selector and "make new version" button of fragment orgservice-assessment-version-bar.html
 *   - "changed" badges with a history tooltip for rows that differ from the previous version
 *   - read-only mode when a past version is shown
 *
 * DOM / data contract with the templates:
 *   select[data-osa-version-select]                 switches ?version=
 *   button[data-osa-new-version][data-org-service-id]  freezes the current ratings as a new version
 *   tr.control-row[data-control-id] with data-prev-percent / data-prev-comment / data-prev-version (previous version values),
 *     .control-percent (rating input) and .control-comment (textarea) inside it
 *   window.OSA_READONLY (boolean) and window.OSA_HISTORY ({controlId: [{version, percent, comment}, ...]}) set by an inline script
 *   GX.osa.model (selected maturity model, osa-common.js) is used to show answer names; "osa:modelchange" refreshes the badges
 * Texts: GX.t('osaVersions.*') -> bundle keys js.osaVersions.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var tip = null;
    var TIP_ID = 'osaTip';

    function el(tag, className, text) {
        var node = document.createElement(tag);
        if (className) node.className = className;
        if (text != null) node.textContent = text;
        return node;
    }

    /* ------------------------------------------------------------ switch / create versions */
    function switchVersion(version) {
        var url = new URL(window.location.href);
        url.searchParams.set('version', version);
        window.location.href = url.toString();
    }

    function makeNewVersion(btn) {
        GX.confirm({
            title: GX.t('osaVersions.new.title', 'Make new version'),
            message: GX.t('osaVersions.new.confirm', 'Freeze the current ratings and comments as a version and start a new one?'),
            confirmLabel: GX.t('osaVersions.new.action', 'Make new version')
        }).then(function (yes) {
            if (!yes) return;
            btn.disabled = true;
            GX.fetch('/orgservice-assessment/' + encodeURIComponent(btn.getAttribute('data-org-service-id')) + '/new-version', { method: 'POST' })
                .then(function (response) { return response.json(); })
                .then(function (data) {
                    if (data.success) {
                        var url = new URL(window.location.href);
                        url.searchParams.delete('version');
                        window.location.href = url.toString();
                    } else {
                        btn.disabled = false;
                        GX.toast(data.message || GX.t('osaVersions.new.failed', 'Could not create a new version.'), 'danger');
                    }
                })
                .catch(function () {
                    btn.disabled = false;
                    GX.toast(GX.t('osaVersions.new.failed', 'Could not create a new version.'), 'danger');
                });
        });
    }

    document.addEventListener('change', function (event) {
        if (event.target && event.target.matches && event.target.matches('[data-osa-version-select]')) switchVersion(event.target.value);
    });

    document.addEventListener('click', function (event) {
        var btn = event.target && event.target.closest ? event.target.closest('[data-osa-new-version]') : null;
        if (btn) makeNewVersion(btn);
    });

    /* ------------------------------------------------------------ history tooltip */
    function ensureTip() {
        if (!tip) {
            tip = el('div', 'gx gx-osa-tip');
            tip.id = TIP_ID;
            tip.setAttribute('role', 'tooltip');
            tip.hidden = true;
            document.body.appendChild(tip);
        }
        return tip;
    }

    function buildTip(data) {
        var t = ensureTip();
        t.innerHTML = '';
        t.appendChild(el('div', 'gx-osa-tip__title', data.title));
        if (!data.frames.length) {
            var none = el('div', 'gx-osa-tip__frame');
            none.appendChild(el('em', null, GX.t('osaVersions.tip.noHistory', 'No history available')));
            t.appendChild(none);
        }
        data.frames.forEach(function (frame) {
            var box = el('div', 'gx-osa-tip__frame');
            box.appendChild(el('div', 'gx-osa-tip__key', frame.key));
            var text = el('div', 'gx-osa-tip__text');
            if (frame.empty) text.appendChild(el('em', null, GX.t('osaVersions.tip.empty', '(empty)'))); else text.textContent = frame.text;
            box.appendChild(text);
            t.appendChild(box);
        });
        if (data.now) t.appendChild(el('div', 'gx-osa-tip__now', data.now));
    }

    function showTip(badge) {
        if (!badge._tipData) return;
        buildTip(badge._tipData);
        var t = ensureTip();
        t.hidden = false;
        badge.setAttribute('aria-describedby', TIP_ID);
        var rect = badge.getBoundingClientRect();
        var width = t.offsetWidth, height = t.offsetHeight;
        var left = Math.min(Math.max(8, rect.left + rect.width / 2 - width / 2), window.innerWidth - width - 8);
        var top = rect.top - height - 10;
        if (top < 8) top = rect.bottom + 10;
        t.style.left = left + 'px';
        t.style.top = top + 'px';
    }

    function hideTip() {
        if (tip) tip.hidden = true;
    }

    function answerLabel(percent) {
        var model = GX.osa ? GX.osa.model : null;
        if (!model || !model.maturityAnswers) return null;
        var match = model.maturityAnswers.find(function (a) { return String(a.rating) === String(percent); });
        return match ? match.answer : null;
    }

    function ratingText(percent) {
        var label = answerLabel(percent);
        var base = (percent == null || percent === '' ? '0' : String(percent)) + '%';
        return label ? GX.t('osaVersions.tip.ratingWithAnswer', '{0} \u2013 {1}', [base, label]) : base;
    }

    function badge(cell, kind) {
        var b = cell.querySelector('.gx-osa-delta[data-kind="' + kind + '"]');
        if (!b) {
            b = el('button', 'gx-osa-delta');
            b.type = 'button';
            b.setAttribute('data-kind', kind);
            b.setAttribute('aria-label', kind === 'rating'
                ? GX.t('osaVersions.changed.rating', 'Rating changed compared with the previous version')
                : GX.t('osaVersions.changed.comment', 'Comment changed compared with the previous version'));
            var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
            svg.setAttribute('class', 'gx-icon gx-icon--sm');
            svg.setAttribute('aria-hidden', 'true');
            var use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
            use.setAttribute('href', '#gx-i-refresh');
            svg.appendChild(use);
            b.appendChild(svg);
            b.appendChild(el('span', null, GX.t('osaVersions.changed', 'changed')));
            b.addEventListener('mouseenter', function () { showTip(b); });
            b.addEventListener('focus', function () { showTip(b); });
            b.addEventListener('mouseleave', hideTip);
            b.addEventListener('blur', hideTip);
            b.addEventListener('keydown', function (event) { if (event.key === 'Escape') hideTip(); });
            cell.appendChild(b);
        }
        return b;
    }

    // Up to 5 previous versions, each in its own frame.
    function history(controlId) {
        return ((window.OSA_HISTORY && window.OSA_HISTORY[controlId]) || []).slice(0, 5);
    }

    function versionKey(h) {
        return GX.t('osaVersions.tip.version', 'Version {0}', [h.version]);
    }

    function refreshRow(row) {
        if (!row.hasAttribute('data-prev-percent')) return;
        var controlId = row.getAttribute('data-control-id');
        var percentInput = row.querySelector('.control-percent');
        var textarea = row.querySelector('.control-comment');

        if (percentInput) {
            var cell = percentInput.closest('td');
            var prevPercent = row.getAttribute('data-prev-percent');
            var existing = cell.querySelector('.gx-osa-delta[data-kind="rating"]');
            if (String(parseInt(percentInput.value || '0', 10)) !== String(parseInt(prevPercent, 10))) {
                badge(cell, 'rating')._tipData = {
                    title: GX.t('osaVersions.tip.ratingHistory', 'Rating history'),
                    frames: history(controlId).map(function (h) { return { key: versionKey(h), text: ratingText(h.percent) }; }),
                    now: GX.t('osaVersions.tip.now', 'Now: {0}', [ratingText(percentInput.value || '0')])
                };
            } else if (existing) {
                existing.remove();
                hideTip();
            }
        }

        if (textarea) {
            var commentCell = textarea.closest('td');
            var prevComment = (row.getAttribute('data-prev-comment') || '').trim();
            var existingComment = commentCell.querySelector('.gx-osa-delta[data-kind="comment"]');
            if (textarea.value.trim() !== prevComment) {
                badge(commentCell, 'comment')._tipData = {
                    title: GX.t('osaVersions.tip.commentHistory', 'Comment history'),
                    frames: history(controlId).map(function (h) {
                        var comment = (h.comment || '').trim();
                        if (comment.length > 300) comment = comment.substring(0, 300) + '\u2026';
                        return { key: versionKey(h), text: comment, empty: !comment };
                    }),
                    now: ''
                };
            } else if (existingComment) {
                existingComment.remove();
                hideTip();
            }
        }
    }

    function refreshAll() {
        Array.prototype.forEach.call(document.querySelectorAll('.control-row'), refreshRow);
    }

    document.addEventListener('DOMContentLoaded', function () {
        if (window.OSA_READONLY) {
            Array.prototype.forEach.call(
                document.querySelectorAll('.control-row input, .control-row select, .control-row textarea, .control-row button'),
                function (node) { node.setAttribute('inert', ''); node.disabled = true; });
        }
        refreshAll();
        document.addEventListener('input', function (event) {
            var row = event.target.closest && event.target.closest('.control-row');
            if (row) refreshRow(row);
        });
        document.addEventListener('change', function (event) {
            var row = event.target.closest && event.target.closest('.control-row');
            if (row) setTimeout(function () { refreshRow(row); }, 0);
        });
        document.addEventListener('osa:modelchange', function () { setTimeout(refreshAll, 0); });
    });
})();
