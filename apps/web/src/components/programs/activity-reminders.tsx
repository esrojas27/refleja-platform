"use client";

import { useEffect, useRef, useState } from "react";
import { Mail } from "lucide-react";
import { ProgramModal } from "@/components/programs/program-modal";
import { activityErrorMessage } from "@/lib/participation/activity-api";
import { previewActivityReminders, sendActivityReminder, reminderResultLabel,
  type ReminderOverview, type ReminderStatus } from "@/lib/participation/activity-reminder-api";

export function ActivityReminders({ organizationId, programId }: { organizationId: string; programId: string }) {
  const [open, setOpen] = useState(false);
  return <><button type="button" className="rti-button-secondary" onClick={() => setOpen(true)}>
    <Mail className="h-4 w-4" aria-hidden="true" />Recordar pendientes</button>
    {open && <ReminderDialog organizationId={organizationId} programId={programId} onClose={() => setOpen(false)} />}</>;
}

function ReminderDialog({ organizationId, programId, onClose }: { organizationId: string; programId: string; onClose: () => void }) {
  const [overview, setOverview] = useState<ReminderOverview>();
  const [selected, setSelected] = useState<string[]>([]);
  const [message, setMessage] = useState("Cargando pendientes…");
  const [step, setStep] = useState<"select" | "confirm" | "result">("select");
  const [sending, setSending] = useState(false);
  const [results, setResults] = useState<Record<string, ReminderStatus>>({});
  const [attempt, setAttempt] = useState(0);
  const busy = useRef(false);
  useEffect(() => {
    const controller = new AbortController();
    previewActivityReminders(organizationId, programId, controller.signal).then(data => {
      if (controller.signal.aborted) return;
      setOverview(data); setMessage(data.items.length ? "" : "No hay personas con pendientes disponibles para recordar.");
    }).catch(error => { if (!controller.signal.aborted) setMessage(activityErrorMessage(error)); });
    return () => controller.abort();
  }, [organizationId, programId, attempt]);

  async function send() {
    if (busy.current || !overview || !selected.length) return;
    busy.current = true; setSending(true); setResults({}); setStep("result");
    const commandId = crypto.randomUUID();
    const people = overview.items.filter(person => selected.includes(person.enrollmentId));
    for (const [index, person] of people.entries()) {
      setMessage(`Procesando ${index + 1} de ${people.length}… Mantén esta ventana abierta.`);
      let status: ReminderStatus;
      try { status = (await sendActivityReminder(organizationId, programId, person, commandId)).status; }
      catch { status = "UNKNOWN"; }
      setResults(current => ({ ...current, [person.enrollmentId]: status }));
    }
    setMessage("Proceso terminado. Revisa el resultado de cada persona. La aceptación del proveedor no confirma recepción ni lectura.");
    busy.current = false; setSending(false);
  }
  function reload() {
    setOverview(undefined); setSelected([]); setResults({}); setStep("select");
    setMessage("Actualizando pendientes…"); setAttempt(value => value + 1);
  }
  const people = overview?.items.filter(person => selected.includes(person.enrollmentId)) ?? [];
  return <ProgramModal titleId="reminder-title" closeLabel="Cerrar recordatorios" onClose={() => { if (!busy.current) onClose(); }}>
    <div className="space-y-5">
      <p className="rti-kicker">Seguimiento del programa</p><h2 id="reminder-title" className="text-2xl font-semibold">Recordar pendientes por correo</h2>
      <p className="text-sm text-muted-foreground">Cada persona recibirá un único correo con sus actividades sin enviar, correcciones solicitadas y encuestas de cierre habilitadas. No se incluyen entregas en revisión ni sesiones completadas.</p>
      {message && <p role="status" className="rounded-xl bg-muted p-4 text-sm">{message}</p>}
      {step === "select" && overview && <>
        {overview.items.length > 0 && <label className="flex items-center gap-3 text-sm font-semibold"><input type="checkbox"
          checked={selected.length === overview.items.length} onChange={event => setSelected(event.target.checked ? overview.items.map(p => p.enrollmentId) : [])} />Seleccionar todas las personas ({overview.items.length})</label>}
        <div className="space-y-3">{overview.items.map(person => <label key={person.enrollmentId} className="flex items-start gap-3 rounded-xl border border-border p-4 text-sm">
          <input type="checkbox" className="mt-1" checked={selected.includes(person.enrollmentId)} onChange={event => setSelected(current => event.target.checked
            ? [...current, person.enrollmentId] : current.filter(id => id !== person.enrollmentId))} />
          <span className="min-w-0"><span className="block font-semibold">{person.name}</span><span className="block break-all text-muted-foreground">{person.email}</span>
            <span className="mt-1 block">{person.items.length} pendiente{person.items.length === 1 ? "" : "s"}</span>
            {person.lastAttempt && <span className="mt-2 block text-xs text-muted-foreground">Último intento: {new Date(person.lastAttempt.requestedAt).toLocaleString("es-CO")} · {reminderResultLabel[person.lastAttempt.status]}</span>}
          </span></label>)}</div>
        <button type="button" className="rti-button-primary" disabled={!selected.length} onClick={() => setStep("confirm")}>Revisar envío ({selected.length})</button>
      </>}
      {step === "confirm" && <>
        <p className="font-semibold">Se enviará un correo a cada una de las {people.length} personas seleccionadas.</p>
        {people.map(person => <details key={person.enrollmentId} className="rounded-xl border border-border p-4" open={people.length === 1}>
          <summary className="cursor-pointer text-sm font-semibold">Vista previa para {person.name} · {person.email}</summary>
          <div className="mt-4 space-y-3 text-sm"><p>Asunto: Tus pendientes en Refleja Tu Interior</p><p>Hola, {person.name}:</p>
            <p>Tienes los siguientes pendientes en {overview?.programName}:</p>
            <ul className="space-y-3">{person.items.map(item => <li key={`${item.kind}/${item.id}`} className="rounded-lg bg-muted p-3">
              <p className="font-semibold">{item.title} · {item.sessionName}</p><p>{item.detail}</p>
              <a className="rti-link" target="_blank" rel="noopener noreferrer" href={`/my-programs/${encodeURIComponent(programId)}/activities#${item.kind === "ACTIVITY" ? "activity" : "session-closure"}-${item.id}`}>Abrir {item.kind === "ACTIVITY" ? "actividad" : "encuesta de cierre"}</a>
            </li>)}</ul><p>Ingresa con tu cuenta para continuar. Si acabas de enviar alguno, puedes omitir ese pendiente.</p>
            <p>¿Necesitas ayuda? marcayconexion@paularojas.com.co</p><p>Equipo Refleja Tu Interior</p>
          </div></details>)}
        <p className="rounded-xl bg-muted p-4 text-sm">Los pendientes se comprobarán nuevamente. Si cambiaron desde esta vista previa, se omitirá el correo para que puedas revisar la lista actualizada.</p>
        <div className="flex flex-wrap gap-3"><button type="button" className="rti-button-secondary" onClick={() => setStep("select")}>Volver a selección</button>
          <button type="button" className="rti-button-primary" onClick={() => void send()}>Confirmar y enviar correos</button></div>
      </>}
      {step === "result" && <div className="space-y-3" aria-live="polite">{people.map(person => <div key={person.enrollmentId} className="rounded-xl border border-border p-4 text-sm">
        <p className="font-semibold">{person.name}</p><p className="break-all text-muted-foreground">{person.email}</p><p className="mt-2">{results[person.enrollmentId] ? reminderResultLabel[results[person.enrollmentId]] : "Pendiente de procesar"}</p>
      </div>)}</div>}
      <div className="flex flex-wrap gap-3 border-t border-border pt-4">
        {step !== "confirm" && <button type="button" className="rti-button-secondary" disabled={sending} onClick={reload}>Actualizar pendientes</button>}
        <button type="button" className="rti-button-secondary" disabled={sending} onClick={onClose}>Cerrar</button>
      </div>
    </div>
  </ProgramModal>;
}
