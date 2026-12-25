-- U2 / F03: versioned brand policies. A version is never changed; a new version supersedes it
-- from its effective_from.
create table policy_version (
    id             bigserial   primary key,
    tenant         text        not null references tenant (id),
    version        integer     not null check (version > 0),
    effective_from timestamptz not null,
    text           text        not null,
    rules          jsonb       not null,
    created_by     text        not null,
    created_at     timestamptz not null,
    unique (tenant, version)
);

create index policy_version_in_force_idx on policy_version (tenant, effective_from desc, version desc);

create function policy_version_reject_change() returns trigger
    language plpgsql as
$$
begin
    raise exception 'policy_version is append-only (% rejected)', tg_op;
end;
$$;

create trigger policy_version_no_update_delete
    before update or delete on policy_version
    for each row execute function policy_version_reject_change();

create trigger policy_version_no_truncate
    before truncate on policy_version
    for each statement execute function policy_version_reject_change();
