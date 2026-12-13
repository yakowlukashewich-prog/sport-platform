CREATE TABLE profile_photos (
    account_id BIGINT PRIMARY KEY REFERENCES accounts(id),
    image_data BYTEA NOT NULL
);
