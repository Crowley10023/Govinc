/*
 * image-upload.js - client-side validation and preview for the logo upload on /config/image-upload.
 * The server repeats the type and size checks; this only gives immediate, translated feedback.
 */
(function () {
  'use strict';

  var MAX_BYTES = 5 * 1024 * 1024;

  var form = document.getElementById('uploadForm');
  var input = document.getElementById('imageFile');
  var error = document.getElementById('imageFileError');
  var info = document.getElementById('fileInfo');
  var nameEl = document.getElementById('fileName');
  var sizeEl = document.getElementById('fileSize');
  var preview = document.getElementById('filePreview');
  if (!form || !input) return;

  var previewUrl = null;

  function formatSize(bytes) {
    if (bytes < 1024) return GX.t('imageUpload.size.bytes', '{0} bytes', [bytes]);
    if (bytes < 1024 * 1024) return GX.t('imageUpload.size.kb', '{0} KB', [(bytes / 1024).toFixed(1)]);
    return GX.t('imageUpload.size.mb', '{0} MB', [(bytes / (1024 * 1024)).toFixed(2)]);
  }

  function clearPreview() {
    if (previewUrl) {
      URL.revokeObjectURL(previewUrl);
      previewUrl = null;
    }
    preview.hidden = true;
    preview.removeAttribute('src');
    info.hidden = true;
  }

  function showError(message) {
    error.textContent = message || '';
    error.hidden = !message;
    if (message) input.setAttribute('aria-invalid', 'true'); else input.removeAttribute('aria-invalid');
  }

  function validate(file) {
    if (!file) return GX.t('imageUpload.error.noFile', 'Please select an image file to upload.');
    if (!file.type || file.type.indexOf('image/') !== 0) {
      return GX.t('imageUpload.error.invalidType', 'Please select a valid image file (PNG, JPG, GIF or SVG).');
    }
    if (file.size > MAX_BYTES) return GX.t('imageUpload.error.tooLarge', 'The image must be smaller than 5 MB.');
    return '';
  }

  input.addEventListener('change', function () {
    clearPreview();
    var file = input.files && input.files[0];
    if (!file) { showError(''); return; }

    var problem = validate(file);
    if (problem) {
      showError(problem);
      input.value = '';
      return;
    }
    showError('');
    nameEl.textContent = file.name;
    sizeEl.textContent = formatSize(file.size);
    previewUrl = URL.createObjectURL(file);
    preview.src = previewUrl;
    preview.alt = GX.t('imageUpload.preview.alt', 'Preview of the selected logo');
    preview.hidden = false;
    info.hidden = false;
  });

  form.addEventListener('submit', function (event) {
    var problem = validate(input.files && input.files[0]);
    if (problem) {
      event.preventDefault();
      showError(problem);
      input.focus();
    }
  });
})();
