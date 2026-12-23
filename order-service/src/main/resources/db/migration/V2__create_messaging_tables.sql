-- Events waiting for Kafka, written in the same transaction as the order change they describe (the transactional
-- outbox). OutboxRelay publishes them in id order and sets published_at.
create table outbox_events (
    id           bigint generated always as identity primary key,
    message_id   uuid          not null unique,
    topic        varchar(200)  not null,
    message_key  varchar(200)  not null,
    event_type   varchar(100)  not null,
    payload      json          not null,
    created_at   timestamptz   not null default now(),
    published_at timestamptz,
    attempts     integer       not null default 0,
    last_error   varchar(1000)
);

-- The relay only looks for unpublished events, oldest first. This index holds only those, so it stays small however
-- many published rows are waiting for the purge.
create index outbox_events_unpublished_idx on outbox_events (id) where published_at is null;

-- Messages from inventory-service already processed, so a redelivered one is recognised and skipped.
create table processed_messages (
    message_id   uuid        primary key,
    processed_at timestamptz not null default now()
);
