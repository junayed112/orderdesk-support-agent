-- U7 / F19: a message that could not be handled (time budget, internal error) is handed over.
alter table handover drop constraint handover_reason_check;
alter table handover add constraint handover_reason_check
    check (reason in ('CUSTOMER_ASKED', 'LOW_CONFIDENCE', 'UNDECIDED_ORDER', 'POLICY_NOT_COVERED', 'LATE_MESSAGE',
                      'MODEL_DOWN', 'GUARD_FAILED', 'PAYMENT_FAILED', 'SYSTEM_FAULT'));
