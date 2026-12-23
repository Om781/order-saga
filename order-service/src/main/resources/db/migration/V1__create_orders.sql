create table orders (
    id               uuid           primary key,
    customer_id      varchar(64)    not null,
    status           varchar(16)    not null check (status in ('PENDING', 'CONFIRMED', 'REJECTED')),
    total            numeric(14, 2) not null check (total > 0),
    rejection_reason varchar(200),
    created_at       timestamptz    not null,
    updated_at       timestamptz    not null,
    version          bigint         not null
);

-- "My orders, newest first" is the most common query.
create index orders_customer_created_idx on orders (customer_id, created_at desc);

create table order_lines (
    order_id     uuid           not null references orders (id) on delete cascade,
    line_no      integer        not null,
    sku          varchar(64)    not null,
    product_name varchar(200)   not null,
    unit_price   numeric(12, 2) not null check (unit_price > 0),
    quantity     integer        not null check (quantity between 1 and 100),
    primary key (order_id, line_no)
);
