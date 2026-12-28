# Last Euro — diseño

[In English](../DESIGN.md)

## La vida de una compra

```
             ┌──► DECLINED    (rechazada)
la tienda  ──┤
 pregunta    └──► APPROVED ──► FINISHED    la tienda cobró, de una vez o por partes
                     │  └────► REVERSED    la tienda renunció a lo que quedaba
                     └───────► EXPIRED     7 días después, lo no cobrado se devuelve
                                  └──────► FINISHED    la tienda apareció tarde
```

- **Aprobada**: el dinero sigue siendo del cliente, pero apartado. Lo *disponible* es el saldo menos lo retenido.
- **Cobro**: el dinero sale. Puede haber varios mientras no sumen más de lo aprobado. El último devuelve el resto.
- **Devolución**: devuelve lo cobrado, nunca más.
- **Rechazada** por tarjeta congelada, límite diario, falta de dinero o porque la tienda ya la había cancelado. Un rechazo se guarda como una aprobación: volver a preguntar no lo cambia.

## Lo que ve la tienda

| Petición | |
|---|---|
| `POST /authorizations` | ¿Puede esta tarjeta pagar esto? |
| `POST /authorizations/{id}/charges` | Cobrar, todo o una parte |
| `POST /authorizations/{id}/refunds` | Devolverlo |
| `POST /authorizations/{id}/reversal` | No voy a cobrar lo que queda. También para una compra que no tuvo respuesta: si aparece después, se rechaza |
| `PUT /cards/{id}/frozen` | El botón del cliente, no de la tienda |

Una compra rechazada es una respuesta normal, `200`. Las demás: `409` este identificador se usó para otra cosa, `422` la compra no lo permite, `429`
demasiadas compras distintas con esta tarjeta en un minuto, `503` demasiado ocupado o se fue la base de datos: puede que ni nosotros sepamos si se hizo, pregunta otra vez con el mismo identificador.

## Lo que siempre tiene que ser verdad

1. El saldo es la suma de los apuntes de la cuenta, que solo se añaden.
2. Lo que retiene una cuenta es la suma de lo que retienen sus compras.
3. Una compra nunca aprueba dinero que no está disponible.
4. Lo cobrado más lo retenido nunca pasa de lo aprobado, y lo devuelto nunca pasa de lo cobrado.

La base de datos se niega a romper la cuarta. Las pruebas comprueban las demás después de cada tormenta.

## Límites conocidos

- **Nadie se identifica.** Cualquier programa que llegue al servicio puede preguntar. Uno real autenticaría a la red de tarjetas y al cliente.
- Una sola moneda, sin cambio. Tampoco se usan los mensajes reales de tarjetas (ISO 8583).
- Un solo PostgreSQL. Mientras está caído no se aprueba nada: las tiendas esperan y no pierden nada.
- Una cuenta con mucho movimiento es una cola: sus compras se deciden de una en una.
- Los siete días son iguales para todas las tiendas. Un hotel necesitaría más, y una gasolinera menos.
- Sin número de tarjeta, caducidad, CVV ni PIN, y sin reclamaciones: un cliente que no reconoce una compra no puede disputarla.
- Compose y Kubernetes permiten 100.000 compras por minuto con una tarjeta, porque la tormenta usa veinte tarjetas. Por defecto son veinte.
- Un cobro por encima de lo aprobado, como una propina, se rechaza. Las redes de tarjetas permiten algunos.
- Cuando una cuenta se queda debiendo dinero, nadie lo reclama.
