"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { ReviewedFormAnswers } from "@/components/programs/program-activity-area";
import { activityErrorMessage, getParticipantProgress, type ParticipantProgress } from "@/lib/participation/activity-api";
import { activityStatusLabel } from "@/lib/participation/progress";
import { programsPath } from "@/lib/programs/program-api";

function groupBy<T>(items: T[], key: (item: T) => string) {
  const groups = new Map<string, T[]>();
  for (const item of items) {
    const id = key(item);
    const group = groups.get(id);
    if (group) group.push(item);
    else groups.set(id, [item]);
  }
  return groups;
}

export function ParticipantProgressArea({ organizationId, programId, enrollmentId }: {
  organizationId: string; programId: string; enrollmentId: string;
}) {
  const [result, setResult] = useState<ParticipantProgress>();
  const [message, setMessage] = useState("Consultando el progreso…");
  useEffect(() => {
    const controller = new AbortController();
    getParticipantProgress(organizationId, programId, enrollmentId, controller.signal).then(data => {
      if (!controller.signal.aborted) { setResult(data); setMessage(""); }
    }).catch(error => {
      if (!controller.signal.aborted) setMessage(activityErrorMessage(error));
    });
    return () => controller.abort();
  }, [organizationId, programId, enrollmentId]);

  const dimensions = groupBy(result?.items ?? [], item => item.moduleId);
  return <section className="rti-surface w-full p-6 sm:p-8">
    <Link className="rti-link" href={`${programsPath(organizationId)}/${encodeURIComponent(programId)}/enrollments`}>Volver a Colaboradores</Link>
    <h1 className="mt-4 text-3xl">Progreso del colaborador</h1>
    {message && <p role="status" className="mt-4">{message}</p>}
    {result && <>
      <p className="mt-3 font-medium">{[result.firstName, result.lastName].filter(Boolean).join(" ") || result.email}</p>
      {result.items.length === 0 && <p className="mt-4">Esta persona todavía no tiene actividades asignadas.</p>}
      {[...dimensions].map(([id, items]) => <section key={id} className="mt-7 space-y-4">
        <h2 className="text-2xl">{items[0].dimensionName}</h2>
        {[...groupBy(items, item => item.sessionId)].map(([sessionId, activities]) => <section key={sessionId} className="space-y-3">
          <h3 className="text-lg font-semibold">{activities[0].sessionName}</h3>
          {activities.map(item => {
            const delivery = item.delivery;
            return item.restricted ? <div key={item.id} className="rounded-xl bg-muted/60 p-4">
              <p className="font-semibold">{item.title}</p>
              <p className="text-sm text-muted-foreground">Acceso restringido por confidencialidad del colaborador.</p>
            </div> : <details key={item.id} className="rounded-xl border border-border p-4">
              <summary className="cursor-pointer break-words font-semibold">{item.title}
                {delivery && <span className="ml-2 text-sm font-normal text-muted-foreground">{activityStatusLabel(delivery.status)}</span>}
              </summary>
              {delivery && <div className="mt-3 space-y-3 text-sm">
                {delivery.dueDate && <p>Fecha límite {delivery.dueDate}</p>}
                {delivery.responseText && <p className="whitespace-pre-wrap break-words">{delivery.responseText}</p>}
                <ReviewedFormAnswers answers={delivery.answers} organizationId={organizationId} programId={programId} />
                {delivery.reviewComment && <div>
                  <p className="font-medium">Retroalimentación del consultor</p>
                  <p className="whitespace-pre-wrap break-words">{delivery.reviewComment}</p>
                </div>}
              </div>}
            </details>;
          })}
        </section>)}
      </section>)}
    </>}
  </section>;
}
