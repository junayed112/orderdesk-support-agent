-- U1 / F04: append-only audit log. Every decision writes one row in the same transaction.
create table audit_entry (
    id             uuid          primary key default gen_random_uuid(),
    at             timestamptz   not null,
    tenant         text          not null references tenant (id),
    actor_type     text          not null check (actor_type in ('MODEL', 'RULE', 'HUMAN', 'SYSTEM')),
    actor_id       text          not null,
    action         text          not null,
    subject_type   text          not null check (subject_type in ('EVENT', 'ORDER', 'REFUND', 'APPROVAL', 'POLICY')),
    subject_id     text          not null,
    inputs         jsonb         not null default '{}'::jsonb,
    output         jsonb         not null default '{}'::jsonb,
    policy_version text,
    model          text,
    cost_usd       numeric(12, 6) check (cost_usd >= 0),
    latency_ms     integer        check (latency_ms >= 0),
    trace_id       text
);

create index audit_entry_tenant_at_idx      on audit_entry (tenant, at desc);
create index audit_entry_tenant_subject_idx on audit_entry (tenant, subject_type, subject_id);
create index audit_entry_inputs_idx         on audit_entry using gin (inputs jsonb_path_ops);

create function audit_entry_reject_change() returns trigger
    language plpgsql as
$$
begin
    raise exception 'audit_entry is append-only (% rejected)', tg_op;
end;
$$;

create trigger audit_entry_no_update_delete
    before update or delete on audit_entry
    for each row execute function audit_entry_reject_change();

create trigger audit_entry_no_truncate
    before truncate on audit_entry
    for each statement execute function audit_entry_reject_change();
