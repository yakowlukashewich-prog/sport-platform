(() => {
    const base = new URL('.', document.currentScript.src);
    let timer, pending, list;
    function close() {
        clearTimeout(timer);
        pending?.abort();
        list?.remove();
    }
    document.addEventListener('focusin', e => {
        if (!list?.contains(e.target)) close();
    });
    document.addEventListener('pointerdown', e => {
        if (!list?.contains(e.target)) close();
    });
    document.addEventListener('keydown', e => {
        if (e.key === 'Escape') close();
    });
    document.addEventListener('input', e => {
        const input = e.target;
        if (!input.matches('input[data-person]')) return;
        close();
        const q = input.value.trim();
        if (!q) return;
        timer = setTimeout(async () => {
            pending = new AbortController();
            const {signal} = pending;
            const url = new URL('people/suggestions', base);
            url.search = new URLSearchParams({q, athletes: input.dataset.athletes || 'false'});
            try {
                const response = await fetch(url, {signal});
                if (!response.ok) return;
                const people = await response.json();
                if (signal.aborted || !people.length || !input.isConnected) return;
                list = document.createElement('div');
                list.className = 'people-options';
                for (const person of people) {
                    const button = document.createElement('button');
                    button.type = 'button';
                    const label = person.fullName + ' №' + person.id;
                    button.textContent = label;
                    if (person.hasPhoto) {
                        const img = document.createElement('img');
                        img.alt = '';
                        img.src = new URL('profile-photos/' + person.id, base);
                        button.prepend(img);
                    }
                    button.onclick = () => {
                        input.value = input.name === 'q' ? person.fullName : label;
                        close();
                        input.focus();
                        input.dispatchEvent(new Event('change', {bubbles:true}));
                    };
                    list.append(button);
                }
                input.after(list);
            } catch (error) {
                if (!signal.aborted) console.warn('Подсказки временно недоступны');
            }
        }, 160);
    });
})();
