"use client";

import Link from "next/link";
import { SessionObjectiveHint } from "@/components/participation/session-objective-hint";
import { ActivityVideo } from "@/components/participation/activity-video";
import { ArrowRight, ChevronDown, Flag } from "lucide-react";
import { useEffect, useState } from "react";
import { listMySessionClosures, type SessionClosure } from "@/lib/participation/session-closure-api";

import {
  getMyProgram,
  listMyPrograms,
  myProgramErrorMessage,
  myProgramsPath,
  ParticipationRequestError,
  type MyProgram,
  type PageResult,
} from "@/lib/participation/participation-api";
import { activityErrorMessage, listMyProgramActivities,
  compareAssignedActivityOrder, pendingAssignedActivities, type AssignedActivity } from "@/lib/participation/activity-api";
import { useCollaboratorActivities } from "@/components/participation/collaborator-activities-state";
import { ActivityStatusBadges, CollaboratorProgressOverview } from "@/components/participation/progress-overview";
import { ActivitySurveyForm } from "@/components/participation/activity-survey-form";
import { QuestionnaireAnswers } from "@/components/forms/questionnaire-form";
import { SessionClosuresArea } from "@/components/participation/session-closures-area";
import { ActivityLinkTarget, revealActivityTarget, revealJourneyTarget } from "@/components/participation/activity-link-target";
import { programStateMessage, programStatusLabels } from "@/lib/programs/program-lifecycle";

const button = "rti-button-secondary";

export function MyProgramArea({ mode, programId }: { mode: "list" | "summary" | "activities"; programId?: string }) {
  const detail = mode !== "list";
  return <section className="rti-surface mx-auto w-full max-w-5xl p-6 sm:p-8 lg:p-10">
    <p className="rti-kicker">Área del colaborador</p>
    <h1 className="mt-3 text-3xl font-semibold tracking-tight sm:text-4xl">{mode === "summary" ? "Resumen del programa" : mode === "activities" ? "Actividades" : "Mis programas"}</h1>
    <p className="mt-3 max-w-2xl text-sm leading-6 text-muted-foreground">
      {mode === "summary" ? "Consulta el contexto del programa y el avance de tu participación."
        : mode === "activities" ? "Realiza tus actividades y consulta el estado de cada entrega."
          : "Programas asociados a tus inscripciones activas o completadas."}
    </p>
    {detail && programId ? <MyProgramDetail programId={programId} section={mode} /> : <MyProgramList />}
  </section>;
}

function MyProgramList() {
  const [result, setResult] = useState<PageResult<MyProgram>>();
  const [page, setPage] = useState(0);
  const [attempt, setAttempt] = useState(0);
  const [pending, setPending] = useState(true);
  const [message, setMessage] = useState("Cargando tus programas…");
  const [needsLogin, setNeedsLogin] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    listMyPrograms(page, controller.signal).then(data => {
      if (controller.signal.aborted) return;
      setResult(data);
      setMessage(data.items.length ? "" : "No tienes programas asignados disponibles.");
    }).catch(error => {
      if (controller.signal.aborted) return;
      setMessage(myProgramErrorMessage(error));
      setNeedsLogin(error instanceof ParticipationRequestError && error.status === 401);
    }).finally(() => { if (!controller.signal.aborted) setPending(false); });
    return () => controller.abort();
  }, [page, attempt]);

  function load(nextPage = page) {
    setResult(undefined); setPending(true); setNeedsLogin(false); setMessage("Cargando tus programas…");
    setPage(nextPage); setAttempt(value => value + 1);
  }

  return <div className="mt-7 space-y-5">
    {message && <p role="status" className="rounded-2xl bg-muted/60 px-4 py-3 text-sm">{message}</p>}
    {needsLogin && <Link href="/login" className="rti-link inline-block text-sm">Iniciar sesión</Link>}
    {result && <>
      <ul className="grid gap-4 sm:grid-cols-2">{result.items.map(program => <li key={program.id} className="rounded-2xl border border-border/70 bg-background/70 p-5 transition-colors hover:border-primary/30">
        <p className="rti-kicker">{programStatusLabels[program.status]}</p>
        <Link href={myProgramsPath(program.id)} className="rti-link mt-3 inline-block break-words text-lg">{program.name}</Link>
        <p className="mt-1 break-words text-sm text-muted-foreground">{program.organizationName}</p>
        <p className="mt-1 text-sm">{program.startDate ?? "Sin fecha"} — {program.endDate ?? "Sin fecha"}</p>
      </li>)}</ul>
      <p className="text-sm text-muted-foreground">{result.totalElements} programas · Página {result.page + 1} de {Math.max(1, result.totalPages)}</p>
      <div className="flex flex-wrap gap-3">
        <button className={button} disabled={pending || page === 0} onClick={() => load(page - 1)}>Anterior</button>
        <button className={button} disabled={pending || page + 1 >= result.totalPages} onClick={() => load(page + 1)}>Siguiente</button>
      </div>
    </>}
    <button className={button} disabled={pending} onClick={() => load()}>Actualizar listado</button>
  </div>;
}

