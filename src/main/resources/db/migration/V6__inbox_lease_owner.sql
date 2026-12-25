-- U3 review fix: the copy that holds a processing lease. Renewing, completing and releasing the
-- lease all require this token, so a copy that has lost its lease cannot store a result.
alter table inbound_event add column lease_token uuid;
