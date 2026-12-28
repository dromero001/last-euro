package io.github.dromero001.lasteuro.storm;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Thousands of purchases at once, while somebody kills the servers. It behaves as shops do: whoever gets no answer asks again
 * with the same id. It keeps its own accounts of what it was told, and at the end the bank's must be the same to the cent.
 *
 * <p>Half of the customers can pay everything and the other half almost nothing, so that until the last moment there are purchases to approve
 * and to decline. A bank that said no to everybody, or yes, would not pass.
 *
 * <p>Usage: {@code Storm <url> [purchases] [at once]}
 */
public final class Storm {

    private static final int CUSTOMERS = 20;
    private static final long RICH = 100_000_00;
    private static final long POOR = 500_00;
    private static final Duration PATIENCE = Duration.ofMinutes(3);

    private record Customer(UUID account, UUID card, long has, AtomicLong charged, AtomicLong held) {
    }

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
    private final JsonMapper json = new JsonMapper();
    private final String url;
    private final AtomicInteger done = new AtomicInteger();
    private final AtomicInteger retries = new AtomicInteger();
    private final AtomicInteger approved = new AtomicInteger();
    private final AtomicInteger declined = new AtomicInteger();
    private final ConcurrentLinkedQueue<Long> decisionNanos = new ConcurrentLinkedQueue<>();

    private Storm(String url) {
        this.url = url;
    }

    public static void main(String[] args) throws Exception {
        int purchases = args.length > 1 ? Integer.parseInt(args[1]) : 5_000;
        int atOnce = args.length > 2 ? Integer.parseInt(args[2]) : 64;
        System.exit(new Storm(args[0]).run(purchases, atOnce) ? 0 : 1);
    }

    private boolean run(int purchases, int atOnce) throws Exception {
        List<Customer> customers = new ArrayList<>();
        for (int i = 0; i < CUSTOMERS; i++) {
            Customer customer = new Customer(UUID.randomUUID(), UUID.randomUUID(), i % 2 == 0 ? RICH : POOR, new AtomicLong(), new AtomicLong());
            ask("PUT", "/demo/accounts/" + customer.account(), Map.of("card", customer.card(), "cents", customer.has(), "dailyLimit", 10 * RICH));
            customers.add(customer);
        }
        System.out.printf("%d purchases, %d at once, by %d customers: half with %d euros and half with %d%n", purchases, atOnce, CUSTOMERS, RICH / 100, POOR / 100);

        long start = System.nanoTime();
        Semaphore turn = new Semaphore(atOnce);
        List<Future<Void>> all = new ArrayList<>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < purchases; i++) {
                Random random = new Random(i);
                Customer customer = customers.get(random.nextInt(CUSTOMERS));
                turn.acquire();
                all.add(threads.submit((Callable<Void>) () -> {
                    try {
                        buy(customer, random);
                        return null;
                    } finally {
                        turn.release();
                        int soFar = done.incrementAndGet();
                        if (soFar % 500 == 0) {
                            System.out.printf("%d done, %d approved%n", soFar, approved.get());
                        }
                    }
                }));
            }
        }
        for (Future<Void> one : all) {
            one.get();
        }
        double seconds = (System.nanoTime() - start) / 1e9;
        List<Long> times = decisionNanos.stream().sorted().toList();
        System.out.printf("%.1f s, %d approved, %d declined, %d requests had to be repeated%n", seconds, approved.get(), declined.get(), retries.get());
        System.out.printf("a decision took %.0f ms (half of them), %.0f ms (99 of 100), repeats included%n",
                times.get(times.size() / 2) / 1e6, times.get(times.size() * 99 / 100) / 1e6);
        boolean both = approved.get() > purchases / 4 && declined.get() > purchases / 4;
        if (!both) {
            System.out.println("THIS PROVES NOTHING: there should be plenty of approved purchases and plenty of declined ones");
        }
        return check(customers) && both;
    }

    private void buy(Customer customer, Random random) throws Exception {
        UUID id = UUID.randomUUID();
        long cents = random.nextLong(1_00, 20_00);
        Map<String, Object> purchase = Map.of("id", id, "card", customer.card(), "cents", cents, "shop", "Shop " + random.nextInt(100));
        long start = System.nanoTime();
        String status = ask("POST", "/authorizations", purchase).get("status").asString();
        decisionNanos.add(System.nanoTime() - start);
        if (random.nextInt(10) == 0) {
            require(status, ask("POST", "/authorizations", purchase).get("status").asString(), "the same purchase, asked twice");
        }
        if (status.equals("DECLINED")) {
            declined.incrementAndGet();
            return;
        }
        require("APPROVED", status, "a new purchase");
        approved.incrementAndGet();
        int next = random.nextInt(10);
        if (next < 6) {
            ask("POST", "/authorizations/" + id + "/charges", Map.of("id", UUID.randomUUID(), "cents", cents, "last", true));
            customer.charged().addAndGet(cents);
        } else if (next < 8) {
            long part = cents / 2;
            ask("POST", "/authorizations/" + id + "/charges", Map.of("id", UUID.randomUUID(), "cents", part, "last", false));
            customer.charged().addAndGet(part);
            customer.held().addAndGet(cents - part);
        } else if (next < 9) {
            ask("POST", "/authorizations/" + id + "/reversal", Map.of());
        } else {
            customer.held().addAndGet(cents);
        }
    }

    private boolean check(List<Customer> customers) throws Exception {
        boolean good = true;
        for (Customer customer : customers) {
            JsonNode books = ask("GET", "/demo/accounts/" + customer.account(), null);
            long balance = books.get("balance").asLong();
            long held = books.get("held").asLong();
            if (balance != customer.has() - customer.charged().get() || held != customer.held().get() || balance < held) {
                good = false;
                System.out.printf("WRONG %s: the bank says %d and %d held, the shops say %d and %d%n", customer.account(), balance, held,
                        customer.has() - customer.charged().get(), customer.held().get());
            }
        }
        System.out.println(good ? "Every account is right, to the cent" : "THE BOOKS ARE WRONG");
        return good;
    }

    /** Asks until there is an answer. Not knowing whether the last one arrived is the normal case, not an error. */
    private JsonNode ask(String method, String path, Object body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        long deadline = System.nanoTime() + PATIENCE.toNanos();
        while (true) {
            String problem;
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() < 300) {
                    return json.readTree(response.body().isEmpty() ? "{}" : response.body());
                }
                problem = response.statusCode() + " " + response.body();
                if (response.statusCode() < 500) {
                    throw new IllegalStateException(method + " " + path + " was refused: " + problem);
                }
            } catch (IOException e) {
                problem = e.toString();
            }
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException(method + " " + path + " got no answer in " + PATIENCE + ": " + problem);
            }
            retries.incrementAndGet();
            Thread.sleep(200);
        }
    }

    private static void require(String expected, String actual, String what) {
        if (!expected.equals(actual)) {
            throw new IllegalStateException(what + ": expected " + expected + " and got " + actual);
        }
    }
}
