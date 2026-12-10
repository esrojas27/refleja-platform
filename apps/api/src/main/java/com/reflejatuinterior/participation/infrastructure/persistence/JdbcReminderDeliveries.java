package com.reflejatuinterior.participation.infrastructure.persistence;

import java.util.List;
import java.util.UUID;
import com.reflejatuinterior.participation.application.ReminderDeliveries;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation=Propagation.MANDATORY)
class JdbcReminderDeliveries implements ReminderDeliveries {
    private final JdbcTemplate jdbc;
    JdbcReminderDeliveries(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    @Override public List<Person> recipients(UUID org,UUID program) {
        return jdbc.query("""
            SELECT e.id,u.email,coalesce(nullif(btrim(u.full_name),''),nullif(btrim(concat_ws(' ',u.first_name,u.last_name)),''),'Participante') participant_name,u.phone,u.country
            FROM rti.enrollments e JOIN rti.organization_memberships m ON m.organization_id=e.organization_id AND m.id=e.participant_membership_id
            JOIN rti.users u ON u.id=m.user_id
            WHERE e.organization_id=? AND e.program_id=? AND e.status='ACTIVE' AND m.status='ACTIVE' AND u.status='ACTIVE'
            AND
            """ + EnrollmentJpaRepository.COLLABORATOR_ROLE + """
            ORDER BY participant_name,e.id
            """,(r,n)->new Person(r.getObject("id",UUID.class),r.getString("email"),r.getString("participant_name"),r.getString("phone"),r.getString("country")),org,program);
    }
    @Override public Attempt latest(UUID org,UUID program,UUID enrollment) {
        return one("SELECT status,requested_at FROM rti.activity_reminder_deliveries WHERE organization_id=? AND program_id=? AND enrollment_id=? ORDER BY requested_at DESC LIMIT 1",org,program,enrollment);
    }
    @Override public Attempt find(UUID org,UUID program,UUID enrollment,UUID command) {
        return one("SELECT status,requested_at FROM rti.activity_reminder_deliveries WHERE organization_id=? AND program_id=? AND enrollment_id=? AND command_id=?",org,program,enrollment,command);
    }
    private Attempt one(String sql,Object... args) {
        var rows=jdbc.query(sql,(r,n)->new Attempt(r.getString("status"),r.getTimestamp("requested_at").toInstant()),args);
        return rows.isEmpty()?null:rows.getFirst();
    }
    @Override public boolean claim(UUID org,UUID program,UUID enrollment,UUID command,UUID actor) {
        jdbc.update("""
            UPDATE rti.activity_reminder_deliveries SET status='UNKNOWN',finished_at=now()
            WHERE organization_id=? AND program_id=? AND enrollment_id=? AND status='REQUESTED' AND requested_at<now()-interval '2 minutes'
            """,org,program,enrollment);
        return jdbc.update("""
            INSERT INTO rti.activity_reminder_deliveries(organization_id,program_id,enrollment_id,command_id,actor_id,status)
            VALUES(?,?,?,?,?,'REQUESTED') ON CONFLICT DO NOTHING
            """,org,program,enrollment,command,actor)==1;
    }
    @Override public void finish(UUID org,UUID program,UUID enrollment,UUID command,String status) {
        jdbc.update("""
            UPDATE rti.activity_reminder_deliveries SET status=?,finished_at=now()
            WHERE organization_id=? AND program_id=? AND enrollment_id=? AND command_id=? AND status='REQUESTED'
            """,status,org,program,enrollment,command);
    }
}