function MyProgramDetail({ programId, section }: { programId: string; section: "summary" | "activities" }) {
  const [program, setProgram] = useState<MyProgram>();
  const [message, setMessage] = useState("Cargando programa…");
  const [needsLogin, setNeedsLogin] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    getMyProgram(programId, controller.signal).then(data => {
      if (!controller.signal.aborted) { setProgram(data); setMessage(""); }
    }).catch(error => {
      if (controller.signal.aborted) return;
      setMessage(myProgramErrorMessage(error));
      setNeedsLogin(error instanceof ParticipationRequestError && error.status === 401);
    });
    return () => controller.abort();
  }, [programId]);

  return <div className="mt-7">
    {message && <p role="status" className="rounded-2xl bg-muted/60 px-4 py-3 text-sm">{message}</p>}
    {needsLogin && <Link href={section === "activities" ? `/login?returnTo=${encodeURIComponent(`${myProgramsPath(programId)}/activities${typeof window === "undefined" ? "" : window.location.hash}`)}` : "/login"}
      className="rti-link mt-3 inline-block text-sm">Iniciar sesión</Link>}
    {program && <div className="space-y-7">
      {section === "summary" && <>
      <dl className="grid gap-x-8 gap-y-2 break-words rounded-2xl border border-border/70 bg-background/70 p-5 sm:grid-cols-[auto_1fr]">
        <dt className="font-medium">Nombre</dt><dd>{program.name}</dd>
        <dt className="font-medium">Organización</dt><dd>{program.organizationName}</dd>
        <dt className="font-medium">Descripción</dt><dd className="whitespace-pre-wrap">{program.description || "Sin descripción"}</dd>
        <dt className="font-medium">Estado</dt><dd>{programStatusLabels[program.status]}</dd>
        <dt className="font-medium">Inicio</dt><dd>{program.startDate ?? "Sin fecha"}</dd>
        <dt className="font-medium">Fin</dt><dd>{program.endDate ?? "Sin fecha"}</dd>
      </dl>
      <AssignedActivityList programId={programId} section="summary" programStatus={program.status} enrollmentStatus={program.enrollmentStatus} />
      </>}
      {program.status !== "ACTIVE" && <p className="rounded-2xl border border-border bg-muted/50 p-4 text-sm">{programStateMessage(program.status)}</p>}
      {program.enrollmentStatus === "COMPLETED" && <p className="rounded-2xl border border-border bg-muted/50 p-4 text-sm">Tu participación está completada. Puedes consultar tu progreso y tus respuestas, pero no realizar nuevas entregas.</p>}
      {section === "activities" && <AssignedActivityList programId={programId} section="activities" programStatus={program.status} enrollmentStatus={program.enrollmentStatus} />}
    </div>}
  </div>;
}

