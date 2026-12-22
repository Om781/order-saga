create table products (
    sku        varchar(64)    primary key,
    name       varchar(200)   not null,
    price      numeric(12, 2) not null check (price > 0),
    -- Last line of defence: even a buggy UPDATE can never oversell.
    available  integer        not null check (available >= 0),
    active     boolean        not null default true,
    updated_at timestamptz    not null default now()
);
