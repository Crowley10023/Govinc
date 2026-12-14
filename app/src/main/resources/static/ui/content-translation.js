/*
 * content-translation.js - behaviour of translated catalog content (CR-008 point 5), shared by the assessment details and the
 * direct view.
 *  - "Show original" / "Show translation" toggle ([data-gx-tr-toggle]): every element with data-gx-original shows its original text
 *    (and the lang attribute of the source language, data-gx-source-lang) instead of the translation, and back.
 *  - "Translate" action of one interviewee comment ([data-gx-translate-comment]): the comment is sent to the AI provider only by
 *    this click; the translation is shown below the comment with a "Machine translated" marker; the comment itself is not changed.
 * Public: GX.contentTranslation.setShowOriginal(flag), GX.contentTranslation.showingOriginal().
 */
(function () {
  'use strict';

  var GX = window.GX = window.GX || {};
  var showingOriginal = false;

  function t(key, fallback, params) { return typeof GX.t === 'function' ? GX.t(key, fallback, params) : fallback; }

  function swap(el, original) {
    if (original) {
      if (el.__gxTranslated === undefined) {
        el.__gxTranslated = el.textContent;
        el.__gxTranslatedLang = el.getAttribute('lang');
      }
      el.textContent = el.getAttribute('data-gx-original');
      var source = el.getAttribute('data-gx-source-lang');
      if (source) el.setAttribute('lang', source); else el.removeAttribute('lang');
    } else if (el.__gxTranslated !== undefined) {
      el.textContent = el.__gxTranslated;
      if (el.__gxTranslatedLang) el.setAttribute('lang', el.__gxTranslatedLang); else el.removeAttribute('lang');
      el.__gxTranslated = undefined;
    }
  }

  function setShowOriginal(flag) {
    showingOriginal = !!flag;
    Array.prototype.forEach.call(document.querySelectorAll('[data-gx-original]'), function (el) { swap(el, showingOriginal); });
    Array.prototype.forEach.call(document.querySelectorAll('[data-gx-tr-badge]'), function (badge) { badge.hidden = showingOriginal; });
    Array.prototype.forEach.call(document.querySelectorAll('[data-gx-tr-toggle]'), function (button) {
      button.setAttribute('aria-pressed', showingOriginal ? 'true' : 'false');
      button.textContent = showingOriginal
        ? (button.getAttribute('data-label-translated') || t('contentTranslation.showTranslation', 'Show translation'))
        : (button.getAttribute('data-label-original') || t('contentTranslation.showOriginal', 'Show original'));
    });
  }

  GX.contentTranslation = { setShowOriginal: setShowOriginal, showingOriginal: function () { return showingOriginal; } };

  document.addEventListener('click', function (event) {
    var toggle = event.target.closest && event.target.closest('[data-gx-tr-toggle]');
    if (toggle) {
      setShowOriginal(!showingOriginal);
      return;
    }
    var button = event.target.closest && event.target.closest('[data-gx-translate-comment]');
    if (button) translateComment(button);
  });

  function translateComment(button) {
    var holder = button.closest('[data-gx-comment-translate]');
    var box = holder.querySelector('[data-gx-translation-result]');
    var text = holder.querySelector('[data-gx-translation-text]');
    var url = '/assessment/' + encodeURIComponent(button.getAttribute('data-assessment-id'))
      + '/control/' + encodeURIComponent(button.getAttribute('data-control-id')) + '/comment-translation';
    button.disabled = true;
    button.setAttribute('aria-busy', 'true');
    GX.fetch(url, { method: 'POST' }).then(function (response) {
      return response.text().then(function (body) {
        var data = {};
        try { data = body ? JSON.parse(body) : {}; } catch (e) { data = {}; }
        return { ok: response.ok, data: data };
      });
    }).then(function (result) {
      button.disabled = false;
      button.removeAttribute('aria-busy');
      if (!result.ok) {
        GX.toast((result.data && result.data.message) || t('contentTranslation.comment.failed', 'The comment could not be translated.'), 'danger');
        return;
      }
      text.textContent = result.data.translation;
      text.setAttribute('lang', result.data.language || '');
      var note = holder.querySelector('[data-gx-translation-note]');
      if (!note) {
        note = document.createElement('p');
        note.className = 'gx-hint';
        note.setAttribute('data-gx-translation-note', '');
        box.appendChild(note);
      }
      note.textContent = result.data.unchanged ? t('contentTranslation.comment.unchanged', 'The comment is already in this language.') : '';
      note.hidden = !result.data.unchanged;
      box.hidden = false;
    }).catch(function () {
      button.disabled = false;
      button.removeAttribute('aria-busy');
      GX.toast(t('contentTranslation.comment.failed', 'The comment could not be translated.'), 'danger');
    });
  }
})();
