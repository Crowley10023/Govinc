/*
 * assessment-email.js - "Send e-mail" dialog of the assessment page (recipient chips, recipient picker for assigned users and the
 * corporate directory (shared GX.userPicker, multi select), AI generated text, Quill message editor).
 * Markup: fragments/assessment/email-dialogs.html. Needs Quill, ui/user-picker.js and GX.assessmentUi (assessment-details.js).
 * Texts: GX.t('<key>', 'English fallback') -> bundle keys js.assessmentDetails.email.* / js.assessmentDetails.corpDir.*
 */
(function () {
    'use strict';

    var GX = window.GX = window.GX || {};
    var ui = GX.assessmentUi = GX.assessmentUi || {};

    var emailQuill = null;
    var picker = null;                 // shared multi-select user picker (ui/user-picker.js)
    var emailRecipients = [];          // { email, name, source: 'assigned' | 'corpdir' | 'manual', verified }
    var corpDirRecipientDetails = {};  // lowercase e-mail -> raw corporate directory result (sent to the server)
    var emailVerifyCache = {};         // lowercase e-mail -> registered user lookup result

    function byId(id) { return document.getElementById(id); }

    function icon(name) {
        var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        svg.setAttribute('class', 'gx-icon gx-icon--sm');
        svg.setAttribute('aria-hidden', 'true');
        var use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
        use.setAttribute('href', '#gx-i-' + name);
        svg.appendChild(use);
        return svg;
    }

    function currentEmailLinkType() {
        var el = document.querySelector('input[name="emailLinkType"]:checked');
        return el ? el.value : 'internal';
    }

    function csrfJson() { return { 'Content-Type': 'application/json' }; }

    /* ----------------------------------------------------------- open / close */
    function openEmailModal() {
        byId('email-modal-error').textContent = '';
        byId('email-modal-success').hidden = true;
        emailRecipients = [];
        corpDirRecipientDetails = {};
        emailVerifyCache = {};
        byId('email-recipient-input').value = '';
        byId('email-recipient-warning').textContent = '';
        renderEmailRecipients();
        ui.openDialog('email-dialog');
        onEmailLinkTypeChange();
        if (!emailQuill) {
            emailQuill = new Quill('#email-body-editor', {
                theme: 'snow',
                modules: { toolbar: [['bold', 'italic', 'underline'], [{ list: 'ordered' }, { list: 'bullet' }], ['link', 'clean']] }
            });
            GX.labelQuill(emailQuill);
        }
    }

    function onEmailLinkTypeChange() {
        var externalSection = byId('email-external-interviewees');
        var isExternal = currentEmailLinkType() === 'external';
        externalSection.hidden = !isExternal;
        if (!isExternal) {
            revalidateEmailRecipients();
            return;
        }
        byId('email-recipient-warning').textContent = '';
        renderEmailRecipients();
        var list = byId('email-external-list');
        list.textContent = GX.t('assessmentDetails.loading', 'Loading…');
        GX.fetch('/assessment/' + window.assessmentId + '/email/external-interviewees')
            .then(function (response) { if (!response.ok) throw new Error(); return response.json(); })
            .then(function (emails) {
                list.textContent = '';
                if (!emails.length) { list.textContent = GX.t('assessmentDetails.value.none', 'None'); return; }
                emails.forEach(function (email) {
                    var button = document.createElement('button');
                    button.type = 'button';
                    button.className = 'gx-btn gx-btn--secondary gx-btn--sm';
                    button.textContent = email;
                    button.addEventListener('click', function () { addEmailRecipient(email, 'manual', ''); });
                    list.appendChild(button);
                });
            })
            .catch(function () { list.textContent = GX.t('assessmentDetails.email.externalLoadFailed', 'Unable to load external interviewees.'); });
    }

    /* ------------------------------------------------------- recipient chips */
    function isValidEmailFormat(email) {
        return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email);
    }

    function addEmailRecipient(email, source, name) {
        email = (email || '').trim().toLowerCase();
        if (!email) return;
        if (!isValidEmailFormat(email)) {
            byId('email-recipient-warning').textContent = GX.t('assessmentDetails.email.invalidAddress', '"{0}" is not a valid e-mail address.', [email]);
            return;
        }
        var existing = emailRecipients.find(function (r) { return r.email === email; });
        if (existing) {
            // A picked user replaces a manually typed address
            if (source !== 'manual') { existing.source = source; existing.name = name || existing.name; existing.verified = true; }
            renderEmailRecipients();
            return;
        }
        emailRecipients.push({ email: email, name: name || '', source: source, verified: (source !== 'manual') });
        renderEmailRecipients();
        if (source === 'manual' && currentEmailLinkType() === 'internal') verifyManualRecipient(email);
    }

    function removeEmailRecipient(email) {
        emailRecipients = emailRecipients.filter(function (r) { return r.email !== email; });
        delete corpDirRecipientDetails[email];
        renderEmailRecipients();
    }

    function renderEmailRecipients() {
        var box = byId('email-recipient-chips');
        box.innerHTML = '';
        var linkType = currentEmailLinkType();
        var anyInvalid = false;
        emailRecipients.forEach(function (r) {
            var invalid = linkType === 'internal' && r.source === 'manual' && r.verified === false;
            if (invalid) anyInvalid = true;
            var chip = document.createElement('span');
            chip.className = 'gx-chip' + (invalid ? ' gx-chip--invalid' : '');
            chip.title = invalid
                ? GX.t('assessmentDetails.email.chipInvalid', 'Not a registered user or corporate directory member - cannot receive the internal link.')
                : r.email;
            var label = document.createElement('span');
            label.textContent = r.name ? (r.name + ' <' + r.email + '>') : r.email;
            var remove = document.createElement('button');
            remove.type = 'button';
            remove.className = 'gx-chip__remove';
            remove.appendChild(icon('x'));
            remove.setAttribute('aria-label', GX.t('assessmentDetails.email.remove', 'Remove {0}', [r.email]));
            remove.addEventListener('click', function () { removeEmailRecipient(r.email); });
            chip.appendChild(label);
            chip.appendChild(remove);
            box.appendChild(chip);
        });
        byId('email-recipient-warning').textContent = anyInvalid
            ? GX.t('assessmentDetails.email.invalidWarning',
                'Recipients highlighted in red are not registered users or corporate directory members and cannot receive the internal link. Remove them or switch to the external URL.')
            : '';
    }

    function verifyManualRecipient(email) {
        if (Object.prototype.hasOwnProperty.call(emailVerifyCache, email)) {
            applyEmailVerification(email, emailVerifyCache[email]);
            return;
        }
        GX.fetch('/api/find-by-email?email=' + encodeURIComponent(email))
            .then(function (r) { return r.json(); })
            .then(function (data) {
                var found = !!(data && data.notFound !== true && data.email);
                emailVerifyCache[email] = found;
                applyEmailVerification(email, found);
            })
            .catch(function () { /* stays unverified, the server checks again on send */ });
    }

    function applyEmailVerification(email, verified) {
        var rec = emailRecipients.find(function (r) { return r.email === email; });
        if (rec) { rec.verified = verified; renderEmailRecipients(); }
    }

    function revalidateEmailRecipients() {
        emailRecipients.forEach(function (r) {
            if (r.source === 'manual' && !r.verified) verifyManualRecipient(r.email);
        });
        renderEmailRecipients();
    }

    /* ----------------------------------------- picker: assigned users / interviewees */
    function candidateEntries() {
        var assigned = GX.t('assessmentDetails.email.assignedHeading', 'Assigned users');
        var interviewees = GX.t('assessmentDetails.email.intervieweesHeading', 'Interviewees');
        return Array.prototype.map.call(document.querySelectorAll('#email-candidate-data .email-cand'), function (el) {
            return {
                id: el.getAttribute('data-id'),
                name: el.getAttribute('data-name') || '',
                email: el.getAttribute('data-email') || '',
                group: el.getAttribute('data-type') === 'assigned' ? assigned : interviewees
            };
        });
    }

    function openRecipientPicker(tab) {
        if (!picker) return;
        picker.setLocalEntries(candidateEntries());
        picker.open(tab);
    }

    // Entries of the shared picker: local users ('local') and raw corporate directory results ('corp', sent to the server as corpDirRecipients)
    function addPickedRecipients(entries, pickerApi) {
        var added = 0;
        entries.forEach(function (entry) {
            var key = (entry.email || '').trim().toLowerCase();
            if (!key) return;
            var alreadyPresent = emailRecipients.some(function (r) { return r.email === key; });
            if (entry.source === 'corp') {
                corpDirRecipientDetails[key] = entry.raw;
                addEmailRecipient(entry.email, 'corpdir', entry.name);
            } else {
                addEmailRecipient(entry.email, 'assigned', entry.name);
            }
            if (!alreadyPresent) added++;
        });
        if (added === 0) {
            pickerApi.setFeedback(GX.t('assessmentDetails.corpDir.alreadyPresent', 'The selected users are already in the recipients list.'));
            return false;
        }
        GX.toast(GX.t('assessmentDetails.corpDir.added', '{0} user(s) added to recipients.', [added]), 'success');
    }

    /* ---------------------------------------------------------- AI + sending */
    function generateEmailContent(purpose) {
        var statusEl = byId('email-gen-status');
        var buttons = document.querySelectorAll('[data-gx-email-generate]');
        function setBusy(busy) { buttons.forEach(function (b) { b.disabled = busy; }); }

        statusEl.textContent = GX.t('assessmentDetails.email.generating', 'Generating…');
        setBusy(true);

        GX.fetch('/assessment/' + window.assessmentId + '/email/generate', {
            method: 'POST',
            headers: csrfJson(),
            body: JSON.stringify({
                purpose: purpose,
                baseUrl: window.location.origin,
                recipientEmails: emailRecipients.map(function (r) { return r.email; }),
                recipientNames: emailRecipients.map(function (r) { return r.name || ''; }),
                linkType: currentEmailLinkType()
            })
        }).then(function (r) { return r.json(); })
          .then(function (data) {
              setBusy(false);
              statusEl.textContent = '';
              if (data.subject) byId('email-subject').value = data.subject;
              if (data.body && emailQuill) emailQuill.clipboard.dangerouslyPasteHTML(data.body);
              if (data.error) statusEl.textContent = GX.t('assessmentDetails.email.error', 'Error: {0}', [data.error]);
          })
          .catch(function () {
              setBusy(false);
              statusEl.textContent = GX.t('assessmentDetails.email.requestFailedShort', 'Request failed.');
          });
    }

    /* CR-008 point 6: subject and message from the note of the last "return for rework" (no AI) */
    function applyReturnTemplate() {
        var statusEl = byId('email-gen-status');
        var btn = byId('email-return-template-btn');
        btn.disabled = true;
        statusEl.textContent = GX.t('assessmentDetails.email.returnTemplateLoading', 'Preparing the template…');
        GX.fetch('/assessment/' + window.assessmentId + '/email/return-template', {
            method: 'POST',
            headers: csrfJson(),
            body: JSON.stringify({ baseUrl: window.location.origin, linkType: currentEmailLinkType() })
        }).then(function (r) { return r.json().then(function (data) { return { ok: r.ok, data: data }; }); })
          .then(function (res) {
              btn.disabled = false;
              statusEl.textContent = '';
              if (!res.ok) {
                  statusEl.textContent = GX.t('assessmentDetails.email.error', 'Error: {0}', [res.data.message || res.data.error || '']);
                  return;
              }
              byId('email-subject').value = res.data.subject || '';
              if (res.data.body && emailQuill) emailQuill.clipboard.dangerouslyPasteHTML(res.data.body);
          })
          .catch(function () {
              btn.disabled = false;
              statusEl.textContent = GX.t('assessmentDetails.email.requestFailedShort', 'Request failed.');
          });
    }

    function refreshExternalInterviewees() {
        GX.fetch('/assessment/' + window.assessmentId + '/email/external-interviewees')
            .then(function (response) { if (!response.ok) throw new Error(); return response.json(); })
            .then(function (emails) {
                var cell = byId('assessment-interviewees-cell');
                if (!cell) return;
                cell.querySelectorAll('.gx-chip--external').forEach(function (pill) { pill.remove(); });
                var list = cell.querySelector('.gx-chips');
                if (!list && emails.length) {
                    cell.textContent = '';
                    list = document.createElement('div');
                    list.className = 'gx-chips';
                    cell.appendChild(list);
                }
                emails.forEach(function (email) {
                    var pill = document.createElement('span');
                    pill.className = 'gx-chip gx-chip--external';
                    pill.textContent = email;
                    list.appendChild(pill);
                });
            }).catch(function () { /* the page shows the stale list until the next reload */ });
    }

    function setSendLabel(text) {
        var label = byId('email-send-btn').querySelector('span');
        if (label) label.textContent = text;
    }

    function sendAssessmentEmail() {
        var subject = byId('email-subject').value.trim();
        var rawBody = emailQuill ? emailQuill.root.innerHTML.trim() : '';
        var body = (rawBody === '<p><br></p>' || rawBody === '') ? '' : rawBody;
        var errorEl = byId('email-modal-error');
        var successEl = byId('email-modal-success');
        var sendBtn = byId('email-send-btn');
        var linkType = currentEmailLinkType();

        errorEl.textContent = '';
        successEl.hidden = true;

        if (emailRecipients.length === 0) { errorEl.textContent = GX.t('assessmentDetails.email.noRecipient', 'Please add at least one recipient.'); return; }
        if (!subject) { errorEl.textContent = GX.t('assessmentDetails.email.subjectEmpty', 'Subject must not be empty.'); return; }
        if (!body) { errorEl.textContent = GX.t('assessmentDetails.email.bodyEmpty', 'Message body must not be empty.'); return; }

        if (linkType === 'internal') {
            var unverified = emailRecipients.filter(function (r) { return r.source === 'manual' && r.verified === false; });
            if (unverified.length > 0) {
                errorEl.textContent = GX.t('assessmentDetails.email.internalOnly',
                    'The internal link can only be sent to registered users or corporate directory members. Please remove: {0}',
                    [unverified.map(function (r) { return r.email; }).join(', ')]);
                return;
            }
        }

        var corpDirRecipients = emailRecipients
            .filter(function (r) { return r.source === 'corpdir'; })
            .map(function (r) { return corpDirRecipientDetails[r.email] || { mail: r.email, displayName: r.name }; });

        var sendLabel = GX.t('assessmentDetails.email.send', 'Send');
        sendBtn.disabled = true;
        setSendLabel(GX.t('assessmentDetails.email.sending', 'Sending…'));

        GX.fetch('/assessment/' + window.assessmentId + '/email/send', {
            method: 'POST',
            headers: csrfJson(),
            body: JSON.stringify({
                recipientEmails: emailRecipients.map(function (r) { return r.email; }),
                corpDirRecipients: corpDirRecipients,
                subject: subject,
                body: body,
                linkType: linkType
            })
        }).then(function (r) { return r.json(); })
          .then(function (data) {
              sendBtn.disabled = false;
              setSendLabel(sendLabel);
              if (data.success) {
                  successEl.textContent = data.message || GX.t('assessmentDetails.email.sent', 'E-mail sent successfully.');
                  successEl.hidden = false;
                  errorEl.textContent = '';
                  if (linkType === 'external' && !data.warning) refreshExternalInterviewees();
                  if (!data.warning) setTimeout(function () { ui.closeDialog('email-dialog'); }, 2500);
              } else {
                  errorEl.textContent = data.error || GX.t('assessmentDetails.email.sendError', 'Unknown error while sending.');
              }
          })
          .catch(function (err) {
              sendBtn.disabled = false;
              setSendLabel(sendLabel);
              errorEl.textContent = GX.t('assessmentDetails.email.requestFailed', 'Request failed: {0}', [err && err.message ? err.message : err]);
          });
    }

    /* ------------------------------------------------------------- wiring */
    document.addEventListener('DOMContentLoaded', function () {
        var openBtn = byId('send-email-btn');
        if (!openBtn || !byId('email-dialog')) return;

        openBtn.addEventListener('click', openEmailModal);
        picker = GX.userPicker(byId('email-picker'), { requireEmail: true, onConfirm: addPickedRecipients });
        byId('email-pick-btn').addEventListener('click', function () { openRecipientPicker('local'); });
        byId('email-corpdir-btn').addEventListener('click', function () { openRecipientPicker('corp'); });
        byId('email-send-btn').addEventListener('click', sendAssessmentEmail);
        document.querySelectorAll('input[name="emailLinkType"]').forEach(function (radio) {
            radio.addEventListener('change', onEmailLinkTypeChange);
        });
        document.querySelectorAll('[data-gx-email-generate]').forEach(function (btn) {
            btn.addEventListener('click', function () { generateEmailContent(btn.getAttribute('data-gx-email-generate')); });
        });
        var returnTemplateBtn = byId('email-return-template-btn');
        if (returnTemplateBtn) returnTemplateBtn.addEventListener('click', applyReturnTemplate);

        var input = byId('email-recipient-input');
        function commitRecipientInput() {
            input.value.split(/[,;\s]+/).map(function (s) { return s.trim(); }).filter(Boolean)
                .forEach(function (p) { addEmailRecipient(p, 'manual', ''); });
            input.value = '';
        }
        input.addEventListener('keydown', function (e) {
            if (e.key === 'Enter' || e.key === ',' || e.key === ';') {
                e.preventDefault();
                commitRecipientInput();
            } else if (e.key === 'Backspace' && input.value === '' && emailRecipients.length > 0) {
                removeEmailRecipient(emailRecipients[emailRecipients.length - 1].email);
            }
        });
        input.addEventListener('blur', commitRecipientInput);
    });
})();
