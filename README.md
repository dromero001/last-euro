# Last Euro

Card purchases at a simulated bank: two shops ask at the same instant for a customer's last euro, and only one of them gets it. Even if a server
dies in between. [En español](LEEME.md)

> A portfolio project. Not a bank and not connected to any card network. All customers and money are invented.

## The question it answers

A hotel asks the bank to set aside 30 €. A week goes by, nobody charges them, and the customer gets the money back and spends it. Then the hotel
charges. The bank had said yes. Who pays?

[Our answer](docs/DECISIONS.md#2-a-late-charge-is-paid-even-if-the-account-goes-below-zero), and [the other decisions](docs/DECISIONS.md).

## Proof, not promises

[`k8s/storm.sh`](k8s/storm.sh) runs three copies of the bank in Kubernetes and sends 20,000 purchases, 64 at once, by 20 customers who cannot afford
most of them. Meanwhile it kills, without warning, two copies of the bank, Redis and PostgreSQL. The shops do what shops do: whoever gets no answer
asks again. They keep their own accounts of what they were told, and at the end the bank's must be the same **to the cent**. CI runs it on every change.

The tests also check that they would notice: without the lock on the account, four of the six concurrency tests fail.

## Try it

With Docker:

```
docker compose up --build --detach
docker compose run --rm storm
```

While it runs, kill whatever you like: `docker kill last-euro-bank-1`, and `docker start last-euro-bank-1` to bring it back. To watch it, start
`docker compose --profile watch up --detach` and open http://localhost:3000/d/last-euro.

A purchase by hand:

```
curl -X PUT localhost:8080/demo/accounts/11111111-1111-1111-1111-111111111111 -H 'Content-Type: application/json' \
  -d '{"card": "22222222-2222-2222-2222-222222222222", "cents": 100, "dailyLimit": 50000}'
curl localhost:8080/authorizations -H 'Content-Type: application/json' \
  -d '{"id": "33333333-3333-3333-3333-333333333333", "card": "22222222-2222-2222-2222-222222222222", "cents": 100, "shop": "Bakery"}'
```

Send the second one again: it is the same purchase, so the answer is the same. Change its `id`: there is no money left.

## What is here

| Module | |
|---|---|
| `core` | The rules: when to say yes, and what happens afterwards. No dependencies |
| `service` | HTTP, PostgreSQL through jOOQ, attempts counted in Redis |
| `storm` | The shops that never give up. It only knows the service's address |
| `k8s`, `observability` | Three copies in Kubernetes; Prometheus and a Grafana dashboard |

Java 21, Spring Boot, PostgreSQL, jOOQ, Flyway, Redis, Spock, Testcontainers. `./gradlew check` runs the tests; it needs Java 25 and Docker.

[Design](docs/DESIGN.md) · [Decisions](docs/DECISIONS.md)

## Licence

[MIT](LICENSE)
