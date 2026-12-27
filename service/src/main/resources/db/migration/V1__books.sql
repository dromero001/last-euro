-- Amounts are in cents of a euro.

create table account (
    id      uuid   primary key,
    owner   text   not null,
    balance bigint not null,
    held    bigint not null,
    constraint held_is_never_negative check (held >= 0)
);

create table card (
    id          uuid    primary key,
    account_id  uuid    not null references account (id),
    frozen      boolean not null,
    daily_limit bigint  not null
);

create table card_authorization (
    id             uuid        primary key,
    card_id        uuid        not null references card (id),
    account_id     uuid        not null references account (id),
    shop           text        not null,
    amount         bigint      not null,
    held           bigint      not null,
    charged        bigint      not null,
    refunded       bigint      not null,
    status         varchar(20)        not null,
    decline_reason varchar(30),
    decided_at     timestamp with time zone not null,
    decided_on     date        not null,
    expires_at     timestamp with time zone,
    constraint amounts_make_sense check (
        amount > 0 and held >= 0 and charged >= 0 and held + charged <= amount and refunded >= 0 and refunded <= charged)
);

create index authorizations_of_a_card_by_day on card_authorization (card_id, decided_on);
create index authorizations_by_expiry on card_authorization (status, expires_at);

-- Every cent that enters or leaves an account. Rows are only ever added.
create table ledger_entry (
    id               uuid        primary key,
    account_id       uuid        not null references account (id),
    authorization_id uuid        references card_authorization (id),
    kind             varchar(20)        not null,
    amount           bigint      not null,
    booked_at        timestamp with time zone not null
);

create index entries_of_an_account on ledger_entry (account_id);
