package com.ticketing.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ProductionChecksTest {

    @Test
    void rejectsMissingShortAndPublicSecrets() {
        for (String secret : new String[] {"", "curto", "somente-para-desenvolvimento-local"}) {
            assertThrows(IllegalStateException.class, () -> new ProductionChecks(secret));
        }
    }

    @Test
    void acceptsLongPrivateSecret() {
        assertDoesNotThrow(() -> new ProductionChecks("x".repeat(32)));
    }
}
