"use client";

import Link from "next/link";
import { SessionObjectiveHint } from "@/components/participation/session-objective-hint";
import { ActivityVideo } from "@/components/participation/activity-video";
import { ArrowRight, ChevronDown, Flag } from "lucide-react";
import { useEffect, useState } from "react";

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
import { ActivityLinkTarget, revealActivityTarget } from "@/components/participation/activity-link-target";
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
  }, [programId, shared]);

  function updateActivity(updated: AssignedActivity) {
    if (shared) shared.updateActivity(updated);
    else setLocalActivities(current => current?.map(activity => activity.id === updated.id ? updated : activity));
  }

  return <div className="space-y-8">
    {section === "summary" && !preparing && activities && <CollaboratorProgressOverview activities={activities} />}
    {section === "activities" && <section aria-labelledby="assigned-activities-title">
    {!readOnly && activities && activities.length > 0 && <NextActivityNotice activities={activities} />}
    <h2 id="assigned-activities-title" className="text-xl font-semibold">Actividades asignadas</h2>
    {!preparing && message && <p role="status" className="mt-3 rounded-2xl bg-muted/60 px-4 py-3 text-sm">{message}</p>}
    {!preparing && activities && activities.length > 0 && <div className="mt-4 space-y-4">
      <ActivityLinkTarget key={programId} />
      <p className="text-sm text-muted-foreground">Elige una actividad para empezar. Están ordenadas según el recorrido de tu programa.</p>
      <ol aria-label="Actividades de tu programa" className="space-y-4">
        {[...activities].sort(compareAssignedActivityOrder).map(activity => <AssignedActivityAccordion key={activity.id} programId={programId}
          activity={activity} readOnly={readOnly} onSubmitted={updateActivity} />)}
      </ol>
    </div>}
    </section>}
    {section === "activities" && !preparing && <SessionClosuresArea programId={programId} readOnly={readOnly} />}
  </div>;
}

function NextActivityNotice({ activities }: { activities: AssignedActivity[] }) {
  const pending = pendingAssignedActivities(activities);
  const next = pending[0];
  if (!next) return <aside aria-label="Estado de tus actividades"
    className="mb-6 rounded-2xl border border-border bg-[var(--brand-mist)] px-5 py-4">
    <p className="rti-kicker">Formularios enviados</p>
    <p className="mt-2 font-semibold">No tienes actividades pendientes por completar.</p>
    <p className="mt-2 text-sm text-muted-foreground">Revisa abajo si tienes una encuesta de cierre de sesión pendiente.</p>
  </aside>;

  const nextStep = next.assignmentStatus === "CHANGES_REQUESTED" ? "Realiza los cambios solicitados"
      : "Completa esta actividad";
  return <aside aria-label="Tu próxima actividad"
    className="mb-6 overflow-hidden rounded-2xl border border-[var(--brand-pink)] bg-[var(--brand-mist)]">
    <div className="flex gap-4 p-5 sm:p-6">
      <span className="flex size-11 shrink-0 items-center justify-center rounded-full bg-[var(--brand-black)] text-white">
        <Flag aria-hidden="true" className="size-5" />
      </span>
      <div className="min-w-0">
        <p className="rti-kicker">Tu próxima actividad</p>
        <h2 className="mt-2 break-words text-xl font-semibold">{next.title}</h2>
        <p className="mt-1 text-sm text-muted-foreground">
          {next.dimensionName} · {next.sessionName} · Actividad {next.position}
        </p>
        <p className="mt-3 text-sm font-semibold">{nextStep}</p>
        <p className="mt-1 text-sm text-muted-foreground">Fecha límite: {next.dueDate}</p>
        {pending.length > 1 && <p className="mt-3 text-xs font-medium text-muted-foreground">
          Después de esta tienes {pending.length - 1} {pending.length === 2 ? "actividad pendiente" : "actividades pendientes"}.
        </p>}
        <a href={`#activity-${next.id}`} onClick={() => revealActivityTarget(next.id)} className="rti-button-primary mt-4">
          {next.assignmentStatus === "CHANGES_REQUESTED" ? "Corregir actividad" : "Comenzar actividad"}
          <ArrowRight aria-hidden="true" className="size-4 shrink-0" />
        </a>
      </div>
    </div>
  </aside>;
}

function AssignedActivityAccordion({ programId, activity, onSubmitted, readOnly }: {
  programId: string; activity: AssignedActivity; onSubmitted: (activity: AssignedActivity) => void; readOnly: boolean;
}) {
  return <li id={`activity-${activity.id}`} className="scroll-mt-28">
    <details className="group/activity overflow-hidden rounded-2xl border border-border/70 bg-background">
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
    <div className="border-t border-border/70 p-4">
      {activity.sessionObjective && <div className="mb-3 flex items-center gap-2 text-sm text-muted-foreground">
        <span>Objetivo de sesión</span><SessionObjectiveHint sessionName={activity.sessionName} objective={activity.sessionObjective} />
      </div>}
      <AssignedActivityCard programId={programId} activity={activity} readOnly={readOnly} onSubmitted={onSubmitted} />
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