function AssignedActivityList({ programId, section, programStatus, enrollmentStatus }: { programId: string; section: "summary" | "activities"; programStatus: MyProgram["status"]; enrollmentStatus?: MyProgram["enrollmentStatus"] }) {
  const readOnly = programStatus !== "ACTIVE" || enrollmentStatus === "COMPLETED";
  const preparing = programStatus === "DRAFT" || programStatus === "SCHEDULED";
  const shared = useCollaboratorActivities();
  const [localActivities, setLocalActivities] = useState<AssignedActivity[]>();
  const [localMessage, setLocalMessage] = useState("Cargando actividades asignadas…");
  const [refresh,setRefresh]=useState(0);
  useEffect(()=>{const reload=()=>setRefresh(v=>v+1);window.addEventListener("rti:session-work-changed",reload);return()=>window.removeEventListener("rti:session-work-changed",reload);},[]);
  const activities = shared?.activities ?? localActivities;
  const message = shared?.message ?? localMessage;

  useEffect(() => {
    if (shared) return;
    const controller = new AbortController();
    listMyProgramActivities(programId, controller.signal).then(result => {
      if (controller.signal.aborted) return;
      setLocalActivities(result.items);
      setLocalMessage(result.items.length ? "" : "Todavía no tienes actividades asignadas en este programa.");
    }).catch(error => {
      if (!controller.signal.aborted) setLocalMessage(activityErrorMessage(error));
    });
    return () => controller.abort();
  }, [programId, shared,refresh]);

  function updateActivity(updated: AssignedActivity) {
    if (shared) shared.updateActivity(updated);
    else setLocalActivities(current => current?.map(activity => activity.id === updated.id ? updated : activity));
  }

  return <div className="space-y-8">
    {section === "summary" && !preparing && activities && <CollaboratorProgressOverview activities={activities} />}
    {section === "activities" && <section aria-labelledby="assigned-activities-title">
    <h2 id="assigned-activities-title" className="text-xl font-semibold">Actividades asignadas</h2>
    {!preparing && message && <p role="status" className="mt-3 rounded-2xl bg-muted/60 px-4 py-3 text-sm">{message}</p>}
    {!preparing && activities && activities.length > 0 && <div className="mt-4 space-y-4">
      <ActivityLinkTarget key={programId} />
      <GuidedJourney activities={activities} programId={programId} readOnly={readOnly} onSubmitted={updateActivity} />
    </div>}
    </section>}
  </div>;
}

