package com.reflejatuinterior;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.UUID;
import java.util.ArrayList;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

class NonExpiringInvitationsMigrationTests {
    @Test void recoversCurrentExpiredInvitationsWithoutRestoringRevokedOrWithdrawnAccess() {
        try(var postgres=new PostgreSQLContainer("postgres:18").withDatabaseName("refleja_tu_interior_test")
                .withUsername("rti_migrator").withPassword("disposable-test-only").withInitScript("db/test/create-rti-app-role.sql")){
            postgres.start();
            var source=new DriverManagerDataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            Flyway.configure().dataSource(source).defaultSchema("rti").schemas("rti").locations("classpath:db/migration").target("20261125030000").load().migrate();
            var jdbc=new JdbcTemplate(source);
            var org=jdbc.queryForObject("insert into rti.organizations(id,name,status,default_time_zone,created_at,updated_at,version) values(uuidv7(),'Existing company','ACTIVE','America/Bogota',now(),now(),0) returning id",UUID.class);
            var program=jdbc.queryForObject("insert into rti.programs(id,organization_id,name,status,created_at,updated_at,version) values(uuidv7(),?,'Existing program','ACTIVE',now(),now(),4) returning id",UUID.class,org);
            var ids=new ArrayList<UUID>();
            String[][] cases={{"DRAFT","INVITED"},{"PENDING","INVITED"},{"EXPIRED","INVITED"},{"REVOKED","WITHDRAWN"},{"EXPIRED","WITHDRAWN"},{"ACCEPTED","ACTIVE"},{"EXPIRED",null}};
            for(int n=0;n<cases.length;n++){
                var email="migration"+n+"@example.test";
                var user=jdbc.queryForObject("insert into rti.users(id,cognito_subject,email,email_normalized,status,created_at,updated_at,version) values(uuidv7(),?,?,?,'INVITED',now(),now(),0) returning id",UUID.class,email,email,email);
                var member=jdbc.queryForObject("insert into rti.organization_memberships(id,organization_id,user_id,status,profile_status,created_at,updated_at,version) values(uuidv7(),?,?,'PENDING','PENDING',now(),now(),0) returning id",UUID.class,org,user);
                var invitation=jdbc.queryForObject("insert into rti.user_invitations(id,organization_id,user_id,membership_id,invited_by,cognito_username,invited_role,status,expires_at,delivery_status,created_at,updated_at,version) values(uuidv7(),?,?,?,?,?,'COLLABORATOR',?,case when ?='DRAFT' then null else now()-interval '30 days' end,?,now(),now(),0) returning id",UUID.class,
                    org,user,member,user,email,cases[n][0],cases[n][0],cases[n][0].equals("DRAFT")?"PENDING":"SENT");
                ids.add(invitation);
                if(cases[n][1]!=null)jdbc.update("insert into rti.enrollments(id,organization_id,program_id,participant_membership_id,invitation_id,status,created_at,updated_at,version) values(uuidv7(),?,?,?,?,?,now(),now(),7)",org,program,member,invitation,cases[n][1]);
            }
            Flyway.configure().dataSource(source).defaultSchema("rti").schemas("rti").locations("classpath:db/migration").load().migrate();
            String[] expected={"DRAFT","PENDING","PENDING","REVOKED","REVOKED","ACCEPTED","REVOKED"};
            for(int n=0;n<ids.size();n++)assertThat(jdbc.queryForObject("select status from rti.user_invitations where id=?",String.class,ids.get(n))).isEqualTo(expected[n]);
            assertThat(jdbc.queryForObject("select count(*) from rti.user_invitations where expires_at is not null",Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from rti.enrollments where version=7",Long.class)).isEqualTo(6);
            assertThat(jdbc.queryForList("select status from rti.enrollments where status='WITHDRAWN'",String.class)).hasSize(2);
            assertThat(jdbc.queryForObject("select count(*) from rti.organization_memberships where status='PENDING'",Long.class)).isEqualTo(7);
        }
    }
}
