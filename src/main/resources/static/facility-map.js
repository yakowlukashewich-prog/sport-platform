(() => {
    const container = document.querySelector('[data-facility-map]');
    if (!container || !window.L) {
        return;
    }

    function point(element) {
        const {latitude, longitude} = element.dataset;
        if (latitude == null || latitude === '' || longitude == null || longitude === '') {
            return null;
        }
        const coordinates = [Number(latitude), Number(longitude)];
        return coordinates.every(Number.isFinite) ? coordinates : null;
    }

    function label(name) {
        const element = document.createElement('strong');
        element.textContent = name;
        return element;
    }

    function catalogMarkers(layer, rows) {
        const groups = new Map();
        for (const row of rows) {
            const facility = row.dataset.offerFacility;
            if (!groups.has(facility)) {
                groups.set(facility, []);
            }
            groups.get(facility).push(row);
        }
        return Array.from(groups.values(), offers => {
            const coordinates = point(offers[0]);
            const name = offers[0].querySelector('[data-facility-name]').textContent;
            const popup = document.createElement('div');
            popup.className = 'facility-popup';
            popup.append(label(name));
            for (const row of offers) {
                const section = document.createElement('section');
                const details = document.createElement('p');
                details.textContent = `Скидка ${row.cells[1].textContent}, цена: ${row.cells[2].textContent} балл(ов), срок: ${row.cells[3].textContent} дн.`;
                section.append(details, row.querySelector('form').cloneNode(true));
                popup.append(section);
            }
            L.marker(coordinates, {alt: name, title: name}).bindPopup(popup).addTo(layer);
            return coordinates;
        });
    }

    function nearbyControls(map, layer, rows) {
        const controls = document.querySelector('[data-nearby-controls]');
        const radius = controls.querySelector('[data-nearby-radius]');
        const reset = controls.querySelector('[data-nearby-reset]');
        const location = controls.querySelector('[data-nearby-location]');
        const status = controls.querySelector('[data-nearby-status]');
        let origin;
        let circle;
        let locationRequest = 0;

        function showResults(fit) {
            const meters = Number(radius.value) * 1000;
            const visible = rows.filter(row => {
                const coordinates = point(row);
                row.hidden = Boolean(origin) && (!coordinates || map.distance(origin, coordinates) > meters);
                return !row.hidden && coordinates;
            });
            map.closePopup();
            layer.clearLayers();
            const points = catalogMarkers(layer, visible);
            if (circle) {
                circle.remove();
                circle = null;
            }
            reset.hidden = !origin;
            if (origin) {
                circle = L.circle(origin, {radius: meters, interactive: false}).addTo(map);
                if (fit) {
                    map.fitBounds(circle.getBounds(), {padding: [20, 20], maxZoom: 14});
                }
                status.textContent = points.length ? `Найдено ФОК в радиусе ${radius.value} км: ${points.length}.`
                    : 'В выбранном радиусе предложений нет.';
            } else {
                status.textContent = '';
                if (fit && points.length) {
                    map.fitBounds(points, {padding: [30, 30], maxZoom: 14});
                }
            }
        }

        controls.hidden = false;
        controls.querySelector('[data-nearby-center]').addEventListener('click', () => {
            locationRequest++;
            origin = map.getCenter().wrap();
            showResults(true);
        });
        reset.addEventListener('click', () => {
            locationRequest++;
            origin = null;
            showResults(true);
        });
        radius.addEventListener('change', () => {
            if (origin) {
                showResults(true);
            }
        });
        location.hidden = !navigator.geolocation;
        location.addEventListener('click', () => {
            const request = ++locationRequest;
            status.textContent = 'Определяем местоположение…';
            navigator.geolocation.getCurrentPosition(({coords}) => {
                if (request === locationRequest) {
                    origin = L.latLng(coords.latitude, coords.longitude);
                    showResults(true);
                }
            }, () => {
                if (request === locationRequest) {
                    status.textContent = 'Местоположение недоступно. Можно искать от центра карты.';
                }
            }, {timeout: 8000});
        });
    }

    function adminMarkers(map) {
        const forms = document.querySelectorAll('[data-location-form]');
        const selector = document.querySelector('[data-map-facilities]');
        let preview;

        function fill(form, coordinates) {
            form.elements.latitude.value = coordinates ? coordinates[0].toFixed(6) : '';
            form.elements.longitude.value = coordinates ? coordinates[1].toFixed(6) : '';
        }

        if (selector) {
            const loadLocation = () => fill(selector.form, point(selector.selectedOptions[0]));
            selector.addEventListener('change', loadLocation);
            loadLocation();
        }

        map.on('click', ({latlng}) => {
            const coordinates = [latlng.lat, latlng.wrap().lng];
            if (Math.abs(coordinates[0]) > 85.051128) {
                return;
            }
            forms.forEach(form => fill(form, coordinates));
            if (preview) {
                preview.setLatLng(coordinates);
            } else {
                preview = L.circleMarker(coordinates, {radius: 9, interactive: false}).addTo(map);
            }
        });

        return Array.from(selector?.options ?? []).filter(option => point(option)).map(option => {
            const coordinates = point(option);
            const name = option.textContent;
            L.marker(coordinates, {alt: name, title: name}).bindPopup(label(name)).addTo(map);
            return coordinates;
        });
    }

    const admin = container.dataset.facilityMap === 'admin';
    const rows = Array.from(document.querySelectorAll('[data-offer-facility]'));
    const positioned = rows.filter(row => point(row));
    if (!admin && positioned.length === 0) {
        return;
    }

    container.hidden = false;
    const map = L.map(container, {scrollWheelZoom: false}).setView([53.9, 27.56], 11);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
        maxZoom: 19,
        attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
    }).addTo(map);
    const layer = admin ? null : L.layerGroup().addTo(map);
    const points = admin ? adminMarkers(map) : catalogMarkers(layer, positioned);
    if (!admin) {
        nearbyControls(map, layer, rows);
    }
    if (points.length > 0) {
        map.fitBounds(points, {padding: [30, 30], maxZoom: 14});
    }
})();
