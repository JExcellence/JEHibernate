package com.example.plugin;

import de.jexcellence.jehibernate.repository.injection.Inject;
import de.jexcellence.jehibernate.transaction.OptimisticLockRetry;

import java.time.Duration;
import java.util.UUID;

/** Blocks while the database works, so call it off the main thread. */
public class BalanceService {

    private static final long STARTING_BALANCE = 100;
    private static final int MAX_RETRIES = 5;
    private static final Duration RETRY_BACKOFF = Duration.ofMillis(20);

    @Inject
    private PlayerAccountRepository accounts;

    /** Creates the account on the first join and keeps the stored name up to date. */
    public void playerJoined(UUID playerId, String username) {
        PlayerAccount account = accounts.findByIdOrCreate(playerId,
            () -> new PlayerAccount(playerId, username, STARTING_BALANCE));
        if (!account.getUsername().equals(username)) {
            account.setUsername(username);
            accounts.save(account);
        }
    }

    /**
     * Moves money in one transaction. If either account changes at the same time, the whole block runs
     * again with the current balances, so no payment is lost and nobody can overdraw.
     *
     * @return {@code false} if the sender cannot afford it
     */
    public boolean transfer(UUID from, UUID to, long amount) {
        if (amount <= 0 || from.equals(to)) {
            throw new IllegalArgumentException("Need a positive amount and two different players");
        }
        return OptimisticLockRetry.execute(() -> accounts.withSession(session -> {
            PlayerAccount sender = session.find(PlayerAccount.class, from).orElseThrow();
            PlayerAccount receiver = session.find(PlayerAccount.class, to).orElseThrow();
            if (sender.getBalance() < amount) {
                return false;
            }
            sender.setBalance(sender.getBalance() - amount);
            receiver.setBalance(receiver.getBalance() + amount);
            return true;
        }), MAX_RETRIES, RETRY_BACKOFF, true);
    }
}
