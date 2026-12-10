/*
 * process-runs.js - run log on /security-process/runs: list, filter, step details, approve, reject and cancel.
 * Endpoints: GET /api/process-runs[/{id}], POST /api/process-runs/{id}/approve|reject|cancel.
 */
(function () {
  'use strict';

  var rows = document.getElementById('runsRows');
  if (!rows) return;

  function $(id) { return document.getElementById(id); }
  function t(key, fallback, params) { return GX.t(key, fallback, params); }

  var STATUSES = ['PENDING', 'RUNNING', 'WAITING_APPROVAL', 'SUCCEEDED', 'FAILED', 'SKIPPED', 'ABORTED'];
  var page = 0;
  var total = 0;
  var size = 25;
  var current = null;

  function api(url, options) {
    return GX.fetch(url, options).then(function (response) {
      return response.json().catch(function () { return {}; }).then(function (body) {
        if (!response.ok) { var error = new Error(body.message || ('HTTP ' + response.status)); error.body = body; throw error; }
        return body;
      });
    });
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function statusBadge(status) {
    var kind = status === 'SUCCEEDED' ? 'success' : (status === 'FAILED' || status === 'ABORTED') ? 'danger'
      : status === 'WAITING_APPROVAL' ? 'warning' : 'neutral';
    return el('span', 'gx-badge gx-badge--' + kind, t('processUi.runStatus.' + status, status));
  }

  function when(value) { return value ? new Date(value).toLocaleString() : '\u2014'; }

  function entityText(run) {
    var label = run.entityLabel || ('#' + run.entityId);
    return t('processUi.entityKind.' + run.entityType, run.entityType) + ': ' + label;
  }

  function eventText(run) {
    var text = t('processUi.trigger.' + run.event, run.event);
    if (run.from || run.to) text += ' (' + (run.from || '\u2014') + ' \u2192 ' + (run.to || '\u2014') + ')';
    return text;
  }

  function query() {
    var params = ['page=' + page, 'size=' + size];
    if ($('runsProcess').value) params.push('definitionId=' + encodeURIComponent($('runsProcess').value));
    if ($('runsStatus').value) params.push('status=' + encodeURIComponent($('runsStatus').value));
    return '/api/process-runs?' + params.join('&');
  }

  function load() {
    return api(query()).then(function (result) {
      total = result.total;
      rows.textContent = '';
      result.items.forEach(function (run) {
        var tr = document.createElement('tr');
        tr.appendChild(el('td', null, when(run.startedAt)));
        var name = el('td', 'gx-table__primary gx-break');
        name.appendChild(document.createTextNode(run.processName + ' (v' + run.versionNumber + ')'));
        tr.appendChild(name);
        tr.appendChild(el('td', 'gx-break', entityText(run)));
        tr.appendChild(el('td', 'gx-break', eventText(run)));
        var status = el('td');
        status.appendChild(statusBadge(run.status));
        tr.appendChild(status);
        var actions = el('td', 'gx-table__actions');
        var open = el('button', 'gx-btn gx-btn--ghost gx-btn--sm', t('processUi.runs.open', 'Details'));
        open.type = 'button';
        open.setAttribute('aria-label', t('processUi.runs.openNamed', 'Details of the run of {0}', [run.processName]));
        open.addEventListener('click', function () { openRun(run.id); });
        actions.appendChild(open);
        tr.appendChild(actions);
        rows.appendChild(tr);
      });
      $('runsEmpty').hidden = total > 0;
      $('runsTable').hidden = total === 0;
      $('runsCount').textContent = t('processUi.runs.count', '{0} runs', [total]);
      $('runsPrev').disabled = page === 0;
      $('runsNext').disabled = (page + 1) * size >= total;
    }).catch(function (error) { GX.toast(error.message, 'danger'); });
  }

  function row(label, value) {
    var wrap = el('div');
    wrap.appendChild(el('strong', null, label + ': '));
    wrap.appendChild(document.createTextNode(value));
    return wrap;
  }

  function openRun(id) {
    return api('/api/process-runs/' + encodeURIComponent(id)).then(function (run) {
      current = run;
      var host = $('runDetail');
      host.textContent = '';
      var head = el('div');
      head.appendChild(row(t('processUi.col.name', 'Process'), run.processName + ' (v' + run.versionNumber + ')'));
      head.appendChild(row(t('processUi.runs.col.entity', 'Object'), entityText(run)));
      head.appendChild(row(t('processUi.runs.col.event', 'Event'), eventText(run)));
      head.appendChild(row(t('processUi.runs.col.started', 'Started'), when(run.startedAt)));
      head.appendChild(row(t('processUi.runs.finished', 'Finished'), when(run.finishedAt)));
      var line = el('div');
      line.appendChild(el('strong', null, t('processUi.col.state', 'Status') + ': '));
      line.appendChild(statusBadge(run.status));
      head.appendChild(line);
      if (run.error) head.appendChild(el('p', 'gx-alert gx-alert--danger', run.error));
      host.appendChild(head);
      var list = el('ol', 'pr-steps');
      run.steps.forEach(function (step) {
        var li = el('li', 'pr-step');
        var title = el('div');
        title.appendChild(el('strong', null, step.sequence + '. ' + t('processUi.node.' + step.nodeKind, step.nodeKind) + ' (' + step.nodeId + ') '));
        title.appendChild(statusBadge(step.status));
        li.appendChild(title);
        if (step.input) li.appendChild(el('p', 'pe-pre', step.input));
        if (step.output) li.appendChild(el('p', 'pe-pre', step.output));
        if (step.rationale) li.appendChild(el('p', 'pe-pre', t('processUi.runs.aiRationale', 'AI: {0}', [step.rationale])));
        if (step.error) li.appendChild(el('p', 'gx-alert gx-alert--danger', step.error));
        li.appendChild(el('p', 'gx-hint', when(step.startedAt) + (step.durationMs != null ? ' \u00b7 ' + step.durationMs + ' ms' : '') + (step.actor ? ' \u00b7 ' + step.actor : '')));
        if (step.approvalTaskId) {
          var link = el('a', 'gx-link', t('processUi.runs.approvalTask', 'Approval task #{0}', [step.approvalTaskId]));
          link.href = '/governance/tasks';
          li.appendChild(link);
        }
        list.appendChild(li);
      });
      host.appendChild(list);
      var waiting = run.status === 'WAITING_APPROVAL';
      $('runApprove').hidden = !(waiting && run.canDecide);
      $('runReject').hidden = !(waiting && run.canDecide);
      $('runCancel').hidden = !waiting;
      if (!$('runDialog').open) $('runDialog').showModal();
    }).catch(function (error) { GX.toast(error.message, 'danger'); });
  }

  function decide(action, confirmation) {
    function send() {
      return api('/api/process-runs/' + encodeURIComponent(current.id) + '/' + action, { method: 'POST' }).then(function () {
        GX.toast(t('processUi.runs.done.' + action, 'Done'), 'success');
        return openRun(current.id).then(load);
      }).catch(function (error) { GX.toast(error.message, 'danger'); });
    }
    if (!confirmation) return send();
    return GX.confirm(confirmation).then(function (yes) { if (yes) return send(); });
  }

  $('runApprove').addEventListener('click', function () { decide('approve'); });
  $('runReject').addEventListener('click', function () {
    decide('reject', { title: t('processUi.runs.rejectTitle', 'Reject?'), message: t('processUi.runs.rejectText', 'The run ends without the step being carried out.'), confirmLabel: t('processUi.runs.reject', 'Reject'), danger: true });
  });
  $('runCancel').addEventListener('click', function () {
    decide('cancel', { title: t('processUi.runs.cancelTitle', 'Cancel the run?'), message: t('processUi.runs.cancelText', 'The run ends and the waiting step is not carried out.'), confirmLabel: t('processUi.runs.cancel', 'Cancel run'), danger: true });
  });

  $('runsPrev').addEventListener('click', function () { if (page > 0) { page--; load(); } });
  $('runsNext').addEventListener('click', function () { page++; load(); });
  ['runsProcess', 'runsStatus'].forEach(function (id) { $(id).addEventListener('change', function () { page = 0; load(); }); });

  var statusSelect = $('runsStatus');
  var all = document.createElement('option');
  all.value = '';
  all.textContent = t('processUi.list.filter.all', 'All');
  statusSelect.appendChild(all);
  STATUSES.forEach(function (s) {
    var o = document.createElement('option');
    o.value = s;
    o.textContent = t('processUi.runStatus.' + s, s);
    statusSelect.appendChild(o);
  });

  api('/api/process-definitions').then(function (list) {
    var select = $('runsProcess');
    var first = document.createElement('option');
    first.value = '';
    first.textContent = t('processUi.list.filter.all', 'All');
    select.appendChild(first);
    list.forEach(function (d) {
      var o = document.createElement('option');
      o.value = d.id;
      o.textContent = d.name;
      select.appendChild(o);
    });
  }).catch(function () { });

  var wanted = new URLSearchParams(window.location.search).get('run');
  load().then(function () { if (wanted) openRun(wanted); });
})();
