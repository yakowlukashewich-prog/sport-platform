(() => {
    const balance = document.getElementById('preview-balance');
    const bonusPrice = Number(document.getElementById('preview-bonus-price').textContent);
    const buyButton = document.getElementById('preview-buy-bonus');
    const bonusResult = document.getElementById('preview-bonus-result');
    let remainingPoints = Number(balance.textContent);

    buyButton.addEventListener('click', () => {
        if (buyButton.disabled || remainingPoints < bonusPrice) {
            return;
        }
        remainingPoints -= bonusPrice;
        balance.textContent = remainingPoints;
        buyButton.disabled = true;
        buyButton.textContent = 'Скидка приобретена';
        bonusResult.textContent = `Скидка 10% приобретена. Списано ${bonusPrice} баллов. Остаток — ${remainingPoints} балла.`;
    });
    buyButton.disabled = remainingPoints < bonusPrice;

    const facility = document.getElementById('preview-facility');
    const facilityResult = document.getElementById('preview-facility-result');
    const {name, city, latitude, longitude} = facility.elements;

    facility.addEventListener('submit', event => {
        event.preventDefault();
        const facilityName = name.value.trim();
        if (!facilityName) {
            facilityResult.textContent = 'Введите название ФОК.';
            name.focus();
            return;
        }
        if (Boolean(latitude.value) !== Boolean(longitude.value)) {
            facilityResult.textContent = 'Укажите обе координаты или оставьте оба поля пустыми.';
            (latitude.value ? longitude : latitude).focus();
            return;
        }
        const place = city.value.trim();
        const coordinates = latitude.value ? ` Координаты: ${latitude.value}, ${longitude.value}.` : '';
        facilityResult.textContent = `${facilityName}${place ? ` (${place})` : ''} добавлен в предпросмотре.${coordinates}`;
    });
    facility.querySelector('button').disabled = false;
})();
