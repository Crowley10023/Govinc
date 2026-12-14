/*
 * orgservice-edit.js - responsible persons of an org service (/orgservices/create|edit):
 * add through the user picker dialog, remove by pill button. Persons are submitted as responsiblePersonIds.
 */
(function () {
  'use strict';

  var list = document.getElementById('responsiblePersonsList');
  var emptyHint = document.getElementById('responsiblePersonsEmpty');
  var picker = GX.userPicker(document.getElementById('personPicker'), { onPick: function (user) { addPerson(user.id, user.name); } });

  function currentIds() {
    return Array.prototype.map.call(list.querySelectorAll('[data-gx-person]'), function (pill) { return pill.getAttribute('data-id'); });
  }

  function syncEmptyHint() {
    emptyHint.hidden = currentIds().length > 0;
  }

  function addPerson(id, name) {
    var idStr = String(id);
    if (currentIds().indexOf(idStr) !== -1) return;

    var pill = document.createElement('span');
    pill.className = 'gx-pill';
    pill.setAttribute('data-gx-person', '');
    pill.setAttribute('data-id', idStr);
    pill.setAttribute('data-name', name);

    var label = document.createElement('span');
    label.textContent = name;

    var remove = document.createElement('button');
    remove.type = 'button';
    remove.className = 'gx-pill__remove';
    remove.setAttribute('data-gx-person-remove', '');
    remove.setAttribute('aria-label', GX.t('orgServices.field.persons.removeNamed', 'Remove {0}', [name]));
    remove.title = GX.t('orgServices.field.persons.remove', 'Remove');
    remove.innerHTML = '<svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-x"/></svg>';

    var hidden = document.createElement('input');
    hidden.type = 'hidden';
    hidden.name = 'responsiblePersonIds';
    hidden.value = idStr;

    pill.appendChild(label);
    pill.appendChild(remove);
    pill.appendChild(hidden);
    list.appendChild(pill);
    syncEmptyHint();
  }

  list.addEventListener('click', function (event) {
    var remove = event.target.closest('[data-gx-person-remove]');
    if (!remove) return;
    var pill = remove.closest('[data-gx-person]');
    if (pill) pill.remove();
    syncEmptyHint();
  });

  document.getElementById('addPersonBtn').addEventListener('click', function () { picker.open('local'); });
})();
