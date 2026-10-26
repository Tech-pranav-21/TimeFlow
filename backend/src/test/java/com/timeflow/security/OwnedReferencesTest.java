package com.timeflow.security;

import static org.junit.jupiter.api.Assertions.*;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OwnedReferencesTest {
    @Test
    void nullIdIsAllowed() {
        assertNull(OwnedReferences.requireOwned(null, id -> Optional.of("x")));
    }

    @Test
    void ownedIdPassesThrough() {
        UUID id = UUID.randomUUID();
        assertEquals(id, OwnedReferences.requireOwned(id, x -> Optional.of("owned")));
    }

    @Test
    void missingAndForeignIdsBothFailWithoutDistinction() {
        UUID id = UUID.randomUUID();
        NoSuchElementException missing = assertThrows(NoSuchElementException.class,
                () -> OwnedReferences.requireOwned(id, x -> Optional.empty()));
        NoSuchElementException foreign = assertThrows(NoSuchElementException.class,
                () -> OwnedReferences.requireOwned(id, x -> Optional.empty()));
        assertEquals("Not found", missing.getMessage());
        assertEquals(missing.getMessage(), foreign.getMessage());
    }
}
