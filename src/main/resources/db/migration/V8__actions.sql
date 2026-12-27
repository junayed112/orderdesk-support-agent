-- U5 / F14: one open handover per conversation; further requests become notes (U5-I4).
create table handover (
    id              uuid        primary key,
    tenant          text        not null references tenant (id),
    from_e164       text        not null,
    reason          text        not null check (reason in ('CUSTOMER_ASKED', 'LOW_CONFIDENCE', 'UNDECIDED_ORDER',
                                                         'POLICY_NOT_COVERED', 'LATE_MESSAGE', 'MODEL_DOWN',
                                                         'GUARD_FAILED')),
    notes           jsonb       not null default '[]'::jsonb check (jsonb_typeof(notes) = 'array'),
    status          text        not null check (status in ('OPEN', 'CLOSED')),
    opened_event_id text        not null,
    created_at      timestamptz not null,
    closed_at       timestamptz,
    closed_by       text,
    foreign key (tenant, from_e164) references conversation (tenant, from_e164),
    check ((status = 'OPEN') = (closed_at is null))
);

create unique index handover_one_open on handover (tenant, from_e164) where status = 'OPEN';
create index handover_tenant_created on handover (tenant, created_at desc);

-- Q7: the handover table is the only source of truth.
alter table conversation drop column handover_open;

-- Audit rows about a handover.
alter table audit_entry drop constraint audit_entry_subject_type_check;
alter table audit_entry add constraint audit_entry_subject_type_check
    check (subject_type in ('EVENT', 'ORDER', 'REFUND', 'APPROVAL', 'POLICY', 'IMPORT', 'HANDOVER'));
