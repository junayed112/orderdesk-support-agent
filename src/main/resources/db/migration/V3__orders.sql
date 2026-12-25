-- U2 / F02: imported orders, import runs and the cleaning issues they reported.
create table import_run (
    id          uuid        primary key,
    ordinal     bigint      generated always as identity unique,
    started_at  timestamptz not null,
    finished_at timestamptz,
    source      text        not null,
    sha256      text,
    status      text        not null check (status in ('SUCCEEDED', 'FAILED')),
    error       text,
    counts      jsonb       not null default '{}'::jsonb,
    actor       text        not null
);

-- Identity is (tenant, order_id): the same order_id exists in several tenants.
create table orders (
    tenant           text        not null references tenant (id),
    order_id         text        not null,
    phone_e164       text        not null check (phone_e164 ~ '^\+8801[3-9][0-9]{8}$'),
    item             text        not null,
    qty              integer     not null check (qty > 0),
    total_bdt        bigint      not null check (total_bdt > 0),
    order_date       date        not null,
    status           text        not null check (status in ('PLACED', 'PACKED', 'SHIPPED', 'DELIVERED', 'CANCELLED', 'UNKNOWN')),
    payment          text        not null check (payment in ('BKASH', 'CARD', 'COD', 'UNKNOWN')),
    data_quality     text        not null check (data_quality in ('CLEAN', 'FIXED', 'UNDECIDED')),
    cleaning_notes   text,
    delivery_address text,
    import_id        uuid        not null references import_run (id),
    updated_at       timestamptz not null,
    primary key (tenant, order_id)
);

create index orders_tenant_phone_idx on orders (tenant, phone_e164);

-- tenant has no FK on purpose: rows with an unknown tenant are reported too.
create table import_issue (
    id          bigserial primary key,
    import_id   uuid      not null references import_run (id),
    source_line integer   not null,
    tenant      text,
    order_id    text,
    raw         text      not null,
    outcome     text      not null check (outcome in ('FIXED', 'REJECTED', 'UNDECIDED')),
    reason      text      not null
);

create index import_issue_run_line_idx on import_issue (import_id, source_line);

-- Audit subjects gain IMPORT (one row per tenant per import).
alter table audit_entry drop constraint audit_entry_subject_type_check;
alter table audit_entry add constraint audit_entry_subject_type_check
    check (subject_type in ('EVENT', 'ORDER', 'REFUND', 'APPROVAL', 'POLICY', 'IMPORT'));
