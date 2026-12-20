(() => {
    const main = document.querySelector('[data-status]');
    if (!main) return;
    const status = document.getElementById('telegram-status');
    const timer = setInterval(async () => {
        try {
            const response = await fetch(main.dataset.status, {headers: {Accept: 'application/json'}});
            if (!response.ok) return;
            const data = await response.json();
            if (data.status === 'approved') {
                clearInterval(timer);
                status.textContent = 'Подтверждено! Открываем кабинет…';
                window.location.href = main.dataset.complete;
            } else if (data.status === 'expired' || data.status === 'unknown') {
                clearInterval(timer);
                status.textContent = 'Ссылка истекла. Получи новую ниже.';
            }
        } catch { /* следующий опрос повторит */ }
    }, 2000);
})();
