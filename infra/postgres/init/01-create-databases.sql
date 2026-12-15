-- Create per-service databases. Each microservice owns its own DB schema.
CREATE DATABASE foodsave_auth;
CREATE DATABASE foodsave_users;
CREATE DATABASE foodsave_partners;
CREATE DATABASE foodsave_menu;
CREATE DATABASE foodsave_pos;
CREATE DATABASE foodsave_boxes;
CREATE DATABASE foodsave_orders;
CREATE DATABASE foodsave_payments;
CREATE DATABASE foodsave_notifications;
CREATE DATABASE foodsave_geo;
CREATE DATABASE foodsave_reviews;
CREATE DATABASE foodsave_loyalty;
CREATE DATABASE foodsave_analytics;
CREATE DATABASE foodsave_commissions;
CREATE DATABASE foodsave_files;
CREATE DATABASE foodsave_advertising;
CREATE DATABASE foodsave_support;
CREATE DATABASE foodsave_admin_platform;

-- Keycloak DB and dedicated user
CREATE DATABASE keycloak;
CREATE USER keycloak WITH PASSWORD 'keycloak_dev';
GRANT ALL PRIVILEGES ON DATABASE keycloak TO keycloak;
\c keycloak
GRANT ALL ON SCHEMA public TO keycloak;
