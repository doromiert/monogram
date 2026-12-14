// SPDX-License-Identifier: GPL-3.0-or-later
package com.negzero.monogram.xmpp;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class OmemoPublicationTest {
    @Test void failureDoesNotSkipOtherProfilesAndOnlyFailedWorkIsRetried() throws Exception {
        List<String> calls = new ArrayList<>();
        List<Exception> errors = new ArrayList<>();
        AtomicBoolean offline = new AtomicBoolean(true);
        try (OmemoPublication publication = new OmemoPublication()) {
            publication.start(() -> true,
                    new OmemoPublication.Profile(() -> {
                        calls.add("legacy");
                        if (offline.get()) throw new IOException("PEP timeout");
                    }, errors::add),
                    new OmemoPublication.Profile(() -> calls.add("pq"), e -> assertNull(e)),
                    new OmemoPublication.Profile(() -> calls.add("classic"), e -> assertNull(e)));
            assertEquals(Arrays.asList("legacy","pq","classic"), calls);
            assertInstanceOf(IOException.class, errors.get(0));
            offline.set(false);
            publication.resume(() -> false);
            assertEquals(3, calls.size(), "obsolete login");
            publication.resume(() -> true);
            publication.resume(() -> true);
            assertEquals(Arrays.asList("legacy","pq","classic","legacy"), calls);
            assertEquals(2, errors.size());
            assertNull(errors.get(1));
        }
    }

    @Test void failedPqPublicationLeavesLegacyAndClassicAvailable() throws Exception {
        List<String> calls = new ArrayList<>();
        try (OmemoPublication publication = new OmemoPublication()) {
            publication.start(() -> true,
                    new OmemoPublication.Profile(() -> calls.add("legacy"), e -> assertNull(e)),
                    new OmemoPublication.Profile(() -> { throw new IOException("PQ unavailable"); },
                            e -> assertInstanceOf(IOException.class, e)),
                    new OmemoPublication.Profile(() -> calls.add("classic"), e -> assertNull(e)));
            assertEquals(Arrays.asList("legacy","classic"), calls);
        }
    }
}
