-- Runs once, when the postgres container's data directory is first created.
-- Each service gets its own database and its own login, so "database per service" is enforced by
-- credentials, not just by convention: order-service cannot even connect to the inventory database.
create user orders_app with password 'orders';
create database orders owner orders_app;

create user inventory_app with password 'inventory';
create database inventory owner inventory_app;

revoke connect on database orders from public;
revoke connect on database inventory from public;
