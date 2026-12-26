-- U3 / F05, F06: conversations and inbound webhook events.

-- One conversation per (tenant, customer phone). last_seq is the highest processed seq.
create table conversation (
    tenant        text        not null references tenant (id),
    from_e164     text        not null check (from_e164 ~ '^\+8801[3-9][0-9]{8}$'),
    last_seq      integer     not null default 0 check (last_seq >= 0),
    handover_open boolean     not null default false,
    created_at    timestamptz not null,
    updated_at    timestamptz not null,
    primary key (tenant, from_e164)
);

-- Every accepted event, once per (tenant, event_id). The stored response is returned on redelivery.
create table inbound_event (
    tenant       text        not null,
    event_id     text        not null check (event_id ~ '^[A-Za-z0-9._:-]{1,128}$'),
    from_e164    text        not null,
    seq          integer     not null check (seq > 0),
    sent_at      timestamptz not null,
    text         text        not null,
    body_hash    text        not null,
    received_at  timestamptz not null,
    state        text        not null check (state in ('PROCESSING', 'DONE')),
    lease_until  timestamptz,
    arrival      text        check (arrival in ('IN_ORDER', 'STALE')),
    outcome      text        check (outcome in ('PROCESSED', 'SUPERSEDED', 'FAILED_SAFE')),
    response     jsonb,
    processed_at timestamptz,
    primary key (tenant, event_id),
    foreign key (tenant, from_e164) references conversation (tenant, from_e164)
);

create index inbound_event_conversation_idx on inbound_event (tenant, from_e164, seq);
create index inbound_event_processing_idx on inbound_event (state, lease_until) where state = 'PROCESSING';
