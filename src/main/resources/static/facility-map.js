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

    function catalogMarkers(map, rows) {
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
            const name = offers[0].cells[0].textContent;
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
            L.marker(coordinates, {alt: name, title: name}).bindPopup(popup).addTo(map);
            return coordinates;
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
    const rows = Array.from(document.querySelectorAll('[data-offer-facility]')).filter(row => point(row));
    if (!admin && rows.length === 0) {
        return;
    }

    container.hidden = false;
    const map = L.map(container, {scrollWheelZoom: false}).setView([53.9, 27.56], 11);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
        maxZoom: 19,
        attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
    }).addTo(map);
    const points = admin ? adminMarkers(map) : catalogMarkers(map, rows);
    if (points.length > 0) {
        map.fitBounds(points, {padding: [30, 30], maxZoom: 14});
    }
})();
