/*
 * user-form.js - role description and lead organisation unit handling for /users/new and /users/edit/{id}.
 */
(function () {
  'use strict';

  var roleSelect = document.getElementById('role');
  var orgUnitSection = document.getElementById('orgUnitSection');
  var orgUnitSelect = document.getElementById('leadOrgUnitIds');
  var roleHint = document.getElementById('roleHint');
  if (!roleSelect) return;

  function roleDescription(role) {
    switch (role) {
      case 'ADMIN':
        return GX.t('userForm.role.ADMIN', 'Full administrative access to all systems and features.');
      case 'INFORMATION_SECURITY_MANAGER':
        return GX.t('userForm.role.INFORMATION_SECURITY_MANAGER', 'Access to security frameworks and user/organisation management (no configuration).');
      case 'ORGANISATION_TEAM_LEADER':
        return GX.t('userForm.role.ORGANISATION_TEAM_LEADER', 'Access to assessments in their assigned organisation and its child units. Can lead multiple organisation units. (Available at user creation only.)');
      case 'ASSESSMENT_DELEGATE':
        return GX.t('userForm.role.ASSESSMENT_DELEGATE', 'Access only to assigned assessments.');
      case 'ASSESSOR':
        return GX.t('userForm.role.ASSESSOR', 'Can only answer assessment questions, use the guide and write comments in assigned assessments.');
      default:
        return '';
    }
  }

  function updateOrgUnitOptions() {
    if (!orgUnitSelect) return;
    Array.prototype.forEach.call(orgUnitSelect.options, function (option) {
      if (!option.hasAttribute('data-label')) option.setAttribute('data-label', option.textContent);
      var label = option.getAttribute('data-label');
      var hasLeader = option.getAttribute('data-has-leader') === 'true';
      // A unit that already has a leader is not selectable.
      option.disabled = hasLeader;
      option.textContent = hasLeader
        ? GX.t('userForm.field.leadOrgUnits.ledBy', '{0} (led by {1})', [label, option.getAttribute('data-leader-name')])
        : label;
    });
  }

  function updateRoleInfo() {
    var selectedRole = roleSelect.value;
    var isEdit = roleSelect.getAttribute('data-is-edit') === 'true';

    // The lead organisation units are only offered for team leaders while creating a user.
    var showUnits = selectedRole === 'ORGANISATION_TEAM_LEADER' && !isEdit;
    if (orgUnitSection) orgUnitSection.hidden = !showUnits;
    if (showUnits) updateOrgUnitOptions();

    roleHint.textContent = roleDescription(selectedRole);
  }

  roleSelect.addEventListener('change', updateRoleInfo);
  updateRoleInfo();
})();
