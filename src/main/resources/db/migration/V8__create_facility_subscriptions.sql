CREATE TABLE facility_subscriptions (
    facility_id BIGINT NOT NULL REFERENCES facilities(id),
    account_id BIGINT NOT NULL REFERENCES accounts(id),
    remaining_visits INTEGER NOT NULL CHECK (remaining_visits >= 0),
    PRIMARY KEY (facility_id, account_id)
);

CREATE TABLE facility_discounts (
    facility_id BIGINT NOT NULL REFERENCES facilities(id),
    account_id BIGINT NOT NULL REFERENCES accounts(id),
    discount_percent INTEGER NOT NULL CHECK (discount_percent BETWEEN 1 AND 20),
    expires_on DATE NOT NULL,
    PRIMARY KEY (facility_id, account_id)
);

CREATE INDEX facility_visits_facility_visitor ON facility_visits(facility_id, visitor_id);
