/*
 * organisation-details.js - Word template upload / removal and the "Analyse template" dialog
 * (placeholder mapping, style mapping, template details) for /config/organisation-details.
 * All dynamic content is built with textContent; nothing from the template analysis is injected as HTML.
 */
(function () {
  'use strict';

  var BASE = '/config/organisation-details';

  var fileInput = document.getElementById('wordTemplate');
  var uploadBtn = document.getElementById('uploadBtn');
  var uploadLabel = document.getElementById('uploadBtnLabel');
  var analyzeBtn = document.getElementById('analyzeTemplateBtn');
  var removeBtn = document.getElementById('removeTemplateBtn');

  var dialog = document.getElementById('styleSettingsModal');
  var loadingEl = document.getElementById('styleLoadingMsg');
  var contentEl = document.getElementById('styleSettingsContent');
  var statusEl = document.getElementById('odDialogStatus');
  var phBody = document.getElementById('ph-table-body');

  var TABS = ['placeholders', 'styles', 'details'];
  var fullStructure = [];
  var customRoleCounter = 0;

  /* ---------------------------------------------------------------- helpers */
  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function parseJson(response) {
    return response.json().catch(function () { return {}; }).then(function (data) {
      return { ok: response.ok, data: data || {} };
    });
  }

  function csrfJson() {
    return { 'Content-Type': 'application/json' };
  }

  function setStatus(kind, text) {
    statusEl.textContent = '';
    if (!text) return;
    var box = el('div', 'gx-alert gx-alert--' + kind);
    box.appendChild(el('span', 'gx-alert__body', text));
    statusEl.appendChild(box);
  }

  function withDetail(plain, withDetailText, detail) {
    return detail ? withDetailText.replace('{0}', function () { return detail; }) : plain;
  }

  function attrOptions() {
    return [
      { value: 'SKIP', label: GX.t('organisationDetails.attr.skip', '(nothing - do not fill)') },
      { value: '', label: GX.t('organisationDetails.attr.none', '(Not mapped)') },
      { value: 'assessment.name', label: GX.t('organisationDetails.attr.assessmentName', 'Assessment name') },
      { value: 'assessment.creationDate', label: GX.t('organisationDetails.attr.creationDate', 'Creation date') },
      { value: 'assessment.closeDate', label: GX.t('organisationDetails.attr.closeDate', 'Close date') },
      { value: 'assessment.createdBy.name', label: GX.t('organisationDetails.attr.author', 'Author / creator') },
      { value: 'assessment.orgUnit.name', label: GX.t('organisationDetails.attr.orgUnit', 'Organisation unit') },
      { value: 'assessment.status', label: GX.t('organisationDetails.attr.status', 'Status') },
      { value: 'assessment.managementSummary', label: GX.t('organisationDetails.attr.managementSummary', 'Management summary') },
      { value: 'assessment.securityCatalog.name', label: GX.t('organisationDetails.attr.securityCatalog', 'Security catalog') },
      { value: 'org.organisationName', label: GX.t('organisationDetails.attr.organisationName', 'Organisation name (global)') }
    ];
  }

  function detectionBadge(type) {
    var kinds = {
      EXPLICIT_MARKER: ['success', GX.t('organisationDetails.detect.EXPLICIT_MARKER', 'Explicit marker')],
      FIELD: ['info', GX.t('organisationDetails.detect.FIELD', 'Field')],
      SDT: ['info', GX.t('organisationDetails.detect.SDT', 'Content control')],
      DOCPROPERTY: ['info', GX.t('organisationDetails.detect.DOCPROPERTY', 'Document property')],
      FUZZY: ['warning', GX.t('organisationDetails.detect.FUZZY', 'Fuzzy match')],
      AI: ['danger', GX.t('organisationDetails.detect.AI', 'AI')],
      CUSTOM: ['neutral', GX.t('organisationDetails.detect.CUSTOM', 'Custom')]
    };
    var kind = kinds[type];
    return el('span', 'gx-badge gx-badge--plain gx-badge--' + (kind ? kind[0] : 'neutral'), kind ? kind[1] : String(type).replace('_', ' '));
  }

  function locationLabel(location) {
    var labels = {
      BODY: GX.t('organisationDetails.location.BODY', 'Body'),
      HEADER: GX.t('organisationDetails.location.HEADER', 'Header'),
      FOOTER: GX.t('organisationDetails.location.FOOTER', 'Footer')
    };
    return labels[location] || location;
  }

  function candidateOption(value, style, text, selected) {
    var option = el('option', '', GX.t('organisationDetails.candidate.option', '[{0}] {1}',
      [style || '?', (text || '').substring(0, 45) || GX.t('organisationDetails.candidate.empty', '(empty)')]));
    option.value = value;
    if (selected) option.selected = true;
    return option;
  }

  /* ------------------------------------------------------ upload / remove */
  if (uploadBtn && fileInput) {
    uploadBtn.addEventListener('click', function () {
      var file = fileInput.files && fileInput.files[0];
      if (!file) {
        GX.toast(GX.t('organisationDetails.upload.noFile', 'Please select a file first.'), 'warning');
        fileInput.focus();
        return;
      }
      var lower = file.name.toLowerCase();
      if (!lower.endsWith('.docx') && !lower.endsWith('.doc')) {
        GX.toast(GX.t('organisationDetails.upload.invalidType', 'Please select a valid Word document (.docx or .doc).'), 'warning');
        return;
      }

      var data = new FormData();
      data.append('wordTemplate', file);
      var token = GX.csrf().token;
      if (token) data.append('_csrf', token);

      var originalLabel = uploadLabel.textContent;
      uploadBtn.disabled = true;
      uploadLabel.textContent = GX.t('organisationDetails.upload.uploading', 'Uploading…');

      function restore() {
        uploadBtn.disabled = false;
        uploadLabel.textContent = originalLabel;
      }

      GX.fetch(BASE + '/upload-template', { method: 'POST', body: data }).then(parseJson).then(function (result) {
        if (result.ok) {
          GX.toast(GX.t('organisationDetails.upload.done', 'Template uploaded successfully.'), 'success');
          window.setTimeout(function () { window.location.reload(); }, 900);
        } else {
          restore();
          GX.toast(withDetail(
            GX.t('organisationDetails.upload.failed', 'The template could not be uploaded. Please try again.'),
            GX.t('organisationDetails.upload.failedDetail', 'The template could not be uploaded: {0}'),
            result.data.message), 'danger');
        }
      }).catch(function () {
        restore();
        GX.toast(GX.t('organisationDetails.upload.failed', 'The template could not be uploaded. Please try again.'), 'danger');
      });
    });
  }

  if (removeBtn) {
    removeBtn.addEventListener('click', function () {
      GX.confirm({
        title: GX.t('organisationDetails.remove.title', 'Remove template?'),
        message: GX.t('organisationDetails.remove.text', 'Are you sure you want to remove the current template? Reports will use the default format.'),
        confirmLabel: GX.t('organisationDetails.remove.confirm', 'Remove'),
        danger: true
      }).then(function (yes) {
        if (!yes) return;
        GX.fetch(BASE + '/remove-template', { method: 'POST', headers: csrfJson() }).then(function (response) {
          if (!response.ok) throw new Error('HTTP ' + response.status);
          GX.toast(GX.t('organisationDetails.remove.done', 'Template removed.'), 'success');
          window.setTimeout(function () { window.location.reload(); }, 700);
        }).catch(function () {
          GX.toast(GX.t('organisationDetails.remove.failed', 'The template could not be removed.'), 'danger');
        });
      });
    });
  }

  /* --------------------------------------------------------------- dialog */
  function showTab(tab, focus) {
    TABS.forEach(function (name) {
      var selected = name === tab;
      var button = document.getElementById('tabBtn-' + name);
      button.setAttribute('aria-selected', selected ? 'true' : 'false');
      button.tabIndex = selected ? 0 : -1;
      document.getElementById('tab-' + name).hidden = !selected;
      if (selected && focus) button.focus();
    });
    setStatus('', '');
  }

  function openDialog() {
    setStatus('', '');
    loadingEl.className = 'gx-alert gx-alert--info od-modal__loading';
    loadingEl.textContent = GX.t('organisationDetails.analyze.loading', 'Analysing template, please wait…');
    loadingEl.hidden = false;
    contentEl.hidden = true;
    if (!dialog.open) dialog.showModal();
    loadStyleSettings();
  }

  function closeDialog() {
    if (dialog.open) dialog.close();
  }

  function loadError(detail) {
    loadingEl.className = 'gx-alert gx-alert--danger od-modal__loading';
    loadingEl.textContent = withDetail(
      GX.t('organisationDetails.analyze.error', 'The template analysis could not be loaded.'),
      GX.t('organisationDetails.analyze.errorDetail', 'The template analysis could not be loaded: {0}'), detail);
    loadingEl.hidden = false;
  }

  if (analyzeBtn && dialog) {
    analyzeBtn.addEventListener('click', openDialog);
    document.getElementById('styleSettingsCloseBtn').addEventListener('click', closeDialog);
    document.getElementById('styleSettingsCloseX').addEventListener('click', closeDialog);
    dialog.addEventListener('click', function (event) { if (event.target === dialog) closeDialog(); });

    TABS.forEach(function (name, index) {
      var button = document.getElementById('tabBtn-' + name);
      button.addEventListener('click', function () { showTab(name, false); });
      button.addEventListener('keydown', function (event) {
        var next = null;
        if (event.key === 'ArrowRight') next = TABS[(index + 1) % TABS.length];
        else if (event.key === 'ArrowLeft') next = TABS[(index + TABS.length - 1) % TABS.length];
        if (next) {
          event.preventDefault();
          showTab(next, true);
        }
      });
    });

    document.getElementById('addRoleBtn').addEventListener('click', function () { addRoleRow(); });
    document.getElementById('savePlaceholderBtn').addEventListener('click', savePlaceholderMapping);
    document.getElementById('saveStyleBtn').addEventListener('click', saveStyleSettings);
  }

  /* --------------------------------------------------------- load analysis */
  function loadStyleSettings() {
    GX.fetch(BASE + '/template-styles').then(parseJson).then(function (result) {
      var data = result.data;
      if (!data.success) {
        loadError(data.message);
        return;
      }
      fullStructure = data.structure || [];
      buildPlaceholders(data);
      buildStyles(data);
      buildDetails(data);
      loadingEl.hidden = true;
      contentEl.hidden = false;
      showTab('placeholders', false);
    }).catch(function (err) {
      loadError(err && err.message);
    });
  }

  function buildPlaceholders(data) {
    var detected = data.detectedPlaceholders || [];
    var dpt = data.detectedPlaceholderTexts || {};
    var aiCandidates = data.aiCandidates || {};
    var savedIndices = data.roleToSelectedSectionIndex || {};
    var savedCustom = data.customRoles || [];
    var mapping = data.placeholderMapping || {};

    phBody.textContent = '';
    customRoleCounter = 0;

    var roles = new Set(detected.map(function (p) { return p.role; }));
    Object.keys(dpt).forEach(function (key) {
      roles.add(key.replace(/[{}]/g, '').replace(/_.*$/, ''));
    });
    ['TITLE', 'DATE', 'AUTHOR', 'ORG'].forEach(function (r) { roles.add(r); });
    savedCustom.forEach(function (r) { roles.delete(r); });

    roles.forEach(function (role) {
      var ph = detected.find(function (p) { return p.role === role; });
      var originalText = ph ? (ph.originalText || '') : (dpt['{{' + role + '}}'] || '');
      var detType = ph ? ph.detectionType : (originalText ? 'FUZZY' : '');
      var location = ph ? (ph.location || 'BODY') : 'BODY';
      var candidates = aiCandidates[role] || [];

      var tr = el('tr');
      tr.appendChild(el('td', 'gx-table__primary', role));

      var tdText = el('td');
      if (candidates.length >= 1) {
        var chooser = el('select', 'gx-select od-candidate');
        chooser.id = 'ph_candidate_' + role;
        chooser.setAttribute('aria-label', GX.t('organisationDetails.candidate.label', 'Detected text for role {0}', [role]));
        chooser.title = candidates.length === 1
          ? GX.t('organisationDetails.candidate.single', 'Detected placeholder - change if incorrect')
          : GX.t('organisationDetails.candidate.multiple', 'Multiple candidates detected - choose the correct one');
        chooser.appendChild(el('option', '', GX.t('organisationDetails.candidate.skip', '(nothing - skip this role)')));
        chooser.firstChild.value = 'SKIP';
        candidates.forEach(function (c, i) { chooser.appendChild(candidateOption(c.index, c.style, c.text, i === 0)); });
        var savedIdx = savedIndices[role];
        if (savedIdx !== undefined && savedIdx !== null) {
          var saved = chooser.querySelector('option[value="' + String(savedIdx) + '"]');
          if (saved) saved.selected = true;
          else if (savedIdx === -1) chooser.querySelector('option[value="SKIP"]').selected = true;
        }
        tdText.appendChild(chooser);
        tdText.appendChild(el('div', 'gx-hint', candidates.length === 1
          ? GX.t('organisationDetails.candidate.count.one', '1 candidate')
          : GX.t('organisationDetails.candidate.count.many', '{0} candidates', [candidates.length])));
      } else {
        tdText.className = 'gx-break';
        tdText.title = originalText || '-';
        tdText.textContent = originalText || '-';
      }
      tr.appendChild(tdText);

      var tdType = el('td');
      var effective = candidates.length > 0 ? 'AI' : detType;
      if (effective) tdType.appendChild(detectionBadge(effective));
      tr.appendChild(tdType);

      tr.appendChild(el('td', '', locationLabel(location)));

      var tdAttr = el('td');
      var sel = el('select', 'gx-select');
      sel.id = 'ph_attr_' + role;
      sel.setAttribute('aria-label', GX.t('organisationDetails.attr.label', 'Assessment attribute for role {0}', [role]));
      attrOptions().forEach(function (opt) {
        var o = el('option', '', opt.label);
        o.value = opt.value;
        if ((mapping[role] || '') === opt.value) o.selected = true;
        sel.appendChild(o);
      });
      tdAttr.appendChild(sel);
      tr.appendChild(tdAttr);

      phBody.appendChild(tr);
    });

    savedCustom.forEach(function (role) {
      addRoleRow(role, savedIndices[role], mapping[role] || '');
    });
  }

  function addRoleRow(roleName, sectionIdx, attrValue) {
    customRoleCounter++;
    var id = 'custom_' + customRoleCounter;
    var tr = el('tr');
    tr.id = 'ph_row_' + id;

    var tdRole = el('td');
    var nameInput = el('input', 'gx-input od-role-input');
    nameInput.type = 'text';
    nameInput.id = 'ph_role_name_' + id;
    nameInput.placeholder = 'ROLE_NAME';
    nameInput.value = roleName || '';
    nameInput.title = GX.t('organisationDetails.custom.roleName', 'Role name (upper case). The matching marker is the role name in double curly braces.');
    nameInput.setAttribute('aria-label', GX.t('organisationDetails.custom.roleNameLabel', 'Role name'));
    tdRole.appendChild(nameInput);
    tr.appendChild(tdRole);

    var tdText = el('td');
    var chooser = el('select', 'gx-select od-candidate');
    chooser.id = 'ph_candidate_' + id;
    chooser.setAttribute('aria-label', GX.t('organisationDetails.custom.sectionLabel', 'Section to replace'));
    chooser.appendChild(el('option', '', GX.t('organisationDetails.candidate.skip', '(nothing - skip this role)')));
    chooser.firstChild.value = 'SKIP';
    fullStructure.forEach(function (s) {
      chooser.appendChild(candidateOption(s.sectionIndex, s.style, s.textPreview,
        sectionIdx !== undefined && sectionIdx !== null && s.sectionIndex === sectionIdx));
    });
    tdText.appendChild(chooser);
    tdText.appendChild(el('div', 'gx-hint', GX.t('organisationDetails.custom.sectionHint', 'Select the section to replace')));
    tr.appendChild(tdText);

    var tdType = el('td');
    tdType.appendChild(detectionBadge('CUSTOM'));
    tr.appendChild(tdType);

    tr.appendChild(el('td', 'od-muted', '\u2013'));

    var tdAttr = el('td');
    var wrap = el('div', 'od-attr-cell');
    var sel = el('select', 'gx-select');
    sel.id = 'ph_attr_' + id;
    sel.setAttribute('aria-label', GX.t('organisationDetails.custom.attrLabel', 'Assessment attribute'));
    attrOptions().forEach(function (opt) {
      var o = el('option', '', opt.label);
      o.value = opt.value;
      if ((attrValue || '') === opt.value) o.selected = true;
      sel.appendChild(o);
    });
    var remove = el('button', 'gx-btn gx-btn--danger-ghost gx-btn--sm');
    remove.type = 'button';
    remove.setAttribute('aria-label', GX.t('organisationDetails.custom.remove', 'Remove this role'));
    remove.title = GX.t('organisationDetails.custom.remove', 'Remove this role');
    remove.innerHTML = '<svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-trash"/></svg>';
    remove.addEventListener('click', function () { tr.remove(); });
    wrap.appendChild(sel);
    wrap.appendChild(remove);
    tdAttr.appendChild(wrap);
    tr.appendChild(tdAttr);

    phBody.appendChild(tr);
    if (roleName === undefined) nameInput.focus();
  }

  function buildStyles(data) {
    var styles = data.availableStyles || [];
    var tableStyles = data.tableStyles || [];
    var tableStyleNames = data.tableStyleNames || {};
    var m = data.mapping || {};

    function populate(id, current) {
      var sel = document.getElementById(id);
      sel.textContent = '';
      styles.forEach(function (s) {
        var opt = el('option', '', s);
        opt.value = s;
        if (s === current) opt.selected = true;
        sel.appendChild(opt);
      });
    }
    populate('sm_title', m.titleStyle || 'Title');
    populate('sm_h1', m.heading1Style || 'Heading1');
    populate('sm_h2', m.heading2Style || 'Heading2');
    populate('sm_normal', m.normalStyle || 'Normal');

    var tSel = document.getElementById('sm_table');
    tSel.textContent = '';
    var none = el('option', '', GX.t('organisationDetails.styles.noTable', '(No specific table style)'));
    none.value = '';
    tSel.appendChild(none);
    tableStyles.forEach(function (id) {
      var opt = el('option', '', tableStyleNames[id] || id);
      opt.value = id;
      if (id === (m.tableStyle || '')) opt.selected = true;
      tSel.appendChild(opt);
    });
  }

  /* ------------------------------------------------------ template details */
  function detailSection(parent, title) {
    var section = el('section', 'od-details-section');
    section.appendChild(el('h3', 'od-details-title', title));
    parent.appendChild(section);
    return section;
  }

  function dlRow(dl, label, value) {
    dl.appendChild(el('dt', '', label));
    var dd = el('dd');
    if (value && value.nodeType) dd.appendChild(value); else dd.textContent = value == null ? '' : value;
    dl.appendChild(dd);
  }

  function codeList(items, max) {
    var holder = el('span');
    items.slice(0, max).forEach(function (item, i) {
      if (i) holder.appendChild(document.createTextNode(' '));
      holder.appendChild(el('code', 'gx-code', String(item).substring(0, 80)));
    });
    return holder;
  }

  function headerFooter(parent, title, info) {
    if (!info || !info.present) return;
    var section = detailSection(parent, title);
    var dl = el('dl', 'gx-dl');
    dlRow(dl, GX.t('organisationDetails.details.text', 'Text'), info.fullText || GX.t('organisationDetails.details.empty', '(empty)'));
    var flags = [];
    if (info.hasPageNumber) flags.push(GX.t('organisationDetails.details.pageNumber', 'Page number field'));
    if (info.hasDate) flags.push(GX.t('organisationDetails.details.date', 'Date field'));
    if (info.hasClassification) flags.push(GX.t('organisationDetails.details.classification', 'Classification text'));
    if (flags.length) {
      var badges = el('span');
      flags.forEach(function (flag) {
        badges.appendChild(el('span', 'gx-badge gx-badge--success', flag));
        badges.appendChild(document.createTextNode(' '));
      });
      dlRow(dl, GX.t('organisationDetails.details.contains', 'Contains'), badges);
    }
    if (info.fieldCodes && info.fieldCodes.length) {
      dlRow(dl, GX.t('organisationDetails.details.fields', 'Fields'), codeList(info.fieldCodes, 40));
    }
    section.appendChild(dl);
  }

  function buildDetails(data) {
    var root = document.getElementById('details-content');
    root.textContent = '';

    var toc = data.toc;
    var tocSection = detailSection(root, GX.t('organisationDetails.details.toc', 'Table of contents'));
    var tocDl = el('dl', 'gx-dl');
    if (toc && toc.present) {
      dlRow(tocDl, GX.t('organisationDetails.details.status', 'Status'), GX.t('organisationDetails.details.present', 'Present'));
      if (toc.headingLevels) dlRow(tocDl, GX.t('organisationDetails.details.headingLevels', 'Heading levels'), toc.headingLevels);
      if (toc.fieldCode) dlRow(tocDl, GX.t('organisationDetails.details.field', 'Field'), el('code', 'gx-code gx-break', String(toc.fieldCode).substring(0, 80)));
    } else {
      dlRow(tocDl, GX.t('organisationDetails.details.status', 'Status'), GX.t('organisationDetails.details.notDetected', 'Not detected'));
    }
    tocSection.appendChild(tocDl);

    headerFooter(root, GX.t('organisationDetails.details.header', 'Header'), data.headerInfo);
    headerFooter(root, GX.t('organisationDetails.details.footer', 'Footer'), data.footerInfo);

    var headings = data.headingHierarchy || [];
    if (headings.length) {
      var hSection = detailSection(root, GX.t('organisationDetails.details.headings', 'Heading hierarchy'));
      var hDl = el('dl', 'gx-dl');
      headings.forEach(function (h) {
        dlRow(hDl, GX.t('organisationDetails.details.headingLevel', 'Level {0}', [h.level]), GX.t('organisationDetails.details.headingStyle', '{0} ({1})', [h.displayName, h.styleId]));
      });
      hSection.appendChild(hDl);
    }

    var charStyles = data.characterStyles || [];
    if (charStyles.length) {
      var cSection = detailSection(root, GX.t('organisationDetails.details.charStyles', 'Character styles ({0})', [charStyles.length]));
      var names = charStyles.map(function (s) { return s.displayName || s.id; }).slice(0, 15).join(', ');
      cSection.appendChild(el('p', '', charStyles.length > 15 ? names + '\u2026' : names));
    }

    var markers = data.foundMarkers || [];
    if (markers.length) {
      var mSection = detailSection(root, GX.t('organisationDetails.details.markers', 'Explicit markers found'));
      mSection.appendChild(codeList(markers, markers.length));
    }

    var structure = data.structure || [];
    if (structure.length) {
      var sSection = detailSection(root, GX.t('organisationDetails.details.structure', 'Template structure ({0} sections)', [structure.length]));
      var wrap = el('div', 'gx-table-wrap');
      var table = el('table', 'gx-table gx-table--compact');
      var headRow = el('tr');
      [GX.t('organisationDetails.details.col.index', '#'), GX.t('organisationDetails.details.col.style', 'Style'),
        GX.t('organisationDetails.details.col.preview', 'Text preview'), GX.t('organisationDetails.details.col.marker', 'Marker')].forEach(function (label) {
        var th = el('th', '', label);
        th.scope = 'col';
        headRow.appendChild(th);
      });
      var thead = el('thead');
      thead.appendChild(headRow);
      table.appendChild(thead);
      var tbody = el('tbody');
      structure.forEach(function (s, i) {
        var isTextBox = !!(s.style && s.style.indexOf('/TextBox') !== -1);
        var tr = el('tr', isTextBox ? 'od-row-textbox' : '');
        tr.appendChild(el('td', 'od-muted', String(i + 1)));
        var tdStyle = el('td');
        if (isTextBox) tdStyle.appendChild(el('span', 'gx-badge gx-badge--warning gx-badge--plain', s.style));
        else tdStyle.textContent = s.style || '-';
        tr.appendChild(tdStyle);
        tr.appendChild(el('td', 'gx-break', s.textPreview || ''));
        var tdMarker = el('td');
        if (s.marker) tdMarker.appendChild(el('code', 'gx-code', s.marker));
        tr.appendChild(tdMarker);
        tbody.appendChild(tr);
      });
      table.appendChild(tbody);
      wrap.appendChild(table);
      sSection.appendChild(wrap);
    }
  }

  /* -------------------------------------------------------------- saving */
  function postMapping(path, payload, doneText, failText, failDetailText) {
    GX.fetch(BASE + path, { method: 'POST', headers: csrfJson(), body: JSON.stringify(payload) })
      .then(parseJson).then(function (result) {
        if (result.data.success) {
          setStatus('success', doneText);
        } else {
          setStatus('danger', withDetail(failText, failDetailText, result.data.message));
        }
      }).catch(function () {
        setStatus('danger', failText);
      });
  }

  function savePlaceholderMapping() {
    var roleToAttribute = {};
    var roleToSelectedSectionIndex = {};
    var customRoles = [];

    Array.prototype.forEach.call(document.querySelectorAll('[id^="ph_attr_"]'), function (sel) {
      var suffix = sel.id.replace('ph_attr_', '');
      var nameInput = document.getElementById('ph_role_name_' + suffix);
      var role = nameInput ? nameInput.value.trim().toUpperCase() : suffix;
      if (!role) return;
      roleToAttribute[role] = sel.value;
      if (nameInput) customRoles.push(role);
    });

    Array.prototype.forEach.call(document.querySelectorAll('[id^="ph_candidate_"]'), function (sel) {
      var suffix = sel.id.replace('ph_candidate_', '');
      var nameInput = document.getElementById('ph_role_name_' + suffix);
      var role = nameInput ? nameInput.value.trim().toUpperCase() : suffix;
      if (!role) return;
      var val = sel.value;
      roleToSelectedSectionIndex[role] = (val === 'SKIP' || val === '') ? -1 : (parseInt(val, 10) || -1);
    });

    postMapping('/save-placeholder-mapping',
      { roleToAttribute: roleToAttribute, roleToSelectedSectionIndex: roleToSelectedSectionIndex, customRoles: customRoles },
      GX.t('organisationDetails.placeholders.saved', 'Placeholder mapping saved.'),
      GX.t('organisationDetails.placeholders.saveFailed', 'The placeholder mapping could not be saved.'),
      GX.t('organisationDetails.placeholders.saveFailedDetail', 'The placeholder mapping could not be saved: {0}'));
  }

  function saveStyleSettings() {
    postMapping('/save-style-mapping', {
      titleStyle: document.getElementById('sm_title').value,
      heading1Style: document.getElementById('sm_h1').value,
      heading2Style: document.getElementById('sm_h2').value,
      normalStyle: document.getElementById('sm_normal').value,
      tableStyle: document.getElementById('sm_table').value
    },
    GX.t('organisationDetails.styles.saved', 'Style mapping saved.'),
    GX.t('organisationDetails.styles.saveFailed', 'The style mapping could not be saved.'),
    GX.t('organisationDetails.styles.saveFailedDetail', 'The style mapping could not be saved: {0}'));
  }
})();
