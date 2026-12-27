package io.github.dromero001.lasteuro.service;

import io.github.dromero001.lasteuro.core.Account;
import io.github.dromero001.lasteuro.core.Card;
import io.github.dromero001.lasteuro.core.Money;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Invented customers to try the service with. It only exists in the "demo" profile. */
@RestController
@Profile("demo")
class DemoController {

    record Customer(UUID card, long cents, long dailyLimit) {
    }

    record Balance(long balance, long held) {
    }

    private final CardPayments payments;

    DemoController(CardPayments payments) {
        this.payments = payments;
    }

    /** Can be repeated: the deposit has the account's own id, so it is made once. */
    @PutMapping("/demo/accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void create(@PathVariable UUID id, @RequestBody Customer customer) {
        payments.openIfMissing("Invented Customer", new Card(customer.card(), id, false, Money.ofCents(customer.dailyLimit())));
        payments.deposit(id, id, Money.ofCents(customer.cents()));
    }

    @GetMapping("/demo/accounts/{id}")
    Balance balance(@PathVariable UUID id) {
        Account account = payments.account(id);
        return new Balance(account.balance().cents(), account.held().cents());
    }
}
