# Last Euro — design

[En español](es/DESIGN.md)

## The life of a purchase

```
          ┌──► DECLINED
the shop ─┤
  asks    └──► APPROVED ──► FINISHED    the shop charged, in one go or in parts
                  │  └────► REVERSED    the shop gave up what was left
                  └───────► EXPIRED     7 days later, what was not charged goes back
                               └──────► FINISHED    the shop turned up late
```

- **Approved**: the money is still the customer's, but set aside. *Available* is the balance less what is held.
- **Charge**: the money leaves. Several are possible while they do not add up to more than was approved. The last one gives back the rest.
- **Refund**: returns what was charged, never more.
- **Declined** for a frozen card, the daily limit, lack of money or because the shop had already cancelled it. A decline is kept like an approval: asking again does not change it.

## What the shop sees

| Request | |
|---|---|
| `POST /authorizations` | May this card pay this? |
| `POST /authorizations/{id}/charges` | Take the money, or part of it |
| `POST /authorizations/{id}/refunds` | Give it back |
| `POST /authorizations/{id}/reversal` | I will not charge what is left. Also for a purchase that got no answer: if it turns up later, it is declined |
| `PUT /cards/{id}/frozen` | The customer's button, not the shop's |

A purchase that is declined is a normal answer, `200`. The others: `409` this id was used for something else, `422` the purchase does not allow it, `429`
too many different purchases with this card in a minute, `503` too busy or the database went away: we may not even know whether it was done, ask again with the same id.

## What must always be true

1. The balance is the sum of the account's ledger entries, which are only ever added.
2. What an account holds is the sum of what its purchases hold.
3. A purchase never approves money that is not available.
4. Charged plus held never exceeds what was approved, and refunded never exceeds charged.

The database refuses to break the fourth. The tests check the others after every storm.

## Known limits

- **Nobody identifies themselves.** Any program that reaches the service can ask. A real one would authenticate the card network and the customer.
- One currency and no exchange. Real card messages (ISO 8583) are not used either.
- A single PostgreSQL. While it is down nothing is approved: the shops wait, and lose nothing.
- A very busy account is a queue: its purchases are decided one at a time.
- The seven days are the same for every shop. A hotel would need more, and a petrol station less.
- No card number, expiry date, CVV or PIN, and no disputes: a customer who does not recognise a purchase cannot claim it.
- Compose and Kubernetes allow 100,000 purchases a minute with one card, because the storm uses twenty cards. By default there are twenty.
- A charge above what was approved, such as a tip, is refused. Card networks allow some.
- When an account is left owing money, nobody claims it.
