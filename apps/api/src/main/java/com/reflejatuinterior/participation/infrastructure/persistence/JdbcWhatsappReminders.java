package com.reflejatuinterior.participation.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import com.reflejatuinterior.participation.application.ReminderDeliveries;
import com.reflejatuinterior.participation.application.WhatsappReminders;
import com.reflejatuinterior.program.ProgramActivities;
import com.reflejatuinterior.program.ProgramContent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation=Propagation.MANDATORY)
class JdbcWhatsappReminders implements WhatsappReminders {
    private final JdbcTemplate jdbc;
    JdbcWhatsappReminders(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private static final String ROUND="""
        SELECT r.id,r.round_number,r.created_at,r.actor_label,count(p.enrollment_id) total,
            count(p.enrollment_id) FILTER(WHERE p.sent) sent_count
        FROM rti.whatsapp_reminder_rounds r LEFT JOIN rti.whatsapp_reminder_recipients p
          ON p.organization_id=r.organization_id AND p.program_id=r.program_id AND p.round_id=r.id
        WHERE r.organization_id=? AND r.program_id=?
        """;
    private Round round(ResultSet r,int index)throws SQLException {
        return new Round(r.getObject("id",UUID.class),r.getInt("round_number"),r.getTimestamp("created_at").toInstant(),r.getString("actor_label"),r.getInt("total"),r.getInt("sent_count"));
    }
    @Override public Page<Round> list(UUID org,UUID program,int page){
        long total=jdbc.queryForObject("select count(*) from rti.whatsapp_reminder_rounds where organization_id=? and program_id=?",Long.class,org,program);
        return page(jdbc.query(ROUND+" GROUP BY r.id ORDER BY r.round_number DESC LIMIT 20 OFFSET ?",this::round,org,program,page*20),page,total);
    }
    @Override public Optional<Round> find(UUID org,UUID program,UUID id){return jdbc.query(ROUND+" AND r.id=? GROUP BY r.id",this::round,org,program,id).stream().findFirst();}
    @Override public Optional<Round> findCommand(UUID org,UUID program,UUID command){return jdbc.query(ROUND+" AND r.command_id=? GROUP BY r.id",this::round,org,program,command).stream().findFirst();}
    @Override public UUID create(UUID org,UUID program,UUID command,UUID actor,String label,List<ReminderDeliveries.Person> people){
        var id=jdbc.queryForObject("""
            INSERT INTO rti.whatsapp_reminder_rounds(organization_id,program_id,command_id,round_number,created_by,actor_label)
            SELECT ?,?,?,coalesce(max(round_number),0)+1,?,? FROM rti.whatsapp_reminder_rounds WHERE organization_id=? AND program_id=? RETURNING id
            """,UUID.class,org,program,command,actor,label,org,program);
        for(var person:people)jdbc.update("insert into rti.whatsapp_reminder_recipients(organization_id,program_id,round_id,enrollment_id,participant_name) values(?,?,?,?,?)",org,program,id,person.enrollmentId(),person.name());
        return id;
    }
    private Recipient recipient(ResultSet r,int index)throws SQLException {
        var updated=r.getTimestamp("updated_at");
        return new Recipient(r.getObject("enrollment_id",UUID.class),r.getString("participant_name"),r.getBoolean("sent"),r.getLong("version"),updated==null?null:updated.toInstant(),r.getString("actor_label"));
    }
    @Override public List<Recipient> recipients(UUID org,UUID program,UUID round){
        return jdbc.query("select enrollment_id,participant_name,sent,version,updated_at,actor_label from rti.whatsapp_reminder_recipients where organization_id=? and program_id=? and round_id=? order by participant_name,enrollment_id",this::recipient,org,program,round);
    }
    @Override public void mark(UUID org,UUID program,UUID round,UUID enrollment,boolean sent,long version,UUID command,UUID actor,String label){
        var previous=jdbc.queryForList("select sent from rti.whatsapp_reminder_events where organization_id=? and program_id=? and round_id=? and enrollment_id=? and command_id=?",Boolean.class,org,program,round,enrollment,command);
        if(!previous.isEmpty()){if(previous.getFirst()!=sent)throw new ProgramContent.Conflict("REMINDER_COMMAND_CONFLICT");return;}
        var rows=jdbc.query("select enrollment_id,participant_name,sent,version,updated_at,actor_label from rti.whatsapp_reminder_recipients where organization_id=? and program_id=? and round_id=? and enrollment_id=? for update",this::recipient,org,program,round,enrollment);
        if(rows.isEmpty())throw new ProgramActivities.Missing();
        if(rows.getFirst().version()!=version)throw new ProgramContent.Conflict("REMINDER_CHECKLIST_CHANGED");
        jdbc.update("update rti.whatsapp_reminder_recipients set sent=?,version=version+1,updated_at=clock_timestamp(),updated_by=?,actor_label=? where organization_id=? and program_id=? and round_id=? and enrollment_id=?",sent,actor,label,org,program,round,enrollment);
        jdbc.update("insert into rti.whatsapp_reminder_events(organization_id,program_id,round_id,enrollment_id,command_id,sent,recipient_version,actor_id,actor_label) values(?,?,?,?,?,?,?,?,?)",org,program,round,enrollment,command,sent,version+1,actor,label);
    }
    @Override public Page<Event> history(UUID org,UUID program,UUID round,int page){
        long total=jdbc.queryForObject("select count(*) from rti.whatsapp_reminder_events where organization_id=? and program_id=? and round_id=?",Long.class,org,program,round);
        var rows=jdbc.query("""
            SELECT e.enrollment_id,p.participant_name,e.sent,e.recipient_version,e.actor_label,e.recorded_at
            FROM rti.whatsapp_reminder_events e JOIN rti.whatsapp_reminder_recipients p ON p.organization_id=e.organization_id
              AND p.program_id=e.program_id AND p.round_id=e.round_id AND p.enrollment_id=e.enrollment_id
            WHERE e.organization_id=? AND e.program_id=? AND e.round_id=? ORDER BY e.recorded_at DESC,e.id DESC LIMIT 20 OFFSET ?
            """,(r,n)->new Event(r.getObject("enrollment_id",UUID.class),r.getString("participant_name"),r.getBoolean("sent"),r.getLong("recipient_version"),r.getString("actor_label"),r.getTimestamp("recorded_at").toInstant()),org,program,round,page*20);
        return page(rows,page,total);
    }
    @Override public Page<EmailEvent> emailHistory(UUID org,UUID program,int page){
        long total=jdbc.queryForObject("select count(*) from rti.activity_reminder_deliveries where organization_id=? and program_id=?",Long.class,org,program);
        var rows=jdbc.query("""
            SELECT coalesce(nullif(btrim(u.full_name),''),nullif(btrim(concat_ws(' ',u.first_name,u.last_name)),''),u.email) participant_name,u.email,d.status,a.email actor,d.requested_at
            FROM rti.activity_reminder_deliveries d JOIN rti.enrollments e ON e.organization_id=d.organization_id AND e.program_id=d.program_id AND e.id=d.enrollment_id
            JOIN rti.organization_memberships m ON m.organization_id=e.organization_id AND m.id=e.participant_membership_id
            JOIN rti.users u ON u.id=m.user_id JOIN rti.users a ON a.id=d.actor_id
            WHERE d.organization_id=? AND d.program_id=? ORDER BY d.requested_at DESC,d.command_id DESC LIMIT 20 OFFSET ?
            """,(r,n)->new EmailEvent(r.getString("participant_name"),r.getString("email"),r.getString("status"),r.getString("actor"),r.getTimestamp("requested_at").toInstant()),org,program,page*20);
        return page(rows,page,total);
    }
    @Override public String actorLabel(UUID actor){return jdbc.queryForObject("select coalesce(nullif(btrim(full_name),''),nullif(btrim(concat_ws(' ',first_name,last_name)),''),email) from rti.users where id=?",String.class,actor);}
    private <T> Page<T> page(List<T> items,int page,long total){return new Page<>(items,page,20,total,(int)((total+19)/20));}
}
