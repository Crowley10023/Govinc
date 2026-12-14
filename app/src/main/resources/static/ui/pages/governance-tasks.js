/*
 * governance-tasks.js - client-side filters (status, assignee, project) of /governance/tasks.
 */
(function () {
  'use strict';

  var status = document.getElementById('filterStatus');
  var user = document.getElementById('filterUser');
  var project = document.getElementById('filterProject');
  var count = document.getElementById('taskCount');
  var list = document.getElementById('taskList');
  var noMatch = document.getElementById('taskNoMatch');
  if (!list || !status || !user || !project) return;

  function apply() {
    var items = list.querySelectorAll('[data-gx-task]');
    var visible = 0;
    Array.prototype.forEach.call(items, function (item) {
      var show = (!status.value || item.getAttribute('data-status') === status.value)
        && (!user.value || item.getAttribute('data-user-id') === user.value)
        && (!project.value || item.getAttribute('data-project-id') === project.value);
      item.hidden = !show;
      if (show) visible++;
    });
    list.hidden = visible === 0;
    noMatch.hidden = visible !== 0;
    count.textContent = GX.t('govTasks.count', '{0} of {1}', [visible, items.length]);
  }

  [status, user, project].forEach(function (select) { select.addEventListener('change', apply); });
  document.addEventListener('click', function (event) {
    if (!event.target.closest('[data-gx-filter-reset]')) return;
    status.value = '';
    user.value = '';
    project.value = '';
    apply();
  });
  document.addEventListener('gx:task-status-changed', apply);
})();
