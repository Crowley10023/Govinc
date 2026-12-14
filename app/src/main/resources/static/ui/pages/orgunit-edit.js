/*
 * orgunit-edit.js - parent org unit picker, team leader picker and embed handling for /orgunits/create|edit.
 * Embed mode (?embed=true): the app shell is removed and "Cancel" notifies the parent window.
 * GX.initOrgUnitEditForm() wires the pickers of an org unit form that is present in the current document; the org
 * tree view calls it after inserting the fetched form (together with its picker dialogs) into its edit dialog.
 */
(function () {
  'use strict';

  var GX = window.GX = window.GX || {};

  function byId(id) { return document.getElementById(id); }

  function noneLabel() { return GX.t('orgUnits.field.none', 'None'); }

  function setPicked(prefix, id, name) {
    byId(prefix + 'Id').value = id;
    var label = byId(prefix === 'parent' ? 'parentOrgUnitLabel' : 'leaderLabel');
    label.textContent = name;
    label.classList.remove('is-empty');
    byId(prefix === 'parent' ? 'clearParentOrgUnitBtn' : 'clearLeaderBtn').hidden = false;
  }

  function clearPicked(prefix) {
    byId(prefix + 'Id').value = '';
    var label = byId(prefix === 'parent' ? 'parentOrgUnitLabel' : 'leaderLabel');
    label.textContent = noneLabel();
    label.classList.add('is-empty');
    byId(prefix === 'parent' ? 'clearParentOrgUnitBtn' : 'clearLeaderBtn').hidden = true;
  }

  GX.initOrgUnitEditForm = function () {
    if (!byId('chooseParentOrgUnitBtn')) return;

    if (typeof window.createOrgUnitWizard === 'function') {
      window.createOrgUnitWizard({
        modalId: 'parentOrgUnitModal',
        openButtonId: 'chooseParentOrgUnitBtn',
        closeOnSelect: true,
        selectedId: function () { return byId('parentId').value; },
        onSelect: function (unit) { setPicked('parent', unit.id, unit.name); }
      });
    }
    byId('clearParentOrgUnitBtn').addEventListener('click', function () { clearPicked('parent'); });

    if (typeof GX.userPicker === 'function' && byId('leaderPicker')) {
      var leaderPicker = GX.userPicker(byId('leaderPicker'), {
        onPick: function (user) { setPicked('leader', user.id, user.name); }
      });
      byId('chooseLeaderBtn').addEventListener('click', function () { leaderPicker.open('local'); });
    }
    byId('clearLeaderBtn').addEventListener('click', function () { clearPicked('leader'); });
  };

  // Standalone page (also inside an iframe with ?embed=true); the tree view calls GX.initOrgUnitEditForm() itself.
  if (!byId('chooseParentOrgUnitBtn')) return;

  var isEmbed = new URLSearchParams(window.location.search).get('embed') === 'true';
  if (isEmbed) {
    document.body.classList.add('embed-mode');
    var shell = document.querySelector('.gx-shell, .main-navigation');
    if (shell) shell.remove();
  }

  var cancelLink = byId('cancelOrgUnitEdit');
  if (isEmbed && cancelLink) {
    cancelLink.addEventListener('click', function (event) {
      event.preventDefault();
      if (window.parent && window.parent !== window) {
        window.parent.postMessage({ type: 'orgunitEditCancelled' }, window.location.origin);
      }
    });
  }

  GX.initOrgUnitEditForm();
})();
