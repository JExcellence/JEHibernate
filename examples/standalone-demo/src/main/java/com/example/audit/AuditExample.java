package com.example.audit;

import com.example.ExampleDatabase;
import de.jexcellence.jehibernate.audit.Audit;
import de.jexcellence.jehibernate.audit.AuditContext;
import de.jexcellence.jehibernate.config.ConfigurationBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Who changed what, and how to go back. Needs {@code hibernate-envers} on the classpath. */
public class AuditExample {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditExample.class);

    public static void main(String[] args) {
        // In an application, return the logged-in user here.
        AuditContext.setResolver(() -> "admin");

        try (var jeHibernate = ExampleDatabase.open(AuditExample.class, ConfigurationBuilder::enableAudit)) {
            var accounts = jeHibernate.repositories().get(AccountRepository.class);
            var emf = jeHibernate.getEntityManagerFactory();

            Account account = accounts.create(new Account("alice", 100));
            account.setBalance(0);
            account = accounts.update(account);

            List<Account> history = Audit.getRevisions(emf, Account.class, account.getId());
            LOGGER.info("Balances so far: {}", history.stream().map(Account::getBalance).toList());

            // Copy the old values into the current entity. Saving the old one fails: its version is outdated.
            Account beforeLastChange = history.get(history.size() - 2);
            account.setBalance(beforeLastChange.getBalance());
            accounts.update(account);
            LOGGER.info("Restored balance: {}", accounts.findByIdOrThrow(account.getId()).getBalance());

            for (Number revision : Audit.getRevisionNumbers(emf, Account.class, account.getId())) {
                LOGGER.info("Revision {} by {}", revision, Audit.getRevisionInfo(emf, revision).getUserId());
            }
        }
    }
}
