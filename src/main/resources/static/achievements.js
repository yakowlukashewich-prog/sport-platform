(() => {
    const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)');

    // Прогресс-бары «наполняются» после загрузки (без JS видны финальные значения).
    document.querySelectorAll('.goal-progress, .badge-progress').forEach(bar => {
        const target = bar.style.width;
        if (reduceMotion.matches || !target) return;
        bar.style.width = '0%';
        requestAnimationFrame(() => requestAnimationFrame(() => { bar.style.width = target; }));
    });

    const data = window.ACHIEVEMENTS_DATA;
    if (!data || !window.Chart) return;
    let charts = [];

    function build() {
        charts.forEach(chart => chart.destroy());
        const styles = getComputedStyle(document.documentElement);
        const text = styles.getPropertyValue('--muted').trim();
        const grid = styles.getPropertyValue('--border').trim();
        const accent = styles.getPropertyValue('--action').trim();
        const options = () => ({
            responsive: true,
            maintainAspectRatio: false,
            animation: reduceMotion.matches ? false : {duration: 900},
            plugins: {legend: {display: false}},
            scales: {
                x: {ticks: {color: text}, grid: {display: false}},
                y: {beginAtZero: true, ticks: {color: text, precision: 0}, grid: {color: grid}}
            }
        });
        charts = [
            new Chart(document.getElementById('chart-weeks'), {
                type: 'bar',
                data: {labels: data.weekLabels, datasets: [{data: data.weekCounts, backgroundColor: accent, borderRadius: 6, maxBarThickness: 34}]},
                options: options()
            }),
            new Chart(document.getElementById('chart-months'), {
                type: 'line',
                data: {labels: data.monthLabels, datasets: [{data: data.monthPoints, borderColor: accent, backgroundColor: accent + '33', fill: true, tension: .35, pointRadius: 3}]},
                options: options()
            })
        ];
    }
    build();
    // Перестраиваем графики при переключении светлой/тёмной темы.
    new MutationObserver(build).observe(document.documentElement, {attributes: true, attributeFilter: ['data-theme']});
})();
