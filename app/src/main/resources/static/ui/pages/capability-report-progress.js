/*
 * capability-report-progress.js - shows simulated progress while /capability-report/calculate runs,
 * then replaces the page with the rendered result.
 */
(function () {
  'use strict';

  var card = document.getElementById('calcCard');
  if (!card) return;
  var reportId = card.getAttribute('data-report-id');

  var bar = document.getElementById('calcBar');
  var percent = document.getElementById('calcPercent');
  var stepEl = document.getElementById('calcStep');
  var progress = document.getElementById('calcProgress');
  var errorBox = document.getElementById('calcError');
  var errorMsg = document.getElementById('calcErrorMsg');

  var steps = [
    { pct: 12, msg: GX.t('capabilityReportProgress.step1', 'Collecting org unit hierarchy and all child units…') },
    { pct: 28, msg: GX.t('capabilityReportProgress.step2', 'Locating assessments for each org unit…') },
    { pct: 46, msg: GX.t('capabilityReportProgress.step3', 'Selecting most recent assessment per org unit…') },
    { pct: 60, msg: GX.t('capabilityReportProgress.step4', 'Loading control answers from assessments…') },
    { pct: 74, msg: GX.t('capabilityReportProgress.step5', 'Applying security catalog filter…') },
    { pct: 86, msg: GX.t('capabilityReportProgress.step6', 'Calculating scores for each security control domain…') },
    { pct: 94, msg: GX.t('capabilityReportProgress.step7', 'Aggregating capability scores…') },
    { pct: 99, msg: GX.t('capabilityReportProgress.step8', 'Finishing up…') }
  ];
  var stepIdx = 0;

  function setProgress(pct) {
    bar.style.width = pct + '%';
    percent.textContent = pct + '%';
  }

  function advance() {
    if (stepIdx < steps.length) {
      var s = steps[stepIdx++];
      setProgress(s.pct);
      stepEl.textContent = s.msg;
    }
  }

  advance();
  var timer = window.setInterval(advance, 650);

  GX.fetch('/capability-report/calculate?id=' + encodeURIComponent(reportId))
    .then(function (response) {
      if (!response.ok) {
        throw new Error(GX.t('capabilityReportProgress.httpError', 'The server returned HTTP {0}.', [response.status]));
      }
      return response.text();
    })
    .then(function (html) {
      window.clearInterval(timer);
      setProgress(100);
      bar.classList.add('is-done');
      stepEl.textContent = GX.t('capabilityReportProgress.done', 'Done!');
      window.setTimeout(function () {
        document.open();
        document.write(html);
        document.close();
      }, 350);
    })
    .catch(function (err) {
      window.clearInterval(timer);
      progress.classList.add('gx-hidden');
      stepEl.textContent = '';
      errorMsg.textContent = (err && err.message) || GX.t('capabilityReportProgress.unexpected', 'An unexpected error occurred.');
      errorBox.classList.remove('gx-hidden');
    });
})();
