-- U6 Money (F15-F18): refunds, their approval and payment outbox, and messages to customers.

create table refund (
    id                 uuid        primary key,
    tenant             text        not null references tenant (id),
    order_id           text        not null,
    amount_bdt         bigint      not null check (amount_bdt > 0),
    reason             text        check (reason in ('DAMAGED', 'WRONG_ITEM', 'CHANGE_OF_MIND', 'LATE_DELIVERY', 'OTHER')),
    evidence           text        not null check (evidence in ('NONE', 'PHOTO_MISSING', 'CONDITION_UNVERIFIED')),
    forced_reason      text        check (forced_reason in ('OVER_LIMIT', 'EVIDENCE', 'MODEL_DOWN', 'LOW_CONFIDENCE')),
    state              text        not null check (state in ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'SENDING',
                                                             'SUCCEEDED', 'FAILED')),
    idempotency_key    text        not null unique,
    requested_event_id text        not null,
    policy_version     text        not null,
    decided_by         text,
    decided_at         timestamptz,
    decision_reason    text,
    provider_refund_id text,
    attempts           integer     not null default 0 check (attempts >= 0),
    next_attempt_at    timestamptz,
    lease_token        uuid,
    lease_until        timestamptz,
    last_error         text,
    created_at         timestamptz not null,
    updated_at         timestamptz not null,
    version            integer     not null default 0,
    foreign key (tenant, order_id) references orders (tenant, order_id),
    -- Invariant 4: one refund per order, always under the same provider key.
    unique (tenant, order_id),
    check (idempotency_key = 'refund:' || tenant || ':' || order_id),
    check ((state = 'SUCCEEDED') = (provider_refund_id is not null)),
    -- An approved or pending row is never forced to a person and auto-approved at once.
    check (forced_reason is null or decided_by is null or decided_by <> 'rule:refund-auto-limit')
);

create index refund_outbox_idx on refund (state, next_attempt_at) where state in ('APPROVED', 'SENDING');
create index refund_approvals_idx on refund (tenant, state, created_at);

create table outbound_message (
    id         uuid        primary key,
    tenant     text        not null references tenant (id),
    to_e164    text        not null,
    text       text        not null,
    language   text        not null check (language in ('EN', 'BANGLISH', 'BN')),
    cause      text        not null check (cause in ('REFUND_PAID', 'REFUND_REJECTED', 'REFUND_DELAYED')),
    refund_id  uuid        references refund (id),
    created_at timestamptz not null,
    -- A notification is written once, however often the worker or recovery gets there.
    unique (refund_id, cause)
);

create index outbound_message_tenant_created on outbound_message (tenant, created_at desc);

alter table handover drop constraint handover_reason_check;
alter table handover add constraint handover_reason_check
    check (reason in ('CUSTOMER_ASKED', 'LOW_CONFIDENCE', 'UNDECIDED_ORDER', 'POLICY_NOT_COVERED', 'LATE_MESSAGE',
                      'MODEL_DOWN', 'GUARD_FAILED', 'PAYMENT_FAILED'));
