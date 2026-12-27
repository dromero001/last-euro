# Last Euro — decisions

[En español](es/DECISIONS.md)

## 1. One purchase at a time per account

Two purchases that read the same balance can both see enough money. So each one **locks the account's row** (`select … for update`) before reading
anything it will decide on, and the second waits.

What else we could have done:

- **A version number, and try again if it changed.** Better when collisions are rare. Here the case that matters is the collision, and with many
  purchases on one account most of the work would be thrown away.
- **A single `update … where balance - held >= amount`.** The fastest, but the decision also depends on the daily limit and on whether the card is
  frozen, and the rules would end up written in SQL.
- **`SERIALIZABLE`.** Correct, but it also ends in retries, and it is harder to see what protects what.

The price is that a busy account is a queue. Whoever waits more than 1.5 seconds gives its connection back and the shop is told `503`, so one
account cannot leave all the others without connections.

Every operation locks one account and only one, so two of them can never wait for each other.

## 2. A late charge is paid, even if the account goes below zero

After 7 days without a charge the customer gets the money back. If the shop charges later, **the bank pays it and the account may be left owing
money**. The bank said yes and the shop handed over the goods because of it: the shop should not lose for the bank's hurry. No other purchase
is approved until the account is settled.

- **Refusing the charge** would be simpler, and an approval would be worth nothing.
- **Never expiring** would be safe for the bank, and would leave customers without their money because of a shop's mistake.

## 3. The shop chooses the id, and asking twice is asking once

A shop that gets no answer does not know whether the bank decided. It must be able to ask again without paying twice, so **the shop brings the id**
and it is the row's primary key. The repeated question gets the first answer, a decline included. The same id with another amount is a mistake
somebody should see: `409`.

This is what makes it safe to kill a server at any moment. Either the transaction was finished and the answer is found, or it was not and nothing
happened.

## 4. Redis protects the service, never the money

Redis counts the attempts per card and minute, and stops whoever tries a card many times in a row before reaching PostgreSQL. **If Redis does not answer in
50 ms, the purchase goes on** and a counter shows it.

The daily limit is another matter: it is a promise to the customer, so it is added up in PostgreSQL within the same transaction. Keeping it in Redis would be
quicker and could be wrong after a crash.

That is also why Redis is not part of the readiness check. If it were, losing Redis would take every copy of the bank out of service at once.

## 5. The Java names come from the migrations

jOOQ generates its classes by reading the same Flyway files that create the tables. Compiling needs no database, and a column that is renamed without
changing the code does not compile. In exchange, the migrations can only use SQL that jOOQ understands.
