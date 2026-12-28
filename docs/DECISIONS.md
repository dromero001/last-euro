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

The price is that a busy account is a queue. **They queue in the program, before taking a connection to the database**: otherwise ten shops insisting on one account would take the ten connections there are,
and nobody could buy with any other. Whoever waits more than 1.5 seconds is told `503`. That queue does not protect the money, because each copy of the program has its own: the lock in the
database does.

If the machine that has the lock hangs or loses the network, PostgreSQL lets go of it after five seconds. By default it would wait for the network to give up, which can take two hours.

Every operation locks one account and only one, and before it, if it needs to, one purchase. Always in that order, so two of them can never wait for each other.

## 2. A late charge is paid, even if the account goes below zero

Seven days after the approval, the customer gets back what was not charged. If the shop charges later, **the bank pays it and the account may be left owing
money**. The bank said yes and the shop handed over the goods because of it: the shop should not lose for the bank's hurry. No other purchase
is approved until the account is settled.

- **Refusing the charge** would be simpler, and an approval would be worth nothing.
- **Never expiring** would be safe for the bank, and would leave customers without their money because of a shop's mistake.

## 3. The shop chooses the id, and asking twice is asking once

A shop that gets no answer does not know whether the bank decided. It must be able to ask again without paying twice, so **the shop brings the id**
and it is the row's primary key. The repeated question does not decide again: it gets how that purchase is now, and a decline stays a decline. The same id with another amount is a
mistake somebody should see: `409`.

The shop can also give up. If its cancellation gets here before the purchase, **it is written down and the purchase is declined when it turns up**. Otherwise the customer would have the money held for seven days for
something nobody sold.

This is what makes it safe to kill a server at any moment. Either the transaction was finished and the answer is found, or it was not and nothing
happened.

## 4. Redis protects the service, never the money

Redis counts the different purchases per card and minute, and stops whoever tries a card many times in a row before reaching PostgreSQL. Asking again for the same purchase does not count: it is what we tell shops to do.
**If Redis does not answer in 50 ms, the purchase goes on** and a counter shows it. For the next second it is not even asked, because connecting to a machine that is not there is slow.

The daily limit is another matter: it is a promise to the customer, so it is added up in PostgreSQL within the same transaction. Keeping it in Redis would be
quicker and could be wrong after a crash.

That is also why Redis is not part of the readiness check. If it were, losing Redis would take every copy of the bank out of service at once.

## 5. The Java names come from the migrations

jOOQ generates its classes by reading the same Flyway files that create the tables. Compiling needs no database, and a column that is renamed without
changing the code does not compile. In exchange, the migrations can only use SQL that jOOQ understands.
