'use strict';

const role = document.getElementById('role');
const group = document.getElementById('licence-group');
const licence = document.getElementById('licenceFile');

function syncLicence() {
    const provider = role.value === 'PROVIDER';
    group.hidden = !provider;
    const reminder = document.getElementById('licence-reminder');
    if (reminder) reminder.hidden = !provider;
    licence.disabled = !provider;
    licence.required = provider;
    if (!provider) licence.value = '';
}

role.addEventListener('change', syncLicence);
window.addEventListener('pageshow', syncLicence);
syncLicence();
