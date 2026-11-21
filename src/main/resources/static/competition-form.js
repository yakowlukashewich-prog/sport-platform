(() => {
    const participants = document.querySelector('[data-participants]');
    const add = document.querySelector('[data-add-participant]');
    const template = document.querySelector('#participant-template');

    function updateButtons() {
        const rows = participants.querySelectorAll('[data-participant]');
        add.hidden = rows.length >= 200;
        rows.forEach(row => {
            row.querySelector('[data-remove-participant]').hidden = rows.length === 1;
        });
    }

    add.addEventListener('click', () => {
        participants.append(template.content.cloneNode(true));
        participants.lastElementChild.querySelector('input').focus();
        updateButtons();
    });

    participants.addEventListener('click', event => {
        if (event.target.matches('[data-remove-participant]')) {
            event.target.closest('[data-participant]').remove();
            updateButtons();
            add.focus();
        }
    });
    updateButtons();
})();
