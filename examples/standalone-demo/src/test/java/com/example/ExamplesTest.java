package com.example;

import com.example.audit.AuditExample;
import com.example.cache.CacheExample;
import com.example.queries.QueryExample;
import com.example.queries.TransactionExample;
import com.example.quickstart.QuickStart;
import com.example.tenancy.TenancyExample;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.util.stream.Stream;

import static org.junit.jupiter.api.DynamicTest.dynamicTest;

/** Every example has to run to its end without an exception. */
class ExamplesTest {

    private static final String[] NO_ARGS = {};

    @TestFactory
    Stream<DynamicTest> runs() {
        return Stream.of(
            dynamicTest("quickstart", () -> QuickStart.main(NO_ARGS)),
            dynamicTest("queries", () -> QueryExample.main(NO_ARGS)),
            dynamicTest("transactions", () -> TransactionExample.main(NO_ARGS)),
            dynamicTest("cache", () -> CacheExample.main(NO_ARGS)),
            dynamicTest("tenancy", () -> TenancyExample.main(NO_ARGS)),
            dynamicTest("audit", () -> AuditExample.main(NO_ARGS)));
    }
}
