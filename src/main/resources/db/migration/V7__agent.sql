-- U4 / F08-F10: the decision taken in the conversation turn, stored before the reply is composed.
-- A copy that takes over after a crash resumes from it and never decides again (U4-I7).
alter table inbound_event add column decision   jsonb;
alter table inbound_event add column decided_at timestamptz;
