(function () {
  'use strict';

  // Language links keep the current path and query (e.g. ?id=...) and only set ?lang=
  document.addEventListener('click', function (event) {
    var link = event.target.closest && event.target.closest('a[data-gx-lang]');
    if (!link) return;
    event.preventDefault();
    var url = new URL(window.location.href);
    url.searchParams.set('lang', link.getAttribute('data-gx-lang'));
    window.location.assign(url.toString());
  });
})();
