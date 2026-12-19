package ai.kumbuka.memory.tenancy;

import ai.kumbuka.memory.domain.Memory;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The ORM filter isolates the tenants on its own, with the database policy
 * switched off.
 *
 * <p>The policy is measured by the conformance kit's
 * {@code RowLevelSecurityProbe} and {@code FailClosedProbe} against the
 * database the image migrated: both tenants' rows, each tenant bound sees its
 * own, an unbound session sees nothing and writes nothing. The second layer
 * is this service's construction, not a rule of the contract: Hibernate
 * rewrites every statement it routes with the tenant predicate, and that is
 * observed here alone, with row-level security disabled for the length of one
 * assertion, so that a layer quietly doing nothing is found before the other
 * one is ever removed.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class OrmTenantFilterIT {

    /** The scope the probe entries sit in. Any uuid; fixed for legibility. */
    static final UUID SCOPE = UUID.fromString(SubstrateDatabaseResource.SCOPE_ID);

    @Inject OrmFixture orm;
    @Inject TenantContext tenantContext;

    /**
     * A fresh pair of tenants per test method — the tests share one database,
     * and a count under a fixed tenant would include whatever an earlier test
     * planted there.
     */
    private UUID tenantA;
    private UUID tenantB;

    @BeforeEach
    void freshTenants() {
        tenantA = UUID.randomUUID();
        tenantB = UUID.randomUUID();
    }

    /**
     * Layer 1 alone: the ORM filter, with the database policy switched off.
     *
     * <p>Hibernate rewrites every statement it routes with the tenant
     * predicate. That holds without any help from the database, and this is
     * where it is seen holding: row-level security is disabled for the length
     * of the assertion, so nothing but the filter is left to do the work.
     */
    @Test
    void the_orm_filter_isolates_on_its_own_when_the_policy_is_off() throws Exception {
        plantOneEntryPerTenant();

        try (Connection owner = Db.asMigrator()) {
            try {
                Db.exec(owner, "ALTER TABLE " + Db.ENTRY_TABLE + " DISABLE ROW LEVEL SECURITY");
                owner.commit();

                try (AutoCloseable ignored = tenantContext.bind(tenantA)) {
                    List<Memory> rows = orm.readAll();
                    assertThat(rows)
                        .as("with the policy disabled, the ORM filter is the only thing "
                            + "scoping this read — and it must still scope it")
                        .isNotEmpty()
                        .allSatisfy(entry -> assertThat(entry.tenantId)
                            .isEqualTo(tenantA.toString()));
                }

                // The other side of the same observation: raw SQL, which the
                // ORM never rewrote, now sees both tenants. That is precisely
                // the gap layer 2 exists to close, and it is visible here.
                try (Connection c = Db.asService()) {
                    Db.bindTenant(c, tenantA);
                    assertThat(Db.countEntriesKeyed(c, keyB()))
                        .as("RED STATE, observed: with row-level security off, raw SQL "
                            + "under tenant A reads tenant B's entry too. The ORM filter "
                            + "cannot reach a statement it did not build, which is the "
                            + "whole reason for a second layer")
                        .isEqualTo(1);
                }
            } finally {
                Db.exec(owner, "ALTER TABLE " + Db.ENTRY_TABLE + " ENABLE ROW LEVEL SECURITY");
                owner.commit();
            }
        }
    }

    /**
     * One entry per tenant, written through the ORM so both layers are on the
     * path.
     *
     * <p>The keys carry the tenant id. Two cases below plant a pair each, and
     * one of them then reads with row-level security switched OFF — where raw
     * SQL sees the whole table, the other case's rows included. Fixed keys
     * would make that count depend on execution order, and a failure would
     * read as a broken policy rather than as two tests sharing a name.
     */
    private void plantOneEntryPerTenant() throws Exception {
        try (AutoCloseable ignored = tenantContext.bind(tenantA)) {
            orm.write(SCOPE, keyA());
        }
        try (AutoCloseable ignored = tenantContext.bind(tenantB)) {
            orm.write(SCOPE, keyB());
        }
    }

    private String keyA() {
        return "layers-a-" + tenantA;
    }

    private String keyB() {
        return "layers-b-" + tenantB;
    }
}
