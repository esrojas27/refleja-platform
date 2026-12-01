package com.reflejatuinterior.participation.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import com.reflejatuinterior.program.ProgramActivities;
import com.reflejatuinterior.program.ProgramContent;
import org.springframework.stereotype.Component;

/** Evaluate only visible, individually scheduled work, inside the authorized tenant transaction. */
@Component
public class ProgramJourney {
    private final SessionSchedules schedules;
    private final ActivityAssignments assignments;
    private final ProgramActivities activities;
    private final SessionForms closures;
    ProgramJourney(SessionSchedules schedules,ActivityAssignments assignments,ProgramActivities activities,SessionForms closures) {
        this.schedules=schedules;this.assignments=assignments;this.activities=activities;this.closures=closures;
    }
    public record Access(boolean locked,String reason,boolean sessionLocked) {}
    public record View(Map<UUID,Access> activities,Map<UUID,Access> sessions) {
        public Access activity(UUID id) { return activities.getOrDefault(id,new Access(true,"Esta actividad no está disponible en tu agenda.",true)); }
        public Access session(UUID id) { return sessions.getOrDefault(id,new Access(true,"Esta sesión no está disponible en tu agenda.",true)); }
    }
    public View read(UUID org,UUID program,UUID enrollment) {
        var owned=assignments.listOwned(org,program,enrollment);
        var definitions=activities.findAll(org,program,owned.stream().map(ActivityAssignments.Data::activityId).toList());
        var activityAccess=new LinkedHashMap<UUID,Access>();var sessionAccess=new LinkedHashMap<UUID,Access>();
        boolean previousSessionsCompleted=true;
        String previousSession=null;
        for(var scheduled:schedules.owned(org,program,enrollment)) {
            var session=scheduled.session();var closed=closures.isClosed(org,program,session.id(),enrollment);
            String sessionReason=previousSessionsCompleted?null:"Completa las actividades y la encuesta de cierre de «"+previousSession+"» para continuar.";
            sessionAccess.put(session.id(),new Access(!previousSessionsCompleted&&!closed,sessionReason,!previousSessionsCompleted&&!closed));
            boolean previousActivitiesSubmitted=true;String previousActivity=null;
            for(var definition:definitions.stream().filter(a->a.sessionId().equals(session.id())).toList()) {
                var assignment=owned.stream().filter(a->a.activityId().equals(definition.id())).findFirst().orElseThrow();
                // submittedAt survives a request for changes: corrections never revoke an earned next step.
                boolean alreadySubmitted=assignment.submittedAt()!=null;
                boolean locked=!alreadySubmitted&&!(previousSessionsCompleted&&previousActivitiesSubmitted);
                String reason=!previousSessionsCompleted?sessionReason:!previousActivitiesSubmitted
                    ?"Envía el formulario de «"+previousActivity+"» para habilitar esta actividad.":null;
                activityAccess.put(definition.id(),new Access(locked,locked?reason:null,!previousSessionsCompleted&&!closed));
                if(!alreadySubmitted&&previousActivitiesSubmitted) previousActivity=definition.title();
                previousActivitiesSubmitted &= alreadySubmitted;
            }
            if(!closed&&previousSessionsCompleted) previousSession=session.name();
            previousSessionsCompleted &= closed;
        }
        return new View(Map.copyOf(activityAccess),Map.copyOf(sessionAccess));
    }
    public void requireActivity(UUID org,UUID program,UUID enrollment,UUID activity) {
        if(read(org,program,enrollment).activity(activity).locked()) throw new ProgramContent.Conflict("ACTIVITY_SEQUENCE_LOCKED");
    }
    public void requireSession(UUID org,UUID program,UUID enrollment,UUID session) {
        if(read(org,program,enrollment).session(session).locked()) throw new ProgramContent.Conflict("SESSION_SEQUENCE_LOCKED");
    }
}