export function GuidedJourney({activities,programId,readOnly,onSubmitted}:{activities:AssignedActivity[];programId:string;readOnly:boolean;onSubmitted:(a:AssignedActivity)=>void}) {
  const ordered=[...activities].sort(compareAssignedActivityOrder);
  const sessions=Array.from(new Set(ordered.map(a=>a.sessionId))).map(id=>({id,activities:ordered.filter(a=>a.sessionId===id)}));
  const dimensions=Array.from(new Set(ordered.map(a=>a.moduleId))).map(id=>({id,activities:ordered.filter(a=>a.moduleId===id),sessions:sessions.filter(s=>s.activities[0].moduleId===id)}));
  const [closures,setClosures]=useState<SessionClosure[]>([]);const [closureMessage,setClosureMessage]=useState("Cargando cierres de sesión…");
  const initial=()=>ordered.find(a=>typeof window!=="undefined"&&(window.location.hash===`#activity-${a.id}`||window.location.hash===`#session-closure-${a.sessionId}`)&&!a.sequenceLocked)
    ??pendingAssignedActivities(ordered)[0]??ordered.find(a=>a.sessionProgressPercentage!==100&&!a.sessionSequenceLocked)??ordered[0];
  const [expandedDimension,setExpandedDimension]=useState<string|undefined>(()=>initial()?.moduleId);
  const [expandedSession,setExpandedSession]=useState<string|undefined>(()=>initial()?.sessionId);
  useEffect(()=>{let controller:AbortController|undefined;
    const load=()=>{controller?.abort();controller=new AbortController();const signal=controller.signal;
      listMySessionClosures(programId,signal).then(data=>{if(!signal.aborted){setClosures(data.items);setClosureMessage("");}})
        .catch(error=>{if(!signal.aborted)setClosureMessage(activityErrorMessage(error));});};
    load();window.addEventListener("rti:session-work-changed",load);return()=>{controller?.abort();window.removeEventListener("rti:session-work-changed",load);};
  },[programId]);
  const attention=ordered.filter(a=>a.assignmentStatus==="CHANGES_REQUESTED");
  type Step={id:string;activity?:AssignedActivity;session:typeof sessions[number]};
  let next:Step|undefined;
  for(const session of sessions){
    const activity=pendingAssignedActivities(session.activities)[0];
    if(activity){next={id:`activity-${activity.id}`,activity,session};break;}
    const closure=closures.find(c=>c.sessionId===session.id);
    if(closure&&!closure.sequenceLocked&&(closure.status==="COMMENT"||closure.status==="PENDING")){
      next={id:`session-closure-${session.id}`,session};break;
    }
  }
  function go(step:Step){
    const first=step.session.activities[0];setExpandedDimension(first.moduleId);setExpandedSession(first.sessionId);
    window.history.replaceState({},"",`#${step.id}`);
    if(step.activity)revealActivityTarget(step.activity.id);else revealJourneyTarget(step.id);
  }
  useEffect(()=>{
    const reveal=()=>{const activity=activities.find(a=>window.location.hash===`#activity-${a.id}`||window.location.hash===`#session-closure-${a.sessionId}`);
      if(activity&&!activity.sequenceLocked){setExpandedDimension(activity.moduleId);setExpandedSession(activity.sessionId);}
    };window.addEventListener("hashchange",reveal);return()=>window.removeEventListener("hashchange",reveal);
  },[activities]);
  const percent=(id:string)=>closures.find(c=>c.sessionId===id)?.completionPercentage??sessions.find(s=>s.id===id)?.activities[0].sessionProgressPercentage??0;
  return <div className="space-y-5">
    {!readOnly&&<aside aria-label="Tu próximo paso" className="rounded-2xl border border-border bg-[var(--brand-mist)] p-5 sm:p-6">
      <div className="flex items-center gap-3"><Flag aria-hidden="true" className="size-5"/><p className="rti-kicker">Tu recorrido, paso a paso</p></div>
      {next?<><h2 className="mt-3 text-xl font-semibold">{next.activity?.title??"Encuesta de cierre de sesión"}</h2>
        <p className="mt-2 text-sm text-muted-foreground">{next.session.activities[0].dimensionName} · {next.session.activities[0].sessionName}</p>
        <p className="mt-2 text-sm">{next.activity?"Envía este formulario para continuar. No necesitas esperar la aprobación del consultor.":"Completa el cierre de esta sesión para habilitar la siguiente."}</p>
        <button type="button" className="rti-button-primary mt-4" onClick={()=>go(next!)}>Continuar mi recorrido<ArrowRight className="size-4" aria-hidden="true"/></button></>
        :<p className="mt-3 text-sm">{closureMessage|| (closures.length&&closures.every(c=>c.status==="COMPLETED")?"¡Completaste todas tus sesiones agendadas! Puedes consultar tus respuestas.":"Consulta el estado de tus sesiones. Tu consultor te indicará cuándo haya nuevos pasos disponibles.")}</p>}
    </aside>}
    {attention.length>0&&<aside aria-label="Correcciones que requieren tu atención" className="rounded-2xl border border-amber-300 bg-amber-50 p-5 text-amber-950">
      <h2 className="font-semibold">Hay actividades que requieren tu atención</h2><p className="mt-2 text-sm">Tu consultor solicitó ajustes. Puedes revisarlos aquí y continuar con otros pasos ya habilitados.</p>
      <ul className="mt-3 space-y-3">{attention.map(activity=><li key={activity.id} className="rounded-xl bg-white/70 p-3 text-sm">
        <p className="font-semibold">{activity.dimensionName} · {activity.sessionName} · {activity.title}</p>
        <p className="mt-2 whitespace-pre-wrap break-words">{activity.reviewComment}</p><button className="rti-button-secondary mt-3" onClick={()=>go({id:`activity-${activity.id}`,activity,session:sessions.find(s=>s.id===activity.sessionId)!})}>Ver corrección de {activity.title}</button>
      </li>)}</ul></aside>}
    {closureMessage&&next&&<p role="status" className="text-sm text-muted-foreground">{closureMessage}</p>}
    <ol aria-label="Dimensiones de tu programa" className="space-y-5">{dimensions.map(dimension=>{
      const first=dimension.activities[0];const locked=dimension.activities.every(a=>a.sessionSequenceLocked)&&!dimension.activities.some(a=>a.submittedAt);
      const revision=dimension.activities.some(a=>a.assignmentStatus==="CHANGES_REQUESTED");
      const progress=Math.round(dimension.sessions.reduce((sum,s)=>sum+percent(s.id),0)/dimension.sessions.length);
      return <li key={dimension.id}><details data-locked={locked} open={!locked&&expandedDimension===dimension.id}
        onToggle={event=>{if(event.currentTarget.open&&!locked)setExpandedDimension(dimension.id);else if(expandedDimension===dimension.id)setExpandedDimension(undefined);}}
        className="rounded-2xl bg-background">
        <summary aria-disabled={locked} onClick={event=>{if(locked)event.preventDefault();}} className={`cursor-pointer rounded-2xl p-5 ${locked?"bg-muted/60 text-muted-foreground":"bg-[var(--brand-mist)]"}`}>
          <span className="rti-kicker">Dimensión {first.dimensionPosition}</span><span className="mt-2 block text-xl font-semibold">{first.dimensionName}</span>
          <span className="mt-2 block text-sm">{locked?"Bloqueada":progress===100?"Completada":`${progress}% completado`} · {dimension.sessions.length} sesiones agendadas</span>
          {revision&&<span className="mt-2 block text-sm font-semibold text-amber-800">Requiere tu atención</span>}
          {locked&&<span className="mt-2 block text-sm">{first.lockReason}</span>}
        </summary>
        <ol aria-label={`Sesiones de ${first.dimensionName}`} className="mt-5 space-y-6">{dimension.sessions.map(session=>{
          const head=session.activities[0];const locked=session.activities.every(a=>a.sessionSequenceLocked)&&!session.activities.some(a=>a.submittedAt);
          return <li key={session.id}><details data-locked={locked} open={!locked&&expandedSession===session.id}
            onToggle={event=>{if(event.currentTarget.open&&!locked)setExpandedSession(session.id);else if(expandedSession===session.id)setExpandedSession(undefined);}}
            className="rounded-xl">
            <summary aria-disabled={locked} onClick={event=>{if(locked)event.preventDefault();}} className={`cursor-pointer rounded-xl bg-muted/40 p-4 ${locked?"text-muted-foreground":""}`}>
              <span className="block font-semibold">Sesión {head.sessionPosition} · {head.sessionName}</span><span className="mt-1 block text-sm">{locked?"Bloqueada":`${percent(session.id)}% completado`} · {session.activities.length} actividades</span>
              {locked&&<span className="mt-2 block text-sm">{head.lockReason}</span>}
            </summary>
            <div className="mt-5 space-y-6"><ol aria-label={`Actividades de ${head.sessionName}`} className="space-y-5">{session.activities.map(activity=><AssignedActivityAccordion key={activity.id} programId={programId} activity={activity} readOnly={readOnly} onSubmitted={onSubmitted} onContinue={next?()=>go(next!):undefined}/>)}</ol>
              {expandedSession===session.id&&!locked&&<SessionClosuresArea programId={programId} readOnly={readOnly} sessionId={session.id}/>}</div>
          </details></li>;
        })}</ol>
      </details></li>;
    })}</ol>
  </div>;
}

