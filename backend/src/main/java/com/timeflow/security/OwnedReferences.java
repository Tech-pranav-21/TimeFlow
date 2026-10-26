package com.timeflow.security;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Resolves a client-supplied UUID against a user-scoped lookup.
 * Missing and cross-user IDs both fail the same way so existence of another
 * user's record is not leaked.
 */
public final class OwnedReferences {
    private OwnedReferences() {}

    public static UUID requireOwned(UUID id, Function<UUID, Optional<?>> findOwned) {
        if (id == null) {
            return null;
        }
        findOwned.apply(id).orElseThrow(() -> new NoSuchElementException("Not found"));
        return id;
    }

    @SafeVarargs
    public static UUID requireOwnedAny(UUID id, Function<UUID, Optional<?>>... findOwned) {
        if (id == null) {
            return null;
        }
        for (Function<UUID, Optional<?>> finder : findOwned) {
            if (finder.apply(id).isPresent()) {
                return id;
            }
        }
        throw new NoSuchElementException("Not found");
    }
}
