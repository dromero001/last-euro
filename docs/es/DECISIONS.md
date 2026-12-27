# Last Euro — decisiones

[In English](../DECISIONS.md)

## 1. Las compras de una cuenta, de una en una

Dos compras que leen el mismo saldo pueden ver las dos dinero suficiente. Por eso cada una **bloquea la fila de la cuenta** (`select … for update`)
antes de leer nada de lo que va a decidir, y la segunda espera.

Qué más podíamos haber hecho:

- **Un número de versión, y reintentar si cambió.** Mejor cuando los choques son raros. Aquí lo que importa es justo el choque, y con muchas
  compras en una cuenta casi todo el trabajo se tiraría.
- **Un solo `update … where balance - held >= amount`.** Lo más rápido, pero la decisión también depende del límite diario y de si la tarjeta está
  congelada, y las reglas acabarían escritas en SQL.
- **`SERIALIZABLE`.** Correcto, pero también acaba en reintentos, y cuesta más ver qué protege a qué.

El precio es que una cuenta con mucho movimiento es una cola. Quien espera más de 1,5 segundos devuelve su conexión y a la tienda se le dice `503`;
así una cuenta no puede dejar sin conexiones a todas las demás.

Cada operación bloquea una cuenta y solo una, así que dos operaciones nunca se quedan esperándose la una a la otra.

## 2. Un cobro tardío se paga, aunque la cuenta quede en negativo

Tras 7 días sin cobro, el cliente recupera el dinero. Si la tienda cobra después, **el banco lo paga y la cuenta puede quedar debiendo dinero**. El banco
dijo que sí y la tienda entregó la mercancía por eso: la tienda no debe perder por las prisas del banco. No se aprueba ninguna otra compra
hasta que la cuenta se ponga al día.

- **Rechazar el cobro** sería más sencillo, y una aprobación no valdría nada.
- **No caducar nunca** sería seguro para el banco, y dejaría a clientes sin su dinero por un error de la tienda.

## 3. El identificador lo pone la tienda, y preguntar dos veces es preguntar una

Una tienda que no recibe respuesta no sabe si el banco llegó a decidir. Tiene que poder repetir la pregunta sin pagar dos veces, así que **el
identificador lo trae la tienda** y es la clave primaria de la fila. La pregunta repetida recibe la primera respuesta, también si fue un rechazo. El
mismo identificador con otro importe es un error que alguien debe ver: `409`.

Esto es lo que permite matar un servidor en cualquier momento. O la transacción terminó y la respuesta está guardada, o no terminó y no pasó nada.

## 4. Redis protege el servicio, nunca el dinero

Redis cuenta los intentos por tarjeta y minuto, y para a quien prueba una tarjeta muchas veces seguidas antes de que llegue a PostgreSQL. **Si Redis no contesta en
50 ms, la compra sigue adelante** y un contador lo muestra.

El límite diario es otra cosa: es una promesa al cliente, así que se suma en PostgreSQL dentro de la misma transacción. Tenerlo en Redis sería más
rápido y podría estar mal tras una caída.

Por eso Redis tampoco cuenta para saber si el servicio está listo. Si contara, perder Redis retiraría a la vez todas las copias del banco.

## 5. Los nombres en Java salen de las migraciones

jOOQ genera sus clases leyendo los mismos ficheros de Flyway que crean las tablas. Para compilar no hace falta base de datos, y una columna que cambia
de nombre sin cambiar el código no compila. A cambio, las migraciones solo pueden usar el SQL que jOOQ entiende.