function AssignedActivityAccordion({ programId, activity, onSubmitted, readOnly,onContinue }: {
  programId: string; activity: AssignedActivity; onSubmitted: (activity: AssignedActivity) => void; readOnly: boolean;onContinue?:()=>void;
}) {
  if(activity.sequenceLocked)return <li id={`activity-${activity.id}`} tabIndex={-1} className="rounded-xl border border-border bg-muted/50 p-4 text-sm text-muted-foreground">
    <p className="font-semibold">{activity.title}</p><p className="mt-2">Actividad bloqueada. {activity.lockReason}</p></li>;
  return <li id={`activity-${activity.id}`} className="scroll-mt-28">
    <details className="group/activity rounded-2xl bg-background">
    <summary className="flex cursor-pointer list-none flex-col gap-3 px-4 py-4 marker:hidden focus-visible:outline-2 focus-visible:-outline-offset-4 focus-visible:outline-primary sm:flex-row sm:items-center sm:justify-between sm:px-5 [&::-webkit-details-marker]:hidden">
      <span className="min-w-0"><span className="rti-kicker block break-words">{activity.dimensionName} · {activity.sessionName}</span>
        <span className="mt-2 block break-words text-lg font-semibold">{activity.title}</span>
        <span className="mt-1 block text-xs text-muted-foreground">Actividad {activity.position} · {activity.dueDate ? `Fecha límite: ${activity.dueDate}` : "Sin fecha límite"}</span></span>
      <span className="flex shrink-0 flex-wrap items-center justify-between gap-3 sm:justify-end">
        <ActivityStatusBadges status={activity.assignmentStatus} dueDate={activity.dueDate}
          surveyStatus={activity.survey?.status} />
        <span className="text-sm font-semibold text-primary"><span className="group-open/activity:hidden">{readOnly || activity.completionPercentage === 100 ? "Ver actividad" : activity.assignmentStatus === "CHANGES_REQUESTED" ? "Corregir" : activity.assignmentStatus === "SUBMITTED" ? "Ver entrega" : "Comenzar"}</span><span className="hidden group-open/activity:inline">Cerrar</span></span>
        <ChevronDown aria-hidden="true" className="size-4 shrink-0 transition-transform group-open/activity:rotate-180" />
      </span>
    </summary>
    <div className="px-1 pb-4 pt-3 sm:px-2">
      {activity.sessionObjective && <div className="mb-3 flex items-center gap-2 text-sm text-muted-foreground">
        <span>Objetivo de sesión</span><SessionObjectiveHint sessionName={activity.sessionName} objective={activity.sessionObjective} />
      </div>}
      <AssignedActivityCard programId={programId} activity={activity} readOnly={readOnly} onSubmitted={onSubmitted} />
      {!readOnly&&activity.submittedAt&&onContinue&&<button className="rti-button-primary mt-4" onClick={onContinue}>Continuar al siguiente paso</button>}
    </div>
  </details></li>;
}

