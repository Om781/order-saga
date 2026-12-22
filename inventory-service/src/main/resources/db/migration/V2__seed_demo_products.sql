-- Demo catalogue, so the stack is usable straight after `docker compose up`.
-- MONITOR-27 has little stock and CABLE-HDMI has none, to make rejected orders easy to demonstrate.
insert into products (sku, name, price, available) values
    ('KEYBOARD-MX', 'Mechanical keyboard',     89.00,  25),
    ('MOUSE-WL',    'Wireless mouse',          29.50,  50),
    ('MONITOR-27',  '27-inch monitor',        249.00,   3),
    ('HUB-USBC',    'USB-C hub',               39.90,  40),
    ('CABLE-HDMI',  'HDMI cable, 2 m',          9.99,   0);
