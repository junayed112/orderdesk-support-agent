-- U8 / F22 (U1 review 2 #3): the app connects as orderdesk_app, which owns nothing. Flyway keeps
-- migrating as the owner. Only the owner can ALTER TABLE ... DISABLE TRIGGER, so the app can no
-- longer switch off the append-only triggers (U8-I5).
--
-- The role is created by infra/compose/db-setup.sh (production) before the app starts; there it
-- also gets default privileges on tables the owner creates later. Without the role (tests, local
-- development) this migration does nothing and the app keeps connecting as the owner.
--
-- Any later migration that adds an append-only table must revoke update, delete and truncate on it
-- from orderdesk_app in the same way.
do $$
begin
  if exists (select 1 from pg_roles where rolname = 'orderdesk_app') then
    grant usage on schema public to orderdesk_app;
    grant select, insert, update, delete on all tables in schema public to orderdesk_app;
    grant usage, select on all sequences in schema public to orderdesk_app;
    revoke update, delete, truncate on audit_entry, policy_version from orderdesk_app;
    revoke all on flyway_schema_history from orderdesk_app;
  end if;
end $$;
