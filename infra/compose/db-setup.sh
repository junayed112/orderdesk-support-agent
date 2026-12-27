#!/bin/sh
# U8 / F22 (Q9): runs in the db-setup container on every deploy, before the app starts. Idempotent.
#   - creates the orderdesk_app role, or resets its password to DB_APP_PASSWORD;
#   - gives it default privileges on tables and sequences the owner creates later.
# Grants on existing tables and the append-only revokes are in Flyway's V11__app_role.sql, which
# runs after the tables exist, so its revokes win over these defaults on a fresh volume.
# Connection: PGHOST, PGDATABASE, PGUSER (the owner), PGPASSWORD from the compose environment.
set -eu
: "${DB_APP_PASSWORD:?DB_APP_PASSWORD is required}"

psql -v ON_ERROR_STOP=1 -q -v app_password="${DB_APP_PASSWORD}" -v owner="${PGUSER}" <<'SQL'
select format('create role orderdesk_app login password %L', :'app_password')
 where not exists (select 1 from pg_roles where rolname = 'orderdesk_app') \gexec
select format('alter role orderdesk_app with login password %L', :'app_password') \gexec
select format('grant connect on database %I to orderdesk_app', current_database()) \gexec
grant usage on schema public to orderdesk_app;
select format('alter default privileges for role %I in schema public grant select, insert, update, delete on tables to orderdesk_app', :'owner') \gexec
select format('alter default privileges for role %I in schema public grant usage, select on sequences to orderdesk_app', :'owner') \gexec
SQL
echo "db-setup: role orderdesk_app ready"
