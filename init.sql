-- Enable PostGIS
CREATE EXTENSION IF NOT EXISTS postgis;

-- Create the table for the spatial data
CREATE TABLE anonymized_parcels (
    id SERIAL PRIMARY KEY,
    parcel_id VARCHAR(50),
    anonymization_method VARCHAR(50),
    geom GEOMETRY(Polygon, 4326)
);

-- Insert sample "shaky hand" anonymized geometries
INSERT INTO anonymized_parcels (parcel_id, anonymization_method, geom) 
VALUES 
    ('DE-NRW-001', 'donut + cons geo indist', ST_GeomFromText('POLYGON((7.45 51.50, 7.46 51.50, 7.46 51.51, 7.45 51.51, 7.45 51.50))', 4326)),
    ('DE-NRW-002', 'donut + cons geo indist', ST_GeomFromText('POLYGON((7.47 51.52, 7.49 51.52, 7.49 51.54, 7.47 51.54, 7.47 51.52))', 4326)),
    ('DE-NRW-003', 'donut + cons geo indist', ST_GeomFromText('POLYGON((7.42 51.48, 7.44 51.48, 7.44 51.49, 7.42 51.49, 7.42 51.48))', 4326));

-- Ensure the 'edc' user (which PostgREST uses) has permissions
GRANT USAGE ON SCHEMA public TO edc;
GRANT SELECT ON anonymized_parcels TO edc;