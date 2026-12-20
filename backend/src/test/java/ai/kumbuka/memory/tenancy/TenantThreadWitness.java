/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.tenancy;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The service's tenant context, counting the bindings each thread holds.
 *
 * <p>Enabled only by the test profile that selects it. It changes nothing of
 * what the context does: every bind, close and clear is the service's own.
 * Beside it, it keeps per thread the number of bindings pushed and not yet
 * popped, so a test can read after a request whether the thread that served
 * it was left without a binding. A close counts only where the service's own
 * close went through and only once per handle, and a clear empties the count
 * of its thread, as it empties the stack.
 */
@Alternative
@ApplicationScoped
public class TenantThreadWitness extends ThreadLocalTenantContext {

    private final Map<Thread, Integer> open = new ConcurrentHashMap<>();
    private final Map<Thread, Boolean> served = new ConcurrentHashMap<>();

    @Override
    public AutoCloseable bind(UUID tenantId) {
        AutoCloseable handle = super.bind(tenantId);
        Thread thread = Thread.currentThread();
        open.merge(thread, 1, Integer::sum);
        served.put(thread, Boolean.TRUE);
        return new AutoCloseable() {
            private boolean counted;

            @Override
            public void close() throws Exception {
                handle.close();
                if (!counted) {
                    counted = true;
                    open.merge(thread, -1, Integer::sum);
                }
            }
        };
    }

    @Override
    public void clearThread() {
        super.clearThread();
        open.put(Thread.currentThread(), 0);
    }

    /** Forgets every thread, before a request whose threads are read after it. */
    public void reset() {
        open.clear();
        served.clear();
    }

    /** Whether any thread bound a tenant since the last reset. */
    public boolean anyBound() {
        return !served.isEmpty();
    }

    /** The bindings left open per thread, where any is. */
    public Map<Thread, Integer> leftOpen() {
        Map<Thread, Integer> left = new ConcurrentHashMap<>();
        open.forEach((thread, count) -> {
            if (count != 0) {
                left.put(thread, count);
            }
        });
        return left;
    }
}
