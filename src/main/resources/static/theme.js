(() => {
    const root = document.documentElement;
    const storageKey = 'sport-theme';
    const systemTheme = window.matchMedia('(prefers-color-scheme: dark)');
    let preference;
    let toggle;

    try {
        preference = localStorage.getItem(storageKey);
    } catch {
        // The switch still works when storage is disabled.
    }

    function syncTheme() {
        const dark = preference === 'dark' || (preference !== 'light' && systemTheme.matches);
        root.dataset.theme = dark ? 'dark' : 'light';
        toggle?.setAttribute('aria-checked', String(dark));
    }

    syncTheme();
    systemTheme.addEventListener('change', syncTheme);
    window.addEventListener('storage', (event) => {
        if (event.storageArea === localStorage && (event.key === storageKey || event.key === null)) {
            preference = event.newValue;
            syncTheme();
        }
    });

    document.addEventListener('DOMContentLoaded', () => {
        toggle = document.querySelector('.theme-switch');
        if (!toggle) return;

        syncTheme();
        toggle.hidden = false;
        toggle.addEventListener('click', () => {
            root.classList.add('theme-animate');
            preference = root.dataset.theme === 'dark' ? 'light' : 'dark';
            syncTheme();
            try {
                localStorage.setItem(storageKey, preference);
            } catch {
                // Keep the new theme for the current page.
            }
        });
    });
})();
