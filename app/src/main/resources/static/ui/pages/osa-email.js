/*
 * osa-email.js - "Send e-mail" dialog of the simple org service assessment view: recipients (responsible persons, corporate
 * directory via the shared multi-select GX.userPicker), AI generated text, Quill message editor. Markup:
 * templates/orgservice-assessment-simple.html (#osa-email-dialog, picker fragments/user-picker #osa-email-picker).
 * Needs Quill, ui/user-picker.js and the shared GX namespace.
 * Texts: GX.t('osaSimple.email.*' / 'osaSimple.corpDir.*') -> bundle keys js.osaSimple.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};

    var quill = null;
    var picker = null;
    var corpDirPending = [];   // raw corporate directory results of the recipients added from the picker

    function byId(id) { return document.getElementById(id); }

    function orgServiceId() {
        return document.querySelector('#assessmentForm input[name="orgServiceId"]').value;
    }

    function openDialog(id) {
        var dialog = byId(id);
        if (dialog && !dialog.open) dialog.showModal();
        return dialog;
    }

    function closeDialog(dialog) {
        if (dialog && dialog.open) dialog.close();
    }

    function setText(id, text, isError) {
        var el = byId(id);
        el.textContent = text;
        if (isError != null) el.className = isError ? 'gx-field-error' : 'gx-hint';
    }

    function recipientLabel(name, email) {
        return GX.t('osaSimple.email.recipient', '{0} ({1})', [name, email || GX.t('osaSimple.email.noEmail', 'no e-mail')]);
    }

    /* ------------------------------------------------------------ e-mail dialog */
    function openEmailDialog() {
        setText('osa-email-modal-error', '');
        byId('osa-email-modal-success').hidden = true;
        byId('osa-email-recipients').innerHTML = '';
        corpDirPending = [];
        openDialog('osa-email-dialog');
        if (!quill) {
            quill = new Quill('#osa-email-body-editor', {
                theme: 'snow',
                modules: { toolbar: [['bold', 'italic', 'underline'], [{ list: 'ordered' }, { list: 'bullet' }], ['link', 'clean']] }
            });
            GX.labelQuill(quill);
        }
        // Pre-populate with the simple view link if the body is still empty
        var current = quill.root.innerHTML.trim();
        if (!current || current === '<p><br></p>') {
            var url = window.location.origin + '/orgservice-assessment/simple/' + orgServiceId();
            var p = document.createElement('p');
            p.appendChild(document.createTextNode(GX.t('osaSimple.email.defaultBody', 'Please access the assessment here:') + ' '));
            var a = document.createElement('a');
            a.href = url;
            a.textContent = url;
            p.appendChild(a);
            quill.clipboard.dangerouslyPasteHTML(p.outerHTML);
        }
    }

    function removeSelectedRecipients() {
        Array.prototype.slice.call(byId('osa-email-recipients').selectedOptions).forEach(function (option) { option.remove(); });
    }

    function sendEmail() {
        setText('osa-email-modal-error', '');
        byId('osa-email-modal-success').hidden = true;
        var subject = byId('osa-email-subject').value.trim();
        var body = quill ? quill.root.innerHTML.trim() : '';
        if (!subject) { setText('osa-email-modal-error', GX.t('osaSimple.email.subjectEmpty', 'The subject must not be empty.')); return; }
        if (!body || body === '<p><br></p>') { setText('osa-email-modal-error', GX.t('osaSimple.email.bodyEmpty', 'The e-mail body must not be empty.')); return; }

        var recipientUserIds = [];
        var corpDirRecipients = [];
        Array.prototype.forEach.call(byId('osa-email-recipients').options, function (option) {
            if (option.value.indexOf('cd:') === 0) {
                var mail = option.value.slice(3);
                var pending = corpDirPending.find(function (p) { return (p.mail || p.userPrincipalName || '').trim().toLowerCase() === mail; });
                if (pending) corpDirRecipients.push(pending);
            } else {
                recipientUserIds.push(parseInt(option.value, 10));
            }
        });
        if (recipientUserIds.length === 0 && corpDirRecipients.length === 0) {
            setText('osa-email-modal-error', GX.t('osaSimple.email.noRecipients', 'No recipients selected.'));
            return;
        }

        var sendBtn = byId('osa-email-send-btn');
        var sendLabel = sendBtn.textContent;
        sendBtn.disabled = true;
        sendBtn.textContent = GX.t('osaSimple.email.sending', 'Sending…');
        function restore() { sendBtn.disabled = false; sendBtn.textContent = sendLabel; }

        GX.fetch('/orgservice-assessment/' + encodeURIComponent(orgServiceId()) + '/email/send', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ recipientUserIds: recipientUserIds, corpDirRecipients: corpDirRecipients, subject: subject, body: body })
        })
            .then(function (response) { return response.json(); })
            .then(function (data) {
                restore();
                if (data.success) {
                    var success = byId('osa-email-modal-success');
                    success.textContent = data.message || GX.t('osaSimple.email.sent', 'E-mail sent successfully.');
                    success.hidden = false;
                    window.setTimeout(function () { closeDialog(byId('osa-email-dialog')); }, 2500);
                } else {
                    setText('osa-email-modal-error', data.error || GX.t('osaSimple.email.sendFailed', 'Failed to send the e-mail.'));
                }
            })
            .catch(function (err) {
                restore();
                setText('osa-email-modal-error', GX.t('osaSimple.email.requestFailed', 'Request failed: {0}', [err && err.message ? err.message : err]));
            });
    }

    function generateEmail() {
        var genBtn = byId('osa-email-gen-btn');
        setText('osa-email-gen-status', GX.t('osaSimple.email.generating', 'Generating…'));
        genBtn.disabled = true;
        GX.fetch('/orgservice-assessment/' + encodeURIComponent(orgServiceId()) + '/email/generate', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ baseUrl: window.location.origin })
        })
            .then(function (response) { return response.json(); })
            .then(function (data) {
                genBtn.disabled = false;
                setText('osa-email-gen-status', '');
                if (data.error) {
                    setText('osa-email-gen-status', GX.t('osaSimple.email.genError', 'Error: {0}', [data.error]));
                    return;
                }
                if (data.subject) byId('osa-email-subject').value = data.subject;
                if (data.body && quill) quill.clipboard.dangerouslyPasteHTML(data.body);
            })
            .catch(function () {
                genBtn.disabled = false;
                setText('osa-email-gen-status', GX.t('osaSimple.email.genFailed', 'Request failed.'));
            });
    }

    /* ------------------------------------------------------------ recipient picker (shared GX.userPicker, multi select) */
    function openRecipientPicker(tab) {
        if (!picker) return;
        picker.setLocalEntries(Array.prototype.map.call(document.querySelectorAll('#osa-email-candidate-data .osa-email-cand'), function (el) {
            return { id: el.getAttribute('data-id'), name: el.getAttribute('data-name') || '', email: el.getAttribute('data-email') || '' };
        }));
        picker.open(tab);
    }

    // Entries: local users ('local', sent as recipientUserIds) and raw corporate directory results ('corp', sent as corpDirRecipients)
    function addPickedRecipients(entries, pickerApi) {
        var select = byId('osa-email-recipients');
        var added = 0;
        entries.forEach(function (entry) {
            var value;
            var label;
            if (entry.source === 'corp') {
                var mail = entry.email.toLowerCase();
                value = 'cd:' + mail;
                if (corpDirPending.some(function (p) { return (p.mail || p.userPrincipalName || '').trim().toLowerCase() === mail; })) return;
                corpDirPending.push(entry.raw);
                label = GX.t('osaSimple.email.recipientNew', '{0} ({1}) [new]', [entry.name, entry.email]);
            } else {
                value = String(entry.id);
                label = recipientLabel(entry.name, entry.email);
            }
            var existing = Array.prototype.find.call(select.options, function (o) { return o.value === value; });
            if (existing) {
                existing.selected = true;
                return;
            }
            var option = document.createElement('option');
            option.value = value;
            option.textContent = label;
            option.selected = true;
            select.appendChild(option);
            added++;
        });
        if (added === 0) {
            pickerApi.setFeedback(GX.t('osaSimple.corpDir.alreadyAdded', 'The selected users are already in the recipients list.'));
            return false;
        }
        GX.toast(GX.t('osaSimple.corpDir.added', '{0} user(s) added to recipients.', [added]), 'success');
    }

    /* ------------------------------------------------------------ wiring */
    function init() {
        if (!byId('osa-email-dialog')) return;

        document.addEventListener('click', function (event) {
            var target = event.target;
            if (!target || !target.closest) return;
            if (target.closest('[data-osa-email-open]')) { openEmailDialog(); return; }
            var opener = target.closest('[data-osa-pick]');
            if (opener) { openRecipientPicker(opener.getAttribute('data-osa-pick')); return; }
            if (target.closest('[data-osa-close]')) { closeDialog(target.closest('dialog')); return; }
            if (target.tagName === 'DIALOG' && target.id.indexOf('osa-') === 0 && target.id !== 'osa-guide-dialog' && target.id !== 'osa-email-picker') closeDialog(target);
        });

        picker = GX.userPicker(byId('osa-email-picker'), { onConfirm: addPickedRecipients });
        byId('osa-email-remove-btn').addEventListener('click', removeSelectedRecipients);
        byId('osa-email-send-btn').addEventListener('click', sendEmail);
        byId('osa-email-gen-btn').addEventListener('click', generateEmail);
    }

    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
})();
