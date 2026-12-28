-- A shop that got no answer and cancels before its purchase has reached us. If the purchase turns up, it is declined.
create table early_reversal (
    authorization_id uuid primary key,
    reversed_at      timestamp with time zone not null
);

-- Whether a charge said it was the last one: repeating it with another answer is another charge.
alter table ledger_entry add column last_charge boolean;
