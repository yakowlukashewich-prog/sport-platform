(() => {
    const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
    const canAnimate = () => !reduceMotion.matches;

    /* Плавная «накрутка» чисел */
    function animateNumber(element, from, to, duration = 700) {
        if (!canAnimate() || from === to) {
            element.textContent = to;
            return;
        }
        const start = performance.now();
        const tick = now => {
            const progress = Math.min(1, (now - start) / duration);
            const eased = 1 - Math.pow(1 - progress, 3);
            element.textContent = Math.round(from + (to - from) * eased);
            if (progress < 1) requestAnimationFrame(tick);
        };
        requestAnimationFrame(tick);
    }

    /* Конфетти без библиотек, на Web Animations API */
    const confettiColors = ['#61e5a3', '#c3f67b', '#76cbff', '#f17163', '#ffd166'];
    function confetti(anchor) {
        const host = anchor.closest('.preview-screen');
        if (!canAnimate() || !host || !document.body.animate) return;
        const hostRect = host.getBoundingClientRect();
        const rect = anchor.getBoundingClientRect();
        const x = rect.left - hostRect.left + rect.width / 2;
        const y = rect.top - hostRect.top + rect.height / 2;
        for (let i = 0; i < 28; i++) {
            const particle = document.createElement('span');
            particle.className = 'preview-confetti';
            const size = 5 + Math.random() * 5;
            particle.style.cssText = `left:${x - size / 2}px;top:${y - size / 2}px;width:${size}px;height:${size}px;`
                + `background:${confettiColors[i % confettiColors.length]};${Math.random() < .4 ? 'border-radius:50%;' : ''}`;
            host.appendChild(particle);
            const dx = (Math.random() - .5) * 240;
            const dy = -(30 + Math.random() * 110);
            const rotation = Math.random() * 540 - 270;
            const fall = dy + 150 + Math.random() * 90;
            const animation = particle.animate([
                {transform: 'translate(0, 0) rotate(0deg)', opacity: 1},
                {transform: `translate(${dx}px, ${dy}px) rotate(${rotation}deg)`, opacity: 1, offset: .55},
                {transform: `translate(${dx * 1.2}px, ${fall}px) rotate(${rotation * 1.5}deg)`, opacity: 0}
            ], {duration: 850 + Math.random() * 550, easing: 'cubic-bezier(.15, .55, .45, 1)'});
            animation.onfinish = () => particle.remove();
        }
    }

    /* Сценарий «Баллы и скидки» (логика прежняя) */
    const balance = document.getElementById('preview-balance');
    const bonusPrice = Number(document.getElementById('preview-bonus-price').textContent);
    const buyButton = document.getElementById('preview-buy-bonus');
    const bonusResult = document.getElementById('preview-bonus-result');
    let remainingPoints = Number(balance.textContent);

    buyButton.addEventListener('click', () => {
        if (buyButton.disabled || remainingPoints < bonusPrice) {
            return;
        }
        const previous = remainingPoints;
        remainingPoints -= bonusPrice;
        animateNumber(balance, previous, remainingPoints, 650);
        balance.classList.remove('bump');
        void balance.offsetWidth;
        balance.classList.add('bump');
        buyButton.disabled = true;
        buyButton.textContent = 'Скидка приобретена';
        buyButton.classList.add('is-success');
        bonusResult.textContent = `Скидка 10% приобретена. Списано ${bonusPrice} баллов. Остаток — ${remainingPoints} балла.`;
        bonusResult.classList.add('is-visible');
        confetti(buyButton);
    });
    buyButton.disabled = remainingPoints < bonusPrice;

    /* Сценарий «Управление ФОК» (валидация прежняя) */
    const facility = document.getElementById('preview-facility');
    const facilityResult = document.getElementById('preview-facility-result');
    const {name, city, latitude, longitude} = facility.elements;

    function fail(message, field) {
        facilityResult.textContent = message;
        facilityResult.classList.add('is-error');
        facilityResult.classList.remove('is-visible');
        facility.classList.remove('shake');
        void facility.offsetWidth;
        facility.classList.add('shake');
        field.focus();
    }

    facility.addEventListener('submit', event => {
        event.preventDefault();
        const facilityName = name.value.trim();
        if (!facilityName) {
            fail('Введите название ФОК.', name);
            return;
        }
        if (Boolean(latitude.value) !== Boolean(longitude.value)) {
            fail('Укажите обе координаты или оставьте оба поля пустыми.', latitude.value ? longitude : latitude);
            return;
        }
        const place = city.value.trim();
        const coordinates = latitude.value ? ` Координаты: ${latitude.value}, ${longitude.value}.` : '';
        facilityResult.textContent = `${facilityName}${place ? ` (${place})` : ''} добавлен в предпросмотре.${coordinates}`;
        facilityResult.classList.remove('is-error');
        facilityResult.classList.add('is-visible');
        confetti(facility.querySelector('button'));
    });
    facility.querySelector('button').disabled = false;

    /* Появление сценариев при скролле */
    if (canAnimate() && 'IntersectionObserver' in window) {
        document.documentElement.classList.add('reveal-ready');
        const reveal = new IntersectionObserver(entries => {
            for (const entry of entries) {
                if (entry.isIntersecting) {
                    entry.target.classList.add('is-revealed');
                    reveal.unobserve(entry.target);
                }
            }
        }, {rootMargin: '0px 0px -8% 0px'});
        document.querySelectorAll('.preview-scenario, .preview-cta').forEach(target => reveal.observe(target));
    }

    /* Счётчики в герое */
    document.querySelectorAll('[data-count]').forEach(counter => {
        const target = Number(counter.dataset.count);
        if (!canAnimate()) return;
        counter.textContent = '0';
        setTimeout(() => animateNumber(counter, 0, target, 900), 400);
    });

    /* Scrollspy для липкой навигации */
    const jumpLinks = new Map(Array.from(document.querySelectorAll('.preview-jump a'))
        .map(link => [link.getAttribute('href').slice(1), link]));
    if (jumpLinks.size && 'IntersectionObserver' in window) {
        const setCurrent = id => {
            jumpLinks.forEach(link => link.removeAttribute('aria-current'));
            jumpLinks.get(id)?.setAttribute('aria-current', 'true');
        };
        const spy = new IntersectionObserver(entries => {
            for (const entry of entries) {
                if (entry.isIntersecting) setCurrent(entry.target.id);
            }
        }, {rootMargin: '-30% 0px -60% 0px'});
        document.querySelectorAll('.preview-scenario[id]').forEach(section => spy.observe(section));
        jumpLinks.forEach((link, id) => link.addEventListener('click', () => setCurrent(id)));
    }

    /* Полоса прогресса и кнопка «наверх» */
    const progress = document.querySelector('.preview-progress');
    const toTop = document.querySelector('.preview-top');
    let scheduled = false;
    function onScroll() {
        if (scheduled) return;
        scheduled = true;
        requestAnimationFrame(() => {
            scheduled = false;
            const max = document.documentElement.scrollHeight - window.innerHeight;
            if (progress) progress.style.transform = `scaleX(${max > 0 ? Math.min(1, window.scrollY / max) : 0})`;
            toTop?.classList.toggle('is-visible', window.scrollY > 500);
        });
    }
    window.addEventListener('scroll', onScroll, {passive: true});
    onScroll();
    toTop?.addEventListener('click', () => window.scrollTo({top: 0, behavior: canAnimate() ? 'smooth' : 'auto'}));

    /* Плавное раскрытие <details> (при reduced-motion — нативное поведение) */
    document.querySelectorAll('details.preview-action').forEach(details => {
        const summary = details.querySelector('summary');
        const panel = details.querySelector('.preview-result');
        if (!summary || !panel) return;
        let animation = null;
        summary.addEventListener('click', event => {
            if (!canAnimate() || !panel.animate) return;
            event.preventDefault();
            animation?.cancel();
            const opening = !details.open;
            if (opening) details.open = true;
            const height = `${panel.scrollHeight}px`;
            panel.style.overflow = 'hidden';
            const frames = opening
                ? [{height: '0px', marginTop: '0px', opacity: 0}, {height, marginTop: '0.7rem', opacity: 1}]
                : [{height, marginTop: '0.7rem', opacity: 1}, {height: '0px', marginTop: '0px', opacity: 0}];
            animation = panel.animate(frames, {duration: opening ? 300 : 230, easing: 'cubic-bezier(.2, .7, .3, 1)'});
            animation.onfinish = () => {
                if (!opening) details.open = false;
                panel.style.overflow = '';
                animation = null;
            };
            animation.oncancel = () => { panel.style.overflow = ''; };
        });
    });
})();
