ALTER TABLE facilities ADD COLUMN latitude DECIMAL(9,6);
ALTER TABLE facilities ADD COLUMN longitude DECIMAL(9,6);

ALTER TABLE facilities ADD CONSTRAINT facility_coordinates_valid CHECK (
    (latitude IS NULL AND longitude IS NULL) OR
    (latitude IS NOT NULL AND longitude IS NOT NULL
     AND latitude BETWEEN -85.051128 AND 85.051128 AND longitude BETWEEN -180 AND 180)
);
