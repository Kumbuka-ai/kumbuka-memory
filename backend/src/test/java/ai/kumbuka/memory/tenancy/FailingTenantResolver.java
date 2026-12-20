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
import jakarta.ws.rs.NotAuthorizedException;
import org.eclipse.microprofile.config.ConfigProvider;

import java.util.UUID;

/**
 * The tenant resolver, failing on a switch in one of two ways.
 *
 * <p>Enabled only by the test profile that selects it. Off, it answers the
 * configured tenant as the service's own does. {@link Failure#TECHNICAL}
 * throws an {@link IllegalStateException}, as a resolver whose tenant
 * directory is out of reach would; {@link Failure#REFUSAL} throws a
 * {@link NotAuthorizedException}, as a resolver that refuses the request
 * does. Like {@link SwitchableTenant} it lives in this package because the
 * constructor of {@link ConfiguredTenantResolver}, a canonical copy, is
 * reachable from here alone.
 */
@Alternative
@ApplicationScoped
public class FailingTenantResolver extends ConfiguredTenantResolver {

    public static final String DEFECT = "the tenant directory is out of reach";

    /** How the resolver fails while switched on. */
    public enum Failure { NONE, TECHNICAL, REFUSAL }

    private static volatile Failure failure = Failure.NONE;

    public FailingTenantResolver() {
        super(ConfigProvider.getConfig());
    }

    /** Fails in the given way from now on; {@link Failure#NONE} switches it off. */
    public static void fail(Failure how) {
        failure = how;
    }

    @Override
    public UUID currentTenant() {
        return switch (failure) {
            case TECHNICAL -> throw new IllegalStateException(DEFECT);
            case REFUSAL -> throw new NotAuthorizedException("Bearer");
            case NONE -> super.currentTenant();
        };
    }
}
