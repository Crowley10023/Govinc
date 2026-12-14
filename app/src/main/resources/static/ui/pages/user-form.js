/*
 * user-form.js - role description and lead organisation unit handling for /users/new and /users/edit/{id}.
 */
(function () {
  'use strict';

  var roleSelect = document.getElementById('role');
  var orgUnitSection = document.getElementById('orgUnitSection');
  var orgUnitSelect = document.getElementById('leadOrgUnitList');
  var roleHint = document.getElementById('roleHint');
  if (!roleSelect) return;

  function roleDescription(role) {
    switch (role) {
      case 'ADMIN':
        return GX.t('userForm.role.ADMIN', 'Full administrative access to all systems and features.');
      case 'INFORMATION_SECURITY_MANAGER':
        return GX.t('userForm.role.INFORMATION_SECURITY_MANAGER', 'Access to security frameworks and user/organisation management (no configuration).');
      case 'ORGANISATION_TEAM_LEADER':
        return GX.t('userForm.role.ORGANISATION_TEAM_LEADER', 'Access to assessments in their assigned organisation and its child units. Can lead multiple organisation units.');
      case 'ASSESSMENT_DELEGATE':
        return GX.t('userForm.role.ASSESSMENT_DELEGATE', 'Access only to assigned assessments.');
      case 'ASSESSOR':
        return GX.t('userForm.role.ASSESSOR', 'Can only answer assessment questions, use the guide and write comments in assigned assessments.');
      default:
        return '';
    }
  }

  function updateOrgUnitFilter() {
    var list = document.getElementById('leadOrgUnitList');
    var filter = document.getElementById('leadOrgUnitFilter');
    if (!list || !filter) return;
    var term = filter.value.trim().toLowerCase();
    var visible = 0;
    Array.prototype.forEach.call(list.querySelectorAll('label'), function (row) {
      var box = row.querySelector('input');
      var match = !term || (box.getAttribute('data-unit-name') || '').toLowerCase().indexOf(term) !== -1;
      row.hidden = !match;
      if (match) visible++;
    });
    var status = document.getElementById('leadOrgUnitFilterStatus');
    if (status) {
      status.textContent = term ? GX.t('userForm.field.leadOrgUnits.filterResult', '{0} organisation units shown', [visible]) : '';
    }
  }

  function takeOvers() {
    var form = document.getElementById('userForm');
    var currentId = form.getAttribute('data-user-id') || '';
    var result = [];
    if (!orgUnitSelect) return result;
    Array.prototype.forEach.call(orgUnitSelect.querySelectorAll('input[type="checkbox"]:checked'), function (box) {
      var leaderId = box.getAttribute('data-leader-id');
      if (leaderId && leaderId !== currentId) {
        result.push(GX.t('userForm.takeover.item', '{0} (now led by {1})', [box.getAttribute('data-unit-name'), box.getAttribute('data-leader-name')]));
      }
    });
    return result;
  }

  function updateRoleInfo() {
    var selectedRole = roleSelect.value;

    // The lead organisation units are offered for team leaders, on creation and on edit.
    var showUnits = selectedRole === 'ORGANISATION_TEAM_LEADER';
    if (orgUnitSection) orgUnitSection.hidden = !showUnits;

    roleHint.textContent = roleDescription(selectedRole);
  }

  var userForm = document.getElementById('userForm');
  if (userForm) {
    var filterInput = document.getElementById('leadOrgUnitFilter');
    if (filterInput) filterInput.addEventListener('input', updateOrgUnitFilter);
    // Units led by another user are only taken over after an explicit confirmation.
    userForm.addEventListener('submit', function (event) {
      if (userForm.__gxTakeOverConfirmed || roleSelect.value !== 'ORGANISATION_TEAM_LEADER') return;
      var moved = takeOvers();
      if (!moved.length) return;
      event.preventDefault();
      var submitter = event.submitter;
      GX.confirm({
        title: GX.t('userForm.takeover.title', 'Take over organisation units'),
        message: GX.t('userForm.takeover.message', 'The following organisation units will get a new leader: {0}', [moved.join('; ')]),
        confirmLabel: GX.t('userForm.takeover.confirm', 'Take over and save')
      }).then(function (yes) {
        if (!yes) return;
        userForm.__gxTakeOverConfirmed = true;
        if (typeof userForm.requestSubmit === 'function' && submitter) userForm.requestSubmit(submitter); else userForm.submit();
      });
    });
  }

  roleSelect.addEventListener('change', updateRoleInfo);
  updateRoleInfo();
})();