function AssignedActivityCard({ programId, activity, onSubmitted, readOnly }: {
  programId: string; activity: AssignedActivity; onSubmitted: (activity: AssignedActivity) => void; readOnly: boolean;
}) {
  const editable = !readOnly && (activity.assignmentStatus === "ASSIGNED" || activity.assignmentStatus === "CHANGES_REQUESTED");
  return <div>
    <p className="whitespace-pre-wrap text-sm text-muted-foreground">{activity.instructions}</p>
    {activity.youtubeUrl && <ActivityVideo url={activity.youtubeUrl} title={activity.title} />}
    <p className="mt-3 text-sm font-medium">Fecha límite: {activity.dueDate}</p>
    <p className="mt-2 text-sm text-muted-foreground">Responde el formulario y envíalo para completar esta actividad. Al enviar todas las actividades podrás realizar el cierre de la sesión.</p>
    {activity.reviewComment && <p className="mt-4 rounded-xl bg-accent p-3 text-sm">Comentario del consultor: {activity.reviewComment}</p>}
    {!activity.survey && <p className="mt-4 rounded-xl bg-muted p-3 text-sm">El consultor todavía debe configurar el formulario de esta actividad.</p>}
    {editable && activity.survey && <ActivitySurveyForm key={activity.assignmentVersion} programId={programId} activityId={activity.id}
      survey={activity.survey} version={activity.assignmentVersion} initialAnswers={activity.answers}
      onCompleted={submission => onSubmitted({ ...activity, assignmentStatus: "SUBMITTED", assignmentVersion: activity.assignmentVersion + 1,
        submittedAt: submission.completedAt, reviewComment: null, reviewedAt: null, responseText: null, answers: submission.answers,
        survey: { ...activity.survey!, status: "COMPLETED", completedAt: submission.completedAt }, completionPercentage: 100 })} />}
    {!editable && activity.survey && activity.submittedAt && <>
      <p className="mt-4 rounded-xl bg-accent p-3 text-sm font-semibold">Formulario enviado. Puedes consultar tus respuestas.</p>
      <QuestionnaireAnswers programId={activity.programId} questions={activity.survey.questions} answers={activity.answers ?? []} />
    </>}
  </div>;
}
