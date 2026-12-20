(() => {
    const main = document.querySelector('[data-events]');
    if (!main) return;
    const qr = document.getElementById('checkin-qr');
    const anchor = document.getElementById('checkin-link');
    const status = document.getElementById('checkin-status');
    const flash = document.getElementById('checkin-flash');
    const flashIcon = document.getElementById('checkin-flash-icon');
    const flashName = document.getElementById('checkin-flash-name');
    const flashMessage = document.getElementById('checkin-flash-message');
    const log = document.getElementById('checkin-log');

    async function refreshQr() {
        qr.src = `${qr.dataset.qr}?v=${Date.now()}`;
        try {
            const response = await fetch(main.dataset.link, {headers: {Accept: 'application/json'}});
            if (response.ok) anchor.href = (await response.json()).url;
        } catch { /* экран продолжит работать со ссылкой прошлого окна */ }
    }
    refreshQr();
    setInterval(refreshQr, 20_000);

    let hideTimer;
    function showFlash(data) {
        flash.className = `checkin-flash ${data.status}`;
        flashIcon.textContent = data.status === 'admitted' ? '✅' : data.status === 'duplicate' ? 'ℹ' : '⛔';
        flashName.textContent = data.name;
        flashMessage.textContent = data.message;
        flash.hidden = true;
        void flash.offsetWidth;
        flash.hidden = false;
        clearTimeout(hideTimer);
        hideTimer = setTimeout(() => { flash.hidden = true; }, 4200);
    }
    flash.addEventListener('click', () => { flash.hidden = true; });

    function addLog(data) {
        log.querySelector('.checkin-empty')?.remove();
        const li = document.createElement('li');
        li.className = data.status;
        li.textContent = `${data.time} · ${data.name} — ${data.message}`;
        log.prepend(li);
        while (log.children.length > 8) log.lastElementChild.remove();
    }

    let lastId = 0;
    function accept(data, withFlash) {
        if (data.id <= lastId) return;
        lastId = data.id;
        addLog(data);
        if (withFlash) showFlash(data);
    }

    // Режим 2: опрос — если прокси хостинга не пропускает live-поток.
    let polling = false;
    let primed = false;
    let source;
    async function poll() {
        try {
            const response = await fetch(`${main.dataset.recent}?since=${lastId}`, {headers: {Accept: 'application/json'}});
            if (!response.ok) throw new Error();
            (await response.json()).forEach(data => accept(data, primed));
            status.textContent = "Проверяем сканирования каждые 4 секунды…";
            primed = true;
        } catch {
            status.textContent = "Нет связи. Повторяем запрос…";
        } finally {
            setTimeout(poll, 4000);
        }
    }
    function startPolling() {
        if (polling) return;
        polling = true;
        source?.close();
        primed = lastId > 0;
        status.textContent = 'Live-поток недоступен, опрашиваем сервер каждые 4 секунды…';
        status.classList.add('is-online');
        poll();

    }

    // Режим 1: SSE.
    if (!window.EventSource) {
        startPolling();
        return;
    }
    let failures = 0;
    source = new EventSource(main.dataset.events);
    let watchdog = setTimeout(startPolling, 8000);
    function received() {
        clearTimeout(watchdog);
        watchdog = setTimeout(startPolling, 35000);
        failures = 0;
        status.textContent = 'Экран на связи. Ждём сканирований…';
        status.classList.add('is-online');
    }
    source.addEventListener('ready', received);
    source.addEventListener('heartbeat', received);
    source.addEventListener('error', () => {
        status.textContent = 'Связь потеряна, переподключаемся…';
        status.classList.remove('is-online');
        if (++failures >= 3) startPolling();
    });
    source.addEventListener('check-in', event => accept(JSON.parse(event.data), true));
})();
