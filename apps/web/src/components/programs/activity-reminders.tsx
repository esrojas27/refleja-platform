"use client";

import { useEffect, useRef, useState } from "react";
import { MessageCircle } from "lucide-react";
import { ProgramModal } from "@/components/programs/program-modal";
import { activityErrorMessage, ActivityRequestError } from "@/lib/participation/activity-api";
import { previewActivityReminders, createReminderRound, getReminderRound, markReminderSent,
  reminderHistory, reminderEmailHistory, legacyReminderStatus,
  type ReminderOverview, type ReminderRoundDetail, type ReminderEntry, type ReminderEvent, type ReminderEmailEvent, type ReminderPage } from "@/lib/participation/activity-reminder-api";

export function ActivityReminders({ organizationId, programId }: { organizationId: string; programId: string }) {
  const [open, setOpen] = useState(false);
  return <><button type="button" className="rti-button-secondary" onClick={() => setOpen(true)}>
    <MessageCircle className="size-4" aria-hidden="true" />Recordar pendientes</button>
    {open && <ReminderDialog key={organizationId + "/" + programId} organizationId={organizationId} programId={programId} onClose={() => setOpen(false)} />}</>;
}
function failureMessage(error: unknown) {
  if (error instanceof ActivityRequestError) {
    if (error.code === "REMINDER_CHECKLIST_CHANGED") return "Otro consultor actualizó esta casilla. Actualiza la ronda antes de continuar.";
    if (error.code === "REMINDER_NO_RECIPIENTS") return "Ya no hay personas con pendientes disponibles. Actualiza los recordatorios.";
    if (error.code === "REMINDER_COMMAND_CONFLICT") return "La operación cambió. Actualiza la ronda antes de continuar.";
  }
  return activityErrorMessage(error);
}
function ReminderDialog({ organizationId, programId, onClose }: { organizationId: string; programId: string; onClose: () => void }) {
  const [overview, setOverview] = useState<ReminderOverview>();
  const [detail, setDetail] = useState<ReminderRoundDetail>();
  const [roundId, setRoundId] = useState<string>();
  const [page, setPage] = useState(0), [attempt, setAttempt] = useState(0);
  const [tab, setTab] = useState<"checklist" | "history" | "email">("checklist");
  const [message, setMessage] = useState("Consultando recordatorios…");
  const [pending, setPending] = useState(false), [blocked, setBlocked] = useState(false);
  const busy = useRef(false);
  const revision = useRef(0);
  useEffect(() => {
    const controller = new AbortController();
    const readRevision = revision.current;
    previewActivityReminders(organizationId, programId, page, controller.signal).then(data => {
      if (controller.signal.aborted || readRevision !== revision.current) return;
      setOverview(data); setRoundId(current => current ?? data.rounds.items[0]?.id); setMessage("");
      if (!data.rounds.items.length) setBlocked(false);
    }).catch(error => { if (!controller.signal.aborted && readRevision === revision.current) setMessage(failureMessage(error)); });
    return () => controller.abort();
  }, [organizationId, programId, page, attempt]);
  useEffect(() => {
    if (!roundId) return;
    const controller = new AbortController();
    const readRevision = revision.current;
    getReminderRound(organizationId, programId, roundId, controller.signal).then(value => {
      if (!controller.signal.aborted && readRevision === revision.current) { setDetail(value); setBlocked(false); }
    }).catch(error => { if (!controller.signal.aborted && readRevision === revision.current) { setBlocked(true); setMessage(failureMessage(error)); } });
    return () => controller.abort();
  }, [organizationId, programId, roundId, attempt]);
  function refresh() {
    if (busy.current) return;
    revision.current += 1;
    setOverview(undefined); setDetail(undefined); setRoundId(undefined); setBlocked(true);
    setMessage("Actualizando recordatorios…"); setAttempt(value => value + 1);
  }
  async function create() {
    if (busy.current || blocked || !overview?.canManage || !overview.candidates.length) return;
    revision.current += 1;
    busy.current = true; setPending(true); setMessage("");
    try {
      const value = await createReminderRound(organizationId, programId, crypto.randomUUID());
      setDetail(value); setRoundId(value.round.id); setPage(0); setTab("checklist"); setAttempt(value => value + 1);
    } catch (error) { setBlocked(true); setMessage("No se pudo confirmar la creación de la ronda. Actualiza antes de repetir. " + failureMessage(error)); }
    finally { busy.current = false; setPending(false); }
  }
  async function mark(entry: ReminderEntry, sent: boolean) {
    if (busy.current || blocked || !detail?.canManage) return;
    revision.current += 1;
    busy.current = true; setPending(true); setMessage("");
    try {
      setDetail(await markReminderSent(organizationId, programId, detail.round.id, entry.recipient.enrollmentId, sent, entry.recipient.version, crypto.randomUUID()));
      setAttempt(value => value + 1);
    } catch (error) { setBlocked(true); setMessage("No se pudo confirmar el cambio. Actualiza antes de volver a marcar. " + failureMessage(error)); }
    finally { busy.current = false; setPending(false); }
  }
  return <ProgramModal titleId="reminder-title" closeLabel="Cerrar recordatorios" onClose={() => { if (!busy.current) onClose(); }}>
    <h2 id="reminder-title" className="text-2xl font-semibold">Recordatorios por WhatsApp</h2>
    <p className="mt-2 break-words font-medium">{overview?.programName}</p>
    <p className="mt-3 text-sm leading-6 text-muted-foreground">Abre WhatsApp, revisa el mensaje y envíalo manualmente. Si deseas incluir una imagen, adjúntala allí. Al volver, marca a quién le enviaste el recordatorio. Abrir el chat no confirma el envío.</p>
    {message && <p role="status" className="mt-4 rounded-xl bg-muted p-3 text-sm">{message}</p>}
    {overview && <div className="mt-5 space-y-5">
      <div className="flex flex-wrap items-center gap-3"><button type="button" className="rti-button-primary" disabled={pending || blocked || !overview.canManage || !overview.candidates.length} onClick={() => void create()}>Nueva ronda de recordatorios</button>
        <span className="text-sm text-muted-foreground">{overview.candidates.length} personas con pendientes disponibles</span></div>
      {!overview.candidates.length && <p className="text-sm">No hay personas con pendientes disponibles para recordar. Puedes consultar las rondas anteriores.</p>}
      {!!overview.rounds.items.length && <nav aria-label="Rondas de recordatorios" className="space-y-3">
        <div className="flex flex-wrap gap-2">{overview.rounds.items.map(round => <button key={round.id} type="button" className={round.id === roundId ? "rti-button-primary" : "rti-button-secondary"} disabled={pending} aria-pressed={round.id === roundId}
          onClick={() => { if (round.id !== roundId) { setDetail(undefined); setRoundId(round.id); } setTab("checklist"); }}>Ronda {round.number} · {round.id === detail?.round.id ? detail.round.sent : round.sent}/{round.total} marcados</button>)}</div>
        <Pagination page={page} totalPages={overview.rounds.totalPages} pending={pending} onPage={value => { setOverview(undefined); setDetail(undefined); setRoundId(undefined); setPage(value); }} />
      </nav>}
      <div className="flex flex-wrap gap-2" role="group" aria-label="Vista del control de recordatorios">
        <button type="button" className="rti-button-secondary" disabled={!roundId || pending} aria-pressed={tab === "checklist"} onClick={() => setTab("checklist")}>Checklist</button>
        <button type="button" className="rti-button-secondary" disabled={!roundId || pending} aria-pressed={tab === "history"} onClick={() => setTab("history")}>Historial de la ronda</button>
        <button type="button" className="rti-button-secondary" disabled={pending} aria-pressed={tab === "email"} onClick={() => setTab("email")}>Correos anteriores</button>
      </div>
      {tab === "checklist" && roundId && !detail && <p role="status">Consultando ronda…</p>}
      {tab === "checklist" && detail && <section className="space-y-4" aria-label={`Checklist de la ronda ${detail.round.number}`}>
        <div><h3 className="text-lg font-semibold">Ronda {detail.round.number}</h3><p className="mt-1 text-xs text-muted-foreground">Creada por {detail.round.createdBy} · {formatDate(detail.round.createdAt)}</p></div>
        <p className="rounded-xl bg-muted/50 p-3 text-sm">La casilla refleja tu confirmación manual; WhatsApp no nos informa si el mensaje fue enviado, recibido o leído.</p>
        <ul className="space-y-3">{detail.items.map(entry => <li key={entry.recipient.enrollmentId} className="space-y-3 rounded-xl border border-border p-4">
          <p className="break-words font-semibold">{entry.name}</p>
          {entry.phone && <p className="text-sm text-muted-foreground">+{entry.phone}</p>}
          {entry.phoneIssue && <p className="text-sm">{entry.phoneIssue}</p>}
          {!entry.eligible && <p className="text-sm text-muted-foreground">Ya no tiene pendientes disponibles o su participación no está activa. Se conserva el registro de esta ronda.</p>}
          <div className="flex flex-wrap items-center gap-3">
            {entry.whatsappUrl && !pending && !blocked ? <a href={entry.whatsappUrl} target="_blank" rel="noopener noreferrer" className="rti-button-secondary" aria-label={`Abrir WhatsApp para ${entry.name}`}><MessageCircle aria-hidden="true" className="size-4" />Abrir WhatsApp</a>
              : <button type="button" className="rti-button-secondary" disabled>Abrir WhatsApp</button>}
            <label className="flex items-center gap-2 text-sm font-medium"><input type="checkbox" checked={entry.recipient.sent} disabled={pending || blocked || !detail.canManage} onChange={event => void mark(entry, event.target.checked)} />Enviado a {entry.name}</label>
          </div>
          <details className="text-sm"><summary className="cursor-pointer font-medium">Ver mensaje preparado</summary><p className="mt-3 whitespace-pre-wrap break-words rounded-xl bg-muted/40 p-3">{entry.message}</p></details>
          {entry.recipient.updatedAt && <p className="text-xs text-muted-foreground">{entry.recipient.sent ? "Marcado como enviado" : "Desmarcado"} por {entry.recipient.updatedBy} · {formatDate(entry.recipient.updatedAt)}</p>}
        </li>)}</ul>
      </section>}
      {tab === "history" && roundId && <HistoryView key={roundId} organizationId={organizationId} programId={programId} roundId={roundId} />}
      {tab === "email" && <HistoryView organizationId={organizationId} programId={programId} />}
    </div>}
    <div className="mt-5 flex flex-wrap gap-3 border-t border-border pt-4">
      <button type="button" className="rti-button-secondary" disabled={pending} onClick={refresh}>Actualizar recordatorios</button>
      <button type="button" className="rti-button-secondary" disabled={pending} onClick={onClose}>Cerrar</button>
    </div>
  </ProgramModal>;
}
function formatDate(value: string) { return new Date(value).toLocaleString("es-CO"); }
function Pagination({ page, totalPages, pending = false, onPage }: { page: number; totalPages: number; pending?: boolean; onPage: (page: number) => void }) {
  if (totalPages <= 1) return null;
  return <div className="flex flex-wrap items-center gap-3 text-sm"><button type="button" className="rti-button-secondary" disabled={pending || page === 0} onClick={() => onPage(page - 1)}>Anterior</button>
    <span>Página {page + 1} de {totalPages}</span><button type="button" className="rti-button-secondary" disabled={pending || page + 1 >= totalPages} onClick={() => onPage(page + 1)}>Siguiente</button></div>;
}
function HistoryView({ organizationId, programId, roundId }: { organizationId: string; programId: string; roundId?: string }) {
  const [page, setPage] = useState(0);
  const [result, setResult] = useState<ReminderPage<ReminderEvent | ReminderEmailEvent>>();
  const [message, setMessage] = useState("Consultando historial…");
  useEffect(() => {
    const controller = new AbortController();
    const request = roundId ? reminderHistory(organizationId, programId, roundId, page, controller.signal) : reminderEmailHistory(organizationId, programId, page, controller.signal);
    request.then(value => { if (!controller.signal.aborted) { setResult(value); setMessage(value.items.length ? "" : "No hay registros en este historial."); } })
      .catch(error => { if (!controller.signal.aborted) setMessage(failureMessage(error)); });
    return () => controller.abort();
  }, [organizationId, programId, roundId, page]);
  return <section aria-label={roundId ? "Cambios del checklist" : "Historial de correos anteriores"} className="space-y-3">
    {message && <p role="status" className="text-sm">{message}</p>}
    <ol className="space-y-3">{result?.items.map((item, index) => <li key={index} className="rounded-xl border border-border p-3 text-sm">
      <p className="font-semibold">{item.name}</p><p>{"sent" in item ? item.sent ? "Marcó como enviado" : "Desmarcó envío" : legacyReminderStatus[item.status] ?? item.status}</p>
      <p className="mt-1 text-xs text-muted-foreground">{item.actor} · {formatDate("recordedAt" in item ? item.recordedAt : item.requestedAt)}</p>
    </li>)}</ol>
    {result && <Pagination page={page} totalPages={result.totalPages} onPage={value => { setResult(undefined); setMessage("Consultando historial…"); setPage(value); }} />}
  </section>;
}
