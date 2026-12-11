/**
 * Global authorization error handler.
 *
 * Intercepts fetch / XMLHttpRequest / jQuery AJAX calls and shows a toast for 403 Forbidden responses.
 * Loaded by navigation :: mainNav on every page (needs gx-ui.js for GX.toast; GX.t comes from gx-shell.js).
 */
(function () {
    'use strict';

    function defaultMessage() {
        return GX.t('authorization.forbidden', 'You do not have permission to perform this action.');
    }

    function showForbiddenError(message) {
        GX.toast(message || defaultMessage(), 'danger');
    }

    /** Shows the server message of a 403 response body (JSON {message}) or the default text. */
    function reportForbidden(bodyText) {
        var message = null;
        try {
            message = JSON.parse(bodyText).message;
        } catch (e) {
            message = null;
        }
        showForbiddenError(message);
    }

    /**
     * URLs whose 403 responses are handled silently (no popup).
     * These are internal ping/keepalive endpoints where a 403 is non-critical.
     */
    var SILENT_403_PATTERNS = [
        '/session/keepalive',
        // the landing page task list shows its own message and rolls the status back
        '/api/tasks/'
    ];

    function isSilent403(url) {
        if (!url) return false;
        return SILENT_403_PATTERNS.some(function (p) { return url.indexOf(p) !== -1; });
    }

    /* Native fetch */
    var originalFetch = window.fetch;
    window.fetch = function () {
        var args = arguments;
        var requestUrl = typeof args[0] === 'string' ? args[0]
            : (args[0] && typeof args[0].url === 'string' ? args[0].url : '');
        return originalFetch.apply(this, args).then(function (response) {
            if (response.status === 403 && !isSilent403(requestUrl)) {
                response.clone().text().then(reportForbidden, function () { showForbiddenError(); });
            }
            return response;
        }, function (error) {
            console.error('Fetch error:', error);
            throw error;
        });
    };

    /* XMLHttpRequest (also covers jQuery AJAX) */
    var originalOpen = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (method, url) {
        this._requestURL = url;
        return originalOpen.apply(this, arguments);
    };

    var originalSend = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.send = function () {
        var xhr = this;
        var originalOnLoad = xhr.onload;
        xhr.onload = function () {
            if (xhr.status === 403) reportForbidden(xhr.responseText);
            if (originalOnLoad) originalOnLoad.call(xhr);
        };
        return originalSend.apply(this, arguments);
    };

    /** Public API for showing authorization errors */
    window.showAuthorizationError = showForbiddenError;
})();
