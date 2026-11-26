/*
 * capability-report-view.js - dialogs of the capability report result page
 * (used assessments, controls of a domain taken from server-rendered <template> elements).
 */
(function () {
  'use strict';

  var assessmentDialog = document.getElementById('assessmentListDialog');
  var controlsDialog = document.getElementById('domainControlsDialog');
  var controlsBody = document.getElementById('domainControlsBody');
  var controlsEmpty = document.getElementById('domainControlsEmpty');
  var controlsTitle = document.getElementById('domainControlsTitle');

  function openDialog(dialog) {
    if (dialog && !dialog.open) dialog.showModal();
  }

  var assessmentOpen = document.getElementById('assessmentListOpen');
  if (assessmentOpen) {
    assessmentOpen.addEventListener('click', function () { openDialog(assessmentDialog); });
  }

  function showControls(button) {
    var tpl = document.getElementById(button.getAttribute('data-template'));
    var name = button.getAttribute('data-name') || '';
    while (controlsBody.firstChild) controlsBody.removeChild(controlsBody.firstChild);
    var rows = tpl && tpl.content ? tpl.content.querySelectorAll('li') : [];
    var hasRows = rows.length > 0;
    Array.prototype.forEach.call(rows, function (item) {
      var answered = item.getAttribute('data-answered') === 'true';
      var tr = document.createElement('tr');
      var nameCell = document.createElement('td');
      nameCell.textContent = item.getAttribute('data-name') || '';
      var scoreCell = document.createElement('td');
      scoreCell.className = 'gx-table__num';
      if (answered) {
        scoreCell.textContent = item.getAttribute('data-score');
      } else {
        var dash = document.createElement('span');
        dash.className = 'gx-hint';
        dash.setAttribute('aria-hidden', 'true');
        dash.textContent = '\u2014';
        var sr = document.createElement('span');
        sr.className = 'gx-sr-only';
        sr.textContent = GX.t('capabilityReportView.controls.notAnswered', 'Not answered');
        scoreCell.appendChild(dash);
        scoreCell.appendChild(sr);
      }
      var answeredCell = document.createElement('td');
      if (answered) {
        answeredCell.innerHTML = '<svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-check"/></svg>';
        var yes = document.createElement('span');
        yes.className = 'gx-sr-only';
        yes.textContent = GX.t('common.yes', 'Yes');
        answeredCell.appendChild(yes);
      }
      tr.appendChild(nameCell);
      tr.appendChild(scoreCell);
      tr.appendChild(answeredCell);
      controlsBody.appendChild(tr);
    });
    controlsEmpty.classList.toggle('gx-hidden', hasRows);
    controlsTitle.textContent = GX.t('capabilityReportView.controls.dialogTitle', '{0} — Security controls', [name]);
    openDialog(controlsDialog);
  }

  document.addEventListener('click', function (event) {
    if (event.target.tagName === 'DIALOG') {
      event.target.close();
      return;
    }
    var opener = event.target.closest('[data-gx-controls]');
    if (opener) showControls(opener);
  });
})();
