/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.tenancy;

import org.eclipse.microprofile.config.ConfigProvider;

import java.util.UUID;

/**
 * The tenant resolver, switchable between two estates within one probe.
 *
 * <p>A subclass of the bean it stands in for, because that is what a mock of
 * a normal-scoped bean has to be; it lives in this package because the
 * constructor of {@link ConfiguredTenantResolver}, a canonical copy, is
 * reachable from here alone.
 */
public final class SwitchableTenant extends ConfiguredTenantResolver {

    private volatile UUID current = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);

    public SwitchableTenant() {
        super(ConfigProvider.getConfig());
    }

    /** Answers {@code tenantId} from now on. */
    public void actAs(String tenantId) {
        current = UUID.fromString(tenantId);
    }

    @Override
    public UUID currentTenant() {
        return current;
    }
}
