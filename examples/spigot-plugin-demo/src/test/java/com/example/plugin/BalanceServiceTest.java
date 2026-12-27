package com.example.plugin;

import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.testing.JEHibernateTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Tests plugin logic against an in-memory database, without a server. */
@JEHibernateTest(scanPackages = "com.example.plugin")
class BalanceServiceTest {

    private static final UUID ALICE = UUID.randomUUID();
    private static final UUID BOB = UUID.randomUUID();

    private PlayerAccountRepository accounts;
    private BalanceService balances;

    @BeforeEach
    void createAccounts(JEHibernate jeHibernate) {
        accounts = jeHibernate.repositories().get(PlayerAccountRepository.class);
        balances = jeHibernate.repositories().createWithInjection(BalanceService.class);
        accounts.create(new PlayerAccount(ALICE, "Alice", 100));
        accounts.create(new PlayerAccount(BOB, "Bob", 0));
    }

    @Test
    void joiningAgainKeepsTheBalanceAndUpdatesTheName() {
        balances.playerJoined(ALICE, "Alicia");

        PlayerAccount alice = accounts.findByIdOrThrow(ALICE);
        assertThat(alice.getUsername()).isEqualTo("Alicia");
        assertThat(alice.getBalance()).isEqualTo(100);
    }

    @Test
    void refusesToOverdraw() {
        assertThat(balances.transfer(ALICE, BOB, 101)).isFalse();

        assertThat(balanceOf(ALICE)).isEqualTo(100);
        assertThat(balanceOf(BOB)).isZero();
    }

    @Test
    void concurrentPaymentsAreNotLost() {
        CompletableFuture<?>[] payments = IntStream.range(0, 4)
            .mapToObj(i -> CompletableFuture.runAsync(() -> balances.transfer(ALICE, BOB, 10)))
            .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(payments).join();

        assertThat(balanceOf(ALICE)).isEqualTo(60);
        assertThat(balanceOf(BOB)).isEqualTo(40);
    }

    private long balanceOf(UUID playerId) {
        return accounts.findByIdOrThrow(playerId).getBalance();
    }
}
