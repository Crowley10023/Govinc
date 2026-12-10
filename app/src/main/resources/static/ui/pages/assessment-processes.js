/*
 * assessment-processes.js - "Processes" panel on the assessment details page (admin / ISM, feature on).
 * Lists the runs started on this assessment and starts an active process manually.
 * Endpoints: GET /api/process-runs?entityType=ASSESSMENT&entityId=, GET /api/process-definitions, POST /api/process-definitions/{id}/run.
 */
(function () {
  'use strict';

  var panel = document.getElementById('assessmentProcesses');
  if (!panel) return;

  var assessmentId = panel.getAttribute('data-assessment-id');
  var list = document.getElementById('assessmentProcessRuns');
  var select = document.getElementById('assessmentProcessSelect');
  var runButton = document.getElementById('assessmentProcessRun');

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

  function loadProcesses() {
    return api('/api/process-definitions').then(function (all) {
      select.textContent = '';
      var active = all.filter(function (d) { return d.state === 'ACTIVE'; });
      active.forEach(function (d) {
        var option = document.createElement('option');
        option.value = d.id;
        option.textContent = d.name;
        select.appendChild(option);
      });
      runButton.disabled = active.length === 0;
      select.disabled = active.length === 0;
    }).catch(function () { runButton.disabled = true; });
  }

  runButton.addEventListener('click', function () {
    if (!select.value) return;
    runButton.disabled = true;
    api('/api/process-definitions/' + encodeURIComponent(select.value) + '/run', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ entityType: 'ASSESSMENT', entityId: Number(assessmentId) })
    }).then(function () {
      GX.toast(t('processUi.panel.started', 'The process was started.'), 'success');
      setTimeout(loadRuns, 1500);
    }).catch(function (error) { GX.toast(error.message, 'danger'); })
      .then(function () { runButton.disabled = false; });
  });

  loadProcesses();
  loadRuns();
})();
