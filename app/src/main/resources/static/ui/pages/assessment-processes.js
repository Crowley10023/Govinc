/*
 * assessment-processes.js - "Process log" panel on the assessment details page (admin / ISM, feature on).
 * Lists the runs started on this assessment, with a link to the run log. Processes cannot be started manually (CR-007).
 * Endpoint: GET /api/process-runs?entityType=ASSESSMENT&entityId=.
 */
(function () {
  'use strict';

  var panel = document.getElementById('assessmentProcesses');
  if (!panel) return;

  var assessmentId = panel.getAttribute('data-assessment-id');
  var list = document.getElementById('assessmentProcessRuns');

  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  function api(url, options) {
    return GX.fetch(url, options).then(function (response) {
      return response.json().catch(function () { return {}; }).then(function (body) {
        if (!response.ok) throw new Error(body.message || ('HTTP ' + response.status));
        return body;
      });
    });
  }

  function loadRuns() {
    return api('/api/process-runs?entityType=ASSESSMENT&size=10&entityId=' + encodeURIComponent(assessmentId)).then(function (result) {
      list.textContent = '';
      result.items.forEach(function (run) {
        var li = document.createElement('li');
        li.className = 'pr-step';
        var link = document.createElement('a');
        link.className = 'gx-link';
        link.href = '/security-process/runs?run=' + encodeURIComponent(run.id);
        link.textContent = run.processName + ' (v' + run.versionNumber + ')';
        li.appendChild(link);
        li.appendChild(document.createTextNode(' \u2013 ' + t('processUi.runStatus.' + run.status, run.status) + ' \u2013 '
          + new Date(run.startedAt).toLocaleString()));
        list.appendChild(li);
      });
      document.getElementById('assessmentProcessEmpty').hidden = result.items.length > 0;
    }).catch(function (error) { GX.toast(error.message, 'danger'); });
  }

  loadRuns();
})();
