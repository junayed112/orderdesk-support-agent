-- U1 / F01: the three brands (tenants). Every customer-data table references tenant(id).
create table tenant (
    id           text        primary key check (id ~ '^[a-z][a-z0-9-]*$'),
    display_name text        not null,
    created_at   timestamptz not null default now()
);

insert into tenant (id, display_name) values
    ('aurora',    'Aurora'),
    ('bytekart',  'ByteKart'),
    ('greenleaf', 'GreenLeaf');
