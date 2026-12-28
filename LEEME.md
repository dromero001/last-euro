# Last Euro

Compras con tarjeta en un banco simulado: dos tiendas piden en el mismo instante el último euro de un cliente y solo una se lo lleva. Aunque se muera
un servidor a mitad. [In English](README.md)

> Proyecto de portafolio. No es un banco ni está conectado a ninguna red de tarjetas. Los clientes y el dinero son inventados.

## La pregunta que responde

Un hotel pide al banco que aparte 30 €. Pasa una semana, nadie los cobra, y el cliente recupera el dinero y se lo gasta. Entonces el hotel cobra. El
banco había dicho que sí. ¿Quién paga?

[Nuestra respuesta](docs/es/DECISIONS.md#2-un-cobro-tardío-se-paga-aunque-la-cuenta-quede-en-negativo) y [las demás decisiones](docs/es/DECISIONS.md).

## Pruebas, no promesas

[`k8s/storm.sh`](k8s/storm.sh) pone tres copias del banco en Kubernetes y envía 40.000 compras, 64 a la vez, de 20 clientes: la mitad puede pagarlo todo y la otra
mitad se queda sin dinero. Mientras tanto mata el banco, Redis y PostgreSQL sin dejar que se despidan, y congela una copia del banco con lo que tuviera bloqueado. Las tiendas hacen lo que
hacen las tiendas: si no hay respuesta, vuelven a preguntar. Llevan sus propias cuentas de lo que se les dijo y, al final, las del banco tienen que ser iguales **al céntimo**. Si las compras
acabaron antes que las muertes, o no hubo muchas aprobadas y muchas rechazadas, no vale. La CI lo ejecuta con cada cambio.

Hemos comprobado a mano que las pruebas se darían cuenta. Sin el bloqueo de la cuenta fallan cuatro de las seis de concurrencia; sin la cola de cada cuenta, una atascada deja sin servicio a las
demás; y sin el bloqueo de cada compra, una cancelación que se cruza con ella deja dinero retenido.

## Pruébalo

Con Docker:

```
docker compose up --build --detach
docker compose run --rm storm
```

Mientras corre, mata lo que quieras: `docker kill last-euro-bank-1`, y `docker start last-euro-bank-1` para que vuelva. Para verlo, arranca
`docker compose --profile watch up --detach` y abre http://localhost:3000/d/last-euro.

Una compra a mano:

```
curl -X PUT localhost:8080/demo/accounts/11111111-1111-1111-1111-111111111111 -H 'Content-Type: application/json' \
  -d '{"card": "22222222-2222-2222-2222-222222222222", "cents": 100, "dailyLimit": 50000}'
curl localhost:8080/authorizations -H 'Content-Type: application/json' \
  -d '{"id": "33333333-3333-3333-3333-333333333333", "card": "22222222-2222-2222-2222-222222222222", "cents": 100, "shop": "Bakery"}'
```

Repite la segunda: es la misma compra, así que la respuesta es la misma. Cámbiale el `id`: ya no queda dinero.

## Qué hay aquí

| Módulo | |
|---|---|
| `core` | Las reglas: cuándo decir que sí y qué pasa después. Sin dependencias |
| `service` | HTTP, PostgreSQL con jOOQ, intentos contados en Redis |
| `storm` | Las tiendas que no se rinden. Solo conocen la dirección del servicio |
| `k8s`, `observability` | Tres copias en Kubernetes; Prometheus y un panel de Grafana |

Java 21, Spring Boot, PostgreSQL, jOOQ, Flyway, Redis, Spock, Testcontainers. `./gradlew check` pasa las pruebas; necesita Java 25 y Docker.

[Diseño](docs/es/DESIGN.md) · [Decisiones](docs/es/DECISIONS.md)

## Licencia

[MIT](LICENSE)
